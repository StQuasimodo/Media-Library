package io.mycinema.tv;

import android.os.Handler;
import android.os.SystemClock;
import android.widget.Toast;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import is.xyz.mpv.MPVLib;
import okhttp3.HttpUrl;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static io.mycinema.tv.PlaybackTracks.Slot;
import static io.mycinema.tv.PlaybackTracks.Track;

/** mpv backend for the shared player and its independently selectable subtitle slots. */
final class MpvPlayback implements PlaybackSession, SurfaceHolder.Callback {
    private final PlayerActivity activity;
    private final JSONObject file;
    private final String variant;
    private final SurfaceView video;
    private final PlaybackController.Listener listener;
    private final PlaybackTrackPreferences trackPreferences;
    private final SubtitleTiming subtitleTiming;
    private final SubtitleAppearance subtitleAppearance;
    private final Handler ui=new Handler();
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final NetworkScope scope=new NetworkScope();
    private final Map<String,Integer> externalTracks=new HashMap<>();
    private final List<File> copies=new ArrayList<>();
    private final String[] properties={"sid","secondary-sid"};
    private final PlaybackHealth health=new PlaybackHealth();
    private final long resume;
    private final boolean software;
    private boolean wantPaused;
    private MediaSources.Lease endpoint;
    private PlaybackRelay.Session davSession;
    private StreamMetrics metrics;
    private File subtitleFontDirectory;
    private SurfaceHolder surface;
    private boolean closed, created, initialized, attached, ready, restoreAttempted;
    private long position,duration,cacheAhead,waitingSince,loadedAt;
    private double observedMbps;
    private int hiddenSecondary=-1;
    private PlaybackController.Snapshot snapshot;

    MpvPlayback(PlayerActivity activity,JSONObject file,SurfaceView video,long resume,boolean paused,
                boolean software,PlaybackTrackPreferences trackPreferences,SubtitleTiming subtitleTiming,
                SubtitleAppearance subtitleAppearance,PlaybackController.Listener listener){
        this.activity=activity;
        this.file=file;
        this.video=video;
        this.resume=this.position=Math.max(0,resume);
        this.wantPaused=paused;
        this.software=software;
        this.listener=listener;
        this.trackPreferences=trackPreferences;
        this.subtitleTiming=subtitleTiming;
        this.subtitleAppearance=subtitleAppearance;
        variant=Json.text(file,"_cloudVariant");
        publish(PlaybackController.State.CONNECTING,"");
    }

    void start(){
        video.getHolder().addCallback(this);
        if(video.getHolder().getSurface().isValid())surfaceCreated(video.getHolder());
        worker.execute(this::connect);
    }

    private void connect(){
        try{
            File fontDirectory=prepareSubtitleFont();
            MediaSources sources=new MediaSources(activity).withScope(scope);
            MediaSources.Lease lease;
            StreamMetrics stream;
            PlaybackRelay.Session original=null;
            if(!variant.isEmpty()){
                CloudHlsRelay relay=new CloudHlsRelay(sources,file,variant);
                scope.own(relay);
                relay.prepare(scope);
                lease=relay.endpoint();
                stream=relay.metrics();
            }else if("quark".equals(Json.text(file,"source"))){
                PlaybackRelay.Session session=CinemaApplication.dav(activity).openPlayback(file,scope);
                scope.own(session);
                if(resume>0)session.restoring();
                original=session;
                lease=session.endpoint;
                stream=session.metrics;
            }else{
                PlaybackRelay relay=new PlaybackRelay(sources,file);
                scope.own(relay);
                stream=relay.metrics();
                lease=new MediaSources.Lease(HttpUrl.parse(relay.url()),Collections.emptyMap());
            }
            PlaybackRelay.Session direct=original;
            ui.post(()->{
                if(closed)return;
                metrics=stream;
                davSession=direct;
                endpoint=lease;
                subtitleFontDirectory=fontDirectory;
                startIfReady();
            });
        }catch(Exception error){
            ui.post(()->{if(!closed)publish(PlaybackController.State.ERROR,"媒体源连接失败，请重新连接。");});
        }
    }

    private void notice(String message){ui.post(()->{if(!closed)Toast.makeText(activity,message,Toast.LENGTH_SHORT).show();});}
    private void option(String name,String value){
        if(MPVLib.setOptionString(name,value)<0)throw new IllegalStateException(name);
    }
    private File prepareSubtitleFont() throws IOException {
        File directory=activity.getDir("mpv-subtitles",0);
        File fallback=new File(directory,"subfont.ttf");
        if(fallback.isFile())return directory;
        File staging=File.createTempFile("subfont-",".tmp",directory);
        try{
            try(InputStream input=activity.getAssets().open("mpv/subfont.ttf");
                FileOutputStream output=new FileOutputStream(staging)){
                byte[] buffer=new byte[32768];
                int count;
                while((count=input.read(buffer))!=-1){
                    scope.check();
                    output.write(buffer,0,count);
                }
            }
            if(!staging.renameTo(fallback))throw new IOException("Could not prepare subtitle font");
        }finally{staging.delete();}
        return directory;
    }

