package io.mycinema.tv;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Additive tables in the media database; old resource IDs and progress stay addressable. */
final class QuarkScanStore {
    static void create(SQLiteDatabase db){
        db.execSQL("CREATE TABLE scan_files(root TEXT NOT NULL,id TEXT NOT NULL,stamp TEXT NOT NULL,grp TEXT NOT NULL,present INTEGER NOT NULL,PRIMARY KEY(root,id))");
        db.execSQL("CREATE INDEX scan_files_group ON scan_files(root,grp,present)");
        db.execSQL("CREATE TABLE scan_groups(root TEXT NOT NULL,grp TEXT NOT NULL,hint TEXT NOT NULL,candidates TEXT NOT NULL DEFAULT '[]',state TEXT NOT NULL DEFAULT 'pending',film TEXT NOT NULL DEFAULT '',PRIMARY KEY(root,grp))");
        db.execSQL("CREATE TABLE scan_history(id INTEGER PRIMARY KEY,root TEXT NOT NULL,at INTEGER NOT NULL,mode TEXT NOT NULL,result TEXT NOT NULL,summary TEXT NOT NULL)");
        db.execSQL("CREATE INDEX scan_history_root ON scan_history(root,id)");
    }

    static final class Stamp {
        final String value,group;
        final boolean present,materialized;
        Stamp(Cursor cursor){
            value=cursor.getString(1);group=cursor.getString(2);
            present=cursor.getInt(3)!=0;materialized=cursor.getInt(4)!=0;
        }
    }

    static final class Group {
        final String key,state,film;
        final JSONObject hint;
        final JSONArray candidates;
        Group(Cursor c)throws Exception{
            key=c.getString(0);hint=Json.object(c.getString(1));candidates=new JSONArray(c.getString(2));
            state=c.getString(3);film=c.getString(4);
        }
    }

    static final class Member {
        final String id,film;
        final JSONObject file;
        Member(Cursor c){
            id=c.getString(0);file=Json.object(c.getString(1));film=c.getString(2);
        }
        boolean ignored(){return file.optBoolean("ignored");}
        boolean eligible(){
            if(ignored()||file.optBoolean("associationManual")||!film.isEmpty())return false;
            JSONObject previous=file.optJSONObject("desktopMatch");
            return previous==null||!previous.optBoolean("pending");
        }
    }

    final MediaCatalog catalog;
    private final SQLiteDatabase db;
    QuarkScanStore(MediaCatalog catalog){this.catalog=catalog;db=catalog.getWritableDatabase();}
    SQLiteDatabase database(){return db;}

    Map<String,Stamp> index(String root){
        Map<String,Stamp> result=new LinkedHashMap<>();
        try(Cursor c=db.rawQuery("SELECT s.id,s.stamp,s.grp,s.present, f.id IS NOT NULL FROM scan_files s "
            +"LEFT JOIN files f ON f.id=s.id WHERE s.root=?",new String[]{root})){
            while(c.moveToNext())result.put(c.getString(0),new Stamp(c));
        }
        return result;
    }

    void upsert(String root,String key,String stamp,String group,JSONObject hint){
        ContentValues row=new ContentValues();
        row.put("root",root);row.put("id",key);row.put("stamp",stamp);row.put("grp",group);row.put("present",1);
        if(db.insertWithOnConflict("scan_files",null,row,SQLiteDatabase.CONFLICT_REPLACE)<0)throw new IllegalStateException("无法保存夸克索引。");
        ContentValues created=new ContentValues();
        created.put("root",root);created.put("grp",group);created.put("hint",hint.toString());
        db.insertWithOnConflict("scan_groups",null,created,SQLiteDatabase.CONFLICT_IGNORE);
    }

    void missing(String root,String key){
        ContentValues values=new ContentValues();values.put("present",0);
        db.update("scan_files",values,"root=? AND id=?",new String[]{root,key});
    }

    List<Group> groups(String root)throws Exception{return groups(root,null);}
    List<Group> groups(String root,java.util.Set<String> selected)throws Exception{
        List<Group> result=new ArrayList<>();
        if(selected!=null&&selected.isEmpty())return result;
        try(Cursor c=db.rawQuery("SELECT grp,hint,candidates,state,film FROM scan_groups g WHERE root=? "
            +"AND EXISTS (SELECT 1 FROM scan_files f WHERE f.root=g.root AND f.grp=g.grp AND f.present=1)"
            +" ORDER BY CASE state WHEN 'pending' THEN 0 WHEN 'linked' THEN 1 ELSE 2 END,grp",new String[]{root})){
            while(c.moveToNext())if(selected==null||selected.contains(c.getString(0)))result.add(new Group(c));
        }
        return result;
    }

