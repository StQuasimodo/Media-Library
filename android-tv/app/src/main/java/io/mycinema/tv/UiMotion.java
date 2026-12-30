package io.mycinema.tv;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ObjectAnimator;
import android.app.Activity;
import android.content.Context;
import android.provider.Settings;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
/** API21 page/focus motion and interruptible rail scrolling, respecting the system animation switch. */
final class UiMotion {
    static final int FOCUS_MS=320;
    static final int SCROLL_MS=340;
    static final int SURFACE_MS=380;
    static final int PAGE_MS=440;
    static final int ART_MS=520;

    static boolean reduced(Context context){
        return context.getSharedPreferences("appearance",Context.MODE_PRIVATE).getBoolean("reduceMotion",false);
    }

    static void setReduced(Context context,boolean reduced){
        context.getSharedPreferences("appearance",Context.MODE_PRIVATE).edit().putBoolean("reduceMotion",reduced).apply();
    }

    static boolean enabled(Context context){
        return !reduced(context)&&Settings.Global.getFloat(context.getContentResolver(),Settings.Global.ANIMATOR_DURATION_SCALE,1f)>0;
    }

    static void activityWindow(Activity activity){
        activity.getWindow().setWindowAnimations(enabled(activity)?R.style.CinemaActivityFade:R.style.CinemaActivityInstant);
    }

    static void fadeIn(View view){
        if(view==null)return;
        view.animate().cancel();
        if(!enabled(view.getContext())){view.setAlpha(1f);return;}
        view.setAlpha(0f);
        view.animate().alpha(1f).setDuration(SURFACE_MS)
                .setInterpolator(new AccelerateDecelerateInterpolator()).start();
    }

    static void visibility(View view,boolean visible){
        boolean animate=enabled(view.getContext());
        if(animate&&Boolean.valueOf(visible).equals(view.getTag(R.id.motion_visibility)))return;
        view.setTag(R.id.motion_visibility,visible);
        view.animate().cancel();
        if(!animate){
            view.setAlpha(visible?1:0);
            view.setVisibility(visible?View.VISIBLE:View.GONE);
            return;
        }
        if(view.getVisibility()!=View.VISIBLE){
            if(!visible)return;
            view.setAlpha(0);
            view.setVisibility(View.VISIBLE);
        }
        view.animate().alpha(visible?1:0).setDuration(SURFACE_MS)
                .setInterpolator(new AccelerateDecelerateInterpolator())
                .withEndAction(visible?null:()->view.setVisibility(View.GONE)).start();
    }

    static void focus(View view,boolean focused){
        if(view==null)return;
        view.animate().cancel();
        float scale=focused?1.025f:1,opacity=focused?1:.90f;
        if(enabled(view.getContext()))view.animate().alpha(opacity).scaleX(scale).scaleY(scale)
                .setDuration(FOCUS_MS).setInterpolator(new DecelerateInterpolator()).start();
        else{view.setAlpha(1);view.setScaleX(1);view.setScaleY(1);}
    }

    static void railArt(View card,boolean selected,boolean animate){
        card.animate().cancel();
        card.setPivotX(0);card.setPivotY(0);
        float scale=selected?1f:.76f,opacity=selected?1f:.72f;
        float lift=selected?-RemoteUi.dp(card.getContext(),3):0;
        if(animate&&enabled(card.getContext()))card.animate().alpha(opacity).scaleX(scale).scaleY(scale)
                .translationY(lift).setDuration(FOCUS_MS).setInterpolator(new DecelerateInterpolator()).start();
        else{card.setAlpha(opacity);card.setScaleX(scale);card.setScaleY(scale);card.setTranslationY(lift);}
    }

    static Scene scene(FrameLayout host){
        Scene scene=(Scene)host.getTag(R.id.motion_scene);
        if(scene==null){
            scene=new Scene(host);
            host.setTag(R.id.motion_scene,scene);
        }
        return scene;
    }

    /** The overlay keeps one outgoing view for drawing. Only the new view participates in focus. */
    static final class Scene implements View.OnAttachStateChangeListener {
        private final FrameLayout host;
        private View outgoing;

        Scene(FrameLayout host){this.host=host;host.addOnAttachStateChangeListener(this);}

        boolean begin(boolean requested){
            boolean animate=requested&&host.isAttachedToWindow()&&enabled(host.getContext());
            View current=host.getChildCount()==1?host.getChildAt(0):null;
            if(current!=null)current.animate().cancel();
            if(!animate){
                clearOutgoing();
            }else if(current!=null&&current.isLaidOut()&&(outgoing==null||current.getAlpha()>=.5f)){
                clearOutgoing();
                host.getOverlay().add(current);
                outgoing=current;
            }
            host.removeAllViews();
            if(outgoing!=null){
                View fading=outgoing;
                fading.animate().cancel();
                fading.animate().alpha(0).setDuration(PAGE_MS)
                        .setInterpolator(new AccelerateDecelerateInterpolator())
                        .withEndAction(this::clearOutgoing).start();
            }
            return animate;
        }

        void end(boolean animate){
            if(!animate||host.getChildCount()!=1)return;
            View current=host.getChildAt(0);
            current.setAlpha(outgoing==null?0:.15f);
            current.animate().alpha(1).setDuration(PAGE_MS)
                    .setInterpolator(new AccelerateDecelerateInterpolator()).start();
        }

        private void clearOutgoing(){
            if(outgoing==null)return;
            outgoing.animate().cancel();
            host.getOverlay().remove(outgoing);
            outgoing=null;
        }

        @Override public void onViewAttachedToWindow(View view){}
        @Override public void onViewDetachedFromWindow(View view){
            clearOutgoing();
            for(int index=0;index<host.getChildCount();index++){
                View child=host.getChildAt(index);
                child.animate().cancel();
                child.setAlpha(1);
            }
        }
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
            next.setDuration(SCROLL_MS);
            next.setInterpolator(new DecelerateInterpolator(1.6f));
            next.addListener(new AnimatorListenerAdapter(){@Override public void onAnimationEnd(Animator ended){if(animation==ended)animation=null;}});
            next.start();
        }
        @Override public void onViewAttachedToWindow(View view){}
        @Override public void onViewDetachedFromWindow(View view){if(animation!=null)animation.cancel();}
    }
}
