package io.mycinema.tv;

import java.util.ArrayList;
import java.util.List;

/** Audio presets, loudness normalization, and lightweight 5-band EQ with peak limiting for TV speakers. */
enum PlaybackAudioPreset {
    ORIGINAL("original","原声","",""),
    DIALOGUE("dialogue","对白增强",
        "lavfi=[highpass=f=120,equalizer=f=2500:t=q:w=1.2:g=4,alimiter=limit=0.95]",
        "highpass=f=120,equalizer=f=2500:t=q:w=1.2:g=4"),
    NIGHT("night","夜间模式",
        "lavfi=[acompressor=threshold=-20dB:ratio=4:attack=10:release=200:makeup=4,alimiter=limit=0.9]",
        "acompressor=threshold=-20dB:ratio=4:attack=10:release=200:makeup=4");

    static final int[] EQ_FREQUENCIES={60,230,910,3600,14000};
    static final String[] EQ_LABELS={"60Hz 低音","230Hz 暖度","910Hz 人声","3.6kHz 清晰","14kHz 空气感"};
    static final int EQ_MIN_DB=-6;
    static final int EQ_MAX_DB=6;
    private static final String LOUDNESS_FILTER="dynaudnorm=f=150:g=15:p=0.9:m=10";

    final String key;
    final String label;
    final String mpvFilter;
    private final String innerFilter;

    PlaybackAudioPreset(String key,String label,String mpvFilter,String innerFilter){
        this.key=key;
        this.label=label;
        this.mpvFilter=mpvFilter;
        this.innerFilter=innerFilter;
    }

    static PlaybackAudioPreset fromKey(String key){
        if(key!=null){
            for(PlaybackAudioPreset preset:values()){
                if(preset.key.equals(key))return preset;
            }
        }
        return ORIGINAL;
    }

    static int clampEqDb(int db){
        return Math.max(EQ_MIN_DB,Math.min(EQ_MAX_DB,db));
    }

    static int[] flatEq(){
        return new int[EQ_FREQUENCIES.length];
    }

    static int[] parseEq(String raw){
        int[] gains=flatEq();
        if(raw==null||raw.trim().isEmpty())return gains;
        String[] parts=raw.split(",");
        for(int i=0;i<Math.min(parts.length,gains.length);i++){
            try{gains[i]=clampEqDb(Integer.parseInt(parts[i].trim()));}
            catch(NumberFormatException ignored){gains[i]=0;}
        }
        return gains;
    }

    static String encodeEq(int[] gains){
        StringBuilder sb=new StringBuilder();
        for(int i=0;i<EQ_FREQUENCIES.length;i++){
            if(i>0)sb.append(',');
            int db=gains!=null&&i<gains.length?clampEqDb(gains[i]):0;
            sb.append(db);
        }
        return sb.toString();
    }

    static boolean isFlatEq(int[] gains){
        if(gains==null)return true;
        for(int i=0;i<Math.min(gains.length,EQ_FREQUENCIES.length);i++){
            if(clampEqDb(gains[i])!=0)return false;
        }
        return true;
    }

    static String eqSummary(int[] gains){
        if(isFlatEq(gains))return "默认（平直）";
        int active=0;
        for(int i=0;i<Math.min(gains.length,EQ_FREQUENCIES.length);i++){
            if(clampEqDb(gains[i])!=0)active++;
        }
        return "已调节 "+active+" 段";
    }

    /**
     * Composes preset + optional loudness normalization + non-zero 5-band EQ
     * into a single non-nested libavfilter chain with a trailing alimiter.
     */
    static String buildMpvFilterChain(PlaybackAudioPreset preset,boolean loudnessNormalization,int[] eqGains){
        PlaybackAudioPreset effective=preset==null?ORIGINAL:preset;
        List<String> nodes=new ArrayList<>();
        if(!effective.innerFilter.isEmpty())nodes.add(effective.innerFilter);
        if(loudnessNormalization)nodes.add(LOUDNESS_FILTER);
        if(eqGains!=null){
            for(int i=0;i<Math.min(eqGains.length,EQ_FREQUENCIES.length);i++){
                int db=clampEqDb(eqGains[i]);
                if(db!=0){
                    nodes.add("equalizer=f="+EQ_FREQUENCIES[i]+":t=q:w=1.0:g="+db);
                }
            }
        }
        if(nodes.isEmpty())return "";
        nodes.add(effective==NIGHT?"alimiter=limit=0.9":"alimiter=limit=0.95");
        StringBuilder sb=new StringBuilder("lavfi=[");
        for(int i=0;i<nodes.size();i++){
            if(i>0)sb.append(',');
            sb.append(nodes.get(i));
        }
        sb.append(']');
        return sb.toString();
    }
}
