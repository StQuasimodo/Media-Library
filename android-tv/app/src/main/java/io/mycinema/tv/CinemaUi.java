package io.mycinema.tv;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;

/** Native TV materials share the desktop hierarchy and use a static directional rim. */
final class CinemaUi {
    static final int ACTION = 0xfff0eee8;
    static final int CONTROL = 0xd9141821;
    static final int RIM = 0x38f8fcff;
    static final int MENU = 0xff171c26;
    static final int CONTROL_HEIGHT = 48;
    static final int POSTER_RADIUS = 8;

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

    static GradientDrawable glass(Context context, boolean dark, int radius) {
        int[] stops = dark ? new int[]{0xff252b36, MENU} : new int[]{0xe42a323e, CONTROL};
        GradientDrawable surface = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, stops);
        surface.setCornerRadius(RemoteUi.dp(context, radius));
        surface.setStroke(RemoteUi.dp(context, 1), RIM);
        return surface;
    }

    static StateListDrawable control(Context context, boolean transparent) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled}, solid(context, 0x12161a21, 12, 0));
        states.addState(new int[]{android.R.attr.state_pressed}, solid(context, 0xff39465a, 12, MainActivity.ACCENT));
        states.addState(new int[]{android.R.attr.state_focused}, solid(context, 0xff282f3b, 12, MainActivity.ACCENT));
        states.addState(new int[]{android.R.attr.state_selected}, solid(context, transparent ? 0 : 0x55394454, 12, 0));
        states.addState(new int[]{}, solid(context, 0, 12, 0));
        return states;
    }

    static void segment(Button button) {
        button.setGravity(Gravity.CENTER);
        button.setIncludeFontPadding(false);
        button.setPadding(RemoteUi.dp(button.getContext(), 4), 0, RemoteUi.dp(button.getContext(), 4), 0);
        button.setSingleLine(true);
        button.setBackground(control(button.getContext(), true));
    }

    static void primary(Button button) {
        Context context = button.getContext();
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled}, solid(context, 0xffa8adb6, 20, 0));
        states.addState(new int[]{android.R.attr.state_pressed}, solid(context, 0xffd3e1f5, 20, MainActivity.ACCENT));
        states.addState(new int[]{android.R.attr.state_focused}, solid(context, ACTION, 20, MainActivity.ACCENT));
        states.addState(new int[]{}, solid(context, ACTION, 20, 0));
        button.setBackground(states);
        button.setTextColor(MainActivity.SPACE);
        button.setGravity(Gravity.CENTER);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    }

    static void input(EditText input) {
        Context context = input.getContext();
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, solid(context, 0xff1f2632, 12, MainActivity.ACCENT));
        states.addState(new int[]{}, glass(context, false, 12));
        input.setBackground(states);
        int padding = RemoteUi.dp(context, 14);
        input.setPadding(padding, RemoteUi.dp(context, 8), padding, RemoteUi.dp(context, 8));
        input.setMinimumHeight(RemoteUi.dp(context, CONTROL_HEIGHT));
        input.setHintTextColor(0xffb0b8c5);
    }
}
