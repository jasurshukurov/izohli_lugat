package uz.shukurov.izohlilugat;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.RadioGroup;
import android.widget.TextView;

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
    private int preview;

    ReadingSettings(Context context) {
        preferences = context.getSharedPreferences("MyPref", Context.MODE_PRIVATE);
    }

    int size() {
        return Math.max(MIN, Math.min(MAX, preferences.getInt(FONT, 18)));
    }

    boolean previews() {
        return preferences.getBoolean(PREVIEWS, true);
    }

    int mode() {
        int value = preferences.getInt(MODE, AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
        return value == AppCompatDelegate.MODE_NIGHT_NO || value == AppCompatDelegate.MODE_NIGHT_YES
                ? value : AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
    }

    void show(MainActivity activity, Runnable onApply) {
        View view = activity.getLayoutInflater().inflate(R.layout.reading_settings, null);
        CompoundButton previews = view.findViewById(R.id.show_previews);
        previews.setChecked(previews());
        RadioGroup theme = view.findViewById(R.id.theme_mode);
        theme.check(mode() == AppCompatDelegate.MODE_NIGHT_YES ? R.id.theme_night :
                mode() == AppCompatDelegate.MODE_NIGHT_NO ? R.id.theme_day : R.id.theme_system);
        preview = size();
        preview(view);
        view.findViewById(R.id.font_smaller).setOnClickListener(v -> {
            preview--;
            preview(view);
        });
        view.findViewById(R.id.font_larger).setOnClickListener(v -> {
            preview++;
            preview(view);
        });
        new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.reading_settings)
                .setView(view)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.apply, (dialog, which) -> {
                    int chosen = theme.getCheckedRadioButtonId();
                    int mode = chosen == R.id.theme_night ? AppCompatDelegate.MODE_NIGHT_YES
                            : chosen == R.id.theme_day ? AppCompatDelegate.MODE_NIGHT_NO
                            : AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
                    preferences.edit().putInt(FONT, preview).putInt(MODE, mode)
                            .putBoolean(PREVIEWS, previews.isChecked()).apply();
                    onApply.run();
                    activity.getDelegate().setLocalNightMode(mode);
                })
                .show();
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