    private void startIfReady(){
        if(closed||surface==null||endpoint==null||created)return;
        try{
            if(!"127.0.0.1".equals(endpoint.url.host()))throw new IllegalStateException();
            MPVLib.create(activity.getApplicationContext());
            created=true;
            option("msg-level","all=no");
            // libmpv disables configuration lookups by default, including subfont.ttf.
            option("config","yes");
            option("config-dir",subtitleFontDirectory.getPath());
            option("demuxer-max-bytes","33554432");option("demuxer-max-back-bytes","4194304");
            option("vo","gpu");option("gpu-context","android");option("opengl-es","yes");
            option("ao","audiotrack");option("hwdec",software?"no":"auto");option("idle","yes");option("keep-open","yes");
            option("sub-auto","no");
            if(variant.isEmpty())option("access-references","no");
            else{
                // CloudHlsRelay rewrites every reference to an opaque, authenticated loopback route.
                option("access-references","yes");
                option("demuxer-lavf-format","hls");
                option("demuxer-lavf-o","protocol_whitelist=[http,tcp,crypto],allowed_extensions=[bin,m3u8],allowed_segment_extensions=bin,extension_picky=0");
            }
            String auth=endpoint.headers.get("Authorization");
            if(auth!=null)option("http-header-fields","Authorization: "+auth);
            if(resume>0){
                option("hr-seek","yes");
                option("start",Double.toString(resume/1000.0));
            }
            if(wantPaused)option("pause","yes");
            for(SubtitleAppearance.Setting setting:SubtitleAppearance.Setting.values()){
                option(setting.property,Double.toString(setting.nativeValue(subtitleAppearance.value(setting))));
            }
            if(subtitleAppearance.preservesAss()){
                option("sub-ass-override","no");
                option("secondary-sub-ass-override","no");
            }
            SubtitleAppearance.TextColor subColor=subtitleAppearance.textColor();
            if(subColor!=SubtitleAppearance.TextColor.WHITE)option("sub-color",subColor.mpvValue);
            SubtitleAppearance.BorderStyle subBorder=subtitleAppearance.borderStyle();
            if(subBorder!=SubtitleAppearance.BorderStyle.NORMAL)option("sub-border-size",Double.toString(subBorder.mpvValue));
            SubtitleAppearance.BackgroundStyle subBack=subtitleAppearance.backgroundStyle();
            if(subBack!=SubtitleAppearance.BackgroundStyle.NONE)option("sub-back-color",subBack.mpvValue);
            int primaryDelay=subtitleTiming.delay(false),secondaryDelay=subtitleTiming.delay(true);
            if(primaryDelay!=0)option(subtitleDelayProperty(false),Double.toString(primaryDelay/1000.0));
            if(secondaryDelay!=0)option(subtitleDelayProperty(true),Double.toString(secondaryDelay/1000.0));
            PlaybackAudioPreset audioPreset=PlaybackAudioPreset.fromKey(activity.getPreferences(0).getString("audioPreset","original"));
            if(!audioPreset.mpvFilter.isEmpty())option("af",audioPreset.mpvFilter);
            PlaybackPicturePreset picturePreset=PlaybackPicturePreset.fromKey(activity.getPreferences(0).getString("picturePreset","standard"));
            if(picturePreset.brightness!=0)option("brightness",Integer.toString(picturePreset.brightness));
            if(picturePreset.contrast!=0)option("contrast",Integer.toString(picturePreset.contrast));
            if(picturePreset.gamma!=0)option("gamma",Integer.toString(picturePreset.gamma));
            if(picturePreset.saturation!=0)option("saturation",Integer.toString(picturePreset.saturation));
            PlaybackPicturePreset.AspectMode aspectMode=PlaybackPicturePreset.AspectMode.fromKey(activity.getPreferences(0).getString("mpvAspect","auto"));
            if(aspectMode!=PlaybackPicturePreset.AspectMode.AUTO){
                option("video-aspect-override",aspectMode.mpvAspect);
                if(aspectMode.mpvPanscan>0)option("panscan",Double.toString(aspectMode.mpvPanscan));
            }
            if(activity.getPreferences(0).getBoolean("hdrToSdr",false)){
                option("tone-mapping","hable");
                option("target-peak","203");
            }
            MPVLib.init();
            initialized=true;
            attachVideo();
            MPVLib.command(new String[]{"loadfile",endpoint.url.toString()});
            loadedAt=SystemClock.elapsedRealtime();
            publish(PlaybackController.State.BUFFERING,"");
            ui.postDelayed(tick,250);
        }catch(RuntimeException|LinkageError error){
            publish(PlaybackController.State.ERROR,"双字幕内核启动失败，可返回常规播放。");
        }
    }

