package io.mycinema.tv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.SystemClock;
import android.text.TextUtils;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.SurfaceView;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONObject;
import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.interfaces.IMedia;
import org.videolan.libvlc.util.VLCVideoLayout;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Shared remote-first controls for the TV playback engines. */
public final class PlayerActivity extends Activity {
    private static final int FULLSCREEN_LAYOUT=View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        |View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        |View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
    private static final String AUTO_NEXT="autoNextEpisode";
    private static final String AUDIO_PRESET="audioPreset";
    private static final String AUDIO_LOUDNESS="audioLoudnessNorm";
    private static final String AUDIO_EQ="audioEqBands";
    private static final int NEXT_EPISODE_SECONDS=8;
    static final String OPEN_PANEL="openPlaybackPanel", OPEN_AUDIO="audio", OPEN_SUBTITLES="subtitles", OPEN_SECONDARY="secondary";
    private String pendingPanel="";
    private boolean returnPaused,centerCaptured,draggingTimeline,cloudSaveFailed,active,audioChainApplied;
    private long abLoopA=-1,abLoopB=-1;
    private Button toggle,audioButton,subtitleButton,episodeButton,qualityButton,skipSegment;
    private MediaCatalog catalog;
    private JSONObject file;
    private PlaybackController controller;
    private PlaybackSession session;
    private MpvPlayback mpv;
    private SurfaceView mpvVideo;
    private boolean mpvMode;
    private Boolean engineOverride;
    private PlaybackTrackPreferences trackPreferences;
    private SubtitleTiming subtitleTiming;
    private SubtitleAppearance subtitleAppearance;
    private PlaybackSegments segments;
    private PlaybackBookmarks bookmarks;
    private DeviceCapabilityProfile capabilityProfile;
    private boolean profileRecorded,sessionObservedStutter;
    private long sessionPlayingSince,sessionPlayedMs;
    private String observedCodec="";
    private int observedHeight;
    private EnumMap<PlaybackSegments.Kind,PlaybackSegments.Range> chapterSegments;
    private boolean chaptersScanned;
    private PrecomputeStore precomputeStore;
    private volatile PrecomputeStore.Entry precomputeEntry;
    private LinearLayout seekPreviewCard;
    private android.widget.ImageView seekPreviewImage;
    private TextView seekPreviewTime;
    private android.graphics.Bitmap seekPreviewBitmap;
    private long seekPreviewCueStart=-1;
    private SleepTimerPolicy.Mode sleepMode=SleepTimerPolicy.Mode.OFF;
    private long sleepDeadline;
    private PlaybackSegments.Kind offeredSegment;
    private long segmentSeekAt;
    private long cloudBitrate;
    private VLCVideoLayout video;
    private TextView title,sourceLine,status,seekFeedback,playbackTime,timeRemaining,bufferHeading,bufferDetails;
    private SeekBar timeline;
    private FrameLayout videoHost,overlay;
    private boolean controlsOpen;
    private LinearLayout controls,trouble;
    private View recoveryPanel;
    private DetailPlayback detail;
    private DetailPlayback.Resource currentResource;
    private long resume,previewAt=-1,lastMeter;
    private double liveMbps;
    private String cloudVariant="";
    private CloudPlaybackProgress cloudProgress;
    private PlaybackController.State previousState;
    private int focusBeforeHide;
    private NetworkScope qualityScope;
    private AlertDialog nextEpisodeDialog;
    private Runnable nextEpisodeTick;
    private final ExecutorService qualityWorker=Executors.newSingleThreadExecutor();
    private List<QuarkCloudVersions.Version> cachedVersions;
    private long versionsAt;
    private final android.os.Handler remote=new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable hideControls=()->{
        if(session!=null&&!draggingTimeline&&previewAt<0&&session.snapshot().state==PlaybackController.State.PLAYING
                &&hasWindowFocus())setOverlay(false);
    };
    private final Runnable commitPreview=()->{
        if(previewAt<0)return;
        long target=previewAt;previewAt=-1;
        hideSeekPreview();
        if(session!=null&&!session.seekTo(target))showHint("当前无法定位");
        scheduleHide();
    };

    @Override public void onCreate(Bundle state){
        super.onCreate(state);UiMotion.activityWindow(this);
        String requested=state==null?getIntent().getStringExtra(OPEN_PANEL):state.getString(OPEN_PANEL);
        if(OPEN_AUDIO.equals(requested)||OPEN_SUBTITLES.equals(requested)||OPEN_SECONDARY.equals(requested))pendingPanel=requested;
        if(state!=null&&state.containsKey("engineOverride"))engineOverride=state.getBoolean("engineOverride");
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN|WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getDecorView().setSystemUiVisibility(FULLSCREEN_LAYOUT);
        catalog=new MediaCatalog(this);
        capabilityProfile=new DeviceCapabilityProfile(this);
        precomputeStore=new PrecomputeStore(this);
        String key=state==null?getIntent().getStringExtra("mediaKey"):state.getString("mediaKey");
        String selector=state==null?getIntent().getStringExtra("cloudVariant"):state.getString("cloudVariant");
        if(!validSelector(selector)||key==null){finish();return;}
        buildPlayer();
        if(!openMedia(key,selector==null?"":selector,-1,false,state==null?0:state.getLong("cloudBitrate"))){finish();return;}
        returnPaused=state!=null&&state.getBoolean("paused");
        toggle.requestFocus();
    }

    private static boolean validSelector(String selector){
        return selector==null||selector.isEmpty()||selector.length()<=256&&selector.matches(
            "(low|normal|high|super|2k|4k)\\|[0-9]{1,5}\\|[0-9]{1,5}\\|[A-Za-z0-9_ .\\-一-龥]+\\|[A-Za-z0-9_ .\\-一-龥]+\\|[0-9]{1,2}\\|HLS");
    }

    private boolean openMedia(String key,String selector,long carry,boolean paused,long variantBitrate){
        JSONObject next=catalog.get(key);
        if(next==null){subtitleNotice("此作品的播放资源已不可用。");return false;}
        if(!selector.isEmpty()&&cloudProgress==null){
            try{cloudProgress=new CloudPlaybackProgress(this);}
            catch(Exception failure){subtitleNotice("无法保存云端播放进度，请检查存储空间。");return false;}
        }
        closeSession();
        if(qualityScope!=null){qualityScope.close();qualityScope=null;}
        boolean sameFile=file!=null&&key.equals(Json.text(file,"key"));
        if(!sameFile)cachedVersions=null;
        remote.removeCallbacks(commitPreview);
        previewAt=-1;previousState=null;lastMeter=0;liveMbps=0;
        precomputeEntry=null;hideSeekPreview();
        file=next;cloudVariant=selector;cloudBitrate=variantBitrate;
        subtitleTiming=new SubtitleTiming(this,key,selector);
        subtitleAppearance=new SubtitleAppearance(this,key,selector);
        segments=new PlaybackSegments(this,key,selector);
        bookmarks=new PlaybackBookmarks(this,key,selector);
        if(!selector.isEmpty()){
            Json.put(file,"_cloudVariant",selector);
            if(variantBitrate>0)Json.put(file,"_cloudBitrate",variantBitrate);
        }
        resume=carry>=0?carry:storedPosition();
        loadContext(key);
        loadPrecomputeAsync(key);
        mpvMode=engineOverride!=null?engineOverride:trackPreferences.wantsSecondary();
        if(active)startSession(paused);
        return true;
    }

    private void closeSession(){
        flushCapabilityObservation(false);
        dismissNextEpisode();
        updateSkipButton(null,false);
        segmentSeekAt=0;
        chapterSegments=null;
        chaptersScanned=false;
        profileRecorded=false;
        sessionObservedStutter=false;
        sessionPlayingSince=0;
        sessionPlayedMs=0;
        observedCodec="";
        observedHeight=0;
        videoInfoProbeAt=0;
        audioChainApplied=false;
        abLoopA=-1;
        abLoopB=-1;
        if(session!=null)session.close();
        session=null;
        controller=null;
        mpv=null;
    }

    private void startSession(boolean paused){
        String key=Json.text(file,"key");
        String variant=cloudVariant;
        PlaybackController.Listener listener=new PlaybackController.Listener(){
            public void changed(PlaybackController.Snapshot snapshot){render(snapshot);}
            public void progress(long position,long duration){
                resume=position;
                if(variant.isEmpty())catalog.progress(key,position,duration);
                else try{cloudProgress.save(key,variant,position,duration);cloudSaveFailed=false;}
                catch(Exception failure){
                    if(!cloudSaveFailed)subtitleNotice("云端进度未能保存，请检查存储空间。");
                    cloudSaveFailed=true;
                }
            }
        };
        android.content.SharedPreferences settings=getPreferences(0);
        View surface=mpvMode?mpvVideo:video;
        if(surface.getParent()!=videoHost){
            // Older Android versions can keep the last buffer of a hidden SurfaceView.
            videoHost.removeAllViews();
            videoHost.addView(surface,new FrameLayout.LayoutParams(-1,-1));
        }
        if(mpvMode){
            mpv=new MpvPlayback(this,file,mpvVideo,resume,paused,settings.getBoolean("software",false),
                trackPreferences,subtitleTiming,subtitleAppearance,listener);
            session=mpv;
            render(session.snapshot());
            mpv.start();
            return;
        }
        MediaPlayer.ScaleType mode;
        try{mode=MediaPlayer.ScaleType.valueOf(settings.getString("display","SURFACE_BEST_FIT"));}
        catch(IllegalArgumentException invalid){mode=MediaPlayer.ScaleType.SURFACE_BEST_FIT;}
        controller=new PlaybackController(this,file,listener);
        session=controller;
        controller.configure(settings.getBoolean("software",false),mode);
        controller.configureTracks(trackPreferences,subtitleTiming);
        controller.start(video,resume,paused);
    }

    private long storedPosition(){
        String key=Json.text(file,"key");
        return cloudVariant.isEmpty()?catalog.position(key):cloudProgress.position(key,cloudVariant);
    }

    private void loadContext(String key){
        detail=null;currentResource=null;
        String series="",episodeKey="file/"+key;
        JSONObject info=file.optJSONObject("info");
        String name=Json.text(info,"title"),episode="";
        if(info!=null&&info.optBoolean("episodeKnown"))
            episode=(info.optBoolean("seasonKnown")?seasonLabel(info.optInt("season"))+"  /  ":"")+"第 "+info.optInt("episode")+" 集";
        String film=Json.text(file,"filmId");
        if(!film.isEmpty())try(Library library=new Library(this)){
            Library.Item item=library.get(film);
            name=item.seriesTitle().isEmpty()?item.title():item.seriesTitle();
            detail=new DetailPlayback(item,catalog.forFilm(film));
            for(DetailPlayback.Resource candidate:detail.files)if(candidate.key.equals(key))currentResource=candidate;
            DetailPlayback.Episode selected=detail.episode(currentResource);
            if(selected!=null)episode=selected.label(true).replace(" · ","  /  ");
            if("tv".equals(Json.text(item.film,"mediaType"))){
                String group=item.seriesKey();
                series=group.matches("tmdb:tv:[0-9]+")?group:"work/"+item.id();
                if(selected!=null&&selected.season>=0)episodeKey=series+"/"+selected.key();
            }
        }catch(IllegalArgumentException removed){/* The source can play without a current collection record. */}
        trackPreferences=new PlaybackTrackPreferences(this,series,episodeKey,this::subtitleNotice);
        title.setText(name.isEmpty()?Json.text(file,"name"):name);
        String route=!cloudVariant.isEmpty()?"夸克云端 HLS":isQuark()?"夸克原画":"WebDAV";
        sourceLine.setText(episode.isEmpty()?route:episode+"   •   "+route);
        episodeButton.setVisibility(detail==null||detail.episodes.isEmpty()?View.GONE:View.VISIBLE);
        qualityButton.setVisibility(isQuark()||detail!=null&&detail.files.size()>1?View.VISIBLE:View.GONE);
    }

    private boolean isQuark(){return "quark".equals(Json.text(file,"source"));}
    private static String seasonLabel(int season){return season==0?"特别篇":"第 "+season+" 季";}

