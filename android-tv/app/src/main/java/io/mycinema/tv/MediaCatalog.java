package io.mycinema.tv;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

/** Separate additive catalog: existing collection DB/schema and backups stay readable. */
final class MediaCatalog extends SQLiteOpenHelper {
    private final Context context;
    MediaCatalog(Context context){super(context,"media-sources.db",null,1);this.context=context.getApplicationContext();getWritableDatabase();}
    @Override public void onCreate(SQLiteDatabase db){db.execSQL("CREATE TABLE files(id TEXT PRIMARY KEY,json TEXT NOT NULL,film_id TEXT NOT NULL DEFAULT '')");db.execSQL("CREATE TABLE progress(id TEXT PRIMARY KEY,position INTEGER NOT NULL,duration INTEGER NOT NULL)");}
    @Override public void onUpgrade(SQLiteDatabase db,int oldVersion,int newVersion){throw new IllegalStateException("媒体目录版本不兼容。");}
    synchronized JSONObject put(MediaSources.Entry file,String film){
        String root="";if(file.source.equals("quark")){QuarkDavManager dav=CinemaApplication.dav(context);if(dav.enabled())root=dav.rootId();}
        return put(file,film,root);
    }
    synchronized JSONObject put(MediaSources.Entry file,String film,String verifiedRoot){
        JSONObject old=get(file.key()),data=file.json();Json.put(data,"info",ResourceName.parse(file.name));
        if(old!=null&&old.optBoolean("associationManual"))Json.put(data,"associationManual",true);
        if(old!=null&&old.has("ignored"))Json.put(data,"ignored",old.optBoolean("ignored"));
        if(old!=null&&old.optJSONObject("desktopMatch")!=null){
            JSONObject match=Json.copy(old.optJSONObject("desktopMatch"));
            if(match.optBoolean("pending")&&file.source.equals("quark")&&Json.text(match,"rootId").equals(verifiedRoot)){
                Json.put(match,"pending",false);Json.put(old,"filmId",Json.text(match,"filmId"));Json.put(old,"associationManual",true);Json.put(data,"associationManual",true);
            }
            Json.put(data,"desktopMatch",match);
        }
        ContentValues v=new ContentValues();v.put("id",file.key());v.put("json",data.toString());v.put("film_id",old==null?film:old.optBoolean("associationManual")?Json.text(old,"filmId"):Json.text(old,"filmId").isEmpty()?film:Json.text(old,"filmId"));
        getWritableDatabase().insertWithOnConflict("files",null,v,SQLiteDatabase.CONFLICT_REPLACE);return get(file.key());
    }
    synchronized JSONObject get(String key){try(Cursor c=getReadableDatabase().rawQuery("SELECT json,film_id FROM files WHERE id=?",new String[]{key})){if(!c.moveToFirst())return null;JSONObject data=Json.object(c.getString(0));Json.put(data,"filmId",c.getString(1));return data;}}
    synchronized List<DetailPlayback.Resource> forFilm(String film){
        List<DetailPlayback.Resource> result=new ArrayList<>();
        try(Cursor rows=getReadableDatabase().rawQuery(
                "SELECT files.json, progress.position, progress.duration FROM files LEFT JOIN progress ON files.id=progress.id WHERE film_id=?",new String[]{film})){
            while(rows.moveToNext()){
                long position=resumePosition(rows.getLong(1),rows.getLong(2));
                result.add(new DetailPlayback.Resource(Json.object(rows.getString(0)),position));
            }
        }
        java.util.Collections.sort(result,(a,b)->{
            int byName=Json.text(a.file,"name").compareToIgnoreCase(Json.text(b.file,"name"));
            return byName==0?a.key.compareTo(b.key):byName;
        });
        return result;
    }
    synchronized void associate(String key,String film){JSONObject data=get(key);if(data==null)throw new IllegalArgumentException("文件记录不存在。");Json.put(data,"associationManual",true);Json.put(data,"ignored",false);data.remove("desktopMatch");data.remove("filmId");ContentValues values=new ContentValues();values.put("json",data.toString());values.put("film_id",film);getWritableDatabase().update("files",values,"id=?",new String[]{key});}
    synchronized void ignore(String key,boolean ignored){associate(key,"");JSONObject data=get(key);data.remove("filmId");Json.put(data,"ignored",ignored);Json.put(data,"associationManual",ignored);ContentValues values=new ContentValues();values.put("json",data.toString());getWritableDatabase().update("files",values,"id=?",new String[]{key});}
    synchronized void forget(String source){getWritableDatabase().delete("files","id LIKE ?",new String[]{source+":%"});getWritableDatabase().delete("progress","id LIKE ?",new String[]{source+":%"});}
    synchronized long position(String key){try(Cursor c=getReadableDatabase().rawQuery("SELECT position,duration FROM progress WHERE id=?",new String[]{key})){if(!c.moveToFirst())return 0;long time=c.getLong(0),length=c.getLong(1);return resumePosition(time,length);}}
    private static long resumePosition(long position,long duration){
        return duration>0&&duration-position<15000?0:position;
    }
    synchronized void progress(String key,long time,long duration){if(time<0)return;ContentValues values=new ContentValues();values.put("id",key);values.put("position",time);values.put("duration",duration);getWritableDatabase().insertWithOnConflict("progress",null,values,SQLiteDatabase.CONFLICT_REPLACE);}
}
