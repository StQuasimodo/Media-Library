package io.mycinema.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.sqlite.SQLiteDatabase;
import android.os.Process;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** One device-local worker for inventory and matching; no media download or background service. */
final class QuarkScanner {
    private static final int MAX_ENTRIES=20_000, MAX_DIRECTORIES=200, MAX_VIDEOS=5_000;
    private static final long SEARCH_CACHE_MS=TimeUnit.MINUTES.toMillis(30);
    private final Context context;
    private final SharedPreferences settings;
    private final JSONObject policy;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Map<String,SearchCache> searches=new LinkedHashMap<>(32,.75f,true);
    private volatile NetworkScope active;
    private volatile String status="";
    private volatile int revision,collectionRevision;
    private int players;

    QuarkScanner(Context context){
        this.context=context.getApplicationContext();
        settings=context.getSharedPreferences("quark-scanner",Context.MODE_PRIVATE);
        JSONObject loaded;
        try{loaded=Json.object(new String(TmdbClient.read(context.getAssets().open("quark-match-policy.json"),4096),StandardCharsets.UTF_8));}
        catch(Exception unavailable){loaded=new JSONObject();}
        policy=loaded;
    }

    boolean enabled(){return settings.getBoolean("automatic",true);}
    boolean autoImport(){return settings.getBoolean("autoImport",true);}
    int interval(){return settings.getInt("interval",60);}
    String mode(){return settings.getString("matchMode","smart");}
    void mode(String value){if(policy.has(value))settings.edit().putString("matchMode",value).apply();}
    void configure(boolean automatic,boolean importing,int minutes){
        settings.edit().putBoolean("automatic",automatic).putBoolean("autoImport",importing).putInt("interval",minutes).apply();
    }
    boolean busy(){return active!=null;}
    String status(){return status;}
    int revision(){return revision;}
    int collectionRevision(){return collectionRevision;}
    synchronized void playerStarted(){players++;cancel();}
    synchronized void playerStopped(){players=Math.max(0,players-1);}
    synchronized void cancel(){if(active!=null){status="正在取消…";active.close();}}

    synchronized void checkAutomatic(){
        if(!enabled()||players>0||busy())return;
        QuarkDavManager mount=CinemaApplication.dav(context);
        if(!mount.enabled())return;
        long now=System.currentTimeMillis(),last=settings.getLong("attempt:"+mount.rootId(),0);
        if(last<=now&&now-last<TimeUnit.MINUTES.toMillis(interval()))return;
        if(new MediaSources(context).connected("quark"))scan(false);
    }

    synchronized boolean scan(boolean full){
        return start(full?"全量扫描":"增量扫描",true,session->{
            settings.edit().putLong("attempt:"+session.root,System.currentTimeMillis()).apply();
            if(full)searches.clear();
            Set<String> changed=inventory(session,full);
            changed.addAll(session.store.deferred(session.root));
            match(session,changed,full);
        });
    }

    boolean retry(){return start("重试待匹配",true,session->match(session,null,true));}

    boolean rematch(String key){
        return start("重新匹配",false,session->{
            QuarkScanStore.Group group=session.store.group(session.root,key);
            if(!needsMatch(session,group))throw new IllegalArgumentException("请先撤销关联或恢复忽略，再重新匹配。");
            session.store.holdAutomatic(session.root,key,false);
            match(session,Collections.singleton(key),true);
        });
    }

    boolean undo(long id){
        return start("撤销自动匹配",false,session->{
            session.check();
            int removed=session.store.undo(context,session.library,session.root,id,session::check);
            if(removed>0)collectionRevision++;
            status=removed>0?"已撤销 "+removed+" 个资源关联，可在待确认队列修正":"资源关联已被人工调整";
        });
    }

    boolean search(String group,String query){
        return start("搜索影视候选",false,session->{
            JSONObject hint=Json.copy(session.store.group(session.root,group).hint);
            Json.put(hint,"title",query.trim());
            session.store.holdAutomatic(session.root,group,true);
            JSONArray matches=search(session,hint,true);
            session.check();
            session.store.candidates(session.root,group,matches,state(matches));
            status="已更新候选";
        });
    }

    static final class Approval {
        final String group,mediaType,external;
        final int season;
        Approval(String group,String mediaType,String external,int season){
            this.group=group;this.mediaType=mediaType;this.external=external;this.season=season;
        }
    }

    boolean confirm(Approval approval){
        return start("确认入库",false,session->{
            int linked=approve(session,approval);
            status=linked>0?"已入库并关联 "+linked+" 个资源":"资源已处理或移出扫描目录";
        });
    }

