package io.mycinema.tv;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.EnumMap;

/** Manual marks belong to the timeline of one source file or cloud version. */
final class PlaybackSegments {
    static final long UNSET=-1;
    private static final long DURATION_TOLERANCE_MS=2000;
    private static final long END_SEEK_MARGIN_MS=1000;

    enum Kind {
        RECAP("recap","前情"),INTRO("intro","片头"),CREDITS("credits","片尾");

        final String key,label;
        Kind(String key,String label){this.key=key;this.label=label;}
    }

    enum Edit { SAVED, ORDER, OVERLAP }

    static final class Range {
        final long start,end,duration;

        Range(long start,long end,long duration){this.start=start;this.end=end;this.duration=duration;}

        boolean matches(long currentDuration){
            return duration>0&&currentDuration>0&&Math.abs(duration-currentDuration)<=DURATION_TOLERANCE_MS;
        }

        boolean complete(){return start>=0&&end>start&&end<=duration;}
    }

    private static final Range EMPTY=new Range(UNSET,UNSET,0);
    private static final Kind[] KINDS=Kind.values();
    private final SharedPreferences settings;
    private final String resource;
    private final EnumMap<Kind,Range> ranges=new EnumMap<>(Kind.class);

    PlaybackSegments(Context context,String mediaKey,String variant){
        settings=context.getSharedPreferences("tv-playback-segments",Context.MODE_PRIVATE);
        resource=CloudProgressData.key(mediaKey,variant);
        for(Kind kind:KINDS){
            String key=key(kind);
            long duration=settings.getLong(key+"/duration",0);
            if(duration>0)ranges.put(kind,new Range(settings.getLong(key+"/start",UNSET),
                settings.getLong(key+"/end",UNSET),duration));
        }
    }

    private String key(Kind kind){return resource+"/"+kind.key;}

    Range range(Kind kind,long duration){
        Range stored=ranges.get(kind);
        return stored!=null&&stored.matches(duration)?stored:EMPTY;
    }

    Edit setPoint(Kind kind,boolean start,long position,long duration){
        Range old=range(kind,duration);
        Range next=new Range(start?position:Math.min(old.start,duration),
            start?Math.min(old.end,duration):position,duration);
        if(position<0||position>duration||(next.start>=0&&next.end>=0&&next.start>=next.end))return Edit.ORDER;
        if(next.complete()){
            for(Kind other:KINDS){
                if(other==kind)continue;
                Range existing=range(other,duration);
                if(existing.complete()&&next.start<existing.end&&existing.start<next.end)return Edit.OVERLAP;
            }
        }
        String key=key(kind);
        settings.edit().putLong(key+"/start",next.start).putLong(key+"/end",next.end)
            .putLong(key+"/duration",duration).apply();
        ranges.put(kind,next);
        return Edit.SAVED;
    }

    void clear(Kind kind){
        String key=key(kind);
        settings.edit().remove(key+"/start").remove(key+"/end").remove(key+"/duration").apply();
        ranges.remove(kind);
    }

    long skipTarget(Kind kind,long position,long duration){
        Range range=range(kind,duration);
        if(!range.complete()||position<range.start)return UNSET;
        // Both engines seek at most to the last second. Playing through it produces the normal EOF.
        long target=Math.min(range.end,duration-END_SEEK_MARGIN_MS);
        return position<target?target:UNSET;
    }

    Kind active(long position,long duration){
        for(Kind kind:KINDS)if(skipTarget(kind,position,duration)!=UNSET)return kind;
        return null;
    }
}
