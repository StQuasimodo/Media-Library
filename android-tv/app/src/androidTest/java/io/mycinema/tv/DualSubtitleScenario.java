package io.mycinema.tv;

import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import is.xyz.mpv.MPVLib;
import java.io.File;
import java.io.FileOutputStream;

final class DualSubtitleScenario {
    private final Instrumentation test;
    private final PlayerActivity activity;
    DualSubtitleScenario(Instrumentation test,PlayerActivity activity){this.test=test;this.activity=activity;}
    interface Check {boolean ready() throws Exception;}
    private void waitFor(Check condition,String label)throws Exception{
        long until=SystemClock.elapsedRealtime()+16000;
        do{if(condition.ready())return;Thread.sleep(150);}while(SystemClock.elapsedRealtime()<until);
        throw new AssertionError("dual subtitle: "+label);
    }
    private void tap(String label)throws Exception{
        tap(label,false);
    }
    private void tap(String label,boolean scroll)throws Exception{
        waitFor(()->{
            AccessibilityNodeInfo root=test.getUiAutomation().getRootInActiveWindow();
            if(root==null)return false;
            for(AccessibilityNodeInfo node:root.findAccessibilityNodeInfosByText(label)){
                CharSequence value=node.getText();
                if(value!=null&&(value.toString().equals(label)||value.toString().startsWith(label+" ·"))
                    && node.isVisibleToUser() && click(node))return true;
            }
            if(scroll)scrollForward(root);
            return false;
        },label);
        test.waitForIdleSync();
    }
    private boolean click(AccessibilityNodeInfo node){
        for(AccessibilityNodeInfo target=node;target!=null;target=target.getParent()){
            if(target.isClickable()&&target.performAction(AccessibilityNodeInfo.ACTION_CLICK))return true;
        }
        return false;
    }
    private boolean scrollForward(AccessibilityNodeInfo node){
        if(node.isScrollable()&&node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD))return true;
        for(int i=0;i<node.getChildCount();i++){
            AccessibilityNodeInfo child=node.getChild(i);
            if(child!=null&&scrollForward(child))return true;
        }
        return false;
    }
    private void sendPlayerKey(int key)throws Exception{
        waitFor(activity::hasWindowFocus,"player regains focus after the dialog");
        test.sendKeyDownUpSync(key);
    }
    private void pick(int slot,String label,boolean external)throws Exception{
        sendPlayerKey(KeyEvent.KEYCODE_MENU);
        tap(slot==0?"主字幕":"副字幕");
        if(external)tap("选择同目录外挂字幕");
        tap(label);
    }
    private boolean visible(String label){
        AccessibilityNodeInfo root=test.getUiAutomation().getRootInActiveWindow();
        return root!=null&&!root.findAccessibilityNodeInfosByText(label).isEmpty();
    }

    private boolean subtitleDelays(double primary,double secondary){
        Double a=MPVLib.getPropertyDouble("sub-delay"),b=MPVLib.getPropertyDouble("secondary-sub-delay");
        return a!=null&&b!=null&&Math.abs(a-primary)<0.001&&Math.abs(b-secondary)<0.001;
    }

    private void verifySubtitleTiming()throws Exception{
        waitFor(()->subtitleDelays(0,0.1),"mpv restores the saved secondary delay when starting");
        double position=MPVLib.getPropertyDouble("time-pos");
        sendPlayerKey(KeyEvent.KEYCODE_DPAD_UP);
        tap("字幕");
        tap("字幕同步");
        tap("主字幕同步");
        tap("延后 0.5 秒");
        waitFor(()->visible("主字幕同步 · 延后 0.5 秒")&&subtitleDelays(0.5,0.1),
            "adjustment updates the open dialog and affects only the primary subtitle");
        tap("完成");
        waitFor(activity::hasWindowFocus,"timing editor returns focus to the player");
        tap("字幕");
        tap("字幕同步");
        tap("副字幕同步");
        tap("提前 0.5 秒");
        waitFor(()->visible("副字幕同步 · 提前 0.4 秒")&&subtitleDelays(0.5,-0.4),
            "secondary adjustment preserves the primary delay");
        tap("恢复默认");
        waitFor(()->visible("副字幕同步 · 默认")&&subtitleDelays(0.5,0),
            "reset clears only the secondary subtitle delay");
        tap("提前 0.1 秒");
        waitFor(()->visible("副字幕同步 · 提前 0.1 秒")&&subtitleDelays(0.5,-0.1),
            "fine adjustment is applied while staying paused");
        Bitmap shot=test.getUiAutomation().takeScreenshot();
        if(shot==null)throw new AssertionError("subtitle timing dialog screenshot");
        try(FileOutputStream out=new FileOutputStream(new File(activity.getFilesDir(),"subtitle-timing.png"))){
            if(!shot.compress(Bitmap.CompressFormat.PNG,100,out))throw new AssertionError("write subtitle timing screenshot");
        }finally{shot.recycle();}
        tap("完成");
        sendPlayerKey(KeyEvent.KEYCODE_BACK);
        waitFor(()->{
            Double current=MPVLib.getPropertyDouble("time-pos");
            return current!=null&&Math.abs(current-position)<0.5
                &&Boolean.TRUE.equals(MPVLib.getPropertyBoolean("pause"))
                &&!Boolean.TRUE.equals(MPVLib.getPropertyBoolean("seeking"));
        },"timing adjustments preserve the paused playhead");
    }

    private boolean appearance(double primary,double secondary,double size){
        return matches("sub-pos",primary)&&matches("secondary-sub-pos",secondary)&&matches("sub-scale",size);
    }

    private boolean matches(String property,double value){
        Double actual=MPVLib.getPropertyDouble(property);
        return actual!=null&&Math.abs(actual-value)<.001;
    }

    private void openAppearance()throws Exception{
        waitFor(activity::hasWindowFocus,"subtitle display menu returns focus to the player");
        tap("字幕");
        tap("字幕显示",true);
    }

    private void verifySubtitleAppearance()throws Exception{
        waitFor(()->appearance(90,13,1)&&rendered(true,true),"saved secondary position loads on startup");
        float[] before=subtitleBands(null);
        double position=MPVLib.getPropertyDouble("time-pos");
        sendPlayerKey(KeyEvent.KEYCODE_DPAD_UP);
        openAppearance();
        tap("主字幕位置");
        tap("上移 5%");
        waitFor(()->appearance(85,13,1),"only primary position changes");
        tap("恢复默认");
        waitFor(()->appearance(90,13,1),"reset affects only the edited position");
        tap("上移 5%");
        tap("完成");
        openAppearance();
        tap("副字幕位置");
        tap("下移 5%");
        waitFor(()->appearance(85,18,1),"only secondary position changes");
        tap("完成");
        openAppearance();
        tap("文字字号（双轨）");
        tap("放大 10%");
        tap("放大 10%");
        tap("放大 10%");
        waitFor(()->visible("文字字号（双轨） · 130%")&&appearance(85,18,1.3),"both tracks use the saved text scale");
        tap("完成");
        openAppearance();
        tap("ASS 样式");
        tap("保留 ASS 原样式");
        waitFor(()->"no".equals(MPVLib.getPropertyString("sub-ass-override"))
            &&"no".equals(MPVLib.getPropertyString("secondary-sub-ass-override")),"both ASS tracks preserve their original styles");
        sendPlayerKey(KeyEvent.KEYCODE_BACK);
        waitFor(()->{
            float[] after=subtitleBands("subtitle-appearance.png");
            Double time=MPVLib.getPropertyDouble("time-pos");
            return after!=null&&before!=null&&after[0]<before[0]-6&&after[1]>before[1]+6
                &&after[2]>before[2]&&after[3]>before[3]
                &&time!=null&&Math.abs(time-position)<.5&&Boolean.TRUE.equals(MPVLib.getPropertyBoolean("pause"));
        },"both SRT captions visibly move and grow while paused");
    }

    private float[] subtitleBands(String screenshot)throws Exception{
        Bitmap image=test.getUiAutomation().takeScreenshot();
        if(image==null)return null;
        try{
            int h=image.getHeight();
            float[] primary=whitePixels(image,h/2,h*9/10),secondary=whitePixels(image,0,h/4);
            if(primary[1]<80||secondary[1]<80)return null;
            if(screenshot!=null){
                try(FileOutputStream output=new FileOutputStream(new File(activity.getFilesDir(),screenshot))){
                    if(!image.compress(Bitmap.CompressFormat.PNG,100,output))throw new AssertionError("write subtitle appearance screenshot");
                }
            }
            return new float[]{primary[0],secondary[0],primary[1],secondary[1]};
        }finally{image.recycle();}
    }

    private static float[] whitePixels(Bitmap image,int top,int bottom){
        int width=image.getWidth(),count=0,totalY=0;
        int[] row=new int[width];
        for(int y=top;y<bottom;y+=2){
            image.getPixels(row,0,width,0,y,width,1);
            for(int x=width/6;x<width*5/6;x+=2){
                int color=row[x];
                if(((color>>16)&255)>=224&&((color>>8)&255)>=224&&(color&255)>=224){
                    count++;totalY+=y;
                }
            }
        }
        return new float[]{count==0?0:(float)totalY/count,count};
    }

    private void pair(String primary,String secondary,int index)throws Exception{
        waitFor(()->primary.equals(MPVLib.getPropertyString("sub-text"))
            &&secondary.equals(MPVLib.getPropertyString("secondary-sub-text")),"pair "+index);
        sendPlayerKey(KeyEvent.KEYCODE_BACK);
        waitFor(()->rendered(true,true),"both subtitle overlays for pair "+index);
        for(int slot=0;slot<2;slot++){
            String visibility=slot==0?"sub-visibility":"secondary-sub-visibility";
            MPVLib.setPropertyBoolean(visibility,false);
            try{
                final boolean hidePrimary=slot==0;
                waitFor(()->rendered(!hidePrimary,hidePrimary),"only the selected overlay hides for pair "+index);
            }finally{MPVLib.setPropertyBoolean(visibility,true);}
        }
        waitFor(()->{
            Bitmap capture=test.getUiAutomation().takeScreenshot();
            if(capture==null)return false;
            try{
                if(!showsSubtitles(capture,true,true))return false;
                try(FileOutputStream output=new FileOutputStream(new File(activity.getFilesDir(),"dual-"+index+".png"))){
                    return capture.compress(Bitmap.CompressFormat.PNG,100,output);
                }
            }finally{capture.recycle();}
        },"capture both rendered subtitles for pair "+index);
    }

    private boolean rendered(boolean primary,boolean secondary){
        Bitmap image=test.getUiAutomation().takeScreenshot();
        if(image==null)return false;
        try{return showsSubtitles(image,primary,secondary);}
        finally{image.recycle();}
    }

    // This fixture has no white marks in the middle of either subtitle band.
    // Exclude the timestamp on the left and the system navigation area at the bottom.
    private static boolean showsSubtitles(Bitmap image,boolean primary,boolean secondary){
        int h=image.getHeight(),w=image.getWidth();
        return whiteText(image,w,h/2,h*9/10)==primary && whiteText(image,w,0,h/4)==secondary;
    }

    private static boolean whiteText(Bitmap image,int width,int top,int bottom){
        int[] row=new int[width];
        int white=0;
        for(int y=top;y<bottom;y+=2){
            image.getPixels(row,0,width,0,y,width,1);
            for(int x=width/6;x<width*5/6;x+=2){
                int color=row[x];
                if(((color>>16)&255)>=224 && ((color>>8)&255)>=224 && (color&255)>=224 && ++white>=80)return true;
            }
        }
        return false;
    }

    long run(PlaybackController original)throws Exception{
        try{
            sendPlayerKey(KeyEvent.KEYCODE_MEDIA_PAUSE);
            waitFor(()->original.snapshot().state==PlaybackController.State.PAUSED,"original playback is paused");
            long pausedAt=original.snapshot().position;
            test.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP);
            tap("字幕");
            tap("副字幕");
            waitFor(()->visible("选择副字幕"),"opens secondary selection in the shared player");
            tap("返回");
            waitFor(()->{
                Double time=MPVLib.getPropertyDouble("time-pos");
                return time!=null&&Math.abs(time*1000-pausedAt)<2000
                    &&Boolean.TRUE.equals(MPVLib.getPropertyBoolean("pause"));
            },"preserves position and pause during engine change");
            waitFor(()->"MY CINEMA MANUAL".equals(MPVLib.getPropertyString("sub-text")),"remembers the manual sidecar across engines");
            tap("画质与版本");
            waitFor(()->visible("云端 HLS"),"shared source selector");
            tap("返回");
            waitFor(()->!visible("云端 HLS"),"quality selector dismissed");
            tap("音轨");
            waitFor(()->visible("音轨 1"),"shared audio action sees mpv tracks");
            tap("返回");
            waitFor(()->!visible("音轨 1"),"audio selector dismissed");
            String embedded="My Cinema controlled playback test", second="副字幕测试 / SECONDARY EMBEDDED TEST";
            pick(0,"内嵌 1",false);pick(1,"内嵌 2",false);pair(embedded,second,0);
            pick(1,"附加B.srt",true);pair(embedded,"SECONDARY SIDECAR TEST",1);
            pick(0,"附加A.srt",true);pair("PRIMARY SIDECAR TEST","SECONDARY SIDECAR TEST",2);
            pick(1,"内嵌 2",false);pair("PRIMARY SIDECAR TEST",second,3);
            verifySubtitleTiming();
            verifySubtitleAppearance();
            double beforeSeek=MPVLib.getPropertyDouble("time-pos");
            test.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT);
            waitFor(()->Math.abs(MPVLib.getPropertyDouble("time-pos")-beforeSeek-10)<1.0,"seek while paused");
            waitFor(()->"PRIMARY SIDECAR TEST".equals(MPVLib.getPropertyString("sub-text"))
                &&second.equals(MPVLib.getPropertyString("secondary-sub-text")),"both tracks after seek");
            sendPlayerKey(KeyEvent.KEYCODE_DPAD_UP);
            tap("字幕");
            tap("隐藏副字幕");
            waitFor(()->"PRIMARY SIDECAR TEST".equals(MPVLib.getPropertyString("sub-text"))
                &&!second.equals(MPVLib.getPropertyString("secondary-sub-text")),"quick hide preserves the primary subtitle");
            waitFor(activity::hasWindowFocus,"subtitle menu returns focus to the player");
            tap("字幕");
            tap("恢复副字幕");
            waitFor(()->second.equals(MPVLib.getPropertyString("secondary-sub-text")),"quick restore reselects the same secondary track");
            waitFor(()->subtitleDelays(0.5,-0.1),"hiding and restoring a track preserves both timing offsets");
            pick(1,"关闭",false);
            waitFor(()->"PRIMARY SIDECAR TEST".equals(MPVLib.getPropertyString("sub-text"))
                &&!second.equals(MPVLib.getPropertyString("secondary-sub-text")),"independent disable");
            sendPlayerKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
            waitFor(()->MPVLib.getPropertyDouble("time-pos")>beforeSeek+11,"remote resume");
            test.sendKeyDownUpSync(KeyEvent.KEYCODE_MEDIA_PAUSE);
            long position=(long)(MPVLib.getPropertyDouble("time-pos")*1000);
            sendPlayerKey(KeyEvent.KEYCODE_MENU);
            tap("返回常规播放");
            return position;
        }catch(Exception|AssertionError error){
            if(activity!=null){
                Bitmap shot=test.getUiAutomation().takeScreenshot();
                if(shot!=null){
                    try(FileOutputStream out=new FileOutputStream(new File(activity.getFilesDir(),"dual-failure.png"))){
                        shot.compress(Bitmap.CompressFormat.PNG,100,out);
                    }catch(java.io.IOException ignored){}finally{shot.recycle();}
                }
            }
            throw error;
        }
    }
}