    boolean confirmBatch(List<Approval> approvals){
        if(approvals.isEmpty())return false;
        List<Approval> confirmed=new ArrayList<>(approvals);
        return start("批量确认入库",false,session->{
            int linked=0,index=0;
            for(Approval approval:confirmed){
                session.check();
                status="正在确认 · "+(++index)+" / "+confirmed.size();
                linked+=approve(session,approval);
            }
            status="已确认并关联 "+linked+" 个资源";
        });
    }

    private int approve(Session session,Approval approval)throws Exception{
        QuarkScanStore.Group record=session.store.group(session.root,approval.group);
        if(!needsMatch(session,record))return 0;
        for(int i=0;i<record.candidates.length();i++){
            JSONObject candidate=record.candidates.getJSONObject(i);
            if(approval.mediaType.equals(Json.text(candidate,"mediaType"))&&approval.external.equals(Json.text(candidate,"externalId"))){
                int knownSeason=QuarkMatch.season(record.hint);
                return importCandidate(session,record,candidate,knownSeason<0?approval.season:knownSeason,true);
            }
        }
        throw new IllegalArgumentException("候选已变化，请重新选择。");
    }

    boolean link(String group,String film){
        return start("关联收藏",false,session->{
            session.library.get(film);
            int linked=link(session,group,film,true,"人工关联");
            status="已关联 "+linked+" 个资源";
        });
    }

    boolean ignore(String key,boolean ignored){
        return start(ignored?"忽略匹配":"恢复匹配",false,session->{
            session.check();
            session.store.catalog.ignore(key,ignored);
            status=ignored?"已忽略匹配":"已恢复，可重试待匹配";
        });
    }

    boolean confirmHigh(){
        return start("批量确认高置信度",false,session->{
            int linked=0;
            for(QuarkScanStore.Group group:session.store.groups(session.root)){
                session.check();
                JSONObject high=high(group.candidates);
                if(high==null||!needsMatch(session,group))continue;
                linked+=importCandidate(session,group,high,QuarkMatch.season(group.hint),true);
            }
            status="已确认并关联 "+linked+" 个资源";
        });
    }

    private interface Work {void run(Session session)throws Exception;}
    private synchronized boolean start(String mode,boolean history,Work work){
        if(active!=null||players>0)return false;
        QuarkDavManager mount=CinemaApplication.dav(context);
        final String root;
        final long generation;
        synchronized(mount){
            if(!mount.enabled()){status="请先选择并启用夸克影视文件夹。";return false;}
            root=mount.rootId();generation=mount.generation();
        }
        final NetworkScope scope=new NetworkScope().background();
        active=scope;status=mode+"…";
        worker.execute(()->{
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
            String outcome="完成";
            try(MediaCatalog catalog=new MediaCatalog(context);Library library=new Library(context);Artwork artwork=new Artwork(context,scope)){
                Session session=new Session(root,generation,scope,catalog,library,artwork);
                try{
                    session.check();
                    work.run(session);
                    session.check();
                }catch(Exception failure){
                    outcome=scope.cancelled()?"已取消":"失败";
                    status=scope.cancelled()?"已取消，已提交的结果保留。":userMessage(failure);
                }finally{
                    if(history&&mount.generation()==generation){
                        JSONObject totals=session.store.totals(root);
                        for(String key:new String[]{"new","changed","missing","parsed","linked","deferred"})Json.put(totals,key,session.stats.optInt(key));
                        Json.put(totals,"message",status);
                        Json.put(totals,"inventoryComplete",session.stats.optBoolean("inventoryComplete"));
                        session.store.history(root,mode,outcome,totals);
                    }
                }
            }catch(Exception failure){
                status=scope.cancelled()?"已取消。":userMessage(failure);
            }finally{
                scope.close();
                synchronized(this){active=null;revision++;}
            }
        });
        return true;
    }

    private static String userMessage(Exception failure){
        if(failure instanceof IllegalArgumentException||failure instanceof MediaSources.QuarkResponseException){
            String message=failure.getMessage();
            if(message!=null)return message;
        }
        return "扫描或匹配未完成，请检查登录、网络和存储后重试。";
    }

