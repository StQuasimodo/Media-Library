package io.mycinema.tv;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Debug;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import org.json.JSONArray;
import org.json.JSONObject;
import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.interfaces.IMedia;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import okhttp3.Request;
import okhttp3.Response;

/** Controlled HTTPS source + real embedded LibVLC on a disposable API22 emulator. */
final class PlaybackScenario {
    private final String buildRun;private final Instrumentation test;private final Context context;private final List<String> checks=new ArrayList<>();
    private PlayerActivity playerActivity;private MediaBrowserActivity browser;private MainActivity orientationAnchor;
    PlaybackScenario(Instrumentation test,String buildRun){this.buildRun=buildRun;this.test=test;context=test.getTargetContext();}
    private void check(boolean value,String message){if(!value)throw new AssertionError(message);}
    private PlaybackController controller(){
        try{
            java.lang.reflect.Field field=PlayerActivity.class.getDeclaredField("controller");
            field.setAccessible(true);return (PlaybackController)field.get(playerActivity);
        }catch(Exception error){throw new IllegalStateException(error);}
    }
    private MediaPlayer player(){PlaybackController current=controller();return current==null?null:current.engine();}
    interface Condition{boolean ready() throws Exception;}
    private void await(Condition condition,String label) throws Exception {long deadline=System.currentTimeMillis()+25000;while(System.currentTimeMillis()<deadline){if(condition.ready())return;Thread.sleep(300);}throw new AssertionError("timeout: "+label);}
    private boolean panelShown(boolean shown){
        boolean[] valid={false};
        test.runOnMainSync(()->{
            View overlay=playerActivity.findViewById(R.id.player_overlay);
            valid[0]=shown?overlay.isShown()&&overlay.getAlpha()>=.99f:!overlay.isShown();
        });
        return valid[0];
    }
    private void tapVideo(){
        int[] xy={0,0};
        test.runOnMainSync(()->{
            View overlay=playerActivity.findViewById(R.id.player_overlay);
            View stage=(View)overlay.getParent();
            stage.getLocationOnScreen(xy);
            xy[0]+=stage.getWidth()/2;xy[1]+=stage.getHeight()/2;
        });
        long now=android.os.SystemClock.uptimeMillis();
        for(int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}){
            MotionEvent event=MotionEvent.obtain(now,android.os.SystemClock.uptimeMillis(),action,xy[0],xy[1],0);
            try{test.sendPointerSync(event);}finally{event.recycle();}
        }
    }
    private int displayed(){IMedia media=player().getMedia();if(media==null)return 0;try{IMedia.Stats stats=media.getStats();return stats==null?0:stats.displayedPictures;}finally{media.release();}}
    private void shot(String name) throws Exception {Bitmap image=test.getUiAutomation().takeScreenshot();check(image!=null,"screenshot");try(FileOutputStream out=new FileOutputStream(new File(context.getFilesDir(),name+".png"))){image.compress(Bitmap.CompressFormat.PNG,100,out);}image.recycle();}
    private void write(JSONObject report) throws Exception {try(FileOutputStream out=new FileOutputStream(new File(context.getFilesDir(),"tv-playback-report.json"))){out.write(report.toString(2).getBytes(StandardCharsets.UTF_8));}}
    private static Library.Item film(String id,String name){JSONObject data=new JSONObject();Json.put(data,"id",id);Json.put(data,"title",name);Json.put(data,"originalTitle",name);Json.put(data,"externalId","1396:season:"+id);Json.put(data,"mediaType","tv");return new Library.Item(data,new JSONObject());}
    void run(){Bundle result=new Bundle();JSONObject report=new JSONObject();Json.put(report,"buildRun",buildRun);try{
        check(android.os.Build.VERSION.SDK_INT==22,"API22 runtime required");
        Json.put(report,"fixtureApiAddress",java.net.InetAddress.getByName("api.tmdb.org").getHostAddress());
        Json.put(report,"fixtureQuarkAddress",java.net.InetAddress.getByName("drive-pc.quark.cn").getHostAddress());
        check(Json.text(report,"fixtureApiAddress").equals("10.0.2.2")&&Json.text(report,"fixtureQuarkAddress").equals("10.0.2.2"),"controlled hosts must resolve inside disposable fixture before sending synthetic credentials");String metadata=new SecretStore(context).read();MediaSources sources=new MediaSources(context);
        sources.saveDav("https://api.tmdb.org/public-dav/","","");List<MediaSources.Entry> anonymous=sources.list("webdav",sources.root("webdav"));check(anonymous.size()==1&&!sources.resolve(anonymous.get(0).json()).headers.containsKey("Authorization"),"anonymous WebDAV omits Basic authorization");
        boolean denied=false;try{sources.saveDav("https://api.tmdb.org/dav/","tv-test","incorrect");}catch(IllegalStateException expected){denied=true;}check(denied,"401 credentials rejected");
        sources.saveDav("https://api.tmdb.org/dav/","tv-test","fixture");List<MediaSources.Entry> files=sources.list("webdav",sources.root("webdav"));check(files.size()==1&&files.get(0).video(),"authenticated WebDAV PROPFIND");
        denied=false;try{sources.saveDav("https://api.tmdb.org/bad-dav/","tv-test","fixture");}catch(IllegalStateException expected){denied=true;}check(denied&&sources.root("webdav").equals("https://api.tmdb.org/dav/"),"unsafe href rejected and prior settings retained");
        String relativeXml="<d:multistatus xmlns:d=\"DAV:\"><d:response><d:href>episode.mp4</d:href><d:propstat><d:prop><d:resourcetype/></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response></d:multistatus>";
        List<MediaSources.Entry> relative=MediaSources.parseDav(relativeXml.getBytes(StandardCharsets.UTF_8),okhttp3.HttpUrl.parse("https://example.test/dav/"),okhttp3.HttpUrl.parse("https://example.test/dav/show/"));check(relative.size()==1&&relative.get(0).id.equals("https://example.test/dav/show/episode.mp4"),"relative href resolves against current directory");
        checks.add("WebDAV authenticated PROPFIND, wrong credentials, same-origin/root confinement and failed reconfiguration preserve prior source");
        JSONObject facts=ResourceName.parse("Breaking.Bad.S02E03.2160p.WEB-DL.HEVC.HDR10.DDP5.1.mkv");check(facts.optInt("season")==2&&facts.optInt("episode")==3&&Json.text(facts,"quality").equals("2160P")&&Json.text(facts,"codec").equals("HEVC"),"quality/codec/season/episode parsed");
        List<Library.Item> seasons=Arrays.asList(film("1","Breaking Bad 第1季"),film("2","Breaking Bad 第2季"));check(ResourceName.match(files.get(0).name,"",seasons).equals("2"),"season association");check(ResourceName.match("Breaking.Bad.E01.mp4","",seasons).isEmpty(),"season missing left unassociated");check(ResourceName.match("Breaking.Bad.S02E01.mp4","",Arrays.asList(film("2","Breaking Bad 第2季"),film("2","Breaking Bad 第2季"))).isEmpty(),"ambiguous match rejected");
        checks.add("filename quality/codec/audio/HDR and season/episode facts; exact unique season association; ambiguous/missing-season left for review");
        boolean invalidCookie=false;String malformed="__puus=fixture-invalid-"+(char)1;try{sources.saveQuark(malformed);}catch(IllegalArgumentException expected){invalidCookie=!expected.getMessage().contains("fixture-invalid");}check(invalidCookie,"malformed session is rejected before header construction without echoing cookie");
        sources.saveQuark("__puus=tv-playback-fixture");CinemaApplication.dav(context).enable("0","受控夸克目录");List<MediaSources.Entry> quarkFiles=sources.list("quark","0");check(quarkFiles.size()==1,"Quark protocol directory");sources.saveQuark("__puus=tv-playback-fixture");check(CinemaApplication.dav(context).enabled()&&CinemaApplication.dav(context).rootId().equals("0"),"reauthentication preserves chosen Quark mount");
        check(new SecretStore(context).read().equals(metadata),"TMDB credential unchanged");check(!new String(TmdbClient.read(new java.io.FileInputStream(new File(context.getFilesDir(),"quark-credential.bin")),32768),StandardCharsets.ISO_8859_1).contains("tv-playback-fixture"),"Quark cookie encrypted");
        try(PlaybackRelay relay=new PlaybackRelay(sources,quarkFiles.get(0).json())){
            try(Response response=MediaSources.HTTP.newCall(new Request.Builder().url(relay.url()).header("Range","bytes=1000-1063").build()).execute()){
                check(response.code()==206,"relay Range206 after expired URL retry");check(response.header("Content-Range").startsWith("bytes 1000-1063/"),"Content-Range preserved");byte[] bytes=response.body().bytes();check(bytes.length==64,"relay byte range length");
                try(Response direct=MediaSources.HTTP.newCall(new Request.Builder().url("https://drive-pc.quark.cn/stream/movie.mp4").header("Cookie","__puus=tv-playback-fixture").header("Range","bytes=1000-1063").build()).execute()){check(Arrays.equals(bytes,direct.body().bytes()),"byte-exact range forwarding");}
            }
            try(Response response=MediaSources.HTTP.newCall(new Request.Builder().url(relay.url()+"-wrong").build()).execute()){check(response.code()==404,"session token required");}
        }
        try(Response control=MediaSources.HTTP.newCall(new Request.Builder().url("http://10.0.2.2:8765/").build()).execute()){JSONObject state=Json.object(control.body().string());check(state.optInt("downloads")==2,"expired lease renews exactly once");Json.put(report,"controlledRangeRequests",state.optInt("ranges"));}
        checks.add("Quark synthetic auth/directory and encrypted isolated credentials; source 403 resolves fresh lease once; byte-exact206 Range; loopback token required");
        String key;try(MediaCatalog catalog=new MediaCatalog(context)){JSONObject file=catalog.put(files.get(0),"");key=Json.text(file,"key");catalog.associate(key,"");catalog.put(files.get(0),"should-not-reassociate");check(Json.text(catalog.get(key),"filmId").isEmpty(),"manual unlink survives scans");catalog.progress(key,0,45000);}
        test.setInTouchMode(false);playerActivity=(PlayerActivity)test.startActivitySync(new Intent(context,PlayerActivity.class).putExtra("mediaKey",key).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        await(()->player()!=null&&player().isPlaying()&&player().getTime()>1500,"LibVLC starts authenticated HTTPS1080p");
        await(()->{IMedia media=player().getMedia();if(media==null)return false;try{IMedia.Stats stats=media.getStats();return stats!=null&&stats.decodedVideo>0&&stats.displayedPictures>0&&stats.decodedAudio>0;}finally{media.release();}},"actual video/audio decoding");
        IMedia media=player().getMedia();try{IMedia.Stats stats=media.getStats();Json.put(report,"decodedVideo",stats.decodedVideo);Json.put(report,"displayedPictures",stats.displayedPictures);Json.put(report,"decodedAudio",stats.decodedAudio);}finally{media.release();}
        await(()->player().getAudioTracksCount()>=2&&player().getSpuTracksCount()>=1,"embedded audio and subtitle tracks");
        test.runOnMainSync(()->{MediaPlayer.TrackDescription[] tracks=player().getAudioTracks();for(MediaPlayer.TrackDescription track:tracks)if(track.id>=0)player().setAudioTrack(track.id);for(MediaPlayer.TrackDescription track:player().getSpuTracks())if(track.id>=0)player().setSpuTrack(track.id);});
        final boolean[] timelineReady={false};await(()->{test.runOnMainSync(()->{android.widget.SeekBar bar=(android.widget.SeekBar)playerActivity.findViewById(R.id.player_timeline);timelineReady[0]=bar!=null&&bar.isEnabled();});return timelineReady[0];},"timeline reflects a seekable stream");
        long timelineStart=player().getTime();test.runOnMainSync(()->playerActivity.findViewById(R.id.player_timeline).requestFocus());test.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT);await(()->player().getTime()>timelineStart+7000,"timeline right key seeks the real decoder");test.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER);await(()->!player().isPlaying(),"timeline confirm pauses");test.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER);await(()->player().isPlaying(),"timeline confirm resumes");test.runOnMainSync(()->playerActivity.findViewById(R.id.player_toggle).requestFocus());Json.put(report,"timelineRemoteVerified",true);
        int beforeSeek=displayed();test.runOnMainSync(()->player().setTime(20000));await(()->player().getTime()>=19500,"seek accepted");await(()->player().isPlaying()&&player().getTime()>=21000&&player().getTime()<30000,"seek completes and playback clock advances past20s");await(()->displayed()>beforeSeek,"new frames displayed after seek");Json.put(report,"postSeekTimeMs",player().getTime());shot("p01-playing");
        test.sendKeyDownUpSync(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);Thread.sleep(500);check(!player().isPlaying(),"remote pause");test.sendKeyDownUpSync(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);await(()->player().isPlaying(),"remote resume");
        await(()->panelShown(false),"playing control panel automatically hides");
        shot("player-video-only");
        tapVideo();
        await(()->panelShown(true)&&player().isPlaying(),"touch reveals the controls while playback continues");
        Json.put(report,"touchPlayerOverlayVerified",true);
        test.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP);
        await(()->panelShown(false),"controls hide again after switching to remote");
        test.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER);
        await(()->!player().isPlaying()&&panelShown(true),"paused controls become visible over the actual picture");
        shot("player-overlay");Json.put(report,"immersivePlayerOverlayVerified",true);
        Thread.sleep(500);check(!player().isPlaying(),"hidden-center pauses exactly once, without key-up resuming");Thread.sleep(5200);check(!player().isPlaying(),"paused playback is not changed by idle timer");test.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER);await(()->player().isPlaying(),"center resumes from focused pause control");
        await(()->controller().snapshot().state==PlaybackController.State.PLAYING,"playback controls confirm resumed state");
        test.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP);
        test.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
        boolean[] closed={false};
        java.lang.reflect.Field open=PlayerActivity.class.getDeclaredField("controlsOpen");
        open.setAccessible(true);test.runOnMainSync(()->{
            try{closed[0]=!open.getBoolean(playerActivity);}catch(IllegalAccessException error){throw new IllegalStateException(error);}
        });
        check(closed[0],"Back immediately closes the controls for remote navigation");
        long beforeRemoteSeek=player().getTime();
        Json.put(report,"hiddenSeekFromMs",beforeRemoteSeek);
        test.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_LEFT);
        await(()->player().getTime()<beforeRemoteSeek-6000,"hidden DPAD-left seeks without navigating the buttons");
        Json.put(report,"hiddenSeekToMs",player().getTime());
        test.sendKeyDownUpSync(KeyEvent.KEYCODE_MEDIA_PAUSE);test.sendKeyDownUpSync(KeyEvent.KEYCODE_MEDIA_PAUSE);Thread.sleep(300);check(!player().isPlaying(),"dedicated media pause is idempotent");test.sendKeyDownUpSync(KeyEvent.KEYCODE_MEDIA_PLAY);await(()->player().isPlaying(),"dedicated media play key");test.sendKeyDownUpSync(KeyEvent.KEYCODE_MEDIA_PLAY);Thread.sleep(300);check(player().isPlaying(),"repeated dedicated play does not pause");
        int resumeFrames=displayed();test.runOnMainSync(()->player().setTime(24000));
        await(()->player().isPlaying()&&player().getTime()>=23500&&player().getTime()<28000&&displayed()>resumeFrames,"resume seek settles near target with fresh displayed frames");
        test.sendKeyDownUpSync(KeyEvent.KEYCODE_MEDIA_PAUSE);await(()->!player().isPlaying()&&player().getTime()>=23500&&player().getTime()<28000,"pause at settled resume target before DB reopen");Json.put(report,"remoteAutoHideVerified",true);Json.put(report,"hiddenConfirmSingleToggleVerified",true);Json.put(report,"remoteSeekAndDedicatedMediaKeysVerified",true);
        Debug.MemoryInfo memory=new Debug.MemoryInfo();Debug.getMemoryInfo(memory);Json.put(report,"postPlaybackPssKiB",memory.getTotalPss());
        test.runOnMainSync(playerActivity::finish);test.waitForIdleSync();Thread.sleep(800);
        try(MediaCatalog catalog=new MediaCatalog(context)){check(catalog.position(key)>=19000,"progress survives DB reopen");}
        playerActivity=(PlayerActivity)test.startActivitySync(new Intent(context,PlayerActivity.class).putExtra("mediaKey",key).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));await(()->player()!=null&&player().isPlaying()&&player().getTime()>=19000,"activity recreates decoder and accepts saved time");await(()->player().getTime()>=21000&&displayed()>0,"resumed playback clock advances and displays frames beyond requested position");
        test.runOnMainSync(playerActivity::finish);test.waitForIdleSync();playerActivity=null;
        checks.add("real LibVLC3.7.7 API22/x86 HTTPS1080p H264/AAC decoded video/audio/displayed frames; two audio tracks and embedded subtitle; seek, remote pause/resume, DB reopen and new-activity resume");
        // Keep a visible landscape app below the browser so fixture references survive rotation.
        orientationAnchor=(MainActivity)test.startActivitySync(new Intent(context,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));test.waitForIdleSync();
        new ExternalSubtitleScenario(test).run(report);
        checks.add("same-directory automatic and manual external subtitles render over Quark with actual ASS pixels; external WebDAV SRT attaches and temporary files are removed");
        new QuarkDavScenario(test,buildRun).run();checks.add("TV-hosted Quark WebDAV OPTIONS/PROPFIND/GET/HEAD, scope/read-only/auth, native decode/seek/resume across gateway restart");
        new BrowserLifecycleScenario(test).run(report);checks.add("raw Quark, external DAV and local DAV cancel real blocked reads; destroyed browser scan stops without changing prior catalog/progress or revoking another playback lease");
        new QuarkScanScenario(test).run(report);checks.add("Quark scan D-pad entry, atomic inventory, autonomous TMDB import and artwork, Range playback source, decision durability and playback-priority cancellation");
        browser=(MediaBrowserActivity)test.startActivitySync(new Intent(context,MediaBrowserActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));test.waitForIdleSync();Thread.sleep(600);shot("p02-sources");test.runOnMainSync(browser::finish);browser=null;
        new QuarkLoginScenario(test).run(report);
        checks.add("official-origin synthetic login canvas fits 16:9 and 4:3 API22 WebView; remote refresh and wide-page panning");
        Json.put(report,"result","passed");Json.put(report,"apiLevel",22);Json.put(report,"player","LibVLC3.7.7");Json.put(report,"sample","synthetic 1920x1080 15fps H264/AAC, two audio tracks, mov_text subtitle");Json.put(report,"emulatorOnly",true);Json.put(report,"realQuarkAccountVerified",false);Json.put(report,"oldWebViewLoginVerified",false);Json.put(report,"actualTelevisionVerified",false);Json.put(report,"checks",new JSONArray(checks));write(report);result.putString("result","passed");test.finish(Activity.RESULT_OK,result);
    }catch(Throwable error){try{Json.put(report,"result","failed");Json.put(report,"apiLevel",22);Json.put(report,"error",error.toString());Json.put(report,"checks",new JSONArray(checks));write(report);}catch(Exception ignored){}result.putString("result","failed");result.putString("error",error.toString());test.finish(Activity.RESULT_CANCELED,result);}finally{if(playerActivity!=null)test.runOnMainSync(playerActivity::finish);if(browser!=null)test.runOnMainSync(browser::finish);if(orientationAnchor!=null)test.runOnMainSync(orientationAnchor::finish);}}
}
