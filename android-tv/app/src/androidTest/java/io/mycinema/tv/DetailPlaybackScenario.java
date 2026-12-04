package io.mycinema.tv;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;

import org.json.JSONObject;
import org.videolan.libvlc.MediaPlayer;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

final class DetailPlaybackScenario {
    private final Instrumentation test;
    private final Context context;
    private final Field controllerField;
    private MainActivity detail;
    private PlayerActivity player;

    DetailPlaybackScenario(Instrumentation test)throws Exception{
        this.test=test;
        context=test.getTargetContext();
        controllerField=PlayerActivity.class.getDeclaredField("controller");
        controllerField.setAccessible(true);
    }

    private interface Condition {boolean met()throws Exception;}
    private void await(Condition condition,String label)throws Exception{
        long end=SystemClock.elapsedRealtime()+20000;
        do{
            if(condition.met())return;
            Thread.sleep(100);
        }while(SystemClock.elapsedRealtime()<end);
        throw new AssertionError("detail playback: "+label);
    }

    private void check(boolean result,String label){
        if(!result)throw new AssertionError("detail playback: "+label);
    }

    private void key(int code)throws Exception{
        test.sendKeyDownUpSync(code);
        test.waitForIdleSync();
        Thread.sleep(140);
    }

    private String button(int id){
        View view=detail.findViewById(id);
        return view instanceof TextView?((TextView)view).getText().toString():"";
    }

    private String focused(){
        View current=detail.getCurrentFocus();
        return current instanceof TextView?((TextView)current).getText().toString():"";
    }

    private boolean visible(String label){
        AccessibilityNodeInfo root=test.getUiAutomation().getRootInActiveWindow();
        if(root==null)return false;
        for(AccessibilityNodeInfo node:root.findAccessibilityNodeInfosByText(label)){
            if(node.isVisibleToUser())return true;
        }
        return false;
    }

    private PlaybackController controller()throws Exception{
        return player==null?null:(PlaybackController)controllerField.get(player);
    }

    private void selectPlayer(String expectedKey,String panel)throws Exception{
        Instrumentation.ActivityMonitor monitor=test.addMonitor(PlayerActivity.class.getName(),null,false);
        try{
            key(KeyEvent.KEYCODE_DPAD_CENTER);
            player=(PlayerActivity)test.waitForMonitorWithTimeout(monitor,12000);
            check(player!=null,"focused action launches the player");
            check(expectedKey.equals(player.getIntent().getStringExtra("mediaKey")),"player opens the selected episode and version");
            check(panel.equals(player.getIntent().getStringExtra(PlayerActivity.OPEN_PANEL)),"correct screen opens");
        }finally{test.removeMonitor(monitor);}
    }

    private void closePlayer()throws Exception{
        if(player==null)return;
        PlayerActivity closing=player;
        test.runOnMainSync(closing::finish);
        await(closing::isDestroyed,"returns from player");
        player=null;
        test.waitForIdleSync();
    }

    private String saveSeason(Library library,int season){
        JSONObject item=new JSONObject();
        Json.put(item,"title","遥控试看 · 第 "+season+" 季");
        Json.put(item,"mediaType","tv");
        Json.put(item,"externalId","900123:season:"+season);
        Json.put(item,"series",TmdbClient.series("tmdb:tv:900123","遥控试看",season));
        return library.saveCandidate(item).id();
    }

    private void addFile(MediaCatalog catalog,MediaSources.Entry original,String film,String suffix,String name){
        catalog.put(new MediaSources.Entry(original.source,original.id+suffix,name,original.parent,false,original.size),film);
    }

