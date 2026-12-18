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

import androidx.appcompat.widget.TooltipCompat;
import androidx.core.content.ContextCompat;
import androidx.core.widget.ImageViewCompat;

import uz.shukurov.izohlilugat.data.Entry;

final class Ui {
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
        field.setOnEditorActionListener((view, action, event) -> {
            if (event == null ? action == EditorInfo.IME_ACTION_SEARCH
                    : event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0
                    && (event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    || event.getKeyCode() == KeyEvent.KEYCODE_NUMPAD_ENTER)) {
                submit.run();
                return true;
            }
            return false;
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
        button.setContentDescription(context.getString(
                selected ? R.string.unsave_word : R.string.save_word, entry.word));
        TooltipCompat.setTooltipText(button, button.getContentDescription());
    }

    static void visible(View view, boolean visible) {
        view.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