    private final class Session {
        final String root;
        final long generation;
        final NetworkScope scope;
        final QuarkScanStore store;
        final Library library;
        final Artwork artwork;
        final JSONObject stats=new JSONObject();
        final MediaSources sources;
        final SecretStore secret;
        final TmdbClient metadata;
        final String language;
        final String mode=mode();
        final Map<String,List<String>> aliases=new LinkedHashMap<>();
        final Map<String,JSONObject> shows=new LinkedHashMap<>();
        final Set<String> refreshed=new HashSet<>();
        Session(String root,long generation,NetworkScope scope,MediaCatalog catalog,Library library,Artwork artwork){
            this.root=root;this.generation=generation;this.scope=scope;this.library=library;this.artwork=artwork;
            store=new QuarkScanStore(catalog);sources=new MediaSources(context).withScope(scope);
            secret=new SecretStore(context);
            language=context.getSharedPreferences("MainActivity",Context.MODE_PRIVATE).getString("language","zh-CN");
            metadata=new TmdbClient(secret,language,scope);
        }
        void check()throws IOException{
            scope.check();
            if(CinemaApplication.dav(context).generation()!=generation)throw new IOException("Mount changed");
        }
    }

    private static final class Folder {
        final String id,path;
        final List<String> names;
        Folder(String id,String path,List<String> names){this.id=id;this.path=path;this.names=names;}
    }
    private static final class Observed {
        final MediaSources.Entry file;
        final List<String> parents;
        final String stamp;
        Observed(MediaSources.Entry row,Folder folder,String path,String root){
            file=new MediaSources.Entry(row.source,row.id,row.name,row.parent,false,row.size,path,root,row.revision);
            parents=folder.names;
            stamp=new JSONArray().put(path).put(row.parent).put(row.size).put(row.revision).toString();
        }
    }
    private static final class SearchCache {
        final List<JSONObject> rows;
        final long at=System.currentTimeMillis();
        SearchCache(List<JSONObject> rows){this.rows=rows;}
    }

