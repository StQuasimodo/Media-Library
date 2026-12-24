package io.mycinema.tv;

/** Explicit per-engine feature declaration consumed by the shared player UI. */
final class PlaybackCapabilities {
    static final PlaybackCapabilities LIBVLC=new PlaybackCapabilities(
        "LibVLC",false,false,true,true,true,false,true,true,true);
    static final PlaybackCapabilities MPV=new PlaybackCapabilities(
        "mpv",true,true,false,false,false,true,true,true,true);

    final String engineName;
    final boolean dualSubtitles;
    final boolean subtitleAppearance;
    final boolean audioSync;
    final boolean playbackSpeed;
    final boolean aspectRatio;
    final boolean audioPresets;
    final boolean chapters;
    final boolean bookmarks;
    final boolean sleepTimer;

    private PlaybackCapabilities(String engineName,boolean dualSubtitles,boolean subtitleAppearance,
                                 boolean audioSync,boolean playbackSpeed,boolean aspectRatio,
                                 boolean audioPresets,boolean chapters,boolean bookmarks,boolean sleepTimer){
        this.engineName=engineName;
        this.dualSubtitles=dualSubtitles;
        this.subtitleAppearance=subtitleAppearance;
        this.audioSync=audioSync;
        this.playbackSpeed=playbackSpeed;
        this.aspectRatio=aspectRatio;
        this.audioPresets=audioPresets;
        this.chapters=chapters;
        this.bookmarks=bookmarks;
        this.sleepTimer=sleepTimer;
    }

    String summary(){
        return engineName+" · "+(dualSubtitles?"双字幕":"单字幕")
            +(audioPresets?" · 音频预设":"")
            +(aspectRatio?" · 画面比例":"")
            +(playbackSpeed?" · 倍速":"");
    }
}