    Group group(String root,String key)throws Exception{
        try(Cursor c=db.rawQuery("SELECT grp,hint,candidates,state,film FROM scan_groups WHERE root=? AND grp=?",new String[]{root,key})){
            if(c.moveToFirst())return new Group(c);
        }
        throw new IllegalArgumentException("资源分组已变化，请重新扫描。");
    }

    void candidates(String root,String group,JSONArray candidates,String state){
        ContentValues values=new ContentValues();values.put("state",state);values.put("candidates",candidates.toString());
        db.update("scan_groups",values,"root=? AND grp=?",new String[]{root,group});
    }

    List<Member> members(String root,String group){return members(db,"",root,group);}
    private static List<Member> members(SQLiteDatabase db,String schema,String root,String group){
        List<Member> result=new ArrayList<>();
        String sql="SELECT f.id,f.json,f.film_id FROM "+schema+"scan_files s JOIN "+schema+"files f ON f.id=s.id"
            +" WHERE s.root=? AND s.present=1"+(group==null?"":" AND s.grp=?")+" ORDER BY f.id";
        try(Cursor c=db.rawQuery(sql,group==null?new String[]{root}:new String[]{root,group})){
            while(c.moveToNext())result.add(new Member(c));
        }
        return result;
    }

    static int link(SQLiteDatabase db,String schema,String root,String key,String film,boolean manual){
        int count=0;
        for(Member member:members(db,schema,root,key)){
            if(!member.eligible())continue;
            ContentValues values=new ContentValues();values.put("film_id",film);
            if(manual){Json.put(member.file,"associationManual",true);values.put("json",member.file.toString());}
            count+=db.update(schema+"files",values,"id=?",new String[]{member.id});
        }
        if(count>0){
            ContentValues group=new ContentValues();group.put("film",film);group.put("state","linked");
            db.update(schema+"scan_groups",group,"root=? AND grp=?",new String[]{root,key});
        }
        return count;
    }

    interface Check {void verify()throws Exception;}

    // The film and its first file links commit together across rollback-journal databases.
    int importAndLink(Context context,Library library,String root,String group,JSONObject candidate,
                      boolean manual,Check check)throws Exception{
        SQLiteDatabase attached=library.getWritableDatabase();
        attached.execSQL("ATTACH DATABASE ? AS scanmedia",new Object[]{context.getDatabasePath("media-sources.db").getPath()});
        try{
            for(String name:new String[]{"main","scanmedia"})
                try(Cursor mode=attached.rawQuery("PRAGMA "+name+".journal_mode",null)){
                    if(!mode.moveToFirst()||!java.util.Arrays.asList("delete","truncate","persist").contains(mode.getString(0)))
                        throw new IllegalStateException("当前数据库无法联合保存收藏与资源。");
                }
            attached.beginTransaction();
            try{
                check.verify();
                boolean eligible=false;
                for(Member member:members(attached,"scanmedia.",root,group))if(member.eligible()){eligible=true;break;}
                if(!eligible)return 0;
                String film=library.saveCandidate(candidate).id();
                int added=link(attached,"scanmedia.",root,group,film,manual);
                check.verify();
                if(added>0)attached.setTransactionSuccessful();
                return added;
            }finally{attached.endTransaction();}
        }finally{attached.execSQL("DETACH DATABASE scanmedia");}
    }

    JSONObject totals(String root){
        int matched=0,ignored=0,unmatched=0,total=0;
        for(Member member:members(root,null)){
            total++;
            if(member.ignored())ignored++;
            else if(!member.film.isEmpty())matched++;
            else unmatched++;
        }
        JSONObject result=new JSONObject();
        Json.put(result,"total",total);Json.put(result,"matched",matched);Json.put(result,"ignored",ignored);
        Json.put(result,"unmatched",unmatched);
        return result;
    }

    void history(String root,String mode,String result,JSONObject summary){
        ContentValues values=new ContentValues();values.put("root",root);values.put("at",System.currentTimeMillis());
        values.put("mode",mode);values.put("result",result);values.put("summary",summary.toString());
        db.insertOrThrow("scan_history",null,values);
        db.execSQL("DELETE FROM scan_history WHERE root=? AND id IN (SELECT id FROM scan_history WHERE root=? ORDER BY id DESC LIMIT -1 OFFSET 30)",new Object[]{root,root});
    }

    JSONArray history(String root){
        JSONArray rows=new JSONArray();
        try(Cursor c=db.rawQuery("SELECT at,mode,result,summary FROM scan_history WHERE root=? ORDER BY id DESC LIMIT 30",new String[]{root})){
            while(c.moveToNext()){
                JSONObject row=Json.object(c.getString(3));Json.put(row,"at",c.getLong(0));
                Json.put(row,"mode",c.getString(1));Json.put(row,"result",c.getString(2));rows.put(row);
            }
        }
        return rows;
    }
}
