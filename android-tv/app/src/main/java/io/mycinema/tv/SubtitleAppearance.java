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

    enum TextColor {
        WHITE("white","白色（默认）","#FFFFFFFF"),
        WARM_YELLOW("yellow","暖黄","#FFF5D76E"),
        ICE_CYAN("cyan","浅青","#FFB8F2FF");

        final String key,label,mpvValue;
        TextColor(String key,String label,String mpvValue){this.key=key;this.label=label;this.mpvValue=mpvValue;}
        static TextColor fromKey(String key){
            for(TextColor c:values())if(c.key.equals(key))return c;
            return WHITE;
        }
    }

    enum BorderStyle {
        LIGHT("light","细描边",1.5),
        NORMAL("normal","标准描边",3.0),
        BOLD("bold","加粗描边",4.5);

        final String key,label;
        final double mpvValue;
        BorderStyle(String key,String label,double mpvValue){this.key=key;this.label=label;this.mpvValue=mpvValue;}
        static BorderStyle fromKey(String key){
            for(BorderStyle b:values())if(b.key.equals(key))return b;
            return NORMAL;
        }
    }

    enum BackgroundStyle {
        NONE("none","无底框","#00000000"),
        TRANSLUCENT("translucent","半透明黑","#80000000"),
        DARK("dark","深黑底框","#C0000000");

        final String key,label,mpvValue;
        BackgroundStyle(String key,String label,String mpvValue){this.key=key;this.label=label;this.mpvValue=mpvValue;}
        static BackgroundStyle fromKey(String key){
            for(BackgroundStyle bg:values())if(bg.key.equals(key))return bg;
            return NONE;
        }
    }

    boolean preservesAss(){return settings.getBoolean(resource+"/preserve-ass",false);}

    void setPreserveAss(boolean preserve){
        String key=resource+"/preserve-ass";
        if(preserve)settings.edit().putBoolean(key,true).apply();
        else settings.edit().remove(key).apply();
    }

    TextColor textColor(){return TextColor.fromKey(settings.getString(resource+"/sub-color",TextColor.WHITE.key));}

    void setTextColor(TextColor color){
        String key=resource+"/sub-color";
        if(color==null||color==TextColor.WHITE)settings.edit().remove(key).apply();
        else settings.edit().putString(key,color.key).apply();
    }

    BorderStyle borderStyle(){return BorderStyle.fromKey(settings.getString(resource+"/sub-border",BorderStyle.NORMAL.key));}

    void setBorderStyle(BorderStyle border){
        String key=resource+"/sub-border";
        if(border==null||border==BorderStyle.NORMAL)settings.edit().remove(key).apply();
        else settings.edit().putString(key,border.key).apply();
    }

    BackgroundStyle backgroundStyle(){return BackgroundStyle.fromKey(settings.getString(resource+"/sub-back",BackgroundStyle.NONE.key));}

    void setBackgroundStyle(BackgroundStyle bg){
        String key=resource+"/sub-back";
        if(bg==null||bg==BackgroundStyle.NONE)settings.edit().remove(key).apply();
        else settings.edit().putString(key,bg.key).apply();
    }
}