    void run(MediaSources.Entry video)throws Exception{
        try(Library library=new Library(context);MediaCatalog catalog=new MediaCatalog(context)){
            String otherSeason=saveSeason(library,1),currentSeason=saveSeason(library,2);
            JSONObject existing=catalog.get(video.key());
            String originalFilm=existing==null?"":Json.text(existing,"filmId");
            long originalPosition=catalog.position(video.key());
            try{
                if(existing==null)catalog.put(video,currentSeason);
                else catalog.associate(video.key(),currentSeason);
                catalog.progress(video.key(),6000,180000);
                addFile(catalog,video,currentSeason,"-4k","Breaking.Bad.S02E01.2160p.HEVC.mkv");
                addFile(catalog,video,currentSeason,"-second","Breaking.Bad.S02E02-720p.mkv");
                addFile(catalog,video,currentSeason,"-tenth","Breaking.Bad.S02E10.1080p.mkv");
                addFile(catalog,video,currentSeason,"-no-number","Breaking.Bad.Unnumbered.mp4");
                addFile(catalog,video,currentSeason,"-multi","Breaking.Bad.S02E06E07.mp4");
                addFile(catalog,video,currentSeason,"-wrong-season","Breaking.Bad.S03E09.mp4");

                test.setInTouchMode(false);
                detail=(MainActivity)test.startActivitySync(new Intent(context,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_MULTIPLE_TASK));
                Method show=MainActivity.class.getDeclaredMethod("show",String.class,String.class);
                show.setAccessible(true);
                test.runOnMainSync(()->{
                    try{show.invoke(detail,"film",currentSeason);}
                    catch(Exception error){throw new IllegalStateException(error);}
                });
                await(()->focused().equals("继续播放第 1 集"),"initial focus picks the episode with resume progress");
                ViewGroup rail=(ViewGroup)detail.findViewById(R.id.detail_episode_rail);
                ViewGroup list=(ViewGroup)rail.getChildAt(0);
                List<String> labels=new ArrayList<>();
                for(int i=0;i<list.getChildCount();i++)labels.add(((TextView)list.getChildAt(i)).getText().toString());
                check(labels.equals(Arrays.asList("第 1 集","第 2 集","第 10 集")),"numeric episode order, duplicate versions and ambiguous records");
                check(detail.findViewById(R.id.detail_season)!=null,"imported same-series seasons have a picker");
                check(detail.findViewById(R.id.detail_version).isShown(),"multiple versions are on a separate action");
                await(()->detail.hasWindowFocus()&&visible("继续播放第 1 集")
                    &&visible("音轨")&&visible("字幕")&&visible("选集"),"detail controls are visible on screen");
                test.waitForIdleSync();
                Thread.sleep(650);
                verifyFirstScreen();
                screenshot("detail-playback");

                for(int step=0;step<4;step++)key(KeyEvent.KEYCODE_DPAD_RIGHT);
                check(focused().equals("版本"),"version selector is reachable in the action row");
                key(KeyEvent.KEYCODE_DPAD_CENTER);
                await(()->visible("2160P"),"same episode offers the separate 4K file");
                key(KeyEvent.KEYCODE_DPAD_DOWN);
                key(KeyEvent.KEYCODE_DPAD_CENTER);
                await(()->button(R.id.detail_primary).equals("播放第 1 集"),"4K selection changes the resource within the same episode");
                key(KeyEvent.KEYCODE_DPAD_CENTER);
                await(()->visible("选择播放版本"),"version selector can reopen");
                key(KeyEvent.KEYCODE_DPAD_UP);
                key(KeyEvent.KEYCODE_DPAD_CENTER);
                await(()->button(R.id.detail_primary).equals("继续播放第 1 集"),"original version recovers its separate resume position");
                for(int step=0;step<3;step++)key(KeyEvent.KEYCODE_DPAD_LEFT);
                check(focused().equals("音轨"),"audio is immediately to the right of play");
                selectPlayer(video.key(),PlayerActivity.OPEN_AUDIO);
                await(()->visible("音轨")&&controller()!=null&&controller().snapshot().state==PlaybackController.State.PAUSED,
                    "audio panel opens from real paused media");
                MediaPlayer engine=controller().engine();
                check(engine.getAudioTracksCount()>=2,"audio panel reads the two real audio tracks");
                int oldAudio=engine.getAudioTrack();
                MediaPlayer.TrackDescription[] tracks=engine.getAudioTracks();
                int active=0,alternate=-1;
                for(int index=0;index<tracks.length;index++){
                    if(tracks[index].id==oldAudio)active=index;
                    else if(tracks[index].id>=0)alternate=index;
                }
                check(alternate>=0,"a real alternate audio track exists");
                MediaPlayer.TrackDescription target=tracks[alternate];
                await(()->visible(target.name),"alternative audio row is visible");
                int direction=alternate>active?KeyEvent.KEYCODE_DPAD_DOWN:KeyEvent.KEYCODE_DPAD_UP;
                for(int i=0;i<Math.abs(alternate-active);i++)key(direction);
                key(KeyEvent.KEYCODE_DPAD_CENTER);
                await(()->engine.getAudioTrack()==target.id,"selected audio track is applied");
                closePlayer();
                await(()->focused().equals("音轨"),"audio focus restored");

                key(KeyEvent.KEYCODE_DPAD_RIGHT);
                check(focused().equals("字幕"),"subtitles follow audio");
                selectPlayer(video.key(),PlayerActivity.OPEN_SUBTITLES);
                await(()->visible("选择内嵌字幕")&&visible("选择同目录外挂字幕")&&visible("副字幕"),
                    "subtitle entry exposes embedded, sidecar and dual subtitles");
                key(KeyEvent.KEYCODE_BACK);
                closePlayer();
                await(()->focused().equals("字幕"),"subtitle focus restored");

                key(KeyEvent.KEYCODE_DPAD_RIGHT);
                check(focused().equals("选集"),"episode picker is beside subtitles");
                key(KeyEvent.KEYCODE_DPAD_CENTER);
                await(()->visible("第 10 集"),"episode picker shows the third item");
                key(KeyEvent.KEYCODE_DPAD_DOWN);
                key(KeyEvent.KEYCODE_DPAD_CENTER);
                await(()->focused().equals("第 2 集"),"picker returns focus to the selected episode");
                check(button(R.id.detail_primary).equals("播放第 2 集"),"selecting an episode updates the play target");
                check(!detail.findViewById(R.id.detail_version).isShown(),"single resource does not show a version selector");
                key(KeyEvent.KEYCODE_DPAD_LEFT);
                check(focused().equals("第 1 集"),"left goes back to episode 1");
                selectPlayer(video.key(),"");
                await(()->controller()!=null&&controller().engine()!=null&&controller().engine().isPlaying(),
                    "episode card starts actual playback");
                verifyNextEpisode(catalog,video.key());
                closePlayer();
                await(()->focused().equals("第 1 集"),"player exit restores the exact episode");
            }finally{
                closePlayer();
                if(detail!=null)test.runOnMainSync(detail::finish);
                catalog.associate(video.key(),originalFilm);
                catalog.progress(video.key(),originalPosition,180000);
                library.remove(currentSeason);
                library.remove(otherSeason);
            }
        }
    }

