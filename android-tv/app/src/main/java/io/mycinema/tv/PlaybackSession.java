package io.mycinema.tv;

import java.io.Closeable;

/** Transport operations used by the shared TV controls. Track menus remain engine-specific. */
interface PlaybackSession extends Closeable {
    PlaybackController.Snapshot snapshot();
    void reconnect();
    void toggle();
    void setPaused(boolean paused);
    boolean paused();
    boolean seekable();
    boolean seekTo(long position);
    long estimatedBufferAheadMs();
    long bufferingMs();
    double measuredMbps();
    StreamMetrics.Snapshot streamSnapshot();
    String streamDiagnostics();
    PlaybackHealth.Cause health();
    void stop();
    @Override void close();
}
