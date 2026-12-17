package io.mycinema.tv;

import android.content.Context;
import android.graphics.Rect;
import android.view.Gravity;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

/** One selection surface stays in place while its equally sized hit targets stay stationary. */
final class SegmentBar extends FrameLayout {
    private final LinearLayout buttons;
    private final View cursor;
    private Button selected;
    private boolean sized;

    SegmentBar(Context context, int cursorId) {
        super(context);
        setBackground(CinemaUi.glass(context, false, 18));
        int edge = RemoteUi.dp(context, 3);
        setPadding(edge, edge, edge, edge);
        cursor = new View(context);
        cursor.setId(cursorId);
        cursor.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        cursor.setBackground(CinemaUi.solid(context, 0x4ce9ecf2, 12, 0x22f8fcff));
        addView(cursor, new LayoutParams(0, 0, Gravity.TOP | Gravity.LEFT));
        buttons = new LinearLayout(context);
        addView(buttons, new LayoutParams(-1, -1));
    }

    void add(Button button, int width) {
        CinemaUi.segment(button);
        buttons.addView(button, new LinearLayout.LayoutParams(width, -1));
    }

    void select(Button button, boolean animate) {
        if (button == selected) return;
        if (selected != null) selected.setSelected(false);
        selected = button;
        if (selected != null) selected.setSelected(true);
        move(animate);
    }

    private void move(boolean animate) {
        cursor.setVisibility(selected == null ? INVISIBLE : VISIBLE);
        if (selected == null || selected.getWidth() == 0) return;

        Rect target = new Rect();
        selected.getDrawingRect(target);
        offsetDescendantRectToMyCoords(selected, target);
        LayoutParams bounds = (LayoutParams) cursor.getLayoutParams();
        int x = target.left - getPaddingLeft();
        int y = target.top - getPaddingTop();
        if (bounds.width != target.width() || bounds.height != target.height() || bounds.topMargin != y) {
            bounds.width = target.width();
            bounds.height = target.height();
            bounds.topMargin = y;
            cursor.setLayoutParams(bounds);
        }
        cursor.animate().cancel();
        if (animate && sized && UiMotion.enabled(getContext())) {
            cursor.animate().translationX(x).setDuration(220)
                    .setInterpolator(new DecelerateInterpolator(1.4f)).start();
        } else cursor.setTranslationX(x);
        sized = true;
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (changed || !sized) move(false);
    }

    @Override protected void onDetachedFromWindow() {
        cursor.animate().cancel();
        super.onDetachedFromWindow();
    }
}
