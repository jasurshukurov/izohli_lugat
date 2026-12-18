package uz.shukurov.izohlilugat;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.RadioGroup;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatDelegate;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.text.NumberFormat;

final class ReadingSettings {
    // Keep the preference name used by previous releases, but disallow unreadable values.
    private static final String FONT = "fontsize";
    private static final String MODE = "theme";
    private static final String PREVIEWS = "show_previews";
    private static final int MIN = 14;
    private static final int MAX = 32;
    private final SharedPreferences preferences;
    private SharedPreferences.OnSharedPreferenceChangeListener listener;
    private int preview;

    ReadingSettings(Context context) {
        preferences = context.getSharedPreferences("MyPref", Context.MODE_PRIVATE);
    }

    int size() {
        return Math.max(MIN, Math.min(MAX, integer(FONT, 18)));
    }

    boolean previews() {
        Object value = preferences.getAll().get(PREVIEWS);
        return !(value instanceof Boolean) || (Boolean) value;
    }

    int mode() {
        int value = integer(MODE, AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
        return value == AppCompatDelegate.MODE_NIGHT_NO || value == AppCompatDelegate.MODE_NIGHT_YES
                ? value : AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
    }

    private int integer(String key, int fallback) {
        // An older backup can contain a different type under the same key.
        Object value = preferences.getAll().get(key);
        return value instanceof Integer ? (Integer) value : fallback;
    }

    void watch(Runnable onChange) {
        listener = (prefs, key) -> onChange.run();
        preferences.registerOnSharedPreferenceChangeListener(listener);
    }

    void stopWatching() {
        preferences.unregisterOnSharedPreferenceChangeListener(listener);
        listener = null;
    }

    private static int chosenMode(RadioGroup theme) {
        int chosen = theme.getCheckedRadioButtonId();
        return chosen == R.id.theme_night ? AppCompatDelegate.MODE_NIGHT_YES
                : chosen == R.id.theme_day ? AppCompatDelegate.MODE_NIGHT_NO
                : AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
    }

    void saveDraft(AlertDialog dialog, Bundle draft) {
        draft.putInt(FONT, preview);
        draft.putInt(MODE, chosenMode(dialog.findViewById(R.id.theme_mode)));
        draft.putBoolean(PREVIEWS, dialog.<CompoundButton>findViewById(R.id.show_previews).isChecked());
    }

    void show(MainActivity activity, Bundle draft) {
        View view = activity.getLayoutInflater().inflate(R.layout.reading_settings, null);
        CompoundButton previews = view.findViewById(R.id.show_previews);
        previews.setChecked(draft == null ? previews() : draft.getBoolean(PREVIEWS, previews()));
        RadioGroup theme = view.findViewById(R.id.theme_mode);
        int mode = draft == null ? mode() : draft.getInt(MODE, mode());
        theme.check(mode == AppCompatDelegate.MODE_NIGHT_YES ? R.id.theme_night :
                mode == AppCompatDelegate.MODE_NIGHT_NO ? R.id.theme_day : R.id.theme_system);
        preview = draft == null ? size() : Math.max(MIN, Math.min(MAX, draft.getInt(FONT, size())));
        preview(view);
        view.findViewById(R.id.font_smaller).setOnClickListener(v -> {
            preview--;
            preview(view);
        });
        view.findViewById(R.id.font_larger).setOnClickListener(v -> {
            preview++;
            preview(view);
        });
        activity.present(MainActivity.Panel.SETTINGS, activity.dialogBody(
                new MaterialAlertDialogBuilder(activity), R.string.reading_settings, view)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.apply, (dialog, which) -> {
                    // A theme change may immediately recreate the activity.
                    dialog.dismiss();
                    preferences.edit().putInt(FONT, preview).putInt(MODE, chosenMode(theme))
                            .putBoolean(PREVIEWS, previews.isChecked()).apply();
                })
                .create());
    }

    private void preview(View view) {
        TextView sample = view.findViewById(R.id.font_preview);
        TextView value = view.findViewById(R.id.font_value);
        sample.setTextSize(preview);
        value.setText(NumberFormat.getIntegerInstance().format(preview));
        enable(view.findViewById(R.id.font_smaller), preview > MIN);
        enable(view.findViewById(R.id.font_larger), preview < MAX);
    }

    private static void enable(View target, boolean enabled) {
        target.setEnabled(enabled);
        target.setAlpha(enabled ? 1f : 0.35f);
    }
}