    private void buildPlayer(){
        FrameLayout root=new FrameLayout(this);
        root.setBackgroundColor(0xff000000);
        videoHost=new FrameLayout(this);
        root.addView(videoHost,new FrameLayout.LayoutParams(-1,-1));
        video=new VLCVideoLayout(this);
        video.setOnClickListener(view->showControls());
        video.setContentDescription("显示播放控制");
        video.setFocusable(false);
        mpvVideo=new SurfaceView(this);
        mpvVideo.setOnClickListener(view->showControls());
        mpvVideo.setFocusable(false);
        overlay=new FrameLayout(this);
        overlay.setId(R.id.player_overlay);
        controlsOpen=true;
        root.addView(overlay,new FrameLayout.LayoutParams(-1,-1));
        int side=getResources().getConfiguration().screenWidthDp<760?24:48;

        LinearLayout heading=column();
        heading.setPadding(dp(side),dp(26),dp(side),dp(30));
        heading.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{0xe6000000,0x8f000000,0x00000000}));
        title=label(32,0xfff6f7fa);
        title.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        title.setMaxLines(1);title.setEllipsize(TextUtils.TruncateAt.END);
        sourceLine=label(16,0xffc5cbd6);
        heading.addView(title);heading.addView(sourceLine);
        overlay.addView(heading,new FrameLayout.LayoutParams(-1,-2,Gravity.TOP));

        View fade=new View(this);
        fade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x00000000,0x88000000,0xef0b0e14}));
        overlay.addView(fade,new FrameLayout.LayoutParams(-1,dp(210),Gravity.BOTTOM));
        controls=column();
        controls.setPadding(dp(14),dp(4),dp(14),dp(10));
        controls.setBackground(CinemaUi.glass(this,false,CinemaUi.PILL_RADIUS));
        LinearLayout playbackDock=column();
        skipSegment=button("",this::skipMarkedSegment);
        skipSegment.setId(R.id.player_skip_segment);
        skipSegment.setNextFocusDownId(R.id.player_timeline);
        skipSegment.setVisibility(View.GONE);
        primary(skipSegment);
        LinearLayout.LayoutParams skipBounds=new LinearLayout.LayoutParams(-2,dp(48));
        skipBounds.gravity=Gravity.END;
        skipBounds.bottomMargin=dp(8);
        playbackDock.addView(skipSegment,skipBounds);
        playbackDock.addView(controls,new LinearLayout.LayoutParams(-1,-2));
        FrameLayout.LayoutParams dock=new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM);
        dock.setMargins(dp(side),0,dp(side),dp(20));overlay.addView(playbackDock,dock);
        timeline=new SeekBar(this,null,0,R.style.CinemaPlayerSeekBar);
        timeline.setId(R.id.player_timeline);timeline.setMax(1000);timeline.setFocusable(true);
        timeline.setContentDescription("时间轴，左右快退快进，长按加速，确认暂停或播放");
        timeline.setPadding(dp(8),0,dp(8),0);
        LayerDrawable layers=new LayerDrawable(new android.graphics.drawable.Drawable[]{
            bar(0x668b98a9),new ClipDrawable(bar(0xff8292a9),Gravity.LEFT,ClipDrawable.HORIZONTAL),
            new ClipDrawable(bar(0xffe7ecf4),Gravity.LEFT,ClipDrawable.HORIZONTAL)});
        layers.setId(0,android.R.id.background);layers.setId(1,android.R.id.secondaryProgress);layers.setId(2,android.R.id.progress);
        timeline.setProgressDrawable(layers);
        timeline.setThumbTintList(ColorStateList.valueOf(0xfff6f7fa));
        timeline.setSplitTrack(false);
        android.graphics.drawable.StateListDrawable focusTrack=new android.graphics.drawable.StateListDrawable();
        GradientDrawable outline=bar(0x10101216);outline.setStroke(dp(2),MainActivity.ACCENT);
        focusTrack.addState(new int[]{android.R.attr.state_focused},outline);
        focusTrack.addState(new int[]{},bar(0x00101216));timeline.setBackground(focusTrack);
        controls.addView(timeline,new LinearLayout.LayoutParams(-1,dp(48)));

        LinearLayout times=row();
        playbackTime=label(16,0xfff6f7fa);playbackTime.setTypeface(Typeface.MONOSPACE);
        timeRemaining=label(15,0xffc5cbd6);timeRemaining.setGravity(Gravity.END);timeRemaining.setTypeface(Typeface.MONOSPACE);
        times.addView(playbackTime,new LinearLayout.LayoutParams(0,-2,1));
        times.addView(timeRemaining,new LinearLayout.LayoutParams(-2,-2));
        controls.addView(times);

        LinearLayout actions=row();
        actions.setGravity(Gravity.CENTER_VERTICAL);actions.setPadding(0,dp(7),0,0);
        toggle=action(actions,"暂停",R.id.player_toggle,this::toggle);primary(toggle);
        episodeButton=action(actions,"选集",R.id.player_episodes,this::episodes);
        qualityButton=action(actions,"画质与版本",R.id.player_quality,this::chooseQuality);
        audioButton=action(actions,"音轨",R.id.player_audio,()->requestPanel(OPEN_AUDIO));
        subtitleButton=action(actions,"字幕",R.id.player_subtitles,()->requestPanel(OPEN_SUBTITLES));
        action(actions,"播放选项",R.id.player_options,this::tracks);
        for(int i=0;i<actions.getChildCount();i++)actions.getChildAt(i).setNextFocusUpId(R.id.player_timeline);
        timeline.setNextFocusDownId(R.id.player_toggle);
        android.widget.HorizontalScrollView rail=new android.widget.HorizontalScrollView(this);
        rail.setHorizontalScrollBarEnabled(false);rail.setFillViewport(true);rail.addView(actions);
        controls.addView(rail);

        LinearLayout buffer=column();
        buffer.setGravity(Gravity.CENTER_HORIZONTAL);
        buffer.setPadding(dp(20),dp(14),dp(20),dp(12));
        buffer.setBackground(CinemaUi.glass(this,true,24));
        bufferHeading=label(23,0xfff6f7fa);bufferHeading.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        bufferHeading.setGravity(Gravity.CENTER);
        bufferDetails=label(15,0xffc5cbd6);bufferDetails.setGravity(Gravity.CENTER);bufferDetails.setMaxWidth(dp(560));
        bufferDetails.setPadding(0,dp(6),0,dp(3));
        buffer.addView(bufferHeading);buffer.addView(bufferDetails);
        trouble=row();trouble.setGravity(Gravity.CENTER);
        action(trouble,"切换画质",R.id.player_recovery_quality,this::chooseQuality);
        action(trouble,"重新连接",R.id.player_reconnect,this::retry);
        buffer.addView(trouble);recoveryPanel=buffer;buffer.setVisibility(View.GONE);
        FrameLayout.LayoutParams center=new FrameLayout.LayoutParams(-2,-2,Gravity.CENTER);
        center.setMargins(dp(side),0,dp(side),dp(42));overlay.addView(buffer,center);

        status=label(15,0xfff3f6fc);status.setVisibility(View.GONE);
        status.setPadding(dp(16),dp(8),dp(16),dp(8));status.setBackground(CinemaUi.glass(this,true,20));
        FrameLayout.LayoutParams notice=new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.END);
        notice.setMargins(dp(side),dp(28),dp(side),0);overlay.addView(status,notice);
        seekFeedback=label(29,0xfff6f7fa);seekFeedback.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        seekFeedback.setGravity(Gravity.CENTER);seekFeedback.setVisibility(View.GONE);
        seekFeedback.setPadding(dp(28),dp(12),dp(28),dp(12));seekFeedback.setBackground(CinemaUi.glass(this,true,24));
        root.addView(seekFeedback,new FrameLayout.LayoutParams(-2,-2,Gravity.CENTER));

        seekPreviewCard=column();
        seekPreviewCard.setGravity(Gravity.CENTER_HORIZONTAL);
        seekPreviewCard.setPadding(dp(8),dp(8),dp(8),dp(6));
        seekPreviewCard.setBackground(CinemaUi.glass(this,true,16));
        seekPreviewCard.setVisibility(View.GONE);
        seekPreviewImage=new android.widget.ImageView(this);
        seekPreviewImage.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        seekPreviewCard.addView(seekPreviewImage,new LinearLayout.LayoutParams(dp(160),dp(90)));
        seekPreviewTime=label(14,0xfff3f6fc);
        seekPreviewTime.setGravity(Gravity.CENTER);
        seekPreviewTime.setPadding(0,dp(4),0,0);
        seekPreviewCard.addView(seekPreviewTime);
        FrameLayout.LayoutParams previewBounds=new FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
        previewBounds.bottomMargin=dp(156);
        root.addView(seekPreviewCard,previewBounds);

        setContentView(root);
        bindTimeline();
    }

    private void primary(Button button){
        CinemaUi.primary(button);
        button.setMinWidth(dp(108));
    }

    private GradientDrawable bar(int color){
        GradientDrawable background=new GradientDrawable();background.setColor(color);background.setCornerRadius(dp(6));
        return background;
    }
    private LinearLayout column(){LinearLayout panel=new LinearLayout(this);panel.setOrientation(LinearLayout.VERTICAL);return panel;}
    private LinearLayout row(){return new LinearLayout(this);}
    private TextView label(int size,int color){TextView text=new TextView(this);text.setTextSize(size);text.setTextColor(color);return text;}
    private Button action(LinearLayout row,String label,int id,Runnable run){
        Button button=button(label,run);button.setId(id);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,dp(48));lp.rightMargin=dp(10);
        row.addView(button,lp);
        return button;
    }

    private void bindTimeline(){
        timeline.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar bar){draggingTimeline=true;remote.removeCallbacks(hideControls);}
            public void onProgressChanged(SeekBar bar,int value,boolean fromUser){
                if(fromUser&&session!=null){
                    long duration=session.snapshot().duration;
                    long target=duration*value/1000;
                    writeTime(target,duration);
                    updateSeekPreview(target,duration);
                }
            }
            public void onStopTrackingTouch(SeekBar bar){
                draggingTimeline=false;
                hideSeekPreview();
                if(session!=null&&!session.seekTo(session.snapshot().duration*bar.getProgress()/1000))showHint("当前无法定位");
                scheduleHide();
            }
        });
        timeline.setOnKeyListener((view,code,event)->{
            if(isSeekKey(code)){handleSeekKey(code,event);return true;}
            if(code==KeyEvent.KEYCODE_DPAD_CENTER||code==KeyEvent.KEYCODE_ENTER){
                if(event.getAction()==KeyEvent.ACTION_DOWN&&event.getRepeatCount()==0){toggle();scheduleHide();}
                return true;
            }
            return false;
        });
    }

    @Override public void onWindowFocusChanged(boolean focus){super.onWindowFocusChanged(focus);if(focus){getWindow().getDecorView().setSystemUiVisibility(FULLSCREEN_LAYOUT);scheduleHide();openPendingPanel();}}
    @Override protected void onStart(){
        super.onStart();active=true;
        if(file!=null)startSession(returnPaused||OPEN_AUDIO.equals(pendingPanel)||OPEN_SUBTITLES.equals(pendingPanel));
        returnPaused=false;
    }

    @Override protected void onSaveInstanceState(Bundle saved){
        super.onSaveInstanceState(saved);
        saved.putString(OPEN_PANEL,pendingPanel);
        if(engineOverride!=null)saved.putBoolean("engineOverride",engineOverride);
        saved.putBoolean("paused",session!=null?session.paused():returnPaused);
        saved.putLong("cloudBitrate",cloudBitrate);
        saved.putString("mediaKey",Json.text(file,"key"));saved.putString("cloudVariant",cloudVariant);
    }

    private void requestPanel(String panel){
        if(session==null)return;
        PlaybackController.State state=session.snapshot().state;
        if(state==PlaybackController.State.ERROR||state==PlaybackController.State.STOPPED||state==PlaybackController.State.ENDED){
            subtitleNotice("媒体就绪后可选择音轨和字幕。");
            return;
        }
        pendingPanel=panel;
        if(state==PlaybackController.State.PLAYING||state==PlaybackController.State.PAUSED)openPendingPanel();
        else subtitleNotice("正在读取媒体轨道…");
    }

    private void openPendingPanel(){
        if(pendingPanel.isEmpty()||session==null||!hasWindowFocus()||isFinishing())return;
        PlaybackController.State current=session.snapshot().state;
        if(current!=PlaybackController.State.PAUSED&&current!=PlaybackController.State.PLAYING)return;
        String panel=pendingPanel;
        pendingPanel="";
        if(OPEN_AUDIO.equals(panel)){
            audioButton.requestFocus();
            selectTracks(true);
        }else if(OPEN_SECONDARY.equals(panel)&&mpv!=null){
            subtitleButton.requestFocus();
            mpv.choose(1);
        }else{
            subtitleButton.requestFocus();
            showSubtitleOptions();
        }
    }

    private void showSubtitleOptions(){
        if(mpv!=null){
            MpvPlayback current=mpv;
            PlaybackCapabilities caps=current.capabilities();
            List<String> labels=new ArrayList<>();
            List<Runnable> actions=new ArrayList<>();
            labels.add("主字幕");actions.add(()->{if(current==mpv)current.choose(0);});
            labels.add("副字幕");actions.add(()->{if(current==mpv)current.choose(1);});
            if(caps.secondarySubtitleQuickToggle){
                String secondaryToggle=current.secondaryToggleLabel();
                if(!secondaryToggle.isEmpty()){
                    labels.add(secondaryToggle);
                    actions.add(()->{if(current==mpv){current.toggleSecondary();showHint(secondaryToggle);}});
                }
            }
            if(caps.subtitleLineSeek){
                labels.add("上一句字幕");actions.add(()->{if(current==mpv&&current.seekSubtitleLine(-1))showHint("已跳至上一句字幕");});
                labels.add("下一句字幕");actions.add(()->{if(current==mpv&&current.seekSubtitleLine(1))showHint("已跳至下一句字幕");});
            }
            labels.add("字幕同步");actions.add(this::showSubtitleTiming);
            labels.add("字幕显示");actions.add(this::showSubtitleAppearance);
            labels.add("字幕和音轨偏好");actions.add(this::showTrackPreferences);
            labels.add("返回常规播放");actions.add(()->switchEngine(false));
            RemoteUi.showList(RemoteUi.dialog(this).setTitle("字幕")
                .setItems(labels.toArray(new String[0]),(dialog,index)->actions.get(index).run())
                .setNegativeButton("返回",null),0);
            return;
        }
        RemoteUi.showList(RemoteUi.dialog(this).setTitle("字幕")
            .setItems(new String[]{"选择内嵌字幕","选择同目录外挂字幕","副字幕","字幕和音轨偏好","字幕同步"},(dialog,index)->{
                if(index==0)selectTracks(false);
                if(index==1)chooseExternalSubtitle();
                if(index==2)switchEngine(true);
                if(index==3)showTrackPreferences();
                if(index==4)showSubtitleTiming();
            }).setNegativeButton("返回",null),0);
    }

    private void showTrackPreferences(){
        if(!trackPreferences.hasSeries()){showTrackPreferenceSlots(false);return;}
        RemoteUi.showList(RemoteUi.dialog(this).setTitle("字幕和音轨偏好")
            .setItems(new String[]{"本剧偏好","全局偏好"},(dialog,index)->showTrackPreferenceSlots(index==0))
            .setNegativeButton("返回",null),0);
    }

    private void showTrackPreferenceSlots(boolean perSeries){
        PlaybackTracks.Slot[] slots=PlaybackTracks.Slot.values();
        String[] labels=new String[slots.length];
        for(int index=0;index<slots.length;index++)labels[index]=slots[index].label;
        RemoteUi.showList(RemoteUi.dialog(this).setTitle(perSeries?"本剧偏好":"全局偏好")
            .setItems(labels,(dialog,index)->showLanguagePreference(perSeries,slots[index]))
            .setNegativeButton("返回",null),0);
    }

    private void showLanguagePreference(boolean perSeries,PlaybackTracks.Slot slot){
        PlaybackTrackPreferences preferences=trackPreferences;
        String[] languages={"","zh-hans","zh-hant","zh","en","ja","ko","fr","de","es","pt","ru","it","off"};
        String[] labels={perSeries?"沿用全局偏好":"默认","简体中文","繁體中文","中文（不限字形）","英语","日语","韩语","法语","德语","西班牙语","葡萄牙语","俄语","意大利语","关闭"};
        if(slot==PlaybackTracks.Slot.AUDIO)labels=java.util.Arrays.copyOf(labels,labels.length-1);
        PlaybackTracks.Preference current=preferences.configured(perSeries,slot);
        int selected=0;
        for(int i=1;current!=null&&i<labels.length;i++){
            if(languages[i].equals(current.language)||"off".equals(languages[i])&&current.kind==PlaybackTracks.Preference.Kind.OFF)selected=i;
        }
        RemoteUi.showList(RemoteUi.dialog(this).setTitle(slot.label+"语言")
            .setSingleChoiceItems(labels,selected,(dialog,index)->{
                dialog.dismiss();
                if(preferences!=trackPreferences||session==null)return;
                String language=languages[index];
                PlaybackTracks.Preference choice=language.isEmpty()?null:"off".equals(language)
                    ?PlaybackTracks.Preference.OFF:PlaybackTracks.Preference.language(language);
                preferences.configure(perSeries,slot,choice);
                if(slot==PlaybackTracks.Slot.SECONDARY)engineOverride=null;
                reopenCurrent();
            }).setNegativeButton("返回",null),selected);
    }
    private void retry(){if(session!=null)session.reconnect();}
    private void render(PlaybackController.Snapshot state){
        if(status==null||session==null)return;
        if(previousState!=state.state){
            previousState=state.state;
            if(state.state==PlaybackController.State.ENDED){
                PlaybackSession ended=session;
                remote.post(()->showNextEpisode(ended));
            }else dismissNextEpisode();
            if(state.state==PlaybackController.State.PLAYING)scheduleHide();
            else if(state.state!=PlaybackController.State.STOPPED){
                remote.removeCallbacks(hideControls);setOverlay(true);
            }
        }
        boolean seekable=state.duration>0&&session.seekable();
        if(!draggingTimeline&&previewAt<0){
            timeline.setProgress(ticks(state.position,state.duration));
            // LibVLC exposes its caching progress, not the end time of a continuous range.
            timeline.setSecondaryProgress(ticks(state.position+session.estimatedBufferAheadMs(),state.duration));
            timeline.setEnabled(seekable);
            writeTime(state.position,state.duration);
        }
        boolean playing=state.state==PlaybackController.State.PLAYING;
        long nowTick=SystemClock.elapsedRealtime();
        if(playing){
            if(sessionPlayingSince==0)sessionPlayingSince=nowTick;
            captureVideoInfo();
            if(session.health()==PlaybackHealth.Cause.VIDEO)sessionObservedStutter=true;
        }else if(sessionPlayingSince>0){
            sessionPlayedMs+=Math.max(0,nowTick-sessionPlayingSince);
            sessionPlayingSince=0;
        }
        updateSkipButton(segmentAt(state,seekable),playing);
        String playLabel=playing?"暂停":"播放";
        if(!playLabel.contentEquals(toggle.getText()))toggle.setText(playLabel);
        boolean waiting=state.state==PlaybackController.State.CONNECTING||state.state==PlaybackController.State.BUFFERING;
        boolean failed=state.state==PlaybackController.State.ERROR;
        if(failed)flushCapabilityObservation(true);
        UiMotion.visibility(recoveryPanel,waiting||failed);
        if(waiting||failed){
            long now=SystemClock.elapsedRealtime();
            if(now-lastMeter>=500){
                StreamMetrics.Snapshot stream=session.streamSnapshot();liveMbps=stream==null?0:stream.downloadMbps();lastMeter=now;
            }
            String heading=failed?"播放中断":state.state==PlaybackController.State.CONNECTING?"正在连接":"正在缓冲 "+Math.round(state.buffered)+"%";
            if(!heading.contentEquals(bufferHeading.getText()))bufferHeading.setText(heading);
            long waitingMs=session.bufferingMs();
            String note=state.message;
            if(waiting){
                if(!note.isEmpty())note+="\n";
                note+=String.format(Locale.ROOT,"%.1f Mb/s 下载   /   %.1f 秒等待",liveMbps,waitingMs/1000.0);
                if(waitingMs>=4000){
                    PlaybackHealth.Cause cause=session.health();
                    note+="\n"+cause.label;
                    if(cause==PlaybackHealth.Cause.UPSTREAM&&qualityButton.getVisibility()==View.VISIBLE)
                        note+=" · 可查看低码率版本";
                }
            }else if(note.isEmpty())note="可切换画质或重新连接";
            if(!note.contentEquals(bufferDetails.getText()))bufferDetails.setText(note);
            UiMotion.visibility(trouble,failed||waitingMs>=4000);
            findViewById(R.id.player_recovery_quality).setVisibility(qualityButton.getVisibility());
        }
        if(mpv!=null&&!audioChainApplied&&(playing||state.state==PlaybackController.State.PAUSED)){
            audioChainApplied=applySavedAudioChain();
        }
        if(!pendingPanel.isEmpty()&&(state.state==PlaybackController.State.PAUSED||playing))remote.post(this::openPendingPanel);
    }

    private long videoInfoProbeAt;

    private void captureVideoInfo(){
        if(!observedCodec.isEmpty()&&observedHeight>0)return;
        long now=SystemClock.elapsedRealtime();
        if(now-videoInfoProbeAt<2000)return;
        videoInfoProbeAt=now;
        DeviceCapabilityProfile.VideoInfo cloud=DeviceCapabilityProfile.parseCloudVariant(cloudVariant);
        if(cloud!=null){
            observedCodec=cloud.codec;
            observedHeight=cloud.height;
            return;
        }
        if(mpv!=null){
            DeviceCapabilityProfile.VideoInfo info=mpv.videoInfo();
            if(info!=null){observedCodec=info.codec;observedHeight=info.height;}
            return;
        }
        MediaPlayer player=controller==null?null:controller.engine();
        if(player==null)return;
        IMedia media=player.getMedia();
        if(media==null)return;
        try{
            for(int i=0;i<media.getTrackCount();i++){
                IMedia.Track track=media.getTrack(i);
                if(track instanceof IMedia.VideoTrack){
                    IMedia.VideoTrack video=(IMedia.VideoTrack)track;
                    DeviceCapabilityProfile.VideoInfo info=new DeviceCapabilityProfile.VideoInfo(track.codec,video.height);
                    if(info.valid()){observedCodec=info.codec;observedHeight=info.height;break;}
                }
            }
        }finally{media.release();}
    }

    private void flushCapabilityObservation(boolean failed){
        if(sessionPlayingSince>0){
            sessionPlayedMs+=Math.max(0,SystemClock.elapsedRealtime()-sessionPlayingSince);
            sessionPlayingSince=0;
        }
        if(profileRecorded||capabilityProfile==null||session==null)return;
        captureVideoInfo();
        if(observedCodec.isEmpty()||observedHeight<=0)return;
        String engine=mpv!=null?"mpv":"libvlc";
        boolean software=getPreferences(0).getBoolean("software",false);
        if(failed){
            capabilityProfile.record(observedCodec,observedHeight,engine,software,DeviceCapabilityProfile.Outcome.FAILED);
            profileRecorded=true;
        }else if(sessionPlayedMs>=15_000){
            capabilityProfile.record(observedCodec,observedHeight,engine,software,
                sessionObservedStutter?DeviceCapabilityProfile.Outcome.STUTTER:DeviceCapabilityProfile.Outcome.SMOOTH);
            profileRecorded=true;
        }
    }

    private EnumMap<PlaybackSegments.Kind,PlaybackSegments.Range> trustedChapterSegments(long duration){
        if(session==null||duration<=0)return null;
        if(!chaptersScanned){
            List<PlaybackChapter> entries=session.chapters();
            if(entries!=null&&!entries.isEmpty()){
                chapterSegments=TrustedSegments.fromChapters(entries,duration);
            }
            chaptersScanned=true;
        }
        return chapterSegments;
    }

    private EnumMap<PlaybackSegments.Kind,PlaybackSegments.Range> precomputeSegments(){
        PrecomputeStore.Entry entry=precomputeEntry;
        return entry==null?null:entry.segments;
    }

    private PlaybackSegments.Range effectiveSegmentRange(PlaybackSegments.Kind kind,long duration){
        PlaybackSegments.Range manual=segments==null?null:segments.range(kind,duration);
        return TrustedSegments.resolve(manual,trustedChapterSegments(duration),precomputeSegments(),kind);
    }

    private long effectiveSkipTarget(PlaybackSegments.Kind kind,long position,long duration){
        if(segments!=null){
            long manual=segments.skipTarget(kind,position,duration);
            if(manual!=PlaybackSegments.UNSET)return manual;
        }
        PlaybackSegments.Range range=TrustedSegments.resolve(null,trustedChapterSegments(duration),precomputeSegments(),kind);
        if(range==null||!range.complete()||position<range.start)return PlaybackSegments.UNSET;
        long target=Math.min(range.end,duration-1000);
        return position<target?target:PlaybackSegments.UNSET;
    }

    private PlaybackSegments.Kind segmentAt(PlaybackController.Snapshot state,boolean seekable){
        if(segments==null||!seekable||draggingTimeline||previewAt>=0
            ||SystemClock.elapsedRealtime()<segmentSeekAt
            ||state.state!=PlaybackController.State.PLAYING&&state.state!=PlaybackController.State.PAUSED)return null;
        PlaybackSegments.Kind manual=segments.active(state.position,state.duration);
        if(manual!=null)return manual;
        for(PlaybackSegments.Kind kind:PlaybackSegments.Kind.values()){
            if(effectiveSkipTarget(kind,state.position,state.duration)!=PlaybackSegments.UNSET)return kind;
        }
        return null;
    }

    private void updateSkipButton(PlaybackSegments.Kind kind,boolean playing){
        if(offeredSegment==kind)return;
        offeredSegment=kind;
        if(kind==null&&skipSegment.hasFocus()&&controlsVisible())timeline.requestFocus();
        skipSegment.setFocusable(kind!=null);
        skipSegment.setEnabled(kind!=null);
        timeline.setNextFocusUpId(kind==null?View.NO_ID:R.id.player_skip_segment);
        if(kind!=null)skipSegment.setText("跳过"+kind.label);
        UiMotion.visibility(skipSegment,kind!=null);
        if(kind!=null&&playing&&!controlsVisible()&&hasWindowFocus()){
            showControls();
            skipSegment.requestFocus();
        }
    }

    private void skipMarkedSegment(){
        if(session==null||offeredSegment==null)return;
        PlaybackController.Snapshot state=session.snapshot();
        long target=effectiveSkipTarget(offeredSegment,state.position,state.duration);
        if(target==PlaybackSegments.UNSET)return;
        if(!session.seekTo(target)){showHint("当前无法跳过此片段");return;}
        segmentSeekAt=SystemClock.elapsedRealtime()+1500;
        updateSkipButton(null,false);
        scheduleHide();
    }

    private void segmentOptions(){
        PlaybackSession current=session;
        if(current==null||segments==null)return;
        PlaybackController.Snapshot state=current.snapshot();
        if(state.duration<=0||!current.seekable()||state.state!=PlaybackController.State.PLAYING
            &&state.state!=PlaybackController.State.PAUSED){
            showHint("媒体就绪并可定位后才能标记片段");return;
        }
        PlaybackSegments marks=segments;
        long time=Math.max(0,Math.min(state.duration,state.position));
        PlaybackSegments.Kind[] kinds=PlaybackSegments.Kind.values();
        String[] labels=new String[kinds.length];
        for(int index=0;index<kinds.length;index++){
            PlaybackSegments.Kind kind=kinds[index];
            PlaybackSegments.Range manual=marks.range(kind,state.duration);
            if(manual.start>=0||manual.end>=0){
                labels[index]=kind.label+" · "+(manual.start<0?"未设":clock(manual.start))+" / "+(manual.end<0?"未设":clock(manual.end));
            }else{
                PlaybackSegments.Range derived=effectiveSegmentRange(kind,state.duration);
                labels[index]=derived!=null&&derived.complete()
                    ?kind.label+" · "+clock(derived.start)+" / "+clock(derived.end)+"（章节）"
                    :kind.label+" · 未设 / 未设";
            }
        }
        RemoteUi.showList(RemoteUi.dialog(this).setTitle("片段标记 · "+clock(time))
            .setItems(labels,(dialog,index)->{
                if(session==current)editSegment(current,marks,kinds[index],time,state.duration);
            }).setNegativeButton("返回",null),0);
    }

    private void editSegment(PlaybackSession current,PlaybackSegments marks,PlaybackSegments.Kind kind,long time,long duration){
        String[] labels=kind==PlaybackSegments.Kind.CREDITS
            ?new String[]{"标为起点","标为终点","终点设为视频末尾","清除此段"}
            :new String[]{"标为起点","标为终点","清除此段"};
        RemoteUi.showList(RemoteUi.dialog(this).setTitle(kind.label+" · "+clock(time))
            .setItems(labels,(dialog,index)->{
                if(session!=current)return;
                if(index==labels.length-1){
                    marks.clear(kind);
                    showHint("已清除"+kind.label+"标记");
                }else{
                    PlaybackSegments.Edit result=marks.setPoint(kind,index==0,index==2?duration:time,duration);
                    if(result==PlaybackSegments.Edit.ORDER){showHint("起点需早于终点");return;}
                    if(result==PlaybackSegments.Edit.OVERLAP){showHint("此区间与其他片段重叠");return;}
                    showHint("已保存"+kind.label+(index==0?"起点":"终点"));
                }
                render(current.snapshot());
            }).setNegativeButton("返回",null),0);
    }

    private void chapterOptions(){
        PlaybackSession current=session;
        if(current==null)return;
        PlaybackController.Snapshot state=current.snapshot();
        if(state.duration<=0||!current.seekable()||(state.state!=PlaybackController.State.PLAYING
            &&state.state!=PlaybackController.State.PAUSED)){
            showHint("媒体就绪后可跳转章节");return;
        }
        List<PlaybackChapter> entries=current.chapters();
        if(entries.isEmpty()){showHint("此播放版本没有内嵌章节");return;}
        Collections.sort(entries,(a,b)->Long.compare(a.start,b.start));
        int active=-1;
        for(int index=0;index<entries.size();index++){
            if(entries.get(index).start>state.position)break;
            active=index;
        }
        String[] labels=new String[entries.size()];
        for(int index=0;index<entries.size();index++){
            PlaybackChapter chapter=entries.get(index);
            String title=chapter.title.isEmpty()?"第 "+(index+1)+" 章":chapter.title;
            labels[index]=title+" · "+clock(chapter.start)+(index==active?" · 当前章节":"");
        }
        RemoteUi.showList(RemoteUi.dialog(this).setTitle("章节")
            .setItems(labels,(dialog,index)->{
                if(session!=current)return;
                PlaybackController.State latest=current.snapshot().state;
                if(latest!=PlaybackController.State.PLAYING&&latest!=PlaybackController.State.PAUSED
                    ||!current.seekTo(entries.get(index).start))showHint("当前无法跳转章节");
            }).setNegativeButton("返回",null),Math.max(0,active));
    }

    private void writeTime(long position,long duration){
        String clock=clock(position)+(duration>0?"  /  "+clock(duration):"");
        if(!clock.contentEquals(playbackTime.getText()))playbackTime.setText(clock);
        String remaining=duration>0?"−"+clock(Math.max(0,duration-position)):"";
        if(!remaining.contentEquals(timeRemaining.getText()))timeRemaining.setText(remaining);
    }
    private static int ticks(long value,long total){return total<=0?0:(int)Math.max(0,Math.min(1000,value*1000/total));}
    private int dp(int value){return RemoteUi.dp(this,value);}
    private Button button(String text,Runnable action){
        Button button=new Button(this);button.setText(text);button.setAllCaps(false);button.setTextSize(16);
        button.setTextColor(MainActivity.PRIMARY);button.setPadding(dp(14),0,dp(14),0);RemoteUi.button(button);
        button.setOnClickListener(view->action.run());return button;
    }
    private void toggle(){
        if(session==null)return;
        if(session.snapshot().state==PlaybackController.State.ERROR){retry();return;}
        session.toggle();
    }
    private static String clock(long value){
        long seconds=Math.max(0,value)/1000;
        return seconds>=3600?String.format(Locale.ROOT,"%d:%02d:%02d",seconds/3600,(seconds/60)%60,seconds%60)
            :String.format(Locale.ROOT,"%02d:%02d",seconds/60,seconds%60);
    }

    private static boolean isSeekKey(int code){
        return code==KeyEvent.KEYCODE_DPAD_LEFT||code==KeyEvent.KEYCODE_DPAD_RIGHT
            ||code==KeyEvent.KEYCODE_MEDIA_REWIND||code==KeyEvent.KEYCODE_MEDIA_FAST_FORWARD;
    }

    private void handleSeekKey(int code,KeyEvent event){
        if(event.getAction()==KeyEvent.ACTION_UP){remote.removeCallbacks(commitPreview);commitPreview.run();return;}
        if(event.getAction()!=KeyEvent.ACTION_DOWN||session==null)return;
        PlaybackController.Snapshot current=session.snapshot();
        if(current.duration<=0||!session.seekable()){showHint("当前无法定位");return;}
        long step=event.getRepeatCount()>=12?60_000:event.getRepeatCount()>=5?30_000:10_000;
        if(code==KeyEvent.KEYCODE_DPAD_LEFT||code==KeyEvent.KEYCODE_MEDIA_REWIND)step=-step;
        long base=previewAt<0?current.position:previewAt;
        previewAt=Math.min(Math.max(0,current.duration-1000),Math.max(0,base+step));
        timeline.setProgress(ticks(previewAt,current.duration));writeTime(previewAt,current.duration);
        updateSeekPreview(previewAt,current.duration);
        seekFeedback.setText(clock(previewAt)+"  /  "+clock(current.duration));
        if(!controlsVisible()){
            UiMotion.visibility(seekFeedback,true);remote.removeCallbacks(clearSeek);remote.postDelayed(clearSeek,1000);
        }
        remote.removeCallbacks(hideControls);
        remote.removeCallbacks(commitPreview);remote.postDelayed(commitPreview,500);
    }

    private void loadPrecomputeAsync(String mediaKey){
        if(precomputeStore==null||file==null)return;
        final String filmId=Json.text(file,"filmId");
        final String name=Json.text(file,"name");
        qualityWorker.execute(()->{
            PrecomputeStore.Entry found=precomputeStore.findForPlayback(filmId,name);
            remote.post(()->{
                if(isFinishing()||file==null||!mediaKey.equals(Json.text(file,"key")))return;
                precomputeEntry=found;
            });
        });
    }

    private void updateSeekPreview(long targetMs,long duration){
        PrecomputeStore.Entry entry=precomputeEntry;
        if(seekPreviewCard==null||entry==null||!entry.hasSprite()){
            hideSeekPreview();
            return;
        }
        PrecomputeStore.SpriteCue cue=entry.cueAt(targetMs);
        if(cue==null){
            hideSeekPreview();
            return;
        }
        seekPreviewTime.setText(clock(targetMs)+"  /  "+clock(duration));
        UiMotion.visibility(seekPreviewCard,true);
        if(cue.startMs==seekPreviewCueStart&&seekPreviewBitmap!=null&&!seekPreviewBitmap.isRecycled())return;
        seekPreviewCueStart=cue.startMs;
        final long requestedStart=cue.startMs;
        final java.io.File spriteFile=entry.spriteFile;
        qualityWorker.execute(()->{
            android.graphics.Bitmap decoded=PrecomputeStore.cropCue(spriteFile,cue);
            remote.post(()->{
                if(isFinishing()||seekPreviewCard==null||seekPreviewCard.getVisibility()!=View.VISIBLE
                        ||seekPreviewCueStart!=requestedStart){
                    if(decoded!=null&&!decoded.isRecycled())decoded.recycle();
                    return;
                }
                android.graphics.Bitmap previous=seekPreviewBitmap;
                seekPreviewBitmap=decoded;
                seekPreviewImage.setImageBitmap(decoded);
                if(previous!=null&&previous!=decoded&&!previous.isRecycled())previous.recycle();
            });
        });
    }

    private void hideSeekPreview(){
        seekPreviewCueStart=-1;
        if(seekPreviewCard!=null)UiMotion.visibility(seekPreviewCard,false);
        if(seekPreviewImage!=null)seekPreviewImage.setImageBitmap(null);
        if(seekPreviewBitmap!=null&&!seekPreviewBitmap.isRecycled()){
            seekPreviewBitmap.recycle();
        }
        seekPreviewBitmap=null;
    }

    private void showHint(String message){
        status.setText(message);UiMotion.visibility(status,true);
        remote.removeCallbacks(clearHint);remote.postDelayed(clearHint,2300);
    }
    private final Runnable clearHint=()->{if(status!=null)UiMotion.visibility(status,false);};

    private void episodes(){
        if(detail==null||detail.episodes.isEmpty()){showHint("此作品暂无可切换剧集");return;}
        DetailPlayback.Episode selected=detail.episode(currentResource);
        int activeIndex=detail.episodes.indexOf(selected);
        List<String> labels=new ArrayList<>();
        List<DetailPlayback.Episode> targets=new ArrayList<>();
        if(activeIndex>0){labels.add("上一集");targets.add(detail.episodes.get(activeIndex-1));}
        if(activeIndex>=0&&activeIndex+1<detail.episodes.size()){labels.add("下一集");targets.add(detail.episodes.get(activeIndex+1));}
        int offset=labels.size();
        for(DetailPlayback.Episode ep:detail.episodes){
            labels.add(ep.label(detail.season<0)+(ep==selected?"     正在播放":""));
            targets.add(ep);
        }
        RemoteUi.showList(RemoteUi.dialog(this).setTitle("选集")
            .setItems(labels.toArray(new String[0]),(view,index)->openEpisode(targets.get(index)))
            .setNegativeButton("返回",null),offset+Math.max(0,activeIndex));
    }

    private void adjacentEpisode(int direction){
        if(detail==null){showHint("此作品暂无可切换剧集");return;}
        int selected=detail.episodes.indexOf(detail.episode(currentResource)),next=selected+direction;
        if(selected<0||next<0||next>=detail.episodes.size()){showHint(direction>0?"已是最后一集":"已是第一集");return;}
        openEpisode(detail.episodes.get(next));
    }

    private void openEpisode(DetailPlayback.Episode episode){
        DetailPlayback.Resource next=episode.versions.get(0);
        for(DetailPlayback.Resource version:episode.versions)
            if(catalog.position(version.key)>0){next=version;break;}
        if(next!=currentResource)openMedia(next.key,"",-1,false,0);
    }

    private boolean autoNextEnabled(){return getPreferences(0).getBoolean(AUTO_NEXT,false);}

    private void autoNextOptions(){
        int selected=autoNextEnabled()?1:0;
        AlertDialog dialog=RemoteUi.dialog(this).setTitle("自动连播")
            .setSingleChoiceItems(new String[]{"关闭","开启 · 播完倒计时 "+NEXT_EPISODE_SECONDS+" 秒"},selected,(choice,index)->{
                getPreferences(0).edit().putBoolean(AUTO_NEXT,index==1).apply();
                choice.dismiss();
            }).setNegativeButton("返回",null).create();
        dialog.setOnShowListener(ignored->RemoteUi.listFocus(dialog,selected));
        dialog.show();
    }

    private void showNextEpisode(PlaybackSession ended){
        if(!active||isFinishing()||ended!=session||ended.snapshot().state!=PlaybackController.State.ENDED)return;
        if(sleepMode==SleepTimerPolicy.Mode.END_OF_EPISODE){
            cancelSleepTimer();
            Toast.makeText(this,"本集已播完，睡眠定时退出播放",Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        if(!hasWindowFocus()||qualityScope!=null||nextEpisodeDialog!=null||detail==null||!autoNextEnabled())return;
        DetailPlayback.Episode next=detail.nextContinuousEpisode(currentResource);
        if(next==null)return;
        String title="下一集 · "+next.label(detail.season<0);
        long deadline=SystemClock.elapsedRealtime()+NEXT_EPISODE_SECONDS*1000L;
        Runnable play=()->{
            if(nextEpisodeDialog==null)return;
            dismissNextEpisode();
            if(active&&!isFinishing()&&session==ended&&ended.snapshot().state==PlaybackController.State.ENDED)openEpisode(next);
        };
        AlertDialog dialog=RemoteUi.dialog(this).setTitle(title)
            .setMessage(nextEpisodeMessage(NEXT_EPISODE_SECONDS))
            .setNegativeButton("取消连播",null)
            .setPositiveButton("立即播放",(ignored,index)->play.run()).create();
        nextEpisodeDialog=dialog;
        nextEpisodeTick=new Runnable(){
            @Override public void run(){
                if(nextEpisodeDialog!=dialog)return;
                if(!dialog.getWindow().getDecorView().hasWindowFocus()){
                    dismissNextEpisode();return;
                }
                long remaining=deadline-SystemClock.elapsedRealtime();
                if(remaining<=0){play.run();return;}
                dialog.setMessage(nextEpisodeMessage((remaining+999)/1000));
                remote.postDelayed(this,Math.min(1000,remaining));
            }
        };
        dialog.setOnShowListener(ignored->dialog.getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus());
        dialog.setOnDismissListener(ignored->{if(nextEpisodeDialog==dialog)dismissNextEpisode();});
        dialog.show();
        remote.postDelayed(nextEpisodeTick,1000);
    }

    private static String nextEpisodeMessage(long seconds){return seconds+" 秒后播放下一集";}

    private void dismissNextEpisode(){
        if(nextEpisodeTick!=null){remote.removeCallbacks(nextEpisodeTick);nextEpisodeTick=null;}
        AlertDialog dialog=nextEpisodeDialog;
        nextEpisodeDialog=null;
        if(dialog!=null&&dialog.isShowing())dialog.dismiss();
    }

    private void chooseQuality(){
        if(!isQuark()){showVersions(java.util.Collections.emptyList(),null,"");return;}
        if(cachedVersions!=null&&SystemClock.elapsedRealtime()-versionsAt<120_000){
            showVersions(cachedVersions,PlaybackVersionPolicy.recommend(cachedVersions,session.measuredMbps(),
                PlaybackVersionPolicy.advertised(),capabilityProfile),"");
            return;
        }
        if(qualityScope!=null)return;
        showHint("正在读取夸克云端版本…");
        NetworkScope scope=new NetworkScope().background();qualityScope=scope;
        JSONObject selected=file;double speed=session.measuredMbps();
        qualityWorker.execute(()->{
            List<QuarkCloudVersions.Version> versions;
            String status="";
            try{versions=new MediaSources(this).withScope(scope).cloudVersions(selected);}
            catch(Exception unavailable){versions=java.util.Collections.emptyList();status="云端版本暂不可用，可选择原文件。";}
            List<QuarkCloudVersions.Version> found=versions;
            QuarkCloudVersions.Version recommended=PlaybackVersionPolicy.recommend(found,speed,PlaybackVersionPolicy.advertised(),capabilityProfile);
            String note=status;
            remote.post(()->{
                if(qualityScope!=scope)return;
                qualityScope=null;
                if(!scope.cancelled()&&!isFinishing()&&active&&selected==file){
                    if(note.isEmpty()){cachedVersions=found;versionsAt=SystemClock.elapsedRealtime();}
                    showVersions(found,recommended,note);
                }
                scope.close();
            });
        });
    }

    private void showVersions(List<QuarkCloudVersions.Version> cloud,QuarkCloudVersions.Version recommended,String note){
        List<String> labels=new ArrayList<>();
        List<Runnable> choices=new ArrayList<>();
        String key=Json.text(file,"key");
        labels.add((isQuark()?"夸克原画":"当前原文件")+(cloudVariant.isEmpty()?"     正在播放":""));
        choices.add(()->changeVersion(key,"",0));
        int selected=0;
        for(QuarkCloudVersions.Version item:cloud){
            if(!item.canTrial())continue;
            String selector=item.selector();
            boolean playing=selector.equals(cloudVariant);
            if(playing)selected=labels.size();
            String resolution=item.height>0?item.height+"p":"清晰度未标注";
            String bitrate=item.bitrate>0?String.format(Locale.ROOT,"  /  %.1f Mb/s",item.bitrate/1_000_000.0):"";
            labels.add(resolution+"  /  云端 HLS"+bitrate+(playing?"     正在播放":item==recommended?"     推荐":""));
            choices.add(()->changeVersion(key,selector,item.bitrate));
        }
        if(detail!=null){
            DetailPlayback.Episode episode=detail.episode(currentResource);
            for(DetailPlayback.Resource resource:episode!=null?episode.versions:detail.episodes.isEmpty()?detail.files:java.util.Collections.<DetailPlayback.Resource>emptyList()){
                if(resource.key.equals(key))continue;
                labels.add(resource.versionLabel());
                choices.add(()->changeVersion(resource.key,"",0));
            }
        }
        if(!note.isEmpty())showHint(note);
        RemoteUi.showList(RemoteUi.dialog(this).setTitle("画质与版本")
            .setItems(labels.toArray(new String[0]),(dialog,index)->choices.get(index).run()).setNegativeButton("返回",null),selected);
    }

    private void changeVersion(String key,String selector,long bitrate){
        if(key.equals(Json.text(file,"key"))&&selector.equals(cloudVariant))return;
        PlaybackController.Snapshot snapshot=session.snapshot();
        boolean paused=session.paused();
        openMedia(key,selector,snapshot.position,paused,bitrate);
    }
    private void tracks(){
        if(session==null)return;
        PlaybackCapabilities caps=session.capabilities();
        List<String> labels=new ArrayList<>();
        List<Runnable> actions=new ArrayList<>();
        if(mpv!=null){
            labels.add("选择音轨");actions.add(()->{if(mpv!=null)mpv.chooseAudio();});
            labels.add("主字幕");actions.add(()->{if(mpv!=null)mpv.choose(0);});
            labels.add("副字幕");actions.add(()->{if(mpv!=null)mpv.choose(1);});
            labels.add("取流诊断");actions.add(this::showStreamDiagnostics);
            labels.add("解码设置");actions.add(this::decoderOptions);
            labels.add("重新连接");actions.add(this::retry);
            labels.add("返回常规播放");actions.add(()->switchEngine(false));
            labels.add("退出播放");actions.add(this::finish);
            labels.add("自动连播");actions.add(this::autoNextOptions);
            labels.add("片段标记");actions.add(this::segmentOptions);
            labels.add("章节");actions.add(this::chapterOptions);
            if(caps.playbackSpeed){labels.add("播放速度");actions.add(this::selectSpeed);}
            if(caps.audioSync){labels.add("调整音频同步");actions.add(this::adjustAudioDelay);}
            if(caps.aspectRatio){labels.add("画面比例");actions.add(this::displayOptions);}
            labels.add("画面预设 · "+currentPicturePreset().label);actions.add(this::pictureOptions);
        }else{
            if(controller==null)return;
            if(controller.engine()==null){showStreamDiagnostics();return;}
            labels.add("选择音轨");actions.add(()->selectTracks(true));
            labels.add("选择字幕轨道");actions.add(()->selectTracks(false));
            labels.add("选择外挂字幕");actions.add(this::chooseExternalSubtitle);
            if(caps.audioSync){labels.add("调整音频同步");actions.add(this::adjustAudioDelay);}
            labels.add("调整字幕同步");actions.add(this::showSubtitleTiming);
            if(caps.playbackSpeed){labels.add("播放速度");actions.add(this::selectSpeed);}
            labels.add("播放信息");actions.add(this::playbackInfo);
            labels.add("取流诊断");actions.add(this::showStreamDiagnostics);
            labels.add("双字幕播放");actions.add(()->switchEngine(true));
            if(caps.aspectRatio){labels.add("画面比例");actions.add(this::displayOptions);}
            labels.add("解码设置");actions.add(this::decoderOptions);
            labels.add("重新连接");actions.add(this::retry);
            labels.add("退出播放");actions.add(this::finish);
            labels.add("自动连播");actions.add(this::autoNextOptions);
            labels.add("片段标记");actions.add(this::segmentOptions);
            labels.add("章节");actions.add(this::chapterOptions);
        }
        if(caps.bookmarks){labels.add("时间点收藏");actions.add(this::bookmarkOptions);}
        if(caps.sleepTimer){
            labels.add(SleepTimerPolicy.menuLabel(sleepMode,sleepDeadline,SystemClock.elapsedRealtime()));
            actions.add(this::sleepTimerOptions);
        }
        if(caps.audioPresets){
            labels.add("音频预设 · "+currentAudioPreset().label);
            actions.add(this::audioPresetOptions);
        }
        if(caps.loudnessNormalization){
            boolean loud=currentLoudnessNorm();
            labels.add("响度均衡 · "+(loud?"已开启":"已关闭"));
            actions.add(()->{
                boolean next=!currentLoudnessNorm();
                getPreferences(0).edit().putBoolean(AUDIO_LOUDNESS,next).apply();
                applySavedAudioChain();
                showHint("响度均衡 · "+(next?"已开启":"已关闭"));
            });
        }
        if(caps.audioEqualizer){
            labels.add("5 段均衡器 · "+PlaybackAudioPreset.eqSummary(currentEqGains()));
            actions.add(this::audioEqualizerOptions);
        }
        if(caps.frameStep){
            labels.add("逐帧控制（暂停态）");
            actions.add(this::frameStepOptions);
        }
        if(caps.abLoop){
            labels.add("A-B 区间循环 · "+abLoopSummary());
            actions.add(this::abLoopOptions);
        }
        labels.add("设备能力档案");actions.add(this::showDeviceCapabilityProfile);
        RemoteUi.showList(RemoteUi.dialog(this).setTitle("播放选项")
            .setItems(labels.toArray(new String[0]),(dialog,index)->actions.get(index).run())
            .setNegativeButton("返回",null),0);
    }

    private void showDeviceCapabilityProfile(){
        if(capabilityProfile==null)return;
        String summary=capabilityProfile.summary();
        RemoteUi.dialog(this).setTitle("设备能力档案")
            .setMessage(summary)
            .setNeutralButton("复制",(d,n)->{
                android.content.ClipboardManager clipboard=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("设备能力档案",summary));
                subtitleNotice("已复制设备能力档案。");
            }).setPositiveButton("完成",null).show();
    }

    private PlaybackAudioPreset currentAudioPreset(){
        return PlaybackAudioPreset.fromKey(getPreferences(0).getString(AUDIO_PRESET,PlaybackAudioPreset.ORIGINAL.key));
    }

    private boolean currentLoudnessNorm(){
        return getPreferences(0).getBoolean(AUDIO_LOUDNESS,false);
    }

    private int[] currentEqGains(){
        return PlaybackAudioPreset.parseEq(getPreferences(0).getString(AUDIO_EQ,""));
    }

    private boolean applySavedAudioChain(){
        if(mpv!=null){
            return mpv.setAudioFilterChain(currentAudioPreset(),currentLoudnessNorm(),currentEqGains());
        }
        return session!=null&&session.setAudioPreset(currentAudioPreset());
    }

    private void audioPresetOptions(){
        PlaybackSession current=session;
        if(current==null||!current.capabilities().audioPresets)return;
        PlaybackAudioPreset[] presets=PlaybackAudioPreset.values();
        String[] labels=new String[presets.length];
        PlaybackAudioPreset activePreset=currentAudioPreset();
        int selected=0;
        for(int i=0;i<presets.length;i++){
            labels[i]=presets[i].label;
            if(presets[i]==activePreset)selected=i;
        }
        RemoteUi.showList(RemoteUi.dialog(this).setTitle("音频预设")
            .setSingleChoiceItems(labels,selected,(d,index)->{
                PlaybackAudioPreset next=presets[index];
                getPreferences(0).edit().putString(AUDIO_PRESET,next.key).apply();
                if(applySavedAudioChain())showHint("音频预设 · "+next.label);
                else showHint("将在下次播放生效 · "+next.label);
                d.dismiss();
            }).setNegativeButton("返回",null),selected);
    }

    private void audioEqualizerOptions(){
        if(mpv==null||!mpv.capabilities().audioEqualizer)return;
        int[] gains=currentEqGains();
        List<String> labels=new ArrayList<>();
        for(int i=0;i<PlaybackAudioPreset.EQ_LABELS.length;i++){
            int db=gains[i];
            String signed=db>0?("+"+db+" dB"):(db+" dB");
            labels.add(PlaybackAudioPreset.EQ_LABELS[i]+" · "+signed);
        }
        labels.add("一键重置全部为 0 dB");
        RemoteUi.showList(RemoteUi.dialog(this).setTitle("5 段均衡器（-6 ~ +6 dB）")
            .setItems(labels.toArray(new String[0]),(dialog,index)->{
                if(index==PlaybackAudioPreset.EQ_LABELS.length){
                    getPreferences(0).edit().putString(AUDIO_EQ,PlaybackAudioPreset.encodeEq(PlaybackAudioPreset.flatEq())).apply();
                    applySavedAudioChain();
                    showHint("均衡器已重置为 0 dB");
                    return;
                }
                int[] next=currentEqGains();
                int stepped=next[index]+2;
                if(stepped>PlaybackAudioPreset.EQ_MAX_DB)stepped=PlaybackAudioPreset.EQ_MIN_DB;
                next[index]=stepped;
                getPreferences(0).edit().putString(AUDIO_EQ,PlaybackAudioPreset.encodeEq(next)).apply();
                applySavedAudioChain();
                String signed=stepped>0?("+"+stepped+" dB"):(stepped+" dB");
                showHint(PlaybackAudioPreset.EQ_LABELS[index]+" · "+signed);
                audioEqualizerOptions();
            }).setNegativeButton("完成",null),0);
    }

    private void frameStepOptions(){
        MpvPlayback current=mpv;
        if(current==null||!current.capabilities().frameStep)return;
        RemoteUi.showList(RemoteUi.dialog(this).setTitle("逐帧控制")
            .setItems(new String[]{"逐帧前进 (+1 帧)","逐帧后退 (-1 帧)"},(dialog,index)->{
                if(current!=mpv)return;
                if(!current.paused())current.setPaused(true);
                boolean forward=index==0;
                if(current.frameStep(forward)){
                    showHint(forward?"已前进 1 帧":"已后退 1 帧");
                }
            }).setNegativeButton("返回",null),0);
    }

    private String abLoopSummary(){
        if(abLoopA>=0&&abLoopB>abLoopA)return clock(abLoopA)+" → "+clock(abLoopB);
        if(abLoopA>=0)return "已设 A 点 "+clock(abLoopA);
        return "未开启";
    }

    private void abLoopOptions(){
        MpvPlayback current=mpv;
        if(current==null||!current.capabilities().abLoop)return;
        long nowPos=Math.max(0,current.snapshot().position);
        List<String> labels=new ArrayList<>();
        List<Runnable> actions=new ArrayList<>();
        labels.add("设 A 点（当前 "+clock(nowPos)+"）");
        actions.add(()->{
            if(current!=mpv)return;
            abLoopA=nowPos;
            if(abLoopB>=0&&abLoopB<=abLoopA)abLoopB=-1;
            current.setAbLoop(abLoopA,abLoopB);
            showHint("已设 A 点 · "+clock(abLoopA));
        });
        labels.add("设 B 点（当前 "+clock(nowPos)+"）");
        actions.add(()->{
            if(current!=mpv)return;
            if(abLoopA<0){
                abLoopA=nowPos;
                current.setAbLoop(abLoopA,-1);
                showHint("请先设 A 点，已将当前位置设为 A 点 · "+clock(abLoopA));
                return;
            }
            if(nowPos<=abLoopA+500){
                showHint("B 点需晚于 A 点（"+clock(abLoopA)+"）");
                return;
            }
            abLoopB=nowPos;
            current.setAbLoop(abLoopA,abLoopB);
            showHint("A-B 循环已开启 · "+clock(abLoopA)+" → "+clock(abLoopB));
        });
        if(abLoopA>=0||abLoopB>=0){
            labels.add("清除 A-B 循环");
            actions.add(()->{
                if(current!=mpv)return;
                abLoopA=-1;abLoopB=-1;
                current.setAbLoop(-1,-1);
                showHint("已清除 A-B 区间循环");
            });
        }
        RemoteUi.showList(RemoteUi.dialog(this).setTitle("A-B 区间循环 · "+abLoopSummary())
            .setItems(labels.toArray(new String[0]),(dialog,index)->actions.get(index).run())
            .setNegativeButton("返回",null),0);
    }

    private final Runnable sleepTimerFire=()->{
        sleepMode=SleepTimerPolicy.Mode.OFF;
        sleepDeadline=0;
        if(!active||isFinishing())return;
        if(session!=null)session.setPaused(true);
        Toast.makeText(this,"睡眠定时已到，已暂停并退出播放",Toast.LENGTH_SHORT).show();
        finish();
    };

    private void cancelSleepTimer(){
        remote.removeCallbacks(sleepTimerFire);
        sleepMode=SleepTimerPolicy.Mode.OFF;
        sleepDeadline=0;
    }

    private void sleepTimerOptions(){
        SleepTimerPolicy.Mode[] modes=SleepTimerPolicy.Mode.values();
        String[] labels=new String[modes.length];
        int selected=0;
        for(int i=0;i<modes.length;i++){
            labels[i]=modes[i].label;
            if(modes[i]==sleepMode)selected=i;
        }
        RemoteUi.showList(RemoteUi.dialog(this).setTitle("睡眠定时")
            .setSingleChoiceItems(labels,selected,(d,index)->{
                SleepTimerPolicy.Mode chosen=modes[index];
                cancelSleepTimer();
                sleepMode=chosen;
                if(chosen.durationMs()>0){
                    sleepDeadline=SystemClock.elapsedRealtime()+chosen.durationMs();
                    remote.postDelayed(sleepTimerFire,chosen.durationMs());
                }
                showHint(chosen==SleepTimerPolicy.Mode.OFF?"已关闭睡眠定时":"已开启 · "+chosen.label);
                d.dismiss();
            }).setNegativeButton("返回",null),selected);
    }

    private void bookmarkOptions(){
        PlaybackSession current=session;
        PlaybackBookmarks store=bookmarks;
        if(current==null||store==null)return;
        PlaybackController.Snapshot state=current.snapshot();
        long nowPos=Math.max(0,state.position);
        List<PlaybackBookmarks.Bookmark> saved=store.list();
        List<String> labels=new ArrayList<>();
        List<Runnable> actions=new ArrayList<>();
        labels.add("收藏当前时间点 · "+clock(nowPos));
        actions.add(()->{
            if(store.add(nowPos,state.duration,"书签 "+(store.list().size()+1))){
                showHint("已收藏时间点 · "+clock(nowPos));
            }else{
                showHint("时间点收藏已满（最多 "+PlaybackBookmarks.MAX_BOOKMARKS+" 条）");
            }
        });
        for(PlaybackBookmarks.Bookmark item:saved){
            String text=clock(item.positionMs)+(item.label.isEmpty()?"":" · "+item.label);
            labels.add(text);
            actions.add(()->{
                if(session==current&&current.seekTo(item.positionMs))showHint("已跳到 "+clock(item.positionMs));
                else showHint("当前无法定位");
            });
        }
        if(!saved.isEmpty()){
            labels.add("管理／删除时间点");
            actions.add(()->manageBookmarks(store));
        }
        RemoteUi.showList(RemoteUi.dialog(this).setTitle("时间点收藏")
            .setItems(labels.toArray(new String[0]),(d,index)->actions.get(index).run())
            .setNegativeButton("返回",null),0);
    }

    private void manageBookmarks(PlaybackBookmarks store){
        List<PlaybackBookmarks.Bookmark> saved=store.list();
        if(saved.isEmpty())return;
        List<String> labels=new ArrayList<>();
        for(PlaybackBookmarks.Bookmark item:saved){
            labels.add("删除 · "+clock(item.positionMs)+(item.label.isEmpty()?"":" · "+item.label));
        }
        labels.add("清空全部时间点");
        RemoteUi.showList(RemoteUi.dialog(this).setTitle("删除时间点")
            .setItems(labels.toArray(new String[0]),(d,index)->{
                if(index==saved.size()){
                    store.clear();
                    showHint("已清空当前片源时间点收藏");
                }else if(store.removeAt(index)){
                    showHint("已删除时间点");
                }
            }).setNegativeButton("返回",null),0);
    }
    private void displayOptions(){
        if(mpv!=null){
            MpvPlayback current=mpv;
            PlaybackPicturePreset.AspectMode[] modes=PlaybackPicturePreset.AspectMode.values();
            String[] labels=new String[modes.length];
            PlaybackPicturePreset.AspectMode activeMode=PlaybackPicturePreset.AspectMode.fromKey(getPreferences(0).getString("mpvAspect","auto"));
            int selected=0;
            for(int i=0;i<modes.length;i++){
                labels[i]=modes[i].label;
                if(modes[i]==activeMode)selected=i;
            }
            RemoteUi.showList(RemoteUi.dialog(this).setTitle("画面比例")
                .setSingleChoiceItems(labels,selected,(d,index)->{
                    PlaybackPicturePreset.AspectMode next=modes[index];
                    getPreferences(0).edit().putString("mpvAspect",next.key).apply();
                    if(mpv==current&&current.setAspectMode(next))showHint("画面比例 · "+next.label);
                    d.dismiss();
                }).setNegativeButton("返回",null),selected);
            return;
        }
        if(controller==null)return;
        MediaPlayer.ScaleType[] modes={MediaPlayer.ScaleType.SURFACE_BEST_FIT,MediaPlayer.ScaleType.SURFACE_FIT_SCREEN,
            MediaPlayer.ScaleType.SURFACE_FILL,MediaPlayer.ScaleType.SURFACE_16_9,MediaPlayer.ScaleType.SURFACE_4_3,
            MediaPlayer.ScaleType.SURFACE_ORIGINAL};
        String[] labels={"适合画面","裁切填满屏幕","拉伸填满","16:9","4:3","原始像素"};
        int selected=0;
        for(int i=0;i<modes.length;i++)if(modes[i]==controller.scale())selected=i;
        RemoteUi.showList(RemoteUi.dialog(this).setTitle("画面比例")
            .setSingleChoiceItems(labels,selected,(d,index)->{
                controller.setScale(modes[index]);
                getPreferences(0).edit().putString("display",modes[index].name()).apply();
                d.dismiss();
            }).setNegativeButton("返回",null),selected);
    }

    private PlaybackPicturePreset currentPicturePreset(){
        return PlaybackPicturePreset.fromKey(getPreferences(0).getString("picturePreset",PlaybackPicturePreset.STANDARD.key));
    }

    private void pictureOptions(){
        MpvPlayback current=mpv;
        if(current==null)return;
        PlaybackPicturePreset[] presets=PlaybackPicturePreset.values();
        boolean hdrEnabled=getPreferences(0).getBoolean("hdrToSdr",false);
        String[] labels=new String[presets.length+1];
        PlaybackPicturePreset activePreset=currentPicturePreset();
        for(int i=0;i<presets.length;i++){
            labels[i]=presets[i].label+(presets[i]==activePreset?"     当前":"");
        }
        labels[presets.length]="HDR 转 SDR（实验） · "+(hdrEnabled?"已开启":"已关闭");
        RemoteUi.showList(RemoteUi.dialog(this).setTitle("画面预设与实验")
            .setItems(labels,(d,index)->{
                if(mpv!=current)return;
                if(index<presets.length){
                    PlaybackPicturePreset next=presets[index];
                    getPreferences(0).edit().putString("picturePreset",next.key).apply();
                    if(current.setPicturePreset(next))showHint("画面预设 · "+next.label);
                }else{
                    boolean nextHdr=!hdrEnabled;
                    getPreferences(0).edit().putBoolean("hdrToSdr",nextHdr).apply();
                    if(current.setHdrToSdr(nextHdr))showHint("HDR 转 SDR（实验） · "+(nextHdr?"已开启":"已关闭"));
                }
            }).setNegativeButton("返回",null),0);
    }

    private void decoderOptions(){
        int selected=getPreferences(0).getBoolean("software",false)?1:0;
        RemoteUi.showList(RemoteUi.dialog(this).setTitle("解码设置")
            .setSingleChoiceItems(new String[]{"自动，优先硬件解码","仅软件解码"},selected,(d,index)->{
                d.dismiss();
                getPreferences(0).edit().putBoolean("software",index==1).apply();
                if(mpv!=null)retry();
                else if(controller!=null)controller.selectDecoder(index==1);
            }).setNegativeButton("返回",null),selected);
    }
    private void switchEngine(boolean useMpv){
        if(session==null||mpvMode==useMpv)return;
        pendingPanel=useMpv?OPEN_SECONDARY:"";
        engineOverride=useMpv;
        reopenCurrent();
    }

    void reopenMpv(MpvPlayback current){
        if(current==mpv)reopenCurrent();
    }

    private void reopenCurrent(){
        openMedia(Json.text(file,"key"),cloudVariant,session.snapshot().position,session.paused(),cloudBitrate);
    }
    private void subtitleNotice(String message){
        if(!isFinishing())android.widget.Toast.makeText(this,message,android.widget.Toast.LENGTH_SHORT).show();
    }
    private void chooseExternalSubtitle(){
        subtitleNotice("正在读取同目录字幕…");
        PlaybackController current=controller;
        if(current==null)return;
        current.listSubtitles(entries->{
            if(isFinishing()||controller!=current)return;
            if(entries.isEmpty()){
                subtitleNotice("同目录未找到 SRT、ASS 或 SSA 字幕。");
                return;
            }
            String[] labels=new String[entries.size()];
            for(int i=0;i<labels.length;i++)labels[i]=entries.get(i).name;
            RemoteUi.showList(RemoteUi.dialog(this).setTitle("选择同目录字幕")
                .setItems(labels,(dialog,index)->{
                    if(controller!=current)return;
                    subtitleNotice("正在加载字幕…");
                    current.loadSubtitle(entries.get(index),this::subtitleNotice);
                }).setNegativeButton("返回",null),0);
        },this::subtitleNotice);
    }
    private void selectSpeed(){
        PlaybackSession current=session;
        if(current==null||!current.capabilities().playbackSpeed)return;
        final float[] rates={0.5f,0.75f,1f,1.25f,1.5f,2f};
        final String[] labels={"0.5×","0.75×","正常 · 1×","1.25×","1.5×","2×"};
        int selected=2;for(int i=0;i<rates.length;i++)if(Math.abs(current.playbackRate()-rates[i])<0.01f)selected=i;
        RemoteUi.showList(RemoteUi.dialog(this).setTitle("播放速度").setSingleChoiceItems(labels,selected,(dialog,index)->{
            if(session==current){if(!current.setPlaybackRate(rates[index]))showHint("当前媒体暂不支持该播放速度。");}
            dialog.dismiss();
        }).setNegativeButton("返回",null),selected);
    }
    private void playbackInfo(){
        MediaPlayer player=controller==null?null:controller.engine();if(player==null)return;
        String info=playbackInfoText(player);
        RemoteUi.dialog(this).setTitle("播放信息").setMessage(info).setPositiveButton("完成",null).show();
    }
    private void showStreamDiagnostics(){
        AlertDialog dialog=RemoteUi.dialog(this).setTitle("取流诊断")
            .setMessage(session.streamDiagnostics())
            .setNeutralButton("复制",(d,n)->{
                android.content.ClipboardManager clipboard=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("取流诊断",session.streamDiagnostics()));
                subtitleNotice("已复制诊断。");
            }).setPositiveButton("完成",null).create();
        Runnable update=new Runnable(){
            @Override public void run(){
                if(!dialog.isShowing()||isFinishing())return;
                dialog.setMessage(session.streamDiagnostics());
                remote.postDelayed(this,1000);
            }
        };
        dialog.setOnDismissListener(ignored->remote.removeCallbacks(update));
        dialog.setOnShowListener(ignored->dialog.getButton(AlertDialog.BUTTON_NEUTRAL).requestFocus());
        dialog.show();
        remote.postDelayed(update,1000);
    }
    static String playbackInfoText(MediaPlayer player){
        IMedia media=player.getMedia();if(media==null)return "媒体信息暂不可用。";
        StringBuilder info=new StringBuilder();
        try{
            for(int i=0;i<media.getTrackCount();i++){
                IMedia.Track track=media.getTrack(i);if(track==null)continue;
                if(track instanceof IMedia.VideoTrack){IMedia.VideoTrack video=(IMedia.VideoTrack)track;
                    info.append("视频：").append(track.codec==null?"未知":track.codec);
                    if(video.width>0&&video.height>0)info.append(" · ").append(video.width).append(" × ").append(video.height);
                    if(video.frameRateNum>0&&video.frameRateDen>0)info.append(String.format(Locale.ROOT," · %.2f 帧/秒",(double)video.frameRateNum/video.frameRateDen));
                    if(track.bitrate>0)info.append(String.format(Locale.ROOT," · %.1f Mb/s",track.bitrate/1000000.0));
                    info.append('\n');
                }else if(track instanceof IMedia.AudioTrack){IMedia.AudioTrack audio=(IMedia.AudioTrack)track;
                    info.append("音频：").append(track.codec==null?"未知":track.codec);
                    if(audio.channels>0)info.append(" · ").append(audio.channels).append(" 声道");
                    if(audio.rate>0)info.append(" · ").append(audio.rate).append(" Hz");
                    if(track.language!=null&&!track.language.isEmpty())info.append(" · ").append(track.language);
                    info.append('\n');
                }
            }
            IMedia.Stats stats=media.getStats();if(stats!=null)info.append("本次会话已显示帧：").append(stats.displayedPictures).append(" · 丢失帧：").append(stats.lostPictures).append('\n');
        }finally{media.release();}
        if(info.length()==0)info.append("轨道信息尚未就绪。\n");
        info.append("实际硬解 / 软解：当前无法确认。\n码率为媒体报告值，可能不可用；音频列表包含所有轨道。");
        return info.toString();
    }
    private void adjustAudioDelay(){
        PlaybackSession current=session;
        if(current==null||!current.capabilities().audioSync)return;
        long delay=current.audioDelay();
        RemoteUi.showList(RemoteUi.dialog(this).setTitle(String.format(Locale.ROOT,"音频同步：%+.1f 秒（正值为延后）",delay/1000000.0))
            .setItems(new String[]{"提前 0.5 秒","延后 0.5 秒","恢复默认"},(dialog,index)->{
                if(session!=current)return;
                long next=index==2?0:Math.max(-60000000L,Math.min(60000000L,delay+(index==0?-500000L:500000L)));
                if(current.setAudioDelay(next))adjustAudioDelay();
                else showHint("无法调整音频同步，请确认媒体正在播放。");
            }).setNegativeButton("完成",null),0);
    }

    private void showSubtitleTiming(){
        if(mpv==null){adjustSubtitleDelay(false);return;}
        RemoteUi.showList(RemoteUi.dialog(this).setTitle("字幕同步")
            .setItems(new String[]{"主字幕同步","副字幕同步"},(dialog,index)->adjustSubtitleDelay(index==1))
            .setNegativeButton("返回",null),0);
    }

    private void showSubtitleAppearance(){
        MpvPlayback current=mpv;
        SubtitleAppearance appearance=subtitleAppearance;
        if(current==null||appearance==null)return;
        SubtitleAppearance.Setting[] settings=SubtitleAppearance.Setting.values();
        String[] labels=new String[settings.length+4];
        for(int index=0;index<settings.length;index++)labels[index]=subtitleAppearanceLabel(appearance,settings[index]);
        labels[settings.length]="ASS 样式 · "+(appearance.preservesAss()?"保留原样式":"播放器样式");
        labels[settings.length+1]="字幕颜色 · "+appearance.textColor().label;
        labels[settings.length+2]="字幕描边 · "+appearance.borderStyle().label;
        labels[settings.length+3]="字幕底框 · "+appearance.backgroundStyle().label;
        RemoteUi.showList(RemoteUi.dialog(this).setTitle("字幕显示")
            .setItems(labels,(dialog,index)->{
                if(mpv!=current)return;
                if(index<settings.length)adjustSubtitleAppearance(current,appearance,settings[index]);
                else if(index==settings.length)chooseAssStyle(current,appearance);
                else if(index==settings.length+1)chooseSubtitleColor(current,appearance);
                else if(index==settings.length+2)chooseSubtitleBorder(current,appearance);
                else chooseSubtitleBackground(current,appearance);
            }).setNegativeButton("返回",null),0);
    }

    private void chooseSubtitleColor(MpvPlayback current,SubtitleAppearance appearance){
        SubtitleAppearance.TextColor[] values=SubtitleAppearance.TextColor.values();
        String[] labels=new String[values.length];
        int selected=0;
        for(int i=0;i<values.length;i++){
            labels[i]=values[i].label;
            if(values[i]==appearance.textColor())selected=i;
        }
        int initial=selected;
        AlertDialog dialog=RemoteUi.dialog(this).setTitle("字幕颜色")
            .setSingleChoiceItems(labels,initial,(choice,index)->{
                choice.dismiss();
                if(mpv==current&&!current.setSubtitleTextColor(values[index]))subtitleNotice("暂时无法切换字幕颜色。");
            }).setNegativeButton("返回",null).create();
        dialog.setOnShowListener(ignored->RemoteUi.listFocus(dialog,initial));
        dialog.show();
    }

    private void chooseSubtitleBorder(MpvPlayback current,SubtitleAppearance appearance){
        SubtitleAppearance.BorderStyle[] values=SubtitleAppearance.BorderStyle.values();
        String[] labels=new String[values.length];
        int selected=0;
        for(int i=0;i<values.length;i++){
            labels[i]=values[i].label;
            if(values[i]==appearance.borderStyle())selected=i;
        }
        int initial=selected;
        AlertDialog dialog=RemoteUi.dialog(this).setTitle("字幕描边")
            .setSingleChoiceItems(labels,initial,(choice,index)->{
                choice.dismiss();
                if(mpv==current&&!current.setSubtitleBorderStyle(values[index]))subtitleNotice("暂时无法切换字幕描边。");
            }).setNegativeButton("返回",null).create();
        dialog.setOnShowListener(ignored->RemoteUi.listFocus(dialog,initial));
        dialog.show();
    }

    private void chooseSubtitleBackground(MpvPlayback current,SubtitleAppearance appearance){
        SubtitleAppearance.BackgroundStyle[] values=SubtitleAppearance.BackgroundStyle.values();
        String[] labels=new String[values.length];
        int selected=0;
        for(int i=0;i<values.length;i++){
            labels[i]=values[i].label;
            if(values[i]==appearance.backgroundStyle())selected=i;
        }
        int initial=selected;
        AlertDialog dialog=RemoteUi.dialog(this).setTitle("字幕底框")
            .setSingleChoiceItems(labels,initial,(choice,index)->{
                choice.dismiss();
                if(mpv==current&&!current.setSubtitleBackgroundStyle(values[index]))subtitleNotice("暂时无法切换字幕底框。");
            }).setNegativeButton("返回",null).create();
        dialog.setOnShowListener(ignored->RemoteUi.listFocus(dialog,initial));
        dialog.show();
    }

    private static String subtitleAppearanceLabel(SubtitleAppearance appearance,SubtitleAppearance.Setting setting){
        return setting.label+" · "+appearance.value(setting)+"%";
    }

    private void adjustSubtitleAppearance(MpvPlayback current,SubtitleAppearance appearance,SubtitleAppearance.Setting setting){
        AlertDialog editor=RemoteUi.dialog(this).setTitle(subtitleAppearanceLabel(appearance,setting))
            .setItems(new String[]{setting.decrease+" "+setting.step+"%",setting.increase+" "+setting.step+"%","恢复默认"},null)
            .setNegativeButton("完成",null).create();
        editor.setOnShowListener(ignored->{
            RemoteUi.listFocus(editor,0);
            editor.getListView().setOnItemClickListener((list,row,index,id)->{
                if(mpv!=current){editor.dismiss();return;}
                int value=appearance.value(setting);
                int next=index==2?setting.defaultValue:setting.clamp(value+(index==0?-setting.step:setting.step));
                if(next==value)return;
                if(current.setSubtitleAppearance(setting,next))editor.setTitle(subtitleAppearanceLabel(appearance,setting));
                else subtitleNotice("暂时无法调整字幕显示。请在媒体就绪后重试。");
            });
        });
        editor.show();
    }

    private void chooseAssStyle(MpvPlayback current,SubtitleAppearance appearance){
        AlertDialog dialog=RemoteUi.dialog(this).setTitle("ASS 样式")
            .setSingleChoiceItems(new String[]{"播放器样式","保留 ASS 原样式"},appearance.preservesAss()?1:0,
                (choice,index)->{
                    choice.dismiss();
                    if(mpv==current&&!current.preserveAssStyle(index==1))subtitleNotice("暂时无法切换 ASS 样式。");
                })
            .setNegativeButton("返回",null).create();
        dialog.setOnShowListener(ignored->RemoteUi.listFocus(dialog,appearance.preservesAss()?1:0));
        dialog.show();
    }

    private static String subtitleTimingTitle(boolean secondary,int delayMs){
        String slot=secondary?"副字幕同步":"主字幕同步";
        if(delayMs==0)return slot+" · 默认";
        return String.format(Locale.ROOT,"%s · %s %.1f 秒",slot,delayMs<0?"提前":"延后",Math.abs(delayMs)/1000.0);
    }

    private void adjustSubtitleDelay(boolean secondary){
        PlaybackSession current=session;
        SubtitleTiming timing=subtitleTiming;
        if(current==null||timing==null||secondary&&mpv==null)return;
        int[] steps={-500,-100,100,500};
        AlertDialog editor=RemoteUi.dialog(this).setTitle(subtitleTimingTitle(secondary,timing.delay(secondary)))
            .setItems(new String[]{"提前 0.5 秒","提前 0.1 秒","延后 0.1 秒","延后 0.5 秒","恢复默认"},null)
            .setNegativeButton("完成",null).create();
        editor.setOnShowListener(ignored->{
            RemoteUi.listFocus(editor,2);
            editor.getListView().setOnItemClickListener((list,row,index,id)->{
                if(session!=current||subtitleTiming!=timing){editor.dismiss();return;}
                int delay=timing.delay(secondary);
                int next=index==steps.length?0:SubtitleTiming.clamp(delay+steps[index]);
                if(next==delay)return;
                if(!current.setSubtitleDelay(secondary,next)){
                    subtitleNotice("暂时无法调整字幕同步。请在媒体就绪后重试。");
                    return;
                }
                timing.save(secondary,next);
                editor.setTitle(subtitleTimingTitle(secondary,next));
            });
        });
        editor.show();
    }
    private void selectTracks(boolean audio){
        if(mpv!=null){
            if(audio)mpv.chooseAudio();
            else mpv.choose(0);
            return;
        }
        MediaPlayer player=controller==null?null:controller.engine();
        if(player==null)return;
        MediaPlayer.TrackDescription[] tracks=audio?player.getAudioTracks():player.getSpuTracks();
        if(tracks==null||tracks.length==0){
            subtitleNotice(audio?"此资源没有可选音轨。":"暂无字幕轨道，可从同目录选择外挂字幕。");
            return;
        }
        String[] labels=new String[tracks.length];
        int selected=0,active=audio?player.getAudioTrack():player.getSpuTrack();
        for(int i=0;i<tracks.length;i++){
            labels[i]=tracks[i].id==-1?(audio?"关闭音轨":"关闭字幕"):tracks[i].name;
            if(tracks[i].id==active)selected=i;
        }
        RemoteUi.showList(RemoteUi.dialog(this).setTitle(audio?"音轨":"字幕")
            .setItems(labels,(dialog,n)->{
                if(controller!=null&&controller.engine()==player){
                    if(audio)controller.selectAudioTrack(tracks[n].id);
                    else controller.selectSubtitleTrack(tracks[n].id);
                }
            }).setNegativeButton("返回",null),selected);
    }
    private final Runnable clearSeek=()->{
        if(seekFeedback!=null)UiMotion.visibility(seekFeedback,false);
        hideSeekPreview();
    };
    private void scheduleHide(){
        remote.removeCallbacks(hideControls);
        if(overlay!=null&&session!=null&&session.snapshot().state==PlaybackController.State.PLAYING)
            remote.postDelayed(hideControls,5000);
    }
    @Override public void onUserInteraction(){super.onUserInteraction();scheduleHide();}

    private void setOverlay(boolean visible){
        if(controlsOpen==visible)return;
        controlsOpen=visible;
        if(!visible){
            View current=getCurrentFocus();
            if(current!=null)focusBeforeHide=current.getId();
        }
        UiMotion.visibility(overlay,visible);
    }
    private boolean controlsVisible(){return overlay!=null&&controlsOpen;}
    private void showControls(){
        setOverlay(true);
        View last=findViewById(focusBeforeHide);
        if(last==null||!last.isShown()||!last.requestFocus())toggle.requestFocus();
        scheduleHide();
    }
    @Override public boolean dispatchKeyEvent(KeyEvent event){
        int code=event.getKeyCode();
        if((code==KeyEvent.KEYCODE_DPAD_CENTER||code==KeyEvent.KEYCODE_ENTER)&&(centerCaptured||overlay!=null&&!controlsVisible())){
            if(event.getAction()==KeyEvent.ACTION_DOWN&&event.getRepeatCount()==0){centerCaptured=true;toggle();showControls();}
            else if(event.getAction()==KeyEvent.ACTION_UP)centerCaptured=false;
            return true;
        }
        if(code==KeyEvent.KEYCODE_MEDIA_REWIND||code==KeyEvent.KEYCODE_MEDIA_FAST_FORWARD
                ||(!controlsVisible()||previewAt>=0)&&isSeekKey(code)){handleSeekKey(code,event);return true;}
        if(!controlsVisible()&&(code==KeyEvent.KEYCODE_DPAD_UP||code==KeyEvent.KEYCODE_DPAD_DOWN)){
            if(event.getAction()==KeyEvent.ACTION_DOWN&&event.getRepeatCount()==0)showControls();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }
    @Override public boolean onKeyDown(int code,KeyEvent event){
        if(code==KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE||code==KeyEvent.KEYCODE_MEDIA_PLAY||code==KeyEvent.KEYCODE_MEDIA_PAUSE){
            if(event.getRepeatCount()==0&&session!=null){
                if(code==KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)toggle();else session.setPaused(code==KeyEvent.KEYCODE_MEDIA_PAUSE);
            }
            return true;
        }
        if(code==KeyEvent.KEYCODE_MEDIA_NEXT||code==KeyEvent.KEYCODE_MEDIA_PREVIOUS){
            if(event.getRepeatCount()==0)adjacentEpisode(code==KeyEvent.KEYCODE_MEDIA_NEXT?1:-1);
            return true;
        }
        if(code==KeyEvent.KEYCODE_MENU){
            if(event.getRepeatCount()==0){showControls();tracks();}
            return true;
        }
        return super.onKeyDown(code,event);
    }
    @Override public void onBackPressed(){
        if(controlsVisible()&&session!=null){
            remote.removeCallbacks(hideControls);setOverlay(false);return;
        }
        AlertDialog prompt=RemoteUi.dialog(this).setTitle("退出播放？").setMessage("进度会保存在电视本机。")
            .setNegativeButton("继续播放",null).setPositiveButton("退出",(dialog,n)->finish()).create();
        prompt.setOnShowListener(d->prompt.getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus());prompt.show();
    }
    @Override protected void onStop(){
        active=false;cancelSleepTimer();remote.removeCallbacksAndMessages(null);centerCaptured=false;previewAt=-1;
        if(qualityScope!=null){qualityScope.close();qualityScope=null;}
        if(seekFeedback!=null)UiMotion.visibility(seekFeedback,false);
        hideSeekPreview();
        if(session!=null){returnPaused=session.paused();closeSession();}
        super.onStop();
    }
    @Override protected void onDestroy(){
        remote.removeCallbacksAndMessages(null);qualityWorker.shutdownNow();
        hideSeekPreview();
        closeSession();
        if(catalog!=null)catalog.close();
        if(cloudProgress!=null)cloudProgress.close();
        super.onDestroy();
    }
}
