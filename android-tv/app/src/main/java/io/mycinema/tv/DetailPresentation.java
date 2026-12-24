package io.mycinema.tv;

import android.content.Context;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import org.json.JSONArray;
import org.json.JSONObject;

/** Small optional presentation data lives beside the image cache and outside the collection. */
final class DetailPresentation {
    private static final long FRESH_FOR=7*24*60*60*1000L;

    static JSONObject load(Context context, Library.Item item, String language, SecretStore secrets,
                           Artwork artwork, NetworkScope scope) {
        String type=Json.text(item.film,"mediaType"), external=Json.text(item.film,"externalId");
        if(!"tmdb".equals(Json.text(item.film,"metadataSource"))||!external.matches("[0-9]+(?::season:[0-9]{1,4})?"))return null;
        File dir=new File(context.getCacheDir(),"presentation");
        File target=new File(dir,(type.equals("tv")?"tv-":"movie-")+external.replace(':','-')+"-"+(language.equals("en-US")?"en":"zh")+".json");
        AtomicFile file=new AtomicFile(target);
        JSONObject cached=null;
        try{cached=Json.object(new String(TmdbClient.read(file.openRead(),2*1024*1024),StandardCharsets.UTF_8));}
        catch(Exception ignored){/* Older installs have no presentation record. */}
        if(!secrets.exists()||cached!=null&&System.currentTimeMillis()-target.lastModified()<FRESH_FOR)return cached;
        try{
            scope.check();
            JSONObject data=new TmdbClient(secrets,language,scope).presentation(external,type);
            String logo=Json.text(data,"logoUrl");
            data.remove("logoUrl");
            if(!logo.isEmpty()){
                try{Json.put(data,"logoPath",artwork.storePresentation(logo,true,scope));}
                catch(Exception unavailable){
                    if(cached!=null&&!Json.text(cached,"logoPath").isEmpty())Json.put(data,"logoPath",Json.text(cached,"logoPath"));
                    scope.check();
                }
            }
            JSONArray people=Json.array(data,"credits");
            for(int i=0;i<people.length();i++){
                JSONObject person=people.getJSONObject(i);
                String address=Json.text(person,"profileUrl");person.remove("profileUrl");
                if(address.isEmpty()||i>=4)continue;
                scope.check();
                try{Json.put(person,"profilePath",artwork.storePresentation(address,false,scope));}
                catch(Exception ignored){/* Credits remain useful with a text fallback. */}
            }
            scope.check();
            FileOutputStream out=null;
            try{
                if(dir.isDirectory()||dir.mkdirs()){
                    out=file.startWrite();out.write(data.toString().getBytes(StandardCharsets.UTF_8));file.finishWrite(out);
                }
            }catch(Exception ignored){if(out!=null)file.failWrite(out);}
            return data;
        }catch(Exception ignored){return cached;}
    }
}