    private void seekToCredits(PlaybackController current)throws Exception{
        await(()->current.seekable()&&current.snapshot().duration>10_000,"episode is seekable");
        test.runOnMainSync(()->check(current.seekTo(current.snapshot().duration-2000),"seek near real end of episode"));
        await(()->current.snapshot().state==PlaybackController.State.ENDED,"episode reaches real end of file");
    }

    private void verifyNextEpisode(MediaCatalog catalog,String firstKey)throws Exception{
        SharedPreferences settings=player.getPreferences(Context.MODE_PRIVATE);
        boolean stored=settings.contains("autoNextEpisode"),previous=settings.getBoolean("autoNextEpisode",false);
        settings.edit().remove("autoNextEpisode").commit();
        try{
            PlaybackController first=controller();
            key(KeyEvent.KEYCODE_MENU);
            await(()->visible("播放选项"),"playback options open");
            for(int row=0;row<13;row++)key(KeyEvent.KEYCODE_DPAD_DOWN);
            key(KeyEvent.KEYCODE_DPAD_CENTER);
            await(()->visible("开启 · 播完倒计时 8 秒")&&visible("关闭"),"autoplay is available from the remote");
            key(KeyEvent.KEYCODE_DPAD_DOWN);
            key(KeyEvent.KEYCODE_DPAD_CENTER);
            await(()->settings.getBoolean("autoNextEpisode",false)&&player.hasWindowFocus(),"viewer opts in");

            seekToCredits(first);
            await(()->visible("下一集 · 第 2 集")&&visible("取消连播"),"real EOF opens a cancellable countdown");
            screenshot("next-episode-countdown");
            key(KeyEvent.KEYCODE_BACK);
            await(()->player.hasWindowFocus()&&!visible("取消连播"),"remote Back dismisses the countdown");
            Thread.sleep(8200);
            check(controller()==first&&first.snapshot().state==PlaybackController.State.ENDED&&catalog.position(firstKey)==0,
                "cancelled countdown stays on the finished episode and preserves completion");

            test.runOnMainSync(first::reconnect);
            await(()->first.engine()!=null&&first.engine().isPlaying(),"finished episode can be replayed");
            seekToCredits(first);
            await(()->visible("下一集 · 第 2 集"),"replay offers the next episode again");
            await(()->controller()!=null&&controller()!=first&&controller().engine()!=null
                &&controller().engine().isPlaying()&&visible("第 2 集"),"countdown opens the next real resource in the same player");
            PlaybackController second=controller();
            seekToCredits(second);
            test.waitForIdleSync();
            check(!visible("取消连播")&&controller()==second,"a gap before episode 10 stops autoplay");
        }finally{
            SharedPreferences.Editor edit=settings.edit();
            if(stored)edit.putBoolean("autoNextEpisode",previous);else edit.remove("autoNextEpisode");
            edit.commit();
        }
    }

    private void verifyFirstScreen(){
        int[] ids={R.id.detail_primary,R.id.detail_audio,R.id.detail_subtitles,R.id.detail_episodes,R.id.detail_version};
        test.runOnMainSync(()->{
            int left=-1,center=-1;
            for(int id:ids){
                Rect bounds=new Rect();
                View view=detail.findViewById(id);
                check(view!=null&&view.getGlobalVisibleRect(bounds),"play, audio, subtitles, episodes and version are all on screen");
                check(bounds.left>left,"action row preserves left-to-right order");
                check(center<0||Math.abs(center-bounds.centerY())<4,"actions share one row");
                left=bounds.left;
                center=bounds.centerY();
            }
            Rect episodes=new Rect();
            check(detail.findViewById(R.id.detail_episode_rail).getGlobalVisibleRect(episodes)&&episodes.top>center,
                "episode rail is visible directly below actions");
        });
    }

    private void screenshot(String name)throws Exception{
        Bitmap image=test.getUiAutomation().takeScreenshot();
        if(image==null)throw new AssertionError("detail playback screenshot");
        try(FileOutputStream output=new FileOutputStream(new File(context.getFilesDir(),name+".png"))){
            image.compress(Bitmap.CompressFormat.PNG,100,output);
        }finally{image.recycle();}
    }
}
