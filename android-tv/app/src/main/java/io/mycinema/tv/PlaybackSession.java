package io.mycinema.tv;

import java.io.Closeable;
import java.util.List;

/** Transport operations used by the shared TV controls. Track menus remain engine-specific. */
interface PlaybackSession extends Closeable {
    PlaybackCapabilities capabilities();
    boolean setAudioPreset(PlaybackAudioPreset preset);
    PlaybackController.Snapshot snapshot();
    void reconnect();
    void toggle();
    void setPaused(boolean paused);
    boolean paused();
    boolean seekable();
    boolean seekTo(long position);
    List<PlaybackChapter> chapters();
    boolean setSubtitleDelay(boolean secondary,int delayMs);
    float playbackRate();
    boolean setPlaybackRate(float rate);
    long audioDelay();
    boolean setAudioDelay(long delayMicros);
    long estimatedBufferAheadMs();
    long bufferingMs();
    double measuredMbps();
    StreamMetrics.Snapshot streamSnapshot();
    String streamDiagnostics();
    PlaybackHealth.Cause health();
    @Override void close();
}