    private Set<String> inventory(Session session,boolean full)throws Exception{
        Map<String,QuarkScanStore.Stamp> previous=session.store.index(session.root);
        Map<String,Observed> found=walk(session);
        Set<String> changedGroups=new LinkedHashSet<>();
        int added=0,changed=0,missing=0,parsed=0;
        SQLiteDatabase db=session.store.database();
        db.beginTransaction();
        try{
            for(Map.Entry<String,Observed> read:found.entrySet()){
                session.check();
                Observed item=read.getValue();
                QuarkScanStore.Stamp old=previous.remove(read.getKey());
                boolean newFile=old==null||!old.present;
                boolean different=newFile||!old.value.equals(item.stamp)||!old.materialized;
                if(!full&&!different)continue;
                if(newFile)added++;
                else if(different)changed++;
                JSONObject hint=QuarkMatch.hint(item.file.name,item.parents);
                String key=QuarkMatch.group(hint);
                session.store.catalog.put(item.file,"",session.root,hint,old!=null&&!old.group.equals(key));
                session.store.upsert(session.root,item.file.key(),item.stamp,key,hint);
                changedGroups.add(key);parsed++;
            }
            for(Map.Entry<String,QuarkScanStore.Stamp> record:previous.entrySet()){
                session.check();
                if(!record.getValue().present)continue;
                session.store.missing(session.root,record.getKey());
                missing++;
            }
            session.check();
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
        CinemaApplication.dav(context).invalidateDirectoryCache();
        Json.put(session.stats,"inventoryComplete",true);
        Json.put(session.stats,"new",added);Json.put(session.stats,"changed",changed);
        Json.put(session.stats,"missing",missing);Json.put(session.stats,"parsed",parsed);
        status="清单已更新 · 新增 "+added+" · 变化 "+changed+" · 移出 "+missing;
        return changedGroups;
    }

    private Map<String,Observed> walk(Session session)throws Exception{
        Map<String,Observed> found=new LinkedHashMap<>();
        Set<String> seen=new HashSet<>();
        ArrayDeque<Folder> queue=new ArrayDeque<>();
        queue.add(new Folder(session.root,"",Collections.singletonList(CinemaApplication.dav(context).name())));
        int entries=0,directories=0;
        while(!queue.isEmpty()){
            session.check();
            Folder folder=queue.remove();
            if(!seen.add(folder.id)||++directories>MAX_DIRECTORIES||folder.names.size()>16)
                throw new IllegalArgumentException("目录重复、范围过大或层级过深，原索引已保留。");
            status="正在读取目录 · "+directories+" 个目录 · "+found.size()+" 个视频";
            for(MediaSources.Entry row:session.sources.rawQuarkList(folder.id)){
                session.check();
                if(++entries>MAX_ENTRIES)throw new IllegalArgumentException("目录超过 20000 项，请缩小扫描范围。");
                if(!row.directory&&!row.video())continue;
                String path=folder.path+QuarkDavTree.segment(row);
                if(path.length()>7000)throw new IllegalArgumentException("资源目录路径过长，原索引已保留。");
                if(row.directory){
                    List<String> names=new ArrayList<>(folder.names);
                    names.add(row.name);
                    queue.add(new Folder(row.id,path+"/",names));
                }else{
                    if(found.put(row.key(),new Observed(row,folder,path,session.root))!=null||found.size()>MAX_VIDEOS)
                        throw new IllegalArgumentException("视频超过上限或扫描期间位置发生变化，请重试。");
                }
            }
        }
        return found;
    }

    private void match(Session session,Set<String> changed,boolean refresh)throws Exception{
        List<Library.Item> collection=session.library.list("","","","","recent");
        List<QuarkScanStore.Group> unresolved=new ArrayList<>();
        List<QuarkScanStore.Group> groups=session.store.groups(session.root,changed);
        int linked=0,scored=0,reviewed=0,deferred=0;
        for(QuarkScanStore.Group group:groups){
            session.check();
            if(!needsMatch(session,group))continue;
            Set<String> owners=new HashSet<>();
            for(QuarkScanStore.Member file:session.store.members(session.root,group.key))
                if(!file.film.isEmpty())owners.add(file.film);
            if(owners.isEmpty()&&!group.film.isEmpty())owners.add(group.film);
            if(owners.size()>1){
                session.store.candidates(session.root,group.key,group.candidates,"unmatched");
                continue;
            }
            JSONObject hint=evidence(session,group);
            Set<String> memory=session.store.memory(session.root,group.key,hint);
            String local=group.hold?"":owners.isEmpty()?(autoImport()?QuarkMatch.existing(hint,collection,memory,session.mode,policy):""):owners.iterator().next();
            if(!local.isEmpty()){
                try{session.library.get(local);}
                catch(IllegalArgumentException missing){local="";}
            }
            if(!local.isEmpty()){
                linked+=link(session,group.key,local,false,owners.isEmpty()?(memory.contains(local)?"历史确认":"版本或剧集匹配已有收藏"):"延续已有资源关联");
                Json.put(session.stats,"linked",linked);
                continue;
            }
            unresolved.add(group);
        }
        for(QuarkScanStore.Group group:unresolved){
            session.check();
            JSONObject hint=evidence(session,group);
            if(!session.secret.exists())continue;
            if(QuarkMatch.normal(Json.text(hint,"title")).length()<2){
                session.store.candidates(session.root,group.key,group.candidates,"unmatched");
                continue;
            }
            if(scored>=80){deferred++;continue;}
            status="正在匹配 · "+(++scored)+" / "+unresolved.size()+" 组 · "+Json.text(group.hint,"title");
            JSONObject related=group.hold||!autoImport()?null:QuarkMatch.relatedSeason(hint,collection,session.store.memory(session.root,group.key,hint),session.mode);
            JSONArray candidates=related!=null?new JSONArray().put(related):search(session,hint,refresh);
            session.check();
            String state=state(candidates);
            session.store.candidates(session.root,group.key,candidates,state);
            JSONObject high=high(candidates);
            if(high!=null&&autoImport()&&!group.hold){
                try{linked+=importCandidate(session,group,high,QuarkMatch.season(group.hint),false);}
                catch(IllegalArgumentException error){
                    String message=error.getMessage();
                    if(QuarkMatch.season(hint)<0||message==null||
                        !(message.contains("季资料")||message.contains("季度年份")||message.contains("没有这项资料"))){
                        session.store.candidates(session.root,group.key,candidates,"pending");
                        throw error;
                    }
                    Json.put(high,"high",false);
                    Json.put(high,"reason",message);
                    session.store.candidates(session.root,group.key,candidates,"review");
                    reviewed++;
                }catch(Exception retry){
                    session.check();
                    session.store.candidates(session.root,group.key,candidates,"pending");
                    throw retry;
                }
                Json.put(session.stats,"linked",linked);
            }else if("review".equals(state))reviewed++;
        }
        Json.put(session.stats,"deferred",deferred);
        String message=session.stats.optBoolean("inventoryComplete")?"新增 "+session.stats.optInt("new")
            +" · 变化 "+session.stats.optInt("changed")+" · 移出 "+session.stats.optInt("missing"):"匹配完成";
        status=message+" · 已关联 "+linked+" · 待确认 "+reviewed
            +(deferred>0?" · "+deferred+" 组可继续重试":"")
            +(session.secret.exists()?"":" · 配置 TMDB 后可继续匹配");
    }

    private JSONObject evidence(Session session,QuarkScanStore.Group group){
        JSONObject hint=Json.copy(group.hint);
        Set<String> folders=new HashSet<>();
        for(QuarkScanStore.Member member:session.store.members(session.root,group.key)){
            JSONObject file=member.file.optJSONObject("info");
            if(file==null)continue;
            String folder=Json.text(file,"directoryTitle");
            if(!folder.isEmpty())folders.add(folder);
            if(file.optBoolean("episodeKnown"))Json.put(hint,"episodeKnown",true);
        }
        Json.put(hint,"directoryTitle",folders.size()==1?folders.iterator().next():null);
        return hint;
    }

    private boolean needsMatch(Session session,QuarkScanStore.Group group){
        for(QuarkScanStore.Member member:session.store.members(session.root,group.key))if(member.eligible())return true;
        return false;
    }

    private JSONArray search(Session session,JSONObject hint,boolean refresh)throws Exception{
        String title=Json.text(hint,"title").trim();
        if(title.isEmpty()||title.length()>200)return new JSONArray();
        String key=session.language+":"+QuarkMatch.queryKey(hint);
        SearchCache cache=searches.get(key);
        if(refresh&&session.refreshed.add(key)||cache==null||System.currentTimeMillis()-cache.at>SEARCH_CACHE_MS){
            List<JSONObject> rows=new ArrayList<>();
            if(!"tv".equals(Json.text(hint,"mediaType")))rows.addAll(session.metadata.search(title,"movie",false));
            session.check();
            if(!"movie".equals(Json.text(hint,"mediaType")))rows.addAll(session.metadata.search(title,"tv",false));
            cache=new SearchCache(rows);
            searches.put(key,cache);
            if(searches.size()>64)searches.remove(searches.keySet().iterator().next());
        }
        JSONArray ranked=QuarkMatch.rank(cache.rows,hint,session.mode,policy);
        if(high(ranked)!=null)return ranked;
        Map<String,List<String>> extra=new LinkedHashMap<>();
        for(int i=0;i<Math.min(4,ranked.length());i++){
            JSONObject row=ranked.getJSONObject(i);
            String type=Json.text(row,"mediaType"),id=Json.text(row,"externalId"),identity=type+":"+id;
            List<String> aliases=session.aliases.get(identity);
            if(aliases==null){
                try{aliases=session.metadata.matchAliases(id,type);session.aliases.put(identity,aliases);}
                catch(Exception optional){session.check();continue;}
            }
            extra.put(identity,aliases);
        }
        if(extra.isEmpty())return ranked;
        List<JSONObject> enriched=new ArrayList<>();
        for(JSONObject row:cache.rows){
            List<String> aliases=extra.get(Json.text(row,"mediaType")+":"+Json.text(row,"externalId"));
            if(aliases==null){enriched.add(row);continue;}
            JSONObject copy=Json.copy(row);Json.put(copy,"aliases",new JSONArray(aliases));enriched.add(copy);
        }
        return QuarkMatch.rank(enriched,hint,session.mode,policy);
    }

    private static String state(JSONArray rows){
        JSONObject first=rows.optJSONObject(0);
        return first!=null&&first.optInt("score")>=65?"review":"unmatched";
    }
    static JSONObject high(JSONArray rows){
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.optJSONObject(i);
            if(row!=null&&row.optBoolean("high"))return row;
        }
        return null;
    }

