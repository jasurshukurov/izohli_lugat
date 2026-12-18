package uz.shukurov.izohlilugat;

import android.content.Context;
import android.content.res.ColorStateList;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageButton;

import androidx.annotation.StringRes;
import androidx.appcompat.widget.TooltipCompat;
import androidx.core.content.ContextCompat;
import androidx.core.widget.ImageViewCompat;

import uz.shukurov.izohlilugat.data.Entry;

final class Ui {
    // Several meanings start with the same 24 characters. Keep the next whole word.
    private static final int MIN_PREVIEW = 28;
    private static final int MAX_PREVIEW = 48;

    private Ui() {}

    interface OnTextChange {
        void changed(String text);
    }

    static void listen(EditText field, OnTextChange listener, Runnable submit) {
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                listener.changed(s.toString());
            }
        });
        // Older TextView versions can insert a newline for keypad Enter without
        // calling the editor listener. Handle both halves of the physical key here.
        field.setOnKeyListener((view, key, event) -> {
            if (!event.hasNoModifiers() || (key != KeyEvent.KEYCODE_ENTER
                    && key != KeyEvent.KEYCODE_NUMPAD_ENTER)) return false;
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) submit.run();
            return true;
        });
        field.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH || event != null) return false;
            submit.run();
            return true;
        });
    }

    static void bookmark(ImageButton button, Entry entry, boolean toolbar) {
        Context context = button.getContext();
        boolean selected = entry.favorite;
        int icon = selected ? R.drawable.ic_bookmark_filled : R.drawable.ic_bookmark;
        int tint = toolbar ? (selected ? R.color.brass : R.color.on_chrome)
                : (selected ? R.color.saved : R.color.muted_icon);
        button.setImageResource(icon);
        ImageViewCompat.setImageTintList(button,
                ColorStateList.valueOf(ContextCompat.getColor(context, tint)));
        button.setContentDescription(actionDescription(context,
                selected ? R.string.unsave_word : R.string.save_word, entry));
        TooltipCompat.setTooltipText(button, button.getContentDescription());
    }

    static String actionDescription(Context context, @StringRes int action, Entry entry) {
        String label = context.getString(action, entry.word);
        if (!entry.homonym || entry.snippet.isEmpty()) return label;
        return context.getString(R.string.action_with_meaning, label, meaningPreview(entry.snippet));
    }

    static String meaningPreview(String snippet) {
        int sentence = snippet.indexOf(". ", MIN_PREVIEW - 1);
        if (sentence >= 0 && sentence < MAX_PREVIEW) return snippet.substring(0, sentence + 1);
        if (snippet.length() <= MAX_PREVIEW) return snippet;
        int end = snippet.lastIndexOf(' ', MAX_PREVIEW);
        if (end < MIN_PREVIEW) end = snippet.indexOf(' ', MAX_PREVIEW);
        while (end > 0 && ",;:".indexOf(snippet.charAt(end - 1)) >= 0) end--;
        if (end <= 0) return snippet;
        String preview = snippet.substring(0, end);
        return ".!?…".indexOf(snippet.charAt(end - 1)) >= 0 ? preview : preview + "…";
    }

    static void visible(View view, boolean visible) {
        view.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
