package io.mycinema.tv;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ObjectAnimator;
import android.content.Context;
import android.provider.Settings;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.HorizontalScrollView;
/** API21 page/focus motion and interruptible rail scrolling, respecting the system animation switch. */
final class UiMotion {
    static boolean reduced(Context context){
        return context.getSharedPreferences("appearance",Context.MODE_PRIVATE).getBoolean("reduceMotion",false);
    }

    static void setReduced(Context context,boolean reduced){
        context.getSharedPreferences("appearance",Context.MODE_PRIVATE).edit().putBoolean("reduceMotion",reduced).apply();
    }

    static boolean enabled(Context context){
        return !reduced(context)&&Settings.Global.getFloat(context.getContentResolver(),Settings.Global.ANIMATOR_DURATION_SCALE,1f)>0;
    }

    static void enter(View view){
        view.animate().cancel();view.setAlpha(1);view.setTranslationY(0);
        if(!enabled(view.getContext()))return;
        view.setAlpha(.86f);view.setTranslationY(RemoteUi.dp(view.getContext(),8));
        view.animate().alpha(1).translationY(0).setDuration(240)
                .setInterpolator(new DecelerateInterpolator(1.4f)).start();
    }
    static void focus(View view,boolean focused){if(view==null)return;view.animate().cancel();float scale=focused?1.025f:1;if(enabled(view.getContext()))view.animate().scaleX(scale).scaleY(scale).setDuration(180).setInterpolator(new DecelerateInterpolator()).start();else{view.setScaleX(1);view.setScaleY(1);}}

    static void railArt(View card,boolean selected,boolean animate){
        card.animate().cancel();
        card.setPivotX(0);card.setPivotY(0);
        float scale=selected?1f:.76f,opacity=selected?1f:.72f;
        float lift=selected?-RemoteUi.dp(card.getContext(),3):0;
        if(animate&&enabled(card.getContext()))card.animate().alpha(opacity).scaleX(scale).scaleY(scale)
                .translationY(lift).setDuration(170).setInterpolator(new DecelerateInterpolator()).start();
        else{card.setAlpha(opacity);card.setScaleX(scale);card.setScaleY(scale);card.setTranslationY(lift);}
    }

    /** Retarget from the current position; API21 smoothScrollTo snaps when
     * repeated within its 250ms animated-scroll gap (common with a held DPAD). */
    static final class FocusScroll implements View.OnAttachStateChangeListener {
        private final HorizontalScrollView rail;
        private ObjectAnimator animation;
        FocusScroll(HorizontalScrollView rail){this.rail=rail;rail.addOnAttachStateChangeListener(this);}
        void to(int left){
            View content=rail.getChildAt(0);
            int max=content==null?0:Math.max(0,content.getWidth()-rail.getWidth()+rail.getPaddingLeft()+rail.getPaddingRight());
            int target=Math.max(0,Math.min(max,left));
            if(animation!=null)animation.cancel();
            if(target==rail.getScrollX())return;
            if(!enabled(rail.getContext())){rail.scrollTo(target,0);return;}
            ObjectAnimator next=ObjectAnimator.ofInt(rail,"scrollX",rail.getScrollX(),target);
            animation=next;
            next.setDuration(220);
            next.setInterpolator(new DecelerateInterpolator(1.6f));
            next.addListener(new AnimatorListenerAdapter(){@Override public void onAnimationEnd(Animator ended){if(animation==ended)animation=null;}});
            next.start();
        }
        @Override public void onViewAttachedToWindow(View view){}
        @Override public void onViewDetachedFromWindow(View view){if(animation!=null)animation.cancel();}
    }
}
