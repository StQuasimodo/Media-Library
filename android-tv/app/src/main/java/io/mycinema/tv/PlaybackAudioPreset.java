package io.mycinema.tv;

/** Audio presets with peak limiting to prevent clipping on TV speakers. */
enum PlaybackAudioPreset {
    ORIGINAL("original","原声",""),
    DIALOGUE("dialogue","对白增强","lavfi=[highpass=f=120,equalizer=f=2500:t=q:w=1.2:g=4,alimiter=limit=0.95]"),
    NIGHT("night","夜间模式","lavfi=[acompressor=threshold=-20dB:ratio=4:attack=10:release=200:makeup=4,alimiter=limit=0.9]");

    final String key;
    final String label;
    final String mpvFilter;

    PlaybackAudioPreset(String key,String label,String mpvFilter){
        this.key=key;
        this.label=label;
        this.mpvFilter=mpvFilter;
    }

    static PlaybackAudioPreset fromKey(String key){
        if(key!=null){
            for(PlaybackAudioPreset preset:values()){
                if(preset.key.equals(key))return preset;
            }
        }
        return ORIGINAL;
    }
}
