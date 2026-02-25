package eu.jonahbauer.android.preference.annotations.processor.model;

import com.squareup.javapoet.*;
import eu.jonahbauer.android.preference.annotations.Preferences;
import eu.jonahbauer.android.preference.annotations.processor.ClassNames;
import eu.jonahbauer.android.preference.annotations.processor.StringUtils;
import eu.jonahbauer.android.preference.annotations.processor.TypeUtils;
import lombok.Value;

import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.Modifier;
import javax.lang.model.type.TypeKind;
import java.util.ArrayList;
import java.util.List;

@Value
public class PreferencesSpec {
    JavaFile file;

    public static PreferencesSpec create(ProcessingEnvironment env, Element element, Preferences root) {
        var context = new Context(env, element);

        if (!check(context, root)) return null;

        context.setFluent(root.fluent());
        context.setEditor(root.editor());

        var name = name(root);
        context.setRoot(name);

        var r = TypeName.get(TypeUtils.mirror(root, Preferences::r));
        context.setR(r);

        var builder = TypeSpec.classBuilder(name);

        if (root.makeFile()) {
            builder.addModifiers(Modifier.PUBLIC, Modifier.FINAL);
        }

        builder.addMethod(constructor(root));

        // shared preferences
        var sharedPreferencesField = FieldSpec.builder(ClassNames.SHARED_PREFERENCES, "sharedPreferences", Modifier.PRIVATE, Modifier.STATIC).build();
        context.setSharedPreferences(sharedPreferencesField);
        builder.addField(sharedPreferencesField);

        // init method
        var initMethod = init(sharedPreferencesField);

        // group classes, fields, accessors and init statements
        var groups = root.value();
        var groupSpecs = new ArrayList<PreferenceGroupSpec>();
        for (int i = 0; i < groups.length; i++) {
            var spec = PreferenceGroupSpec.create(context, i, groups[i]);
            if (spec == null) continue;

            groupSpecs.add(spec);
            spec.apply(builder);

            initMethod.addStatement("$N = new $T(pResources)", spec.getField(), spec.getName());
        }

        builder.addMethod(initMethod.build());
        builder.addMethod(clear(sharedPreferencesField));
        builder.addMethod(getSharedPreferences(sharedPreferencesField));
        builder.addMethod(getExportEntries(sharedPreferencesField, groupSpecs));

        return new PreferencesSpec(JavaFile.builder(name.packageName(), builder.build()).indent("    ").build());
    }

    private static boolean check(Context context, Preferences root) {
        if (!StringUtils.isFQCN(root.name())) {
            context.error("Illegal preference class name: %s", root.name());
            return false;
        }
        return true;
    }

    private static ClassName name(Preferences root) {
        return ClassName.get(
                root.name().lastIndexOf('.') != -1 ? root.name().substring(0, root.name().lastIndexOf('.')) : "",
                root.name().lastIndexOf('.') != -1 ? root.name().substring(root.name().lastIndexOf('.') + 1) : root.name()
        );
    }

    private static MethodSpec constructor(Preferences root) {
        return MethodSpec.constructorBuilder()
                .addModifiers(root.makeFile() ? Modifier.PRIVATE : Modifier.PROTECTED)
                .addStatement("throw new $T($S)", ClassNames.ILLEGAL_STATE_EXCEPTION, "This class is not supposed to be instantiated.")
                .build();
    }

    private static MethodSpec.Builder init(FieldSpec sharedPreferencesField) {
        return MethodSpec.methodBuilder("init")
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .addParameter(ClassNames.SHARED_PREFERENCES, "pSharedPreferences")
                .addParameter(ClassNames.RESOURCES, "pResources")
                .addJavadoc("Initialize this preference class to use the given {@link $T}\n", ClassNames.SHARED_PREFERENCES)
                .addJavadoc("This function is supposed to be called from the applications {@code onCreate()} method.\n")
                .addJavadoc("@param pSharedPreferences the {@link $T} to be used. Not {@code null}.\n", ClassNames.SHARED_PREFERENCES)
                .addJavadoc("@param pResources the {@link $T} from which the preference keys should be loaded. Not {@code null}.\n", ClassNames.RESOURCES)
                .addJavadoc("@throws $T if this preference class has already been initialized.\n", ClassNames.ILLEGAL_STATE_EXCEPTION)
                .addCode(CodeBlock.builder()
                                 .beginControlFlow("if ($N != null)", sharedPreferencesField)
                                 .addStatement("throw new $T($S)", ClassNames.ILLEGAL_STATE_EXCEPTION, "Preferences have already been initialized.")
                                 .endControlFlow()
                                 .addStatement("$T.requireNonNull(pSharedPreferences, $S)", ClassNames.OBJECTS, "SharedPreferences must not be null.")
                                 .addStatement("$T.requireNonNull(pResources, $S)", ClassNames.OBJECTS, "Resources must not be null.")
                                 .addStatement("$N = pSharedPreferences", sharedPreferencesField)
                                 .build()
                );
    }