    private void publish(PlaybackController.State state,String message){
        if(snapshot==null||snapshot.state!=state)waitingSince=SystemClock.elapsedRealtime();
        Integer cache=initialized?MPVLib.getPropertyInt("cache-buffering-state"):null;
        snapshot=new PlaybackController.Snapshot(state,position,duration,cache==null?0:cache,message);
        listener.changed(snapshot);
    }

    private final Runnable tick=new Runnable(){
        private int polls;

        @Override public void run(){
            if(closed||!initialized)return;
            Double time=MPVLib.getPropertyDouble("time-pos"), length=MPVLib.getPropertyDouble("duration");
            boolean buffering=Boolean.TRUE.equals(MPVLib.getPropertyBoolean("paused-for-cache"));
            boolean ended=Boolean.TRUE.equals(MPVLib.getPropertyBoolean("eof-reached"));
            if(!ready&&time!=null&&length!=null&&length>0&&!buffering){
                if(resume==0||Math.abs(time*1000-resume)<=2000){
                    ready=true;
                    if(davSession!=null)davSession.resumed();
                    restoreAudio();
                    restoreSubtitle(0);
                }else if(!restoreAttempted&&seekableNative()){
                    restoreAttempted=true;
                    seekNative(resume);
                }
            }
            if(!ready && SystemClock.elapsedRealtime()-loadedAt>=20_000){
                publish(PlaybackController.State.ERROR,"无法打开双字幕或恢复上次位置，可重新连接或返回常规播放。");
                return;
            }
            if(ready && time!=null && length!=null){
                position=Math.max(0,(long)(time*1000));
                duration=(long)(length*1000);
            }
            Double ahead=MPVLib.getPropertyDouble("demuxer-cache-duration");
            cacheAhead=ahead==null?0:(long)(ahead*1000);
            PlaybackController.State state=ended&&ready?PlaybackController.State.ENDED:
                !ready||buffering&&!wantPaused?PlaybackController.State.BUFFERING:
                wantPaused?PlaybackController.State.PAUSED:PlaybackController.State.PLAYING;
            if(++polls%4==0)observeHealth(state);
            if(ended&&ready)wantPaused=true;
            publish(state,"");
            if(ended&&ready){listener.progress(0,duration);return;}
            if(polls%20==0)save();
            ui.postDelayed(this,250);
        }
    };

    private void observeHealth(PlaybackController.State state){
        StreamMetrics.Snapshot stream=streamSnapshot();
        double download=stream==null?0:stream.downloadMbps();
        if(download>0)observedMbps=download;
        double bitrate=variant.isEmpty()&&duration>0?file.optLong("size")*8.0/(duration*1000):
            file.optLong("_cloudBitrate")/1_000_000.0;
        Integer dropped=MPVLib.getPropertyInt("frame-drop-count");
        Double fps=MPVLib.getPropertyDouble("container-fps");
        long expected=fps==null?-1:Math.round(position*fps/1000);
        health.sample(state==PlaybackController.State.BUFFERING,state==PlaybackController.State.PLAYING,
            bufferingMs(),download,bitrate,PlaybackHealth.upstreamWait(stream),stream==null?0:stream.downloadIdleMs,cacheAhead,
            expected<0||dropped==null?-1:Math.max(0,expected-dropped),dropped==null?-1:dropped);
    }

    private void save(){
        if(!ready||snapshot.state==PlaybackController.State.ENDED||duration<=0)return;
        Double time=MPVLib.getPropertyDouble("time-pos");
        if(time!=null&&time>=0)listener.progress((long)(time*1000),duration);
    }

