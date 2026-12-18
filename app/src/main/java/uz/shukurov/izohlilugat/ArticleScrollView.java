package uz.shukurov.izohlilugat;

import android.content.Context;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.view.View;
import android.widget.ScrollView;
import android.widget.TextView;

/** Keep a touch selection on the word under the finger. */
public final class ArticleScrollView extends ScrollView {
    public ArticleScrollView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override protected int computeScrollDeltaToGetChildRectOnScreen(Rect rect) {
        // On first focus Android requests the entire selectable text twice.
        // A definition can be many screens long. Moving it here turns a long
        // press into a drag. Still reveal individual lines, handles and views
        // reached from the keyboard.
        if (isInTouchMode() && getChildCount() > 0 && rect.bottom > getScrollY()
                && rect.top < getScrollY() + getHeight()) {
            View focus = getChildAt(0).findFocus();
            if (focus instanceof TextView && ((TextView) focus).isTextSelectable()
                    && rect.height() == focus.getHeight() && rect.width() == focus.getWidth()) {
                return 0;
            }
        }
        return super.computeScrollDeltaToGetChildRectOnScreen(rect);
    }
}
