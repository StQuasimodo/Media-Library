package io.mycinema.tv;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Additive tables in the media database; old resource IDs and progress stay addressable. */
final class QuarkScanStore {
    static void create(SQLiteDatabase db){
        db.execSQL("CREATE TABLE scan_files(root TEXT NOT NULL,id TEXT NOT NULL,stamp TEXT NOT NULL,grp TEXT NOT NULL,present INTEGER NOT NULL,PRIMARY KEY(root,id))");
        db.execSQL("CREATE INDEX scan_files_group ON scan_files(root,grp,present)");
        db.execSQL("CREATE TABLE scan_groups(root TEXT NOT NULL,grp TEXT NOT NULL,hint TEXT NOT NULL,candidates TEXT NOT NULL DEFAULT '[]',state TEXT NOT NULL DEFAULT 'pending',film TEXT NOT NULL DEFAULT '',PRIMARY KEY(root,grp))");
        db.execSQL("CREATE TABLE scan_history(id INTEGER PRIMARY KEY,root TEXT NOT NULL,at INTEGER NOT NULL,mode TEXT NOT NULL,result TEXT NOT NULL,summary TEXT NOT NULL)");
        db.execSQL("CREATE INDEX scan_history_root ON scan_history(root,id)");
        createMatching(db);
    }
    static void createMatching(SQLiteDatabase db){
        db.execSQL("ALTER TABLE scan_groups ADD COLUMN auto_hold INTEGER NOT NULL DEFAULT 0");
        db.execSQL("CREATE TABLE scan_match_memory(root TEXT NOT NULL,parent TEXT NOT NULL,alias TEXT NOT NULL,film TEXT NOT NULL,PRIMARY KEY(root,parent,alias,film))");
        db.execSQL("CREATE INDEX scan_match_memory_alias ON scan_match_memory(root,alias)");
        db.execSQL("CREATE TABLE scan_match_history(id INTEGER PRIMARY KEY AUTOINCREMENT,root TEXT NOT NULL,grp TEXT NOT NULL,film TEXT NOT NULL,at INTEGER NOT NULL,title TEXT NOT NULL,reason TEXT NOT NULL,files TEXT NOT NULL,snapshot TEXT,undone INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE INDEX scan_match_history_root ON scan_match_history(root,id)");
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
        final boolean hold;
        Group(Cursor c)throws Exception{
            key=c.getString(0);hint=Json.object(c.getString(1));candidates=new JSONArray(c.getString(2));
            state=c.getString(3);film=c.getString(4);
            hold=c.getInt(5)!=0;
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
        try(Cursor c=db.rawQuery("SELECT grp,hint,candidates,state,film,auto_hold FROM scan_groups g WHERE root=? "
            +"AND EXISTS (SELECT 1 FROM scan_files f WHERE f.root=g.root AND f.grp=g.grp AND f.present=1)"
            +" ORDER BY CASE state WHEN 'pending' THEN 0 WHEN 'linked' THEN 1 ELSE 2 END,grp",new String[]{root})){
            while(c.moveToNext())if(selected==null||selected.contains(c.getString(0)))result.add(new Group(c));
        }
        return result;
    }

    Set<String> deferred(String root){
        Set<String> keys=new HashSet<>();
        try(Cursor c=db.rawQuery("SELECT grp FROM scan_groups WHERE root=? AND state='pending' AND auto_hold=0",new String[]{root})){
            while(c.moveToNext())keys.add(c.getString(0));
        }
        return keys;
    }

    Group group(String root,String key)throws Exception{
        try(Cursor c=db.rawQuery("SELECT grp,hint,candidates,state,film,auto_hold FROM scan_groups WHERE root=? AND grp=?",new String[]{root,key})){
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

    static int link(SQLiteDatabase db,String schema,String root,String key,Library.Item film,boolean manual,String reason,boolean created){
        List<String> linked=new ArrayList<>();
        for(Member member:members(db,schema,root,key)){
            if(!member.eligible())continue;
            ContentValues values=new ContentValues();values.put("film_id",film.id());
            if(manual){Json.put(member.file,"associationManual",true);values.put("json",member.file.toString());}
            if(db.update(schema+"files",values,"id=?",new String[]{member.id})>0)linked.add(member.id);
        }
        if(!linked.isEmpty()){
            ContentValues group=new ContentValues();group.put("film",film.id());group.put("state","linked");
            group.put("auto_hold",0);
            db.update(schema+"scan_groups",group,"root=? AND grp=?",new String[]{root,key});
            if(manual)remember(db,schema,root,key,film);
            else record(db,schema,root,key,film,reason,linked,created);
        }
        return linked.size();
    }

    interface Check {void verify()throws Exception;}

    private interface AttachedWork {int run(SQLiteDatabase db)throws Exception;}
    private static int together(Context context,Library library,AttachedWork work)throws Exception{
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
                int result=work.run(attached);
                attached.setTransactionSuccessful();
                return result;
            }finally{attached.endTransaction();}
        }finally{attached.execSQL("DETACH DATABASE scanmedia");}
    }
    // The film and its first file links commit together across rollback-journal databases.
    int importAndLink(Context context,Library library,String root,String group,JSONObject candidate,
                      boolean manual,String reason,Check check)throws Exception{
        return together(context,library,attached->{
            check.verify();
            boolean eligible=false;
            for(Member member:members(attached,"scanmedia.",root,group))if(member.eligible()){eligible=true;break;}
            if(!eligible)return 0;
            String externalKey=Json.text(candidate,"mediaType")+":"+Json.text(candidate,"externalId");
            boolean created=!exists(attached,"SELECT 1 FROM films WHERE external_key=?",externalKey);
            Library.Item film=library.saveCandidate(candidate);
            int added=link(attached,"scanmedia.",root,group,film,manual,reason,created);
            if(added==0&&created)library.remove(film.id());
            check.verify();
            return added;
        });
    }

    private static boolean exists(SQLiteDatabase db,String sql,String... args){
        try(Cursor row=db.rawQuery(sql,args)){return row.moveToFirst();}
    }

    void holdAutomatic(String root,String group,boolean hold){
        db.execSQL("UPDATE scan_groups SET auto_hold=? WHERE root=? AND grp=?",new Object[]{hold?1:0,root,group});
    }

    Set<String> memory(String root,String group,JSONObject hint){
        Set<String> parents=new HashSet<>();
        for(Member member:members(root,group))parents.add(Json.text(member.file,"parent"));
        Set<String> local=new LinkedHashSet<>(),all=new LinkedHashSet<>();
        try(Cursor c=db.rawQuery("SELECT parent,film FROM scan_match_memory WHERE root=? AND alias=?",
            new String[]{root,QuarkMatch.normal(Json.text(hint,"title"))})){
            while(c.moveToNext()){
                all.add(c.getString(1));
                if(parents.contains(c.getString(0)))local.add(c.getString(1));
            }
        }
        return local.isEmpty()&&hint.optInt("year",-1)>=0?all:local;
    }

    private static void remember(SQLiteDatabase db,String schema,String root,String group,Library.Item film){
        for(Member member:members(db,schema,root,group)){
            if(!film.id().equals(member.film))continue;
            JSONObject info=member.file.optJSONObject("info");
            String parent=Json.text(member.file,"parent");
            String original=QuarkMatch.normal(info==null?"":Json.text(info,"title"));
            if(!original.isEmpty())db.execSQL("DELETE FROM "+schema+"scan_match_memory WHERE root=? AND parent=? AND alias=? AND film<>?",
                new String[]{root,parent,original,film.id()});
            for(String value:new String[]{original,film.title(),film.seriesTitle(),Json.text(film.film,"originalTitle")}){
                String alias=QuarkMatch.normal(value);
                if(alias.length()<2)continue;
                ContentValues memory=new ContentValues();memory.put("root",root);memory.put("parent",parent);
                memory.put("alias",alias);memory.put("film",film.id());
                db.insertWithOnConflict(schema+"scan_match_memory",null,memory,SQLiteDatabase.CONFLICT_IGNORE);
            }
        }
    }

    private static String snapshot(Library.Item film){return new JSONArray().put(film.film).put(film.entry).toString();}

    private static void record(SQLiteDatabase db,String schema,String root,String group,Library.Item film,String reason,
                               List<String> files,boolean created){
        ContentValues event=new ContentValues();event.put("root",root);event.put("grp",group);event.put("film",film.id());
        event.put("at",System.currentTimeMillis());event.put("title",film.title());event.put("reason",reason);
        event.put("files",new JSONArray(files).toString());
        if(created)event.put("snapshot",snapshot(film));
        db.insertOrThrow(schema+"scan_match_history",null,event);
        db.execSQL("DELETE FROM "+schema+"scan_match_history WHERE root=? AND id IN (SELECT id FROM "+schema
            +"scan_match_history WHERE root=? ORDER BY id DESC LIMIT -1 OFFSET 50)",new String[]{root,root});
    }

    JSONArray matchHistory(String root)throws Exception{
        JSONArray result=new JSONArray();
        try(Cursor c=db.rawQuery("SELECT id,at,title,reason,files,snapshot IS NOT NULL,undone FROM scan_match_history WHERE root=? ORDER BY id DESC LIMIT 50",new String[]{root})){
            while(c.moveToNext()){
                JSONObject row=new JSONObject();Json.put(row,"id",c.getLong(0));Json.put(row,"at",c.getLong(1));
                Json.put(row,"title",c.getString(2));Json.put(row,"reason",c.getString(3));
                Json.put(row,"count",new JSONArray(c.getString(4)).length());Json.put(row,"created",c.getInt(5)!=0);
                Json.put(row,"undone",c.getInt(6)!=0);result.put(row);
            }
        }
        return result;
    }

    int undo(Context context,Library library,String root,long id,Check check)throws Exception{
        return together(context,library,attached->{
            final String group,film,saved;
            final JSONArray ids;
            String eventId=Long.toString(id);
            try(Cursor c=attached.rawQuery("SELECT grp,film,snapshot,files FROM scanmedia.scan_match_history WHERE root=? AND id=? AND undone=0",new String[]{root,eventId})){
                if(!c.moveToFirst())throw new IllegalArgumentException("此匹配已撤销或已被人工调整。");
                group=c.getString(0);film=c.getString(1);saved=c.getString(2);ids=new JSONArray(c.getString(3));
            }
            int removed=0;
            boolean hasProgress=false;
            for(int i=0;i<ids.length();i++){
                check.verify();
                String file=ids.getString(i);
                try(Cursor c=attached.rawQuery("SELECT json FROM scanmedia.files WHERE id=? AND film_id=?",new String[]{file,film})){
                    if(!c.moveToFirst()||Json.object(c.getString(0)).optBoolean("associationManual"))continue;
                }
                hasProgress|=exists(attached,"SELECT 1 FROM scanmedia.progress WHERE id=?",file);
                ContentValues link=new ContentValues();link.put("film_id","");
                removed+=attached.update("scanmedia.files",link,"id=? AND film_id=?",new String[]{file,film});
                attached.execSQL("UPDATE scanmedia.scan_groups SET film='',state='review',auto_hold=1 WHERE root=? AND grp IN"
                    +" (SELECT grp FROM scanmedia.scan_files WHERE root=? AND id=?)",new String[]{root,root,file});
            }
            attached.execSQL("UPDATE scanmedia.scan_groups SET film='',state='review',auto_hold=1 WHERE root=? AND grp=?",new String[]{root,group});
            attached.execSQL("UPDATE scanmedia.scan_match_history SET undone=1 WHERE id=?",new String[]{eventId});
            if(removed>0&&saved!=null&&!hasProgress&&!exists(attached,"SELECT 1 FROM scanmedia.files WHERE film_id=?",film)
                &&library.memberships(film).isEmpty()&&library.resources(film).isEmpty()){
                Library.Item item=null;
                try{item=library.get(film);}catch(IllegalArgumentException missing){/* Already removed. */}
                if(item!=null&&saved.equals(snapshot(item)))library.remove(film);
            }
            check.verify();
            return removed;
        });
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