    @Override public PlaybackCapabilities capabilities(){return PlaybackCapabilities.MPV;}
    @Override public boolean setAudioPreset(PlaybackAudioPreset preset){
        return setAudioFilterChain(preset,false,null);
    }
    boolean setAudioFilterChain(PlaybackAudioPreset preset,boolean loudnessNormalization,int[] eqGains){
        if(closed||!initialized)return false;
        try{
            String chain=PlaybackAudioPreset.buildMpvFilterChain(preset,loudnessNormalization,eqGains);
            MPVLib.setPropertyString("af",chain);
            return true;
        }catch(RuntimeException error){
            return false;
        }
    }
    boolean seekSubtitleLine(int delta){
        if(closed||!initialized||delta==0)return false;
        try{
            MPVLib.command(new String[]{"no-osd","sub-seek",Integer.toString(delta>0?1:-1)});
            refreshPausedFrame();
            return true;
        }catch(RuntimeException error){
            return false;
        }
    }
    boolean frameStep(boolean forward){
        if(closed||!initialized)return false;
        try{
            MPVLib.command(new String[]{"no-osd",forward?"frame-step":"frame-back-step"});
            return true;
        }catch(RuntimeException error){
            return false;
        }
    }
    boolean setAbLoop(long aMs,long bMs){
        if(closed||!initialized)return false;
        try{
            MPVLib.setPropertyString("ab-loop-a",aMs>=0?Double.toString(aMs/1000.0):"no");
            MPVLib.setPropertyString("ab-loop-b",bMs>=0?Double.toString(bMs/1000.0):"no");
            return true;
        }catch(RuntimeException error){
            return false;
        }
    }
    boolean setPicturePreset(PlaybackPicturePreset preset){
        if(closed||!initialized||preset==null)return false;
        try{
            MPVLib.setPropertyDouble("brightness",(double)preset.brightness);
            MPVLib.setPropertyDouble("contrast",(double)preset.contrast);
            MPVLib.setPropertyDouble("gamma",(double)preset.gamma);
            MPVLib.setPropertyDouble("saturation",(double)preset.saturation);
            refreshPausedFrame();
            return true;
        }catch(RuntimeException error){
            return false;
        }
    }
    boolean setAspectMode(PlaybackPicturePreset.AspectMode mode){
        if(closed||!initialized||mode==null)return false;
        try{
            MPVLib.setPropertyString("video-aspect-override",mode.mpvAspect);
            MPVLib.setPropertyDouble("panscan",mode.mpvPanscan);
            refreshPausedFrame();
            return true;
        }catch(RuntimeException error){
            return false;
        }
    }
    boolean setHdrToSdr(boolean enabled){
        if(closed||!initialized)return false;
        try{
            MPVLib.setPropertyString("tone-mapping",enabled?"hable":"auto");
            MPVLib.setPropertyString("target-peak",enabled?"203":"auto");
            refreshPausedFrame();
            return true;
        }catch(RuntimeException error){
            return false;
        }
    }
    DeviceCapabilityProfile.VideoInfo videoInfo(){
        if(closed||!initialized)return null;
        try{
            String codec=MPVLib.getPropertyString("video-codec");
            Integer h=MPVLib.getPropertyInt("video-params/h");
            if(h==null||h<=0)h=MPVLib.getPropertyInt("height");
            if(codec==null||h==null||h<=0)return null;
            DeviceCapabilityProfile.VideoInfo info=new DeviceCapabilityProfile.VideoInfo(codec,h);
            return info.valid()?info:null;
        }catch(RuntimeException ignored){
            return null;
        }
    }
    @Override public float playbackRate(){
        if(closed||!initialized)return 1f;
        Double speed=MPVLib.getPropertyDouble("speed");
        return speed==null||speed<=0?1f:speed.floatValue();
    }
    @Override public boolean setPlaybackRate(float rate){
        if(closed||!ready||Float.isNaN(rate)||Float.isInfinite(rate)||rate<0.5f||rate>2f)return false;
        try{
            MPVLib.setPropertyDouble("speed",(double)rate);
            Double actual=MPVLib.getPropertyDouble("speed");
            return actual!=null&&Math.abs(actual-rate)<0.02;
        }catch(RuntimeException error){
            return false;
        }
    }
    @Override public long audioDelay(){
        if(closed||!initialized)return 0;
        Double delaySec=MPVLib.getPropertyDouble("audio-delay");
        return delaySec==null?0:Math.round(delaySec*1_000_000.0);
    }
    @Override public boolean setAudioDelay(long delayMicros){
        if(closed||!ready)return false;
        try{
            double seconds=delayMicros/1_000_000.0;
            MPVLib.setPropertyDouble("audio-delay",seconds);
            Double actual=MPVLib.getPropertyDouble("audio-delay");
            return actual!=null&&Math.abs(actual-seconds)<0.005;
        }catch(RuntimeException error){
            return false;
        }
    }
    @Override public PlaybackController.Snapshot snapshot(){return snapshot;}
    @Override public void reconnect(){activity.reopenMpv(this);}
    @Override public void toggle(){setPaused(!wantPaused);}
    @Override public void setPaused(boolean paused){
        if(closed||wantPaused==paused)return;
        wantPaused=paused;
        if(initialized)MPVLib.setPropertyBoolean("pause",paused);
        if(!paused&&snapshot.state==PlaybackController.State.ENDED){
            seekNative(0);
            health.reset();
            ui.removeCallbacks(tick);
            ui.post(tick);
        }
    }
    @Override public boolean paused(){return wantPaused;}
    private boolean seekableNative(){return Boolean.TRUE.equals(MPVLib.getPropertyBoolean("seekable"));}
    @Override public boolean seekable(){return ready&&seekableNative();}
    private void seekNative(long target){
        MPVLib.command(new String[]{"no-osd","seek",Double.toString(target/1000.0),"absolute+exact"});
    }
    @Override public boolean seekTo(long target){
        if(!seekable())return false;
        health.reset();
        seekNative(Math.max(0,Math.min(target,duration-1000)));
        if(snapshot.state==PlaybackController.State.ENDED){
            ui.removeCallbacks(tick);
            ui.post(tick);
        }
        return true;
    }
    @Override public List<PlaybackChapter> chapters(){
        if(closed||!ready)return Collections.emptyList();
        Integer count=MPVLib.getPropertyInt("chapter-list/count");
        if(count==null||count<=0)return Collections.emptyList();
        List<PlaybackChapter> entries=new ArrayList<>();
        for(int index=0;index<count;index++){
            String path="chapter-list/"+index+"/";
            Double seconds=MPVLib.getPropertyDouble(path+"time");
            if(seconds==null||!(seconds>=0&&seconds<duration/1000.0))continue;
            long start=Math.round(seconds*1000);
            if(start<duration)entries.add(new PlaybackChapter(start,MPVLib.getPropertyString(path+"title")));
        }
        return entries;
    }
    @Override public long estimatedBufferAheadMs(){return cacheAhead;}
    @Override public long bufferingMs(){return SystemClock.elapsedRealtime()-waitingSince;}
    @Override public StreamMetrics.Snapshot streamSnapshot(){return metrics==null?null:metrics.snapshot();}
    @Override public double measuredMbps(){return observedMbps;}
    @Override public PlaybackHealth.Cause health(){return health.cause();}
    @Override public String streamDiagnostics(){
        String decoder=ready?MPVLib.getPropertyString("hwdec-current"):null;
        Integer drops=ready?MPVLib.getPropertyInt("frame-drop-count"):null;
        StreamMetrics.Snapshot stream=streamSnapshot();
        return "mpv · "+(variant.isEmpty()?"原文件":"云端 HLS")
            +"\n实际硬解路径 · "+(decoder==null?"未知":decoder)
            +"\n卡顿判断 · "+health().label
            +"\n缓冲估计 "+String.format(java.util.Locale.ROOT,"%.1f 秒",cacheAhead/1000.0)
            +" · 视频丢帧 "+(drops==null?"未知":drops)
            +(stream==null?"\n尚无取流统计。":String.format(java.util.Locale.ROOT,
                "\n近 5 秒下载速度 %.2f Mb/s · 向播放器转发 %.2f Mb/s\n上游当前最长等待 %d ms",
                stream.downloadMbps(),stream.recentMbps(),PlaybackHealth.upstreamWait(stream)));
    }

