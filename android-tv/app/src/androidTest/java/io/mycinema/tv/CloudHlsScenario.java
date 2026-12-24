package io.mycinema.tv;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.io.*;
import java.util.*;
import java.util.regex.*;
import java.util.concurrent.*;
import okhttp3.*;
import org.json.JSONObject;
import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.interfaces.IMedia;

/** Synthetic HTTPS cloud graph through real production relay and real API22 LibVLC. */
final class CloudHlsScenario {
    private final Instrumentation test;private final Context context;private PlayerActivity activity;
    CloudHlsScenario(Instrumentation test){this.test=test;context=test.getTargetContext();}
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    interface Condition{boolean ready()throws Exception;}
    private void await(Condition condition,String message)throws Exception {long end=System.currentTimeMillis()+25000;while(System.currentTimeMillis()<end){if(condition.ready())return;Thread.sleep(200);}throw new AssertionError(message);}
    private PlaybackController controller()throws Exception {java.lang.reflect.Field field=PlayerActivity.class.getDeclaredField("controller");field.setAccessible(true);return (PlaybackController)field.get(activity);}
    private MediaPlayer player()throws Exception {PlaybackController controller=controller();return controller==null?null:controller.engine();}
    private CloudHlsRelay relay()throws Exception {java.lang.reflect.Field field=PlaybackController.class.getDeclaredField("hlsRelay");field.setAccessible(true);return (CloudHlsRelay)field.get(controller());}
    private int frames()throws Exception {IMedia media=player().getMedia();if(media==null)return 0;try{IMedia.Stats stats=media.getStats();return stats==null?0:stats.displayedPictures;}finally{media.release();}}
    private View label(View view,String text){if(view instanceof TextView&&((TextView)view).getText().toString().equals(text))return view;if(view instanceof ViewGroup)for(int n=0;n<((ViewGroup)view).getChildCount();n++){View found=label(((ViewGroup)view).getChildAt(n),text);if(found!=null)return found;}return null;}
    private JSONObject fixture(String fault)throws Exception {try(Response response=MediaSources.HTTP.newCall(new Request.Builder().url("http://10.0.2.2:8765/"+(fault==null?"":"control?fault="+fault)).build()).execute()){check(response.code()==200,"cloud fixture control");return Json.object(response.body().string());}}
    private Response request(MediaSources.Lease endpoint,String method,String url,String range,boolean auth)throws Exception {Request.Builder request=new Request.Builder().url(url).method(method,null);if(auth)request.header("Authorization",endpoint.headers.get("Authorization"));if(range!=null)request.header("Range",range);return MediaSources.HTTP.newCall(request.build()).execute();}
    private String manifest(MediaSources.Lease endpoint,String url)throws Exception {try(Response response=request(endpoint,"GET",url,null,true)){check(response.code()==200,"authenticated rewritten playlist");String value=response.body().string();check(!value.contains("Signature=")&&!value.contains("Expires=")&&!value.contains("quark.cn")&&!value.contains("cloud-fixture-private"),"decoder playlist contains only opaque loopback routes");return value;}}
    private String firstUri(String playlist){for(String line:playlist.split("\n"))if(!line.isEmpty()&&!line.startsWith("#"))return line;throw new AssertionError("playlist reference required");}
    private byte[] range(MediaSources.Lease endpoint,String url)throws Exception {try(Response response=request(endpoint,"GET",url,"bytes=0-127",true)){check(response.code()==206&&response.header("Content-Range","").startsWith("bytes 0-127/"),"cloud child supports exact Range");byte[] bytes=response.body().bytes();check(bytes.length==128,"cloud range length");return bytes;}}
    private byte[] span(MediaSources.Lease endpoint,String url)throws Exception {try(Response response=request(endpoint,"GET",url,"bytes=1000-201000",true)){check(response.code()==206&&response.header("Content-Range","").startsWith("bytes 1000-201000/"),"cloud long range is exact");byte[] bytes=response.body().bytes();check(bytes.length==200001,"cloud long range length");return bytes;}}
    private void cloudFault(String parameters)throws Exception {try(Response response=MediaSources.HTTP.newCall(new Request.Builder().url("http://10.0.2.2:8765/control?"+parameters).build()).execute()){check(response.code()==200,"cloud negative fixture mode");}}
    private void rejectsChangedGraphAndUnsafeBinary(MediaSources sources,MediaSources.Entry video,String selector,JSONObject report)throws Exception {
        for(String fault:new String[]{"changed","disguised","redirect"}){
            try(CloudHlsRelay relay=new CloudHlsRelay(sources,video.json(),selector);NetworkScope scope=new NetworkScope()){
                relay.prepare(scope);MediaSources.Lease endpoint=relay.endpoint();String child=firstUri(manifest(endpoint,endpoint.url.toString()));String media=manifest(endpoint,child);Matcher map=Pattern.compile("URI=\"([^\"]+)\"").matcher(media);check(map.find(),"negative test init route");String init=map.group(1);
                if(fault.equals("changed")){range(endpoint,init);cloudFault("fault=cloud_expire&cloudShape=changed");}else cloudFault("cloudResource="+fault);
                try(Response response=request(endpoint,"GET",init,"bytes=0-127",true)){check(response.code()==502&&response.body().bytes().length==0,"unsafe or changed cloud content rejected: "+fault);}
            }finally{cloudFault("cloudShape=normal&cloudResource=normal&fault=none");}
        }
        Json.put(report,"cloudHlsChangedTimelineRejected",true);Json.put(report,"cloudHlsDisguisedPlaylistRejected",true);Json.put(report,"cloudHlsCrossOriginRedirectRejected",true);
    }
    private void protocol(MediaSources sources,MediaSources.Entry video,String selector,JSONObject report)throws Exception {
        MediaSources.Lease endpoint;
        try(CloudHlsRelay relay=new CloudHlsRelay(sources,video.json(),selector);NetworkScope scope=new NetworkScope()){
            relay.prepare(scope);endpoint=relay.endpoint();
            try(Response response=request(endpoint,"GET",endpoint.url.toString(),null,false)){check(response.code()==401,"unauthenticated HLS root rejected");}
            String master=manifest(endpoint,endpoint.url.toString()),child=firstUri(master);check(child.startsWith("http://127.0.0.1:"),"local HLS variant route");String media=manifest(endpoint,child);
            try(Response response=request(endpoint,"GET",child,"bytes=0-",true)){
                check(response.code()==200&&media.equals(response.body().string()),"FFmpeg playlist probe receives the complete local manifest");
            }
            try(Response response=request(endpoint,"GET",child,"bytes=2-10",true)){
                check(response.code()==416,"partial playlist requests are rejected");
            }
            Matcher map=Pattern.compile("#EXT-X-MAP:.*URI=\"([^\"]+)\"").matcher(media);check(map.find(),"fMP4 initialization segment rewritten");String init=map.group(1);byte[] before=range(endpoint,init);
            try(Response response=request(endpoint,"HEAD",init,null,true)){check(response.code()==200&&response.body().bytes().length==0&&Long.parseLong(response.header("Content-Length"))>=128,"cloud child HEAD reports full size");}
            int cacheQueries=fixture(null).optInt("cloudQueries"),count=0;String segment=firstUri(media);
            for(String line:media.split("\n"))if(!line.isEmpty()&&!line.startsWith("#")){range(endpoint,line);if(++count==8)break;}
            check(count==8&&Arrays.equals(before,range(endpoint,init)),"evicted init resource remains byte exact on revisit");
            check(fixture(null).optInt("cloudQueries")==cacheQueries,"LRU cache miss must not refresh a still-valid cloud root");Json.put(report,"cloudHlsCacheEvictionReusesRoot",true);
            int queries=fixture(null).optInt("cloudQueries");fixture("cloud_expire");byte[] renewed=range(endpoint,init);JSONObject state=fixture(null);
            check(Arrays.equals(before,renewed),"expired cloud URL renewal is byte exact");check(state.optInt("cloudQueries")==queries+1&&state.optInt("cloudExpiredReplies")>=1,"expired child obtains one fresh cloud root then reconstructs its lineage");Json.put(report,"cloudHlsRootRefreshesAfter403",state.optInt("cloudQueries")-queries);
            check(master.equals(manifest(endpoint,endpoint.url.toString()))&&media.equals(manifest(endpoint,child)),"renewal retains stable decoder routes and timeline");
            try(Response response=request(endpoint,"GET",endpoint.url+"?url=https://example.invalid/",null,true)){check(response.code()==404,"HLS endpoint cannot become arbitrary URL proxy");}
            byte[] other=range(endpoint,segment);queries=fixture(null).optInt("cloudQueries");fixture("cloud_expire_pair");ExecutorService pair=Executors.newFixedThreadPool(2);
            try{
                Future<byte[]> a=pair.submit(()->range(endpoint,init)),b=pair.submit(()->range(endpoint,segment));
                check(Arrays.equals(before,a.get(15,TimeUnit.SECONDS))&&Arrays.equals(other,b.get(15,TimeUnit.SECONDS)),"distinct expired child resources both retain their exact bytes");
                state=fixture(null);check(state.optInt("cloudExpiredReplies")==2&&state.optInt("cloudQueries")==queries+1,"concurrent different child 403 responses renew their common root exactly once");
                Json.put(report,"cloudHlsConcurrentExpirySingleRefresh",true);
            }finally{pair.shutdownNow();fixture("none");}
            byte[] baseline=span(endpoint,segment);queries=fixture(null).optInt("cloudQueries");int recoveries=relay.recoveries();fixture("cloud_drop_expire");byte[] resumed=span(endpoint,segment);state=fixture(null);
            check(Arrays.equals(baseline,resumed)&&state.optInt("cloudDrops")==1&&state.optInt("cloudQueries")==queries+1&&relay.recoveries()==recoveries+1,"mid-body cloud drop plus expired URL resumes byte-exactly once");Json.put(report,"cloudHlsByteExactDropAndExpiry",true);fixture("none");
            check(state.optInt("cloudHeaderErrors")==0,"source Cookie/Referer/UA forwarded while local Basic credentials never reach upstream");
            Json.put(report,"cloudHlsByteExactRenewal",true);Json.put(report,"cloudHlsOpaqueAuthenticatedRoutes",true);
        }
        boolean revoked=false;try(Response ignored=request(endpoint,"GET",endpoint.url.toString(),null,true)){}catch(IOException expected){revoked=true;}check(revoked,"closed cloud session revokes its loopback endpoint");fixture("none");
        MediaSources.Lease original=sources.resolveForPlayback(video.json());try(Response response=request(original,"GET",original.url.toString(),"bytes=1000-1063",true)){check(response.code()==206&&response.body().bytes().length==64,"cloud close preserves original Quark WebDAV source");}
    }
    private void cancellation(MediaSources sources,MediaSources.Entry video,String selector,JSONObject report)throws Exception {
        ExecutorService reader=Executors.newSingleThreadExecutor();CloudHlsRelay relay=new CloudHlsRelay(sources,video.json(),selector);
        try(NetworkScope scope=new NetworkScope()){
            relay.prepare(scope);MediaSources.Lease endpoint=relay.endpoint();String child=firstUri(manifest(endpoint,endpoint.url.toString()));int starts=fixture(null).optInt("cloudSlowManifestStarts");fixture("cloud_slow_manifest");
            Future<Boolean> pending=reader.submit(()->{try(Response response=request(endpoint,"GET",child,null,true)){response.body().bytes();return false;}catch(IOException expected){return true;}});
            await(()->fixture(null).optInt("cloudSlowManifestStarts")>starts,"child manifest body is actually blocked upstream");
            long start=android.os.SystemClock.elapsedRealtime();test.runOnMainSync(relay::close);long elapsed=android.os.SystemClock.elapsedRealtime()-start;
            check(elapsed<1500&&pending.get(3,TimeUnit.SECONDS),"closing a cloud relay cancels blocked manifest IO without waiting for graph lock/network timeout");
            Json.put(report,"cloudHlsBlockedManifestCancellationMs",elapsed);Json.put(report,"cloudHlsBlockedManifestCancelled",true);
        }finally{relay.close();reader.shutdownNow();fixture("none");}
    }
    private static long diskBytes(File directory){File[] children=directory.listFiles();long count=0;if(children!=null)for(File file:children)count+=file.isDirectory()?diskBytes(file):file.length();return count;}
    private void nativeContinuity(JSONObject report)throws Exception {
        MediaPlayer engine=player();CloudHlsRelay live=relay();int recoveries=live.recoveries(),before=frames(),queries=fixture(null).optInt("cloudQueries");cloudFault("fault=cloud_drop_expire&cloudDropAtMs=60000");
        test.runOnMainSync(()->engine.setTime(60000));
        await(()->fixture(null).optInt("cloudDrops")==1&&live.recoveries()==recoveries+1&&player()==engine&&engine.isPlaying()&&engine.getTime()>=59500&&engine.getTime()<68000&&frames()>before,"same native HLS decoder renders after mid-fragment drop, expired URL and seek");
        check(fixture(null).optInt("cloudQueries")==queries+1,"native cloud drop and expired fragment renew root once");Json.put(report,"cloudHlsNativeDropAndExpiryVerified",true);fixture("none");
        long start=android.os.SystemClock.elapsedRealtime(),startTime=engine.getTime(),last=startTime,cpu=android.os.Process.getElapsedCpuTime();int firstFrames=frames(),lastFrames=firstFrames;
        long diskBefore=diskBytes(context.getFilesDir())+diskBytes(context.getCacheDir());android.os.Debug.MemoryInfo memory=new android.os.Debug.MemoryInfo();android.os.Debug.getMemoryInfo(memory);int firstPss=memory.getTotalPss(),maximumPss=firstPss;
        IMedia source=engine.getMedia();int firstLost;try{firstLost=source.getStats().lostPictures;}finally{source.release();}
        while(android.os.SystemClock.elapsedRealtime()-start<90000){
            Thread.sleep(5000);long current=engine.getTime();int currentFrames=frames();check(player()==engine&&engine.isPlaying()&&current>last&&currentFrames>lastFrames,"HLS continuous playback advances time and actual displayed frames on every five-second sample");last=current;lastFrames=currentFrames;
            android.os.Debug.getMemoryInfo(memory);maximumPss=Math.max(maximumPss,memory.getTotalPss());
        }
        check(last-startTime>=85000,"ninety-second cloud playback advances at least eighty-five seconds of media time");
        source=engine.getMedia();int lost;try{lost=source.getStats().lostPictures-firstLost;}finally{source.release();}
        JSONObject state=fixture(null);check(state.optInt("cloudUnboundedGets")==0&&state.optInt("maxCloudRangeBytes")<=MediaTransfer.SEGMENT_BYTES,"all cloud binary upstream requests stay within bounded closed Ranges");
        long growth=diskBytes(context.getFilesDir())+diskBytes(context.getCacheDir())-diskBefore;check(growth<262144,"HLS streaming does not grow private files/cache with movie segments");
        Json.put(report,"cloudHlsContinuousWallMs",android.os.SystemClock.elapsedRealtime()-start);Json.put(report,"cloudHlsContinuousAdvanceMs",last-startTime);Json.put(report,"cloudHlsContinuousDisplayedPictures",lastFrames-firstFrames);Json.put(report,"cloudHlsContinuousLostPictures",lost);
        Json.put(report,"cloudHlsProcessCpuMs",android.os.Process.getElapsedCpuTime()-cpu);Json.put(report,"cloudHlsStartPssKiB",firstPss);Json.put(report,"cloudHlsEndPssKiB",memory.getTotalPss());Json.put(report,"cloudHlsMaximumSampledPssKiB",maximumPss);Json.put(report,"cloudHlsPrivateFilesAndCacheGrowthBytes",growth);Json.put(report,"cloudHlsMaximumUpstreamRangeBytes",state.optInt("maxCloudRangeBytes"));
    }
    private long cloudPosition(String key,String selector){try(CloudPlaybackProgress cloud=new CloudPlaybackProgress(context)){return cloud.position(key,selector);}}
    private void open(String key,String selector)throws Exception {activity=(PlayerActivity)test.startActivitySync(new Intent(context,PlayerActivity.class).putExtra("mediaKey",key).putExtra("cloudVariant",selector).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));}
    private void verifyVersionMenu(String key,String selector,long original,JSONObject report)throws Exception{
        Json.put(report,"cloudHlsPhase","version-menu");
        open(key,selector);
        await(()->player()!=null&&player().isPlaying()&&frames()>0,"cloud session ready for version switching");
        PlaybackController cloud=controller();
        test.runOnMainSync(()->activity.findViewById(R.id.player_quality).performClick());
        await(()->menuVisible("画质与版本"),"quality control opens the native chooser");
        Bitmap screenshot=test.getUiAutomation().takeScreenshot();
        check(screenshot!=null,"quality chooser screenshot");
        try(FileOutputStream output=new FileOutputStream(new File(context.getFilesDir(),"player-quality.png"))){
            screenshot.compress(Bitmap.CompressFormat.PNG,100,output);
        }finally{screenshot.recycle();}
        long at=cloud.snapshot().position;
        await(()->clickLabel("夸克原画"),"select the original version from the chooser");
        await(()->controller()!=cloud&&relay()==null&&player()!=null&&player().isPlaying()
            &&frames()>0&&player().getTime()>=at-1500,"choose original and carry position in the same activity");
        PlaybackController raw=controller();
        test.runOnMainSync(()->activity.findViewById(R.id.player_quality).performClick());
        await(()->menuVisible("画质与版本"),"chooser reopens from the original version");
        long rawPosition=raw.snapshot().position;
        await(()->clickLabel("1080p  /  云端 HLS",true),"select the cloud HLS version from the chooser");
        await(()->controller()!=raw&&relay()!=null&&player()!=null&&player().isPlaying()
            &&frames()>0&&player().getTime()>=rawPosition-1500,"choose HLS from original without leaving the player");
        verifyDualModeVersionSwitch(report);
        PlayerActivity owner=activity;
        test.runOnMainSync(owner::finish);
        await(owner::isDestroyed,"version switch persists within playback lifecycle");
        activity=null;
        try(MediaCatalog catalog=new MediaCatalog(context)){catalog.progress(key,original,180000);}
        Json.put(report,"playerQualitySwitchVerified",true);
    }
    private PlaybackSession session()throws Exception{
        java.lang.reflect.Field field=PlayerActivity.class.getDeclaredField("session");
        field.setAccessible(true);
        return (PlaybackSession)field.get(activity);
    }
    private void verifyDualModeVersionSwitch(JSONObject report)throws Exception{
        Json.put(report,"cloudHlsPhase","paused-dual-mode-version-switch");
        await(activity::hasWindowFocus,"player regains focus before pausing HLS");
        test.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_MEDIA_PAUSE);
        await(()->controller().snapshot().state==PlaybackController.State.PAUSED,"pause HLS before enabling dual subtitles");
        long pausedAt=controller().snapshot().position;
        test.runOnMainSync(()->activity.findViewById(R.id.player_subtitles).performClick());
        await(()->clickLabel("副字幕"),"enable dual subtitles on the HLS version");
        await(()->menuText("选择副字幕"),"mpv loads the HLS track list");
        await(()->clickLabel("返回"),"close the secondary subtitle selector");
        await(()->!menuText("选择副字幕"),"secondary subtitle selector dismissed");
        PlaybackSession mpv=session();
        check(mpv instanceof MpvPlayback&&mpv.snapshot().state==PlaybackController.State.PAUSED
            &&Math.abs(mpv.snapshot().position-pausedAt)<2000,"mpv keeps paused HLS position");
        test.runOnMainSync(()->activity.findViewById(R.id.player_quality).performClick());
        await(()->menuVisible("画质与版本"),"open quality selector from mpv");
        await(()->clickLabel("夸克原画"),"select the original version from the mpv chooser");
        await(()->session()!=mpv&&session() instanceof MpvPlayback&&session().snapshot().state==PlaybackController.State.PAUSED
            &&Math.abs(session().snapshot().position-pausedAt)<2000,"mpv switches from HLS to original at the same paused position");
        await(activity::hasWindowFocus,"player regains focus before resuming original");
        test.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_MEDIA_PLAY);
        await(()->session().snapshot().state==PlaybackController.State.PLAYING&&session().snapshot().position>pausedAt+500,
            "original clock advances after remote resume in mpv");
        Json.put(report,"dualModeQualitySwitchVerified",true);
    }
    private boolean menuText(String text){
        android.view.accessibility.AccessibilityNodeInfo root=test.getUiAutomation().getRootInActiveWindow();
        return root!=null&&!root.findAccessibilityNodeInfosByText(text).isEmpty();
    }
    private boolean clickLabel(String text){return clickLabel(text,false);}
    private boolean clickLabel(String text,boolean prefix){
        android.view.accessibility.AccessibilityNodeInfo root=test.getUiAutomation().getRootInActiveWindow();
        if(root==null)return false;
        for(android.view.accessibility.AccessibilityNodeInfo hit:root.findAccessibilityNodeInfosByText(text)){
            CharSequence value=hit.getText();
            if(!hit.isVisibleToUser()||value==null||!(prefix?value.toString().startsWith(text):text.contentEquals(value)))continue;
            for(android.view.accessibility.AccessibilityNodeInfo target=hit;target!=null;target=target.getParent())
                if(target.isClickable()&&target.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))return true;
        }
        return false;
    }
    private boolean menuVisible(String text){
        android.view.accessibility.AccessibilityNodeInfo nodes=test.getUiAutomation().getRootInActiveWindow();
        return nodes!=null&&!nodes.findAccessibilityNodeInfosByText(text).isEmpty()&&
            !nodes.findAccessibilityNodeInfosByText("云端 HLS").isEmpty();
    }
    void run(MediaSources.Entry video,String key,JSONObject report)throws Exception {
        MediaSources sources=new MediaSources(context);String selector="";for(QuarkCloudVersions.Version version:sources.cloudVersions(video.json()))if(version.canTrial())selector=version.selector();check(!selector.isEmpty(),"fixture ready HLS candidate");final String variant=selector;
        long original;try(MediaCatalog catalog=new MediaCatalog(context)){original=catalog.position(key);}try(CloudPlaybackProgress cloud=new CloudPlaybackProgress(context)){cloud.save(key,variant,0,180000);}
        try{
            Json.put(report,"cloudHlsPhase","protocol");protocol(sources,video,variant,report);rejectsChangedGraphAndUnsafeBinary(sources,video,variant,report);cancellation(sources,video,variant,report);Json.put(report,"cloudHlsPhase","native-open");long opened=android.os.SystemClock.elapsedRealtime();open(key,variant);
            await(()->player()!=null&&player().isPlaying()&&player().getTime()>1500&&frames()>0,"cloud HLS/fMP4 really decodes and displays frames");
            Json.put(report,"cloudStartAndAdvance1500Ms",android.os.SystemClock.elapsedRealtime()-opened);
            IMedia media=player().getMedia();try{check(media.getUri().getHost().equals("127.0.0.1"),"decoder consumes only local HLS");IMedia.Stats stats=media.getStats();check(stats!=null&&stats.decodedVideo>0&&stats.decodedAudio>0,"HLS actual video and audio decode counters");Json.put(report,"cloudHlsDecodedVideo",stats.decodedVideo);Json.put(report,"cloudHlsDecodedAudio",stats.decodedAudio);}finally{media.release();}
            String info=PlayerActivity.playbackInfoText(player());Json.put(report,"cloudHlsActualTrackInfo",info);check(info.contains("1920 × 1080"),"HLS runtime dimensions from demuxer rather than filename/tier");
            test.runOnMainSync(()->{
                try{check(controller().chapters().isEmpty(),"HLS does not inherit chapters from the original version");}
                catch(Exception error){throw new IllegalStateException(error);}
            });
            Json.put(report,"cloudHlsNoInheritedChapters",true);
            Json.put(report,"cloudHlsPhase","native-drop-and-continuity");nativeContinuity(report);Json.put(report,"cloudHlsPhase","native-seek-pause-resume");
            int before=frames();
            test.runOnMainSync(()->{try{check(controller().seekTo(40000),"timeline seek accepted");}catch(Exception error){throw new IllegalStateException(error);}});
            // The first 40000 read can be the requested time while old frames
            // are still draining. Require advancing output beyond the target.
            await(()->player().getTime()>=40500&&player().getTime()<48000&&frames()>before+5,
                "HLS seek advances beyond 40s with fresh frames");
            Json.put(report,"cloudHlsPostSeekMs",player().getTime());
            test.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);await(()->controller().snapshot().state==PlaybackController.State.PAUSED&&!player().isPlaying(),"cloud pause through remote");
            long held=player().getTime();Thread.sleep(800);check(Math.abs(player().getTime()-held)<1000,"cloud paused clock remains stable");Json.put(report,"cloudHlsPausedBeforeReconnectMs",held);Json.put(report,"cloudHlsSavedBeforeReconnectMs",controller().snapshot().position);MediaPlayer previous=player();
            test.runOnMainSync(()->{View reconnect=label(activity.getWindow().getDecorView(),"重新连接");check(reconnect!=null&&reconnect.performClick(),"cloud remote reconnect");});
            await(()->player()!=null&&player()!=previous&&controller().snapshot().state==PlaybackController.State.PAUSED&&Math.abs(player().getTime()-held)<2000&&frames()>0,"cloud reconnect restores position and pause state");
            Json.put(report,"cloudHlsPausedAfterReconnectMs",player().getTime());Json.put(report,"cloudHlsPausedReconnectDisplayedPictures",frames());
            test.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);await(()->player().isPlaying()&&player().getTime()>held+500&&frames()>0,"cloud resumes with new frames after paused reconnect");
            Bitmap shot=test.getUiAutomation().takeScreenshot();try(FileOutputStream output=new FileOutputStream(new File(context.getFilesDir(),"q03-cloud-hls-playing.png"))){shot.compress(Bitmap.CompressFormat.PNG,100,output);}shot.recycle();
            long beforeClose=player().getTime();
            Json.put(report,"cloudHlsBeforeCloseMs",beforeClose);
            PlayerActivity closing=activity;
            test.runOnMainSync(closing::finish);
            await(()->closing.isDestroyed(),"cloud activity finishes saving playback before backup");
            activity=null;
            await(()->cloudPosition(key,variant)>=39000&&Math.abs(cloudPosition(key,variant)-beforeClose)<2000,"separate cloud progress survives Activity close");long saved=cloudPosition(key,variant);
            TvBackup backup=new TvBackup(context);JSONObject snapshot=backup.snapshot();check(TvBackup.includesCloudProgress(snapshot),"native cloud progress exports in v3 backup");
            try(CloudPlaybackProgress cloud=new CloudPlaybackProgress(context)){cloud.save(key,variant,0,180000);}backup.restore(snapshot);check(cloudPosition(key,variant)==saved,"backup restores exact native-generated cloud progress");
            open(key,variant);await(()->player()!=null&&player().isPlaying()&&player().getTime()>=saved-1000&&frames()>0,"cloud activity reopens and resumes backup-restored trial progress");Json.put(report,"cloudBackupRestoredNativeResume",true);
            test.runOnMainSync(activity::finish);test.waitForIdleSync();activity=null;
            try(MediaCatalog catalog=new MediaCatalog(context)){check(catalog.position(key)==original&&!catalog.get(key).toString().contains("_cloudVariant")&&!catalog.get(key).toString().contains("cloud-fixture-private"),"original progress and persistent media identity remain unchanged");}
            verifyVersionMenu(key,variant,original,report);
            check(fixture(null).optInt("cloudHeaderErrors")==0,"all decoder child requests retain correct credential boundary");
            Json.put(report,"cloudPlaybackVerified",true);Json.put(report,"cloudHlsSeekPauseResume",true);Json.put(report,"cloudOriginalProgressPreserved",true);Json.put(report,"cloudHlsSavedTrialPositionMs",saved);Json.put(report,"cloudHlsPhysicalTvVerified",false);Json.put(report,"cloudHlsRealAccountVerified",false);Json.put(report,"cloudHlsPhase","complete");
        }catch(Throwable failure){
            try{if(activity!=null&&session()!=null){Json.put(report,"cloudHlsFailureState",session().snapshot().state.toString());if(player()!=null){Json.put(report,"cloudHlsFailureNativeMs",player().getTime());Json.put(report,"cloudHlsFailureDisplayedPictures",frames());}}}catch(Throwable ignored){}
            throw failure;
        }finally{if(activity!=null){test.runOnMainSync(activity::finish);test.waitForIdleSync();activity=null;}fixture("none");}
    }
}
