package io.mycinema.tv;

import android.content.Context;
import android.content.SharedPreferences;

/** mpv text appearance saved for the same resource and version as subtitle timing. */
final class SubtitleAppearance {
    enum Setting {
        PRIMARY_POSITION("主字幕位置","sub-pos",90,65,95,5,"上移","下移"),
        SECONDARY_POSITION("副字幕位置","secondary-sub-pos",8,3,38,5,"上移","下移"),
        TEXT_SIZE("文字字号（双轨）","sub-scale",100,70,150,10,"缩小","放大");

        final String label,property,decrease,increase;
        final int defaultValue,min,max,step;

        Setting(String label,String property,int defaultValue,int min,int max,int step,String decrease,String increase){
            this.label=label;
            this.property=property;
            this.defaultValue=defaultValue;
            this.min=min;
            this.max=max;
            this.step=step;
            this.decrease=decrease;
            this.increase=increase;
        }

        int clamp(int value){return Math.max(min,Math.min(max,value));}
        double nativeValue(int value){return this==TEXT_SIZE?value/100.0:value;}
    }

    private final SharedPreferences settings;
    private final String resource;

    SubtitleAppearance(Context context,String mediaKey,String variant){
        settings=context.getSharedPreferences("tv-subtitle-appearance",Context.MODE_PRIVATE);
        resource=CloudProgressData.key(mediaKey,variant);
    }

    int value(Setting setting){
        return setting.clamp(settings.getInt(resource+"/"+setting.property,setting.defaultValue));
    }

    void save(Setting setting,int value){
        String key=resource+"/"+setting.property;
        if(value==setting.defaultValue)settings.edit().remove(key).apply();
        else settings.edit().putInt(key,setting.clamp(value)).apply();
    }

    boolean preservesAss(){return settings.getBoolean(resource+"/preserve-ass",false);}

    void setPreserveAss(boolean preserve){
        String key=resource+"/preserve-ass";
        if(preserve)settings.edit().putBoolean(key,true).apply();
        else settings.edit().remove(key).apply();
    }
}