    private static MethodSpec clear(FieldSpec sharedPreferencesField) {
        var builder = MethodSpec.methodBuilder("clear")
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC);
        return addInitCheck(builder, sharedPreferencesField)
                .addStatement("$N.edit().clear().apply()", sharedPreferencesField)
                .addJavadoc("@see $T#clear()", ClassNames.SHARED_PREFERENCES_EDITOR)
                .build();
    }

    private static MethodSpec getSharedPreferences(FieldSpec sharedPreferencesField) {
        var builder = MethodSpec.methodBuilder("getSharedPreferences")
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .returns(ClassNames.SHARED_PREFERENCES)
                .addJavadoc("Returns the underlying {@link $T} instance.\n", ClassNames.SHARED_PREFERENCES)
                .addJavadoc("Modifying the underlying {@code SharedPreferences} instance is not recommended as it can\n")
                .addJavadoc("lead to invalid data which can cause {@code PreferenceSerializer}s to throw exceptions.\n")
                .addJavadoc("@throws $T if this preference class has not yet been initialized.\n", ClassNames.ILLEGAL_STATE_EXCEPTION)
                .addJavadoc("@return the underlying {@code SharedPreferences} instance");
        return addInitCheck(builder, sharedPreferencesField)
                .addStatement("return $N", sharedPreferencesField)
                .build();
    }

    private static MethodSpec getExportEntries(FieldSpec sharedPreferencesField, List<PreferenceGroupSpec> groupSpecs) {
        var mapType = ParameterizedTypeName.get(
                ClassName.get(java.util.Map.class),
                ClassName.get(String.class),
                ClassName.get(String.class)
        );
        var linkedHashMapType = ParameterizedTypeName.get(
                ClassName.get(java.util.LinkedHashMap.class),
                ClassName.get(String.class),
                ClassName.get(String.class)
        );

        var builder = MethodSpec.methodBuilder("getExportEntries")
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .returns(mapType)
                .addJavadoc("Returns an unmodifiable map of exportable preference keys to their SharedPreferences type names.\n")
                .addJavadoc("<p>The type names are: {@code \"boolean\"}, {@code \"int\"}, {@code \"long\"}, {@code \"float\"},\n")
                .addJavadoc("{@code \"String\"}, {@code \"Set<String>\"}.</p>\n")
                .addJavadoc("@return an unmodifiable map of exportable preference keys to their type names\n")
                .addJavadoc("@throws $T if this preference class has not yet been initialized.\n", ClassNames.ILLEGAL_STATE_EXCEPTION);

        addInitCheck(builder, sharedPreferencesField);

        builder.addStatement("$T entries = new $T<>()", mapType, ClassName.get(java.util.LinkedHashMap.class));

        for (var groupSpec : groupSpecs) {
            for (var prefSpec : groupSpec.getPreferenceSpecs()) {
                if (!prefSpec.isExport()) continue;
                if (prefSpec.getSerializedType().getKind() == TypeKind.VOID) continue;

                var typeName = getSharedPreferencesTypeName(prefSpec.getSerializedType());
                builder.addStatement("entries.put($N.keys().$N(), $S)",
                        groupSpec.getField(),
                        prefSpec.getName(),
                        typeName
                );
            }
        }

        builder.addStatement("return $T.unmodifiableMap(entries)", ClassName.get(java.util.Collections.class));
        return builder.build();
    }

    private static String getSharedPreferencesTypeName(javax.lang.model.type.TypeMirror type) {
        switch (type.getKind()) {
            case BOOLEAN: return "boolean";
            case BYTE: case CHAR: case SHORT: case INT: return "int";
            case LONG: return "long";
            case FLOAT: return "float";
            case DOUBLE: return "long"; // stored as long via doubleToRawLongBits
            default:
                var typeStr = type.toString();
                if ("java.util.Set<java.lang.String>".equals(typeStr)) return "Set<String>";
                return "String";
        }
    }

    static MethodSpec.Builder addInitCheck(MethodSpec.Builder builder, FieldSpec sharedPreferencesField) {
        return builder.beginControlFlow("if ($N == null)", sharedPreferencesField)
                .addStatement("throw new $T($S)", ClassNames.ILLEGAL_STATE_EXCEPTION, "Preferences have not yet been initialized.")
                .endControlFlow();
    }
}
