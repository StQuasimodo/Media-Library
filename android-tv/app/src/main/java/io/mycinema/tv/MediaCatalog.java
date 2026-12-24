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
    MediaCatalog(Context context){super(context,"media-sources.db",null,3);this.context=context.getApplicationContext();getWritableDatabase();}
    @Override public void onCreate(SQLiteDatabase db){db.execSQL("CREATE TABLE files(id TEXT PRIMARY KEY,json TEXT NOT NULL,film_id TEXT NOT NULL DEFAULT '')");db.execSQL("CREATE TABLE progress(id TEXT PRIMARY KEY,position INTEGER NOT NULL,duration INTEGER NOT NULL)");QuarkScanStore.create(db);}
    @Override public void onUpgrade(SQLiteDatabase db,int oldVersion,int newVersion){
        if(oldVersion==1&&newVersion==3)QuarkScanStore.create(db);
        else if(oldVersion==2&&newVersion==3)QuarkScanStore.createMatching(db);
        else throw new IllegalStateException("媒体目录版本不兼容。");
    }
    synchronized JSONObject put(MediaSources.Entry file,String film){
        String root="";if(file.source.equals("quark")){QuarkDavManager dav=CinemaApplication.dav(context);if(dav.enabled())root=dav.rootId();}
        return put(file,film,root);
    }
    synchronized JSONObject put(MediaSources.Entry file,String film,String verifiedRoot){
        return put(file,film,verifiedRoot,null,false);
    }
    synchronized JSONObject put(MediaSources.Entry file,String film,String verifiedRoot,JSONObject info,boolean rematch){
        JSONObject old=get(file.key()),data=file.json();
        if(info==null){
            JSONObject saved=old==null?null:old.optJSONObject("info");
            boolean keepContext=file.source.equals("quark")&&saved!=null&&saved.has("mediaType")
                &&file.name.equals(Json.text(old,"name"))&&file.parent.equals(Json.text(old,"parent"))
                &&verifiedRoot.equals(Json.text(old,"davRoot"));
            info=keepContext?saved:ResourceName.parse(file.name);
        }
        Json.put(data,"info",info);
        if(old!=null&&old.optBoolean("associationManual"))Json.put(data,"associationManual",true);
        if(old!=null&&old.has("ignored"))Json.put(data,"ignored",old.optBoolean("ignored"));
        if(old!=null&&old.optJSONObject("desktopMatch")!=null){
            JSONObject match=Json.copy(old.optJSONObject("desktopMatch"));
            if(match.optBoolean("pending")&&file.source.equals("quark")&&Json.text(match,"rootId").equals(verifiedRoot)){
                Json.put(match,"pending",false);Json.put(old,"filmId",Json.text(match,"filmId"));Json.put(old,"associationManual",true);Json.put(data,"associationManual",true);
            }
            Json.put(data,"desktopMatch",match);
        }
        ContentValues v=new ContentValues();v.put("id",file.key());v.put("json",data.toString());v.put("film_id",old==null?film:old.optBoolean("associationManual")?Json.text(old,"filmId"):rematch||Json.text(old,"filmId").isEmpty()?film:Json.text(old,"filmId"));
        getWritableDatabase().insertWithOnConflict("files",null,v,SQLiteDatabase.CONFLICT_REPLACE);return get(file.key());
    }
    synchronized JSONObject get(String key){try(Cursor c=getReadableDatabase().rawQuery("SELECT json,film_id FROM files WHERE id=?",new String[]{key})){if(!c.moveToFirst())return null;JSONObject data=Json.object(c.getString(0));Json.put(data,"filmId",c.getString(1));return data;}}
    synchronized List<DetailPlayback.Resource> forFilm(String film){
        List<DetailPlayback.Resource> result=new ArrayList<>();
        String mounted= CinemaApplication.dav(context).enabled()?CinemaApplication.dav(context).rootId():"";
        try(Cursor rows=getReadableDatabase().rawQuery(
                "SELECT files.json, progress.position, progress.duration FROM files LEFT JOIN progress ON files.id=progress.id "
                +"WHERE film_id=? AND NOT EXISTS (SELECT 1 FROM scan_files s WHERE s.root=? AND s.id=files.id AND s.present=0)",
                new String[]{film,mounted})){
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
    synchronized void ignore(String key,boolean ignored){
        JSONObject data=get(key);
        if(data==null)throw new IllegalArgumentException("文件记录不存在。");
        data.remove("filmId");data.remove("desktopMatch");
        Json.put(data,"ignored",ignored);Json.put(data,"associationManual",ignored);
        ContentValues values=new ContentValues();values.put("json",data.toString());values.put("film_id","");
        getWritableDatabase().update("files",values,"id=?",new String[]{key});
    }
    synchronized void forget(String source){
        SQLiteDatabase db=getWritableDatabase();
        db.beginTransaction();
        try{
            db.delete("files","id LIKE ?",new String[]{source+":%"});
            db.delete("progress","id LIKE ?",new String[]{source+":%"});
            if("quark".equals(source))for(String table:new String[]{"scan_files","scan_groups","scan_history","scan_match_memory","scan_match_history"})db.delete(table,null,null);
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    synchronized long position(String key){try(Cursor c=getReadableDatabase().rawQuery("SELECT position,duration FROM progress WHERE id=?",new String[]{key})){if(!c.moveToFirst())return 0;long time=c.getLong(0),length=c.getLong(1);return resumePosition(time,length);}}
    private static long resumePosition(long position,long duration){
        return duration>0&&duration-position<15000?0:position;
    }
    synchronized void progress(String key,long time,long duration){if(time<0)return;ContentValues values=new ContentValues();values.put("id",key);values.put("position",time);values.put("duration",duration);getWritableDatabase().insertWithOnConflict("progress",null,values,SQLiteDatabase.CONFLICT_REPLACE);}
}