    void chooseAudio(){
        if(!ready)return;
        Integer count=MPVLib.getPropertyInt("track-list/count");
        String active=MPVLib.getPropertyString("aid");
        List<String> labels=new ArrayList<>();
        List<Integer> ids=new ArrayList<>();
        int selected=0;
        for(int index=0;count!=null&&index<count;index++){
            String track="track-list/"+index+"/";
            if(!"audio".equals(MPVLib.getPropertyString(track+"type")))continue;
            Integer id=MPVLib.getPropertyInt(track+"id");
            if(id==null)continue;
            String language=MPVLib.getPropertyString(track+"lang");
            String title=MPVLib.getPropertyString(track+"title");
            String codec=MPVLib.getPropertyString(track+"codec");
            labels.add("音轨 "+id+(language==null?"":" · "+language)+(title==null?"":" · "+title)+(codec==null?"":" · "+codec));
            ids.add(id);
            if(id.toString().equals(active))selected=ids.size()-1;
        }
        if(ids.isEmpty()){
            notice("此资源没有可选音轨。");
            return;
        }
        RemoteUi.showList(RemoteUi.dialog(activity).setTitle("音轨")
            .setItems(labels.toArray(new String[0]),(dialog,index)->{
                if(!closed&&initialized)selectAudio(ids.get(index),true);
            })
            .setNegativeButton("返回",null),selected);
    }

