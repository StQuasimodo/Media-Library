package io.mycinema.tv;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;

/** Holds two images at most on screen and retargets from their current mix. */
final class BackdropView extends ImageView {
    private Bitmap current;
    private Bitmap next;
    private Bitmap requested;
    private ValueAnimator fade;
    private float progress;
    private float target;

    BackdropView(Context context) {
        super(context);
        setScaleType(ScaleType.CENTER_CROP);
    }

    void present(Bitmap image) {
        requested = image;
        if (!UiMotion.enabled(getContext()) || !isAttachedToWindow()) {
            clearTransition();
            settle(image);
            return;
        }
        if (fade != null) {
            if (image == current || image == next) animateTo(image);
            return;
        }
        if (current == image) return;
        next = image;
        progress = 0f;
        setImageDrawable(new Blend());
        animateTo(next);
    }

    void awaitingImage() {
        if(fade!=null)requested=target==1f?next:current;
    }

    void clearArtwork() {
        setTag(null);
        present(null);
    }

    private void reset() {
        setTag(null);
        requested = null;
        clearTransition();
        settle(null);
    }

    private void clearTransition() {
        ValueAnimator running = fade;
        fade = null;
        if (running != null) running.cancel();
    }

    private void settle(Bitmap image) {
        current = image;
        next = null;
        progress = 0f;
        if (image == null) setImageDrawable(null);
        else setImageBitmap(image);
    }

    private void animateTo(Bitmap end) {
        float destination = end == next ? 1f : 0f;
        if (fade != null && target == destination) return;
        target = destination;
        clearTransition();
        ValueAnimator running = ValueAnimator.ofFloat(progress, destination);
        fade = running;
        running.setInterpolator(new DecelerateInterpolator(1.4f));
        running.setDuration(Math.max(1, Math.round(UiMotion.ART_MS * Math.abs(destination - progress))));
        running.addUpdateListener(animation -> {
            progress = (Float) animation.getAnimatedValue();
            invalidate();
        });
        running.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (fade != running) return;
                fade = null;
                settle(end);
                if (requested != current) present(requested);
            }
        });
        running.start();
    }

    @Override protected void onDetachedFromWindow() {
        reset();
        super.onDetachedFromWindow();
    }

    private final class Blend extends Drawable {
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final RectF cover = new RectF();

        @Override public void draw(Canvas canvas) {
            drawImage(canvas, current, next == null ? 1 - progress : 1);
            drawImage(canvas, next, progress);
        }

        private void drawImage(Canvas canvas, Bitmap image, float opacity) {
            if (image == null || opacity <= 0) return;
            Rect bounds = getBounds();
            float scale = Math.max((float) bounds.width() / image.getWidth(),
                    (float) bounds.height() / image.getHeight());
            float width = image.getWidth() * scale, height = image.getHeight() * scale;
            float left = bounds.exactCenterX() - width / 2, top = bounds.exactCenterY() - height / 2;
            cover.set(left, top, left + width, top + height);
            paint.setAlpha(Math.round(opacity * 255));
            int restore = canvas.save();
            canvas.clipRect(bounds);
            canvas.drawBitmap(image, null, cover, paint);
            canvas.restoreToCount(restore);
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter filter) {}
        @Override public int getOpacity() {return PixelFormat.TRANSLUCENT;}
    }
}
