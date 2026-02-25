package eu.jonahbauer.android.preference.annotations.sources;

import eu.jonahbauer.android.preference.annotations.Preference;
import eu.jonahbauer.android.preference.annotations.PreferenceGroup;
import eu.jonahbauer.android.preference.annotations.Preferences;
import eu.jonahbauer.android.preference.annotations.R;

import java.util.Set;

@Preferences(name = "eu.jonahbauer.android.preference.annotations.generated.TestPreferences", r = R.class, makeFile = true, value = {
        @PreferenceGroup(name = "general", prefix = "preferences_general_", suffix = "_key", value = {
                @Preference(name = "boolean_pref", type = boolean.class),
                @Preference(name = "int_pref", type = int.class, export = false),
                @Preference(name = "string_pref", type = String.class),
        })
})
public final class TestPreferencesExport {
    private TestPreferencesExport() {}
}