    void choose(int slot){
        if(!ready)return;
        List<String> labels=new ArrayList<>(); List<Integer> ids=new ArrayList<>();
        labels.add("关闭");ids.add(-1);
        Integer count=MPVLib.getPropertyInt("track-list/count");
        String active=MPVLib.getPropertyString(properties[slot]);
        int selected=0;
        for(int n=0;count!=null&&n<count;n++){
            String prefix="track-list/"+n+"/";
            if(!"sub".equals(MPVLib.getPropertyString(prefix+"type")))continue;
            Integer id=MPVLib.getPropertyInt(prefix+"id");
            if(id==null)continue;
            boolean ext=Boolean.TRUE.equals(MPVLib.getPropertyBoolean(prefix+"external"));
            String title=MPVLib.getPropertyString(prefix+"title"),lang=MPVLib.getPropertyString(prefix+"lang");
            labels.add((ext?"外挂 ":"内嵌 ")+id+(lang==null?"":" · "+lang)+(title==null?"":" · "+title));
            ids.add(id);
            if(id.toString().equals(active))selected=ids.size()-1;
        }
        labels.add("选择同目录外挂字幕");
        RemoteUi.showList(RemoteUi.dialog(activity).setTitle(slot==0?"选择主字幕":"选择副字幕")
            .setItems(labels.toArray(new String[0]),(dialog,index)->{
                if(index==ids.size())listSidecars(slot);
                else select(slot,ids.get(index),true);
            }).setNegativeButton("返回",null),selected);
    }
    private static Slot subtitleSlot(int slot){return slot==0?Slot.PRIMARY:Slot.SECONDARY;}

    private List<Track> nativeTracks(String type){
        List<Track> tracks=new ArrayList<>();
        Integer count=MPVLib.getPropertyInt("track-list/count");
        for(int index=0;count!=null&&index<count;index++){
            String path="track-list/"+index+"/";
            if(!type.equals(MPVLib.getPropertyString(path+"type")))continue;
            Integer id=MPVLib.getPropertyInt(path+"id");
            if(id==null)continue;
            String key="";
            if("sub".equals(type))for(Map.Entry<String,Integer> sidecar:externalTracks.entrySet()){
                if(id.equals(sidecar.getValue())){key=sidecar.getKey();break;}
            }
            tracks.add(new Track(id,MPVLib.getPropertyString(path+"lang"),MPVLib.getPropertyString(path+"title"),key));
        }
        return tracks;
    }

    private void rememberTrack(Slot slot,int id){
        if(id==-1){trackPreferences.remember(slot,PlaybackTracks.OFF);return;}
        for(Track track:nativeTracks(slot==Slot.AUDIO?"audio":"sub"))if(track.id==id){
            trackPreferences.remember(slot,track);
            return;
        }
    }

    private void selectAudio(int id,boolean manual){
        MPVLib.setPropertyString("aid",id<0?"no":Integer.toString(id));
        if(manual)rememberTrack(Slot.AUDIO,id);
    }

    private void restoreAudio(){
        List<PlaybackTracks.Preference> choices=trackPreferences.choices(Slot.AUDIO);
        if(choices.isEmpty())return;
        Track selected=PlaybackTracks.choose(choices,nativeTracks("audio"),false,-1,"");
        if(selected!=null)selectAudio(selected.id,false);
        trackPreferences.reportChoice(Slot.AUDIO,choices,selected);
    }

    private int selectedSubtitle(int slot){
        String value=MPVLib.getPropertyString(properties[slot]);
        if(value==null||"no".equals(value)||"auto".equals(value))return -1;
        try{return Integer.parseInt(value);}catch(NumberFormatException unavailable){return -1;}
    }

    String secondaryToggleLabel(){
        if(!ready)return "";
        if(selectedSubtitle(1)>0)return "隐藏副字幕";
        return hiddenSecondary>0?"恢复副字幕":"";
    }

    void toggleSecondary(){
        if(closed||!ready)return;
        int active=selectedSubtitle(1);
        if(active>0){hiddenSecondary=active;select(1,-1,false);}
        else if(hiddenSecondary>0)select(1,hiddenSecondary,false);
    }

    private void select(int slot,int id,boolean manual){
        if(closed)return;
        selectionEpoch[slot]++;
        if(id>0 && id==selectedSubtitle(1-slot)){
            notice("这条轨道已用于另一条字幕。");return;
        }
        MPVLib.command(new String[]{"set",properties[slot],id<0?"no":Integer.toString(id)});
        if(manual){
            if(slot==1)hiddenSecondary=-1;
            rememberTrack(subtitleSlot(slot),id);
        }
        refreshPausedFrame();
    }

    private static String subtitleDelayProperty(boolean secondary){return secondary?"secondary-sub-delay":"sub-delay";}

    @Override public boolean setSubtitleDelay(boolean secondary,int delayMs){
        if(closed||!ready)return false;
        String property=subtitleDelayProperty(secondary);
        double seconds=delayMs/1000.0;
        MPVLib.setPropertyDouble(property,seconds);
        Double actual=MPVLib.getPropertyDouble(property);
        if(actual==null||Math.abs(actual-seconds)>0.001)return false;
        refreshPausedFrame();
        return true;
    }

