package io.mycinema.tv;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import javax.net.ssl.HttpsURLConnection;

/** Same TMDB identities, season semantics and image fallbacks as the desktop provider. */
final class TmdbClient {
    interface Transport { JSONObject get(String path,Map<String,String> params) throws Exception; }
    private final Transport transport;
    private final String language;
    private final Map<String,JSONObject> relationshipCache=new HashMap<>();
    JSONObject relationshipHints(String id,String type)throws Exception{
        validateId(id);if(!type.equals("movie")&&!type.equals("tv"))throw new IllegalArgumentException("关联资料类型无效。");String key=type+":"+id;JSONObject cached=relationshipCache.get(key);if(cached!=null)return cached;
        Map<String,String> params=new HashMap<>();params.put("language","en-US");params.put("append_to_response","credits,keywords");JSONObject hints=decodeRelationshipHints(transport.get("/"+type+"/"+id,params));if(hints==null)throw new IllegalStateException("关联主创资料暂不可用，保留已有归类。");
        if(relationshipCache.size()>=128)relationshipCache.clear();relationshipCache.put(key,hints);return hints;
    }
    private static JSONObject decodeRelationshipHints(JSONObject raw){
        JSONObject credits=raw.optJSONObject("credits");if(credits==null||credits.optJSONArray("cast")==null)return null;
        JSONObject hints=new JSONObject();JSONArray cast=new JSONArray(),creators=new JSONArray(),keywords=new JSONArray();JSONArray actors=Json.array(credits,"cast");for(int i=0;i<Math.min(20,actors.length());i++){JSONObject row=actors.optJSONObject(i);if(row!=null)cast.put(row.opt("id"));}
        JSONArray created=Json.array(raw,"created_by");for(int i=0;i<created.length();i++){JSONObject row=created.optJSONObject(i);if(row!=null)creators.put(row.opt("id"));}JSONArray crew=Json.array(credits,"crew");for(int i=0;i<crew.length();i++){JSONObject row=crew.optJSONObject(i);if(row!=null&&java.util.Arrays.asList("Creator","Writer","Screenplay","Story","Director").contains(Json.text(row,"job")))creators.put(row.opt("id"));}
        JSONObject tags=raw.optJSONObject("keywords");JSONArray names=Json.array(tags,tags!=null&&tags.has("keywords")?"keywords":"results");for(int i=0;i<names.length();i++){JSONObject row=names.optJSONObject(i);if(row!=null)keywords.put(Json.text(row,"name"));}Json.put(hints,"cast",cast);Json.put(hints,"creators",creators);Json.put(hints,"keywords",keywords);
        return hints;
    }
    private final ConcurrentHashMap<String,FutureTask<JSONObject>> galleries=new ConcurrentHashMap<>();
    private volatile long galleryRetryAt;
    private JSONObject images(String path) {
        FutureTask<JSONObject> cached=galleries.get(path);
        if(cached!=null){try{return cached.get();}catch(Exception ignored){return null;}}
        if(System.currentTimeMillis()<galleryRetryAt)return null;
        FutureTask<JSONObject> task=new FutureTask<>(()->{
            try{
                Map<String,String> params=new HashMap<>();params.put("language","en-US");params.put("include_image_language","zh,en,null");
                JSONObject result=transport.get(path+"/images",params);
                if(result.optJSONArray("posters")==null&&result.optJSONArray("backdrops")==null&&result.optJSONArray("logos")==null)throw new IllegalArgumentException("Invalid image gallery");
                return result;
            }catch(Exception ignored){galleryRetryAt=System.currentTimeMillis()+30000;return null;}
        });
        if(galleries.size()>=128)galleries.clear();
        FutureTask<JSONObject> previous=galleries.putIfAbsent(path,task);
        if(previous!=null)task=previous;else task.run();
        try{JSONObject result=task.get();if(result==null)galleries.remove(path,task);return result;}catch(Exception ignored){return null;}
    }
    TmdbClient(SecretStore secrets,String language){this.language=language;transport=(path,params)->request(secrets.read(),path,params);}
    TmdbClient(SecretStore secrets,String language,NetworkScope scope){
        this((path,params)->request(secrets.read(),path,params,scope),language);
    }
    TmdbClient(Transport transport,String language){this.transport=transport;this.language=language;}
    private JSONObject get(String path) throws Exception {Map<String,String> params=new HashMap<>();params.put("language",language);return transport.get(path,params);}
    JSONObject presentation(String external,String type) throws Exception {
        String[] parts=external.split(":season:",2);
        validateId(parts[0]);
        if(!type.equals("tv")&&!type.equals("movie"))throw new IllegalArgumentException("资料类型无效。");
        String base="/"+type+"/"+parts[0];
        JSONObject gallery=images(base);
        if(gallery==null)throw new java.io.IOException("图片库暂不可用");
        JSONObject data=new JSONObject();
        String logo=ArtworkPolicy.logo(Json.array(gallery,"logos"));
        if(logo!=null)Json.put(data,"logoUrl","https://image.tmdb.org/t/p/w500"+logo);
        JSONObject credits=get(base+"/credits");
        JSONArray people=new JSONArray();
        for(String field:new String[]{"crew","cast"}){
            JSONArray rows=Json.array(credits,field);
            for(int i=0,added=0;i<rows.length()&&added<(field.equals("crew")?3:12);i++){
                JSONObject row=rows.optJSONObject(i);
                if(row==null||Json.text(row,"name").isEmpty()||field.equals("crew")&&!Json.text(row,"job").equals("Director"))continue;
                JSONObject person=new JSONObject();Json.put(person,"name",Json.text(row,"name"));
                Json.put(person,"role",field.equals("crew")?"导演":Json.text(row,"character"));
                String portrait=Json.text(row,"profile_path");
                if(portrait.matches("/[A-Za-z0-9_-]{1,180}\\.(jpg|png|webp)"))Json.put(person,"profileUrl","https://image.tmdb.org/t/p/w185"+portrait);
                people.put(person);added++;
            }
        }
        Json.put(data,"credits",people);
        JSONArray episodes=new JSONArray();
        if(type.equals("tv")){
            String season=parts.length==2?parts[1]:"1";
            if(!season.matches("[0-9]{1,4}"))throw new IllegalArgumentException("季号无效。");
            JSONArray rows=Json.array(get(base+"/season/"+season),"episodes");
            for(int i=0;i<Math.min(rows.length(),200);i++){
                JSONObject row=rows.optJSONObject(i);
                if(row==null||row.optInt("episode_number",-1)<0)continue;
                JSONObject episode=new JSONObject();
                Json.put(episode,"number",row.optInt("episode_number"));Json.put(episode,"title",Json.text(row,"name"));
                Json.put(episode,"overview",Json.text(row,"overview"));Json.put(episode,"runtime",row.optInt("runtime",0));episodes.put(episode);
            }
        }
        Json.put(data,"episodes",episodes);
        return data;
    }
    static byte[] read(InputStream input,int maximum) throws Exception {
        try(InputStream stream=input;ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] buffer=new byte[8192];int size;while((size=stream.read(buffer))!=-1){if(out.size()+size>maximum)throw new IllegalArgumentException("返回内容过大。");out.write(buffer,0,size);}return out.toByteArray();
        }
    }
    static JSONObject request(String key,String path,Map<String,String> params) throws Exception {
        return request(key,path,params,null);
    }
    private static JSONObject request(String key,String path,Map<String,String> params,NetworkScope scope) throws Exception {
        key=key.trim();if(key.isEmpty())throw new IllegalArgumentException("请先在设置中配置TMDB API Key。");
        if(!path.matches("/[A-Za-z0-9/_]+"))throw new IllegalArgumentException("资料地址无效。");
        boolean bearer=key.startsWith("eyJ");StringBuilder query=new StringBuilder();
        for(Map.Entry<String,String> pair:params.entrySet())query.append('&').append(URLEncoder.encode(pair.getKey(),"UTF-8")).append('=').append(URLEncoder.encode(pair.getValue(),"UTF-8"));
        if(!bearer)query.append("&api_key=").append(URLEncoder.encode(key,"UTF-8"));
        for(int attempt=0;attempt<2;attempt++){
            HttpsURLConnection connection=null;
            try{
                String address=(attempt==0?"https://api.tmdb.org/3":"https://api.themoviedb.org/3")+path+"?"+query.substring(1);
                if(scope!=null){
                    scope.check();
                    okhttp3.Request.Builder request=new okhttp3.Request.Builder().url(address).header("Accept","application/json");
                    if(bearer)request.header("Authorization","Bearer "+key);
                    try(NetworkScope.Exchange exchange=scope.open(MediaSources.HTTP,request.build())){
                        checkResponse(exchange.response.code());
                        if(exchange.response.body()==null)throw new java.io.IOException();
                        return Json.object(new String(read(exchange.response.body().byteStream(),4*1024*1024),StandardCharsets.UTF_8));
                    }
                }
                connection=(HttpsURLConnection)new URL(address).openConnection();
                connection.setConnectTimeout(12000);connection.setReadTimeout(12000);connection.setInstanceFollowRedirects(false);connection.setRequestProperty("Accept","application/json");
                if(bearer)connection.setRequestProperty("Authorization","Bearer "+key);
                int status=connection.getResponseCode();
                checkResponse(status);
                return Json.object(new String(read(connection.getInputStream(),4*1024*1024),StandardCharsets.UTF_8));
            }catch(IllegalArgumentException error){throw error;}
            catch(SocketTimeoutException error){if(attempt==1)throw new IllegalStateException("连接TMDB超时，请检查电视网络。");}
            catch(Exception error){if(scope!=null)scope.check();if(attempt==1)throw new IllegalStateException("无法连接TMDB，请检查电视网络、时间与证书。",error);}
            finally{if(connection!=null)connection.disconnect();}
        }
        throw new IllegalStateException("无法连接TMDB。");
    }
    private static void checkResponse(int status)throws java.io.IOException {
        if(status==401||status==403)throw new IllegalArgumentException("TMDB凭据无效或没有访问权限。");
        if(status==429)throw new IllegalArgumentException("TMDB请求过于频繁，请稍后重试。");
        if(status==404)throw new IllegalArgumentException("TMDB没有这项资料，可手动添加。");
        if(status!=200)throw new java.io.IOException();
    }

    static void verifyKey(String key,String language) throws Exception {Map<String,String> params=new HashMap<>();params.put("language",language);request(key,"/configuration",params);}
    List<JSONObject> search(String query,String type) throws Exception {return search(query,type,true);}
    List<JSONObject> search(String query,String type,boolean galleries) throws Exception {
        if(query.trim().isEmpty()||query.length()>200)throw new IllegalArgumentException("请输入1至200字的片名。");
        Map<String,String> params=new HashMap<>();params.put("language",language);params.put("query",query.trim());params.put("include_adult","false");
        JSONArray rows=Json.array(transport.get("/search/"+(type.equals("tv")?"tv":"movie"),params),"results");List<JSONObject> result=new ArrayList<>();
        for(int i=0;i<rows.length();i++){JSONObject raw=rows.optJSONObject(i);if(raw==null||raw.optLong("id",0)<=0)continue;
            JSONObject item=base(raw,type);Json.put(item,"externalId",String.valueOf(raw.optLong("id")));
            if(!galleries)Json.put(item,"posterUrl",image(Json.text(raw,"poster_path"),true));
            result.add(item);
        }
        // Bound optional image requests; a failed gallery never substitutes an
        // unclassified default poster. Actual metadata remains in the UI locale.
        if(result.size()>40)result=new ArrayList<>(result.subList(0,40));
        if(!galleries)return result;
        ExecutorService workers=Executors.newFixedThreadPool(4);List<Future<?>> pending=new ArrayList<>();
        try{
            for(JSONObject item:result)pending.add(workers.submit(()->{
                JSONObject gallery=images("/"+type+"/"+Json.text(item,"externalId"));
                Json.put(item,"posterUrl",image(ArtworkPolicy.poster(Json.array(gallery,"posters")),true));
            }));
            for(Future<?> work:pending)work.get();
        }finally{workers.shutdownNow();}return result;
    }
    static String image(String path,boolean poster){return path!=null&&path.matches("/[a-zA-Z0-9_.-]+")?"https://image.tmdb.org/t/p/"+(poster?"w500":"w1280")+path:null;}
    private static Object year(String date){try{return date.matches("^\\d{4}.*")?Integer.valueOf(date.substring(0,4)):null;}catch(Exception error){return null;}}
    private JSONObject base(JSONObject raw,String type){
        JSONObject item=new JSONObject();boolean tv=type.equals("tv");String title=Json.text(raw,tv?"name":"title");
        Json.put(item,"title",title);Json.put(item,"originalTitle",Json.text(raw,tv?"original_name":"original_title"));Json.put(item,"mediaType",type);
        Json.put(item,"year",year(Json.text(raw,tv?"first_air_date":"release_date")));Json.put(item,"overview",Json.text(raw,"overview"));
        Json.put(item,"posterUrl",null);Json.put(item,"backdropUrl",null);
        Json.put(item,"tagline",Json.text(raw,"tagline"));Json.put(item,"originalLanguage",Json.text(raw,"original_language"));
        Json.put(item,"runtime",tv?Json.array(raw,"episode_run_time").optInt(0,0):raw.optInt("runtime",0));Json.put(item,"metadataSource","tmdb");
        JSONArray genres=new JSONArray();for(int i=0;i<Json.array(raw,"genres").length();i++){JSONObject genre=Json.array(raw,"genres").optJSONObject(i);if(genre!=null)genres.put(Json.text(genre,"name"));}Json.put(item,"genres",genres);return item;
    }
    List<String> matchAliases(String id,String type)throws Exception{
        validateId(id);
        if(!"movie".equals(type)&&!"tv".equals(type))return Collections.emptyList();
        JSONArray rows=Json.array(get("/"+type+"/"+id+"/alternative_titles"),"tv".equals(type)?"results":"titles");
        List<String> aliases=new ArrayList<>();
        for(int i=0;i<Math.min(rows.length(),120);i++){
            JSONObject row=rows.optJSONObject(i);
            String title=row==null?"":Json.text(row,"title");
            if(!title.isEmpty()&&title.length()<=200)aliases.add(title);
        }
        return aliases;
    }
    JSONObject seasonList(String id) throws Exception {validateId(id);JSONObject raw=get("/tv/"+id);if(raw.optJSONArray("seasons")==null||Json.text(raw,"name").isEmpty())throw new IllegalArgumentException("TMDB没有有效季列表，可手动添加。");return raw;}
    private static void validateId(String id){if(!id.matches("[1-9][0-9]{0,9}"))throw new IllegalArgumentException("TMDB标识无效。");}
    JSONObject candidate(String externalId,String type) throws Exception {
        return candidate(externalId,type,null);
    }
    JSONObject candidate(String externalId,String type,Map<String,JSONObject> shows) throws Exception {
        if(!type.equals("movie")&&!type.equals("tv"))throw new IllegalArgumentException("作品类型无效。");
        String[] parts=externalId.split(":",-1);String id=parts[0];validateId(id);int season=-1;
        if(parts.length!=1){if(parts.length!=3||!type.equals("tv")||!parts[1].equals("season")||!parts[2].matches("0|[1-9][0-9]{0,3}"))throw new IllegalArgumentException("季标识无效。");season=Integer.parseInt(parts[2]);}
        String path="/"+type+"/"+id;Map<String,String> detailsParams=new HashMap<>();detailsParams.put("language",language);detailsParams.put("append_to_response","credits,keywords");
        JSONObject raw=shows==null||!type.equals("tv")?null:shows.get(id);
        if(raw==null){raw=transport.get(path,detailsParams);if(shows!=null&&type.equals("tv"))shows.put(id,raw);}
        JSONObject film=base(raw,type);
        if(Json.text(film,"title").isEmpty())throw new IllegalArgumentException("TMDB返回的片名无效。");
        Json.put(film,"externalId",externalId);Json.put(film,"metadataUpdatedAt",Json.now());
        if(season>=0){
            path+="/season/"+season;JSONObject detail=get(path);if(detail.optInt("season_number",-1)!=season)throw new IllegalArgumentException("TMDB季资料不完整。");
            String label=season==0?"特别篇":"第"+season+"季",seriesTitle=Json.text(film,"title");Json.put(film,"title",seriesTitle+" · "+label);
            String original=Json.text(film,"originalTitle");Json.put(film,"originalTitle",original.isEmpty()?null:original+" · "+label);
            Json.put(film,"year",year(Json.text(detail,"air_date")));JSONArray episodes=Json.array(detail,"episodes");for(int i=0;i<episodes.length();i++){JSONObject episode=episodes.optJSONObject(i);if(episode==null)continue;
                if(episode.optInt("runtime",0)>0){Json.put(film,"runtime",episode.optInt("runtime"));break;}
            }
            Json.put(film,"overview",overview(detail,path));Json.put(film,"series",series("tmdb:tv:"+id,seriesTitle,season));
        }else{
            Json.put(film,"overview",overview(raw,path));
            if(type.equals("tv"))Json.put(film,"series",series("tmdb:tv:"+id,Json.text(film,"title"),-1));
            else{
                JSONObject collection=raw.optJSONObject("belongs_to_collection");if(collection!=null&&collection.optLong("id",0)>0&&!Json.text(collection,"name").isEmpty()){
                    Integer order=null;try{
                        JSONArray members=Json.array(get("/collection/"+collection.optLong("id")),"parts");List<JSONObject> sorted=new ArrayList<>();for(int i=0;i<members.length();i++)if(members.optJSONObject(i)!=null)sorted.add(members.optJSONObject(i));
                        Collections.sort(sorted,(a,b)->{String ad=Json.text(a,"release_date"),bd=Json.text(b,"release_date");return (ad.isEmpty()?"9999":ad).compareTo(bd.isEmpty()?"9999":bd);});
                        for(int i=0;i<sorted.size();i++)if(String.valueOf(sorted.get(i).optLong("id")).equals(id))order=i+1;
                    }catch(Exception ignored){/* Optional series lookup never blocks importing a film. */}
                    Json.put(film,"series",series("tmdb:collection:"+collection.optLong("id"),Json.text(collection,"name"),order));
                }
            }
        }
        JSONObject relationship=decodeRelationshipHints(raw);if(relationship!=null){JSONObject metaSeries=film.optJSONObject("series");if(metaSeries==null)metaSeries=series("work:tmdb:movie:"+id,Json.text(film,"title"),null);Json.put(metaSeries,"relationshipHints",relationship);Json.put(film,"series",metaSeries);}
        JSONObject posters=images(path),backgrounds=posters;
        String selectedBackground=ArtworkPolicy.backdrop(Json.array(posters,"backdrops"),season),backgroundScope="season";
        if(season>=0&&selectedBackground==null){backgrounds=images("/tv/"+id);selectedBackground=ArtworkPolicy.seriesBackdrop(Json.array(backgrounds,"backdrops"),season);backgroundScope="series";}
        Json.put(film,"posterUrl",image(ArtworkPolicy.poster(Json.array(posters,"posters")),true));
        Json.put(film,"backdropUrl",image(selectedBackground,false));
        if(season>=0)Json.put(film,"backdropScope",backgroundScope);
        Json.put(film,"posterSelection",posters!=null&&posters.optJSONArray("posters")!=null?"resolved":"unavailable");
        Json.put(film,"backdropSelection",selectedBackground!=null||(posters!=null&&backgrounds!=null&&backgrounds.optJSONArray("backdrops")!=null)?"resolved":"unavailable");
        return film;
    }
    private Object overview(JSONObject raw,String path){String text=Json.text(raw,"overview").trim();if(text.isEmpty()&&!language.equals("en-US")){try{Map<String,String> params=new HashMap<>();params.put("language","en-US");text=Json.text(transport.get(path,params),"overview").trim();}catch(Exception ignored){}}return text.isEmpty()?null:text;}
    JSONArray artwork(String externalId,String type) throws Exception {
        String[] parts=externalId.split(":",-1);String id=parts[0];validateId(id);if(!type.equals("movie")&&!type.equals("tv"))throw new IllegalArgumentException("作品类型无效。");
        String base="/"+type+"/"+id,path=base;int season=-1;if(parts.length!=1){if(parts.length!=3||!type.equals("tv")||!parts[1].equals("season")||!parts[2].matches("0|[1-9][0-9]{0,3}"))throw new IllegalArgumentException("季标识无效。");season=Integer.parseInt(parts[2]);path+="/season/"+season;}
        JSONObject own=images(path);if(own==null)throw new IllegalStateException("图片库暂不可用。");JSONArray result=new JSONArray();
        addArtwork(result,Json.array(own,"posters"),"poster",season<0?"作品海报":"本季海报 · S"+season);
        addArtwork(result,Json.array(own,"backdrops"),"backdrop",season<0?"作品横版图库":"本季横版图库 · S"+season);
        if(season>=0){JSONObject show=images(base);addArtwork(result,Json.array(show,"backdrops"),"backdrop","全剧图库 · 季份未标注，需人工确认");JSONArray episodes=Json.array(get(path),"episodes");for(int i=0;i<Math.min(episodes.length(),200);i++){JSONObject episode=episodes.optJSONObject(i);if(episode==null)continue;String file=Json.text(episode,"still_path");if(!file.matches("/[A-Za-z0-9_-]{1,180}\\.(jpg|png|webp)"))continue;JSONObject row=new JSONObject();Json.put(row,"path",file);Json.put(row,"kind","still");Json.put(row,"label","S"+season+" · E"+episode.optInt("episode_number"));Json.put(row,"url",image(file,false));result.put(row);}}
        else addArtwork(result,Json.array(own,"backdrops"),"still","作品剧照与宣传图库");
        return result;
    }
    private static void addArtwork(JSONArray result,JSONArray images,String kind,String label){for(int i=0;i<Math.min(images.length(),100);i++){JSONObject row=images.optJSONObject(i);if(row==null)continue;JSONArray one=new JSONArray();one.put(row);String path=kind.equals("poster")?ArtworkPolicy.poster(one):ArtworkPolicy.backdrop(one,-1);if(path==null)continue;JSONObject choice=new JSONObject();Json.put(choice,"kind",kind);Json.put(choice,"path",path);Json.put(choice,"label",label);Json.put(choice,"url",image(path,kind.equals("poster")));result.put(choice);}}
    static JSONObject series(String key,String title,Integer order){JSONObject item=new JSONObject();Json.put(item,"key",key);Json.put(item,"title",title);Json.put(item,"order",order);return item;}
}