    private int link(Session session,String group,String film,boolean manual,String reason)throws Exception{
        SQLiteDatabase db=session.store.database();
        db.beginTransaction();
        try{
            session.check();
            int result=QuarkScanStore.link(db,"",session.root,group,session.library.get(film),manual,reason,false);
            session.check();
            db.setTransactionSuccessful();
            return result;
        }finally{db.endTransaction();}
    }

    private int importCandidate(Session session,QuarkScanStore.Group group,JSONObject candidate,int season,boolean manual)throws Exception{
        String type=Json.text(candidate,"mediaType"),external=Json.text(candidate,"externalId");
        if("tv".equals(type)&&season>=0)external+=":season:"+season;
        JSONObject detail=session.metadata.candidate(external,type,session.shows);
        session.check();
        int year=group.hint.optInt("year",-1);
        if(!manual&&"tv".equals(type)&&season>=0&&year>=0&&year!=detail.optInt("year",-1)&&year!=candidate.optInt("year",-1))
            throw new IllegalArgumentException("文件年份与剧集首播及对应季度年份均不一致，请确认。");
        JSONObject cached=session.artwork.cacheMetadata(detail,null);
        session.check();
        int linked=session.store.importAndLink(context,session.library,session.root,group.key,cached,manual,Json.text(candidate,"reason"),session::check);
        if(linked>0)collectionRevision++;
        return linked;
    }
}