    boolean setSubtitleAppearance(SubtitleAppearance.Setting setting,int value){
        if(closed||!ready)return false;
        double target=setting.nativeValue(value);
        MPVLib.setPropertyDouble(setting.property,target);
        Double actual=MPVLib.getPropertyDouble(setting.property);
        if(actual==null||Math.abs(actual-target)>.001)return false;
        subtitleAppearance.save(setting,value);
        refreshPausedFrame();
        return true;
    }

    boolean preserveAssStyle(boolean preserve){
        if(closed||!ready)return false;
        String primary="sub-ass-override",secondary="secondary-sub-ass-override";
        String oldPrimary=MPVLib.getPropertyString(primary),oldSecondary=MPVLib.getPropertyString(secondary);
        if(oldPrimary==null||oldSecondary==null)return false;
        String nextPrimary=preserve?"no":"scale",nextSecondary=preserve?"no":"strip";
        MPVLib.setPropertyString(primary,nextPrimary);
        MPVLib.setPropertyString(secondary,nextSecondary);
        if(!nextPrimary.equals(MPVLib.getPropertyString(primary))||!nextSecondary.equals(MPVLib.getPropertyString(secondary))){
            MPVLib.setPropertyString(primary,oldPrimary);
            MPVLib.setPropertyString(secondary,oldSecondary);
            return false;
        }
        subtitleAppearance.setPreserveAss(preserve);
        refreshPausedFrame();
        return true;
    }

    boolean setSubtitleTextColor(SubtitleAppearance.TextColor color){
        if(closed||!ready||color==null)return false;
        try{
            MPVLib.setPropertyString("sub-color",color.mpvValue);
            subtitleAppearance.setTextColor(color);
            refreshPausedFrame();
            return true;
        }catch(RuntimeException error){
            return false;
        }
    }

    boolean setSubtitleBorderStyle(SubtitleAppearance.BorderStyle border){
        if(closed||!ready||border==null)return false;
        try{
            MPVLib.setPropertyDouble("sub-border-size",border.mpvValue);
            subtitleAppearance.setBorderStyle(border);
            refreshPausedFrame();
            return true;
        }catch(RuntimeException error){
            return false;
        }
    }

    boolean setSubtitleBackgroundStyle(SubtitleAppearance.BackgroundStyle background){
        if(closed||!ready||background==null)return false;
        try{
            MPVLib.setPropertyString("sub-back-color",background.mpvValue);
            subtitleAppearance.setBackgroundStyle(background);
            refreshPausedFrame();
            return true;
        }catch(RuntimeException error){
            return false;
        }
    }

    private void refreshPausedFrame(){
        // On API 22 a paused Surface can retain its previous subtitle layer until a new frame.
        if(Boolean.TRUE.equals(MPVLib.getPropertyBoolean("pause"))
            &&Boolean.TRUE.equals(MPVLib.getPropertyBoolean("seekable"))){
            MPVLib.command(new String[]{"no-osd","seek","0","relative+exact"});
        }
    }

    private void restoreSubtitle(int slot){
        if(slot>=properties.length||closed)return;
        Slot preferenceSlot=subtitleSlot(slot);
        if(selectionEpoch[slot]>0){restoreSubtitle(slot+1);return;}
        List<PlaybackTracks.Preference> choices=trackPreferences.choices(preferenceSlot);
        if(slot==1&&choices.isEmpty())return;
        List<Track> tracks=choices.isEmpty()?new ArrayList<>():nativeTracks("sub");
        int other=selectedSubtitle(1-slot);
        String otherKey="";
        for(Track track:tracks)if(track.id==other){otherKey=track.fileKey;break;}
        Track selected=PlaybackTracks.choose(choices,tracks,true,other,otherKey);
        if(selected!=null&&selected!=PlaybackTracks.READ_SIDECARS){
            select(slot,selected.id,false);
            trackPreferences.reportChoice(preferenceSlot,choices,selected);
            restoreSubtitle(slot+1);
            return;
        }
        if(slot==1&&selected==null){trackPreferences.showFallback(preferenceSlot);return;}
        String excludeFile=otherKey;
        worker.execute(()->{
            try{
                MediaSources sources=new MediaSources(activity).withScope(scope);
                List<MediaSources.Entry> files=SubtitleFiles.list(sources,file);
                String videoName=Json.text(file,"name");
                if(!choices.isEmpty())SubtitleFiles.addTracks(tracks,videoName,files);
                Track preferred=PlaybackTracks.choose(choices,tracks,false,other,excludeFile);
                MediaSources.Entry match=preferred!=null?SubtitleFiles.byKey(files,preferred.fileKey)
                    : slot==0?SubtitleFiles.automatic(videoName,files):null;
                ui.post(()->{
                    if(closed)return;
                    if(selectionEpoch[slot]==0){
                        trackPreferences.reportChoice(preferenceSlot,choices,preferred);
                        if(match!=null){load(slot,match,false,()->restoreSubtitle(slot+1));return;}
                        if(preferred!=null)select(slot,preferred.id,false);
                    }
                    restoreSubtitle(slot+1);
                });
            }catch(Exception failure){
                ui.post(()->{
                    if(closed)return;
                    if(selectionEpoch[slot]==0&&!choices.isEmpty()){
                        Track fallback=PlaybackTracks.choose(choices,nativeTracks("sub"),false,selectedSubtitle(1-slot),excludeFile);
                        if(fallback!=null)select(slot,fallback.id,false);
                        trackPreferences.showFallback(preferenceSlot);
                    }
                    restoreSubtitle(slot+1);
                });
            }
        });
    }

