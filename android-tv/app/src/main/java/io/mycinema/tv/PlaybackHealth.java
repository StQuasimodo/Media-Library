package io.mycinema.tv;

/** Use consecutive observations and fresh counters. A quiet full buffer is normal. */
final class PlaybackHealth {
    enum Cause {
        UNKNOWN("暂时无法判断"),
        UPSTREAM("上游取流跟不上播放"),
        VIDEO("供流充足，解码或画面输出跟不上");

        final String label;
        Cause(String label) { this.label=label; }
    }

    private Cause observed=Cause.UNKNOWN;
    private int consecutive;
    private long lastShown=-1, lastLost=-1;
    private Cause confirmed=Cause.UNKNOWN;

    Cause cause() { return confirmed; }

    void reset() {
        observed=confirmed=Cause.UNKNOWN;
        consecutive=0;
        lastShown=lastLost=-1;
    }

    void sample(boolean buffering, boolean playing, long waitMs, double download, double bitrate,
                long upstreamWait, long downloadIdleMs, long bufferedAhead, long shown, long lost) {
        long shownDelta=lastShown<0?-1:shown-lastShown;
        long lostDelta=lastLost<0?-1:lost-lastLost;
        lastShown=shown;
        lastLost=lost;
        Cause next=Cause.UNKNOWN;
        boolean stalledRequest=upstreamWait>=1500 && downloadIdleMs>=1500;
        boolean insufficientSupply=bitrate>0 && download>0 && download<bitrate*.8;
        if(buffering && waitMs>=4000 && (stalledRequest || insufficientSupply)) {
            next=Cause.UPSTREAM;
        }else if(playing && shownDelta>=0 && lostDelta>=3 && lostDelta*5>=shownDelta+lostDelta
                && (bufferedAhead>=1500 || bitrate>0 && download>=bitrate*1.15 && upstreamWait<1000)) {
            next=Cause.VIDEO;
        }
        consecutive=next==observed?consecutive+1:1;
        observed=next;
        if(next==Cause.UNKNOWN || next!=confirmed) confirmed=consecutive>=2?next:Cause.UNKNOWN;
    }

    static long upstreamWait(StreamMetrics.Snapshot stream) {
        if(stream==null)return 0;
        return Math.max(stream.currentMs(StreamMetrics.Step.ADDRESS),
            Math.max(stream.currentMs(StreamMetrics.Step.RESPONSE),stream.currentMs(StreamMetrics.Step.READ)));
    }
}
