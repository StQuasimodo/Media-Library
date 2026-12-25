package io.mycinema.tv;

/** Sleep timer presets and remaining-time formatting for the TV player. */
final class SleepTimerPolicy {
    enum Mode {
        OFF(0,"关闭"),
        MIN_15(15,"15 分钟后停止"),
        MIN_30(30,"30 分钟后停止"),
        MIN_45(45,"45 分钟后停止"),
        MIN_60(60,"60 分钟后停止"),
        END_OF_EPISODE(-1,"本集播完后停止");

        final int minutes;
        final String label;

        Mode(int minutes,String label){
            this.minutes=minutes;
            this.label=label;
        }

        long durationMs(){return minutes>0?minutes*60_000L:0L;}
    }

    private SleepTimerPolicy(){}

    static long remainingMs(long deadlineElapsedMs,long nowElapsedMs){
        return Math.max(0L,deadlineElapsedMs-nowElapsedMs);
    }

    static int remainingMinutes(long deadlineElapsedMs,long nowElapsedMs){
        long ms=remainingMs(deadlineElapsedMs,nowElapsedMs);
        if(ms<=0L)return 0;
        return (int)((ms+59_999L)/60_000L);
    }

    static String menuLabel(Mode mode,long deadlineElapsedMs,long nowElapsedMs){
        if(mode==null||mode==Mode.OFF)return "睡眠定时";
        if(mode==Mode.END_OF_EPISODE)return "睡眠定时 · 本集播完后停止";
        int mins=remainingMinutes(deadlineElapsedMs,nowElapsedMs);
        if(mins<=0)return "睡眠定时 · 即将停止";
        return "睡眠定时 · 剩余 "+mins+" 分钟";
    }
}