    private void listSidecars(int slot){
        if(closed)return;
        worker.execute(()->{
            try{
                List<MediaSources.Entry> files=SubtitleFiles.list(new MediaSources(activity).withScope(scope),file);
                ui.post(()->{
                    if(closed)return;
                    if(files.isEmpty()){notice("同目录没有可用字幕。");return;}
                    String[] labels=new String[files.size()];
                    for(int i=0;i<labels.length;i++)labels[i]=files.get(i).name;
                    RemoteUi.showList(RemoteUi.dialog(activity).setTitle(slot==0?"主字幕 · 同目录":"副字幕 · 同目录")
                        .setItems(labels,(d,index)->load(slot,files.get(index),true,()->{})).setNegativeButton("返回",null),0);
                });
            }catch(Exception e){notice("无法读取字幕目录。");}
        });
    }
    private final int[] selectionEpoch=new int[2];
    private void load(int slot,MediaSources.Entry entry,boolean manual,Runnable finished){
        if(closed)return;
        int epoch=++selectionEpoch[slot];
        Integer known=externalTracks.get(entry.key());
        if(known!=null){select(slot,known,manual);finished.run();return;}
        worker.execute(()->{
            try{
                File copy=SubtitleFiles.fetch(activity,new MediaSources(activity).withScope(scope),entry,scope);
                ui.post(()->{
                    if(closed||selectionEpoch[slot]!=epoch){copy.delete();finished.run();return;}
                    copies.add(copy);
                    String other=MPVLib.getPropertyString(properties[1-slot]);
                    MPVLib.command(new String[]{"sub-add",copy.getAbsolutePath(),"auto",entry.name});
                    if(other!=null)MPVLib.command(new String[]{"set",properties[1-slot],other});
                    Integer count=MPVLib.getPropertyInt("track-list/count");
                    for(int i=0;count!=null&&i<count;i++){
                        String prefix="track-list/"+i+"/";
                        if(copy.getAbsolutePath().equals(MPVLib.getPropertyString(prefix+"external-filename"))){
                            Integer id=MPVLib.getPropertyInt(prefix+"id");
                            if(id!=null){externalTracks.put(entry.key(),id);select(slot,id,manual);finished.run();return;}
                        }
                    }
                    notice("无法加载所选字幕。");
                    finished.run();
                });
            }catch(Exception failure){
                notice("无法读取所选字幕。");
                ui.post(finished);
            }
        });
    }

    private void attachVideo(){
        MPVLib.attachSurface(surface.getSurface());
        attached=true;
        option("force-window","yes");
        MPVLib.setPropertyString("vo","gpu");
        android.graphics.Rect frame=surface.getSurfaceFrame();
        if(frame.width()>0 && frame.height()>0)
            MPVLib.setPropertyString("android-surface-size",frame.width()+"x"+frame.height());
    }

    @Override public void surfaceCreated(SurfaceHolder holder){
        surface=holder;
        if(initialized && !closed && !attached)attachVideo();
        else startIfReady();
    }
    @Override public void surfaceChanged(SurfaceHolder h,int format,int width,int height){
        if(attached)MPVLib.setPropertyString("android-surface-size",width+"x"+height);
    }
    @Override public void surfaceDestroyed(SurfaceHolder holder){
        if(attached){
            MPVLib.setPropertyString("vo","null");
            MPVLib.setOptionString("force-window","no");
            MPVLib.detachSurface();
            attached=false;
        }
        surface=null;
    }
    @Override public void close(){
        if(closed)return;
        closed=true;
        ui.removeCallbacks(tick);
        save();
        video.getHolder().removeCallback(this);
        scope.close();
        if(created){
            if(attached){MPVLib.detachSurface();attached=false;}
            MPVLib.destroy();
            initialized=false;
            created=false;
        }
        worker.shutdownNow();
        for(File copy:copies)copy.delete();
    }
}
