package uz.shukurov.izohlilugat;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.LinearLayout;

/** Decide the pane widths before measuring the list, including after an IME resize. */
public final class PaneLayout extends LinearLayout {
    interface Sizing {
        void adjust(int width, int height);
    }

    private Sizing sizing;

    public PaneLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    void setSizing(Sizing sizing) {
        this.sizing = sizing;
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        // Both axes fill the window. Its system bars and keyboard are padding.
        int width = MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight();
        int height = MeasureSpec.getSize(heightSpec) - getPaddingTop() - getPaddingBottom();
        if (sizing != null && width > 0 && height > 0) sizing.adjust(width, height);
        super.onMeasure(widthSpec, heightSpec);
    }
}
