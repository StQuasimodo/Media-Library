package io.mycinema.tv;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;

/**
 * Native TV materials sharing the desktop Apple Liquid Glass hierarchy with
 * zero-overhead multi-layer specular drawables safe for Android 5.1 / 1 GB TVs.
 */
final class CinemaUi {
    static final int ACTION = 0xfff0eee8;
    static final int CONTROL = 0xc8141a26;
    static final int RIM = 0x52eef6ff;
    static final int MENU = 0xeb161c28;
    static final int CONTROL_HEIGHT = 48;
    static final int POSTER_RADIUS = 8;
    static final int PILL_RADIUS = 27;
    static final int PILL_INNER_RADIUS = 24;

    private CinemaUi() {}

    static GradientDrawable solid(Context context, int color, int radius, int rim) {
        GradientDrawable surface = new GradientDrawable();
        surface.setColor(color);
        surface.setCornerRadius(RemoteUi.dp(context, radius));
        if (rim != Color.TRANSPARENT) {
            surface.setStroke(RemoteUi.dp(context, rim == MainActivity.ACCENT ? 2 : 1), rim);
        }
        return surface;
    }

    /** Three-layer native Liquid Glass: translucent body, diagonal specular sheen, and crisp rim. */
    static Drawable glass(Context context, boolean dark, int radius) {
        float corner = RemoteUi.dp(context, radius);
        float innerCorner = Math.max(0f, corner - RemoteUi.dp(context, 1));
        int[] bodyStops = dark
            ? new int[]{0xec252d3c, 0xf019202d, MENU}
            : new int[]{0xd02b3547, 0xc81d2534, CONTROL};
        GradientDrawable body = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, bodyStops);
        body.setCornerRadius(corner);
        body.setStroke(RemoteUi.dp(context, 1), RIM);

        int[] sheenStops = dark
            ? new int[]{0x22ffffff, 0x08ffffff, 0x00ffffff}
            : new int[]{0x32ffffff, 0x0cffffff, 0x00ffffff};
        GradientDrawable sheen = new GradientDrawable(GradientDrawable.Orientation.TL_BR, sheenStops);
        sheen.setCornerRadius(innerCorner);

        GradientDrawable lowerBounce = new GradientDrawable(
            GradientDrawable.Orientation.BOTTOM_TOP,
            new int[]{dark ? 0x168ab4ff : 0x1e8ab4ff, 0x008ab4ff}
        );
        lowerBounce.setCornerRadius(innerCorner);

        LayerDrawable layers = new LayerDrawable(new Drawable[]{body, sheen, lowerBounce});
        int inset = RemoteUi.dp(context, 1);
        layers.setLayerInset(1, inset, inset, inset, inset);
        layers.setLayerInset(2, inset, inset, inset, inset);
        return layers;
    }

    private static Drawable focusedGlass(Context context, int radius, boolean pressed) {
        float corner = RemoteUi.dp(context, radius);
        GradientDrawable body = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            pressed ? new int[]{0xee3d4d66, 0xee2a374c} : new int[]{0xe6313d52, 0xe6222b3b}
        );
        body.setCornerRadius(corner);
        body.setStroke(RemoteUi.dp(context, 2), MainActivity.ACCENT);

        GradientDrawable sheen = new GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            new int[]{0x34ffffff, 0x08ffffff, 0x00ffffff}
        );
        sheen.setCornerRadius(Math.max(0f, corner - RemoteUi.dp(context, 2)));
        LayerDrawable layers = new LayerDrawable(new Drawable[]{body, sheen});
        int inset = RemoteUi.dp(context, 2);
        layers.setLayerInset(1, inset, inset, inset, inset);
        return layers;
    }

    static StateListDrawable control(Context context, boolean transparent) {
        return controlWithRadius(context, transparent, PILL_INNER_RADIUS);
    }

    static StateListDrawable pillControl(Context context, boolean transparent) {
        return controlWithRadius(context, transparent, PILL_INNER_RADIUS);
    }

    private static StateListDrawable controlWithRadius(Context context, boolean transparent, int radius) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled}, solid(context, 0x12161a21, radius, 0));
        states.addState(new int[]{android.R.attr.state_pressed}, focusedGlass(context, radius, true));
        states.addState(new int[]{android.R.attr.state_focused}, focusedGlass(context, radius, false));
        states.addState(new int[]{android.R.attr.state_selected}, solid(context, transparent ? 0 : 0x623b4960, radius, 0x38eef6ff));
        states.addState(new int[]{}, solid(context, 0, radius, 0));
        return states;
    }

    static void segment(Button button) {
        button.setGravity(Gravity.CENTER);
        button.setIncludeFontPadding(false);
        button.setPadding(RemoteUi.dp(button.getContext(), 4), 0, RemoteUi.dp(button.getContext(), 4), 0);
        button.setSingleLine(true);
        button.setBackground(pillControl(button.getContext(), true));
    }

    static void primary(Button button) {
        Context context = button.getContext();
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled}, solid(context, 0xffa8adb6, PILL_INNER_RADIUS, 0));
        states.addState(new int[]{android.R.attr.state_pressed}, solid(context, 0xffd3e1f5, PILL_INNER_RADIUS, MainActivity.ACCENT));
        states.addState(new int[]{android.R.attr.state_focused}, solid(context, ACTION, PILL_INNER_RADIUS, MainActivity.ACCENT));
        states.addState(new int[]{}, solid(context, ACTION, PILL_INNER_RADIUS, 0));
        button.setBackground(states);
        button.setTextColor(MainActivity.SPACE);
        button.setGravity(Gravity.CENTER);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    }

    static void input(EditText input) {
        Context context = input.getContext();
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, focusedGlass(context, PILL_INNER_RADIUS, false));
        states.addState(new int[]{}, glass(context, false, PILL_INNER_RADIUS));
        input.setBackground(states);
        int padding = RemoteUi.dp(context, 18);
        input.setPadding(padding, RemoteUi.dp(context, 8), padding, RemoteUi.dp(context, 8));
        input.setMinimumHeight(RemoteUi.dp(context, CONTROL_HEIGHT));
        input.setHintTextColor(0xffb0b8c5);
    }
}
