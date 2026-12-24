package io.mycinema.tv;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Per-resource playback timestamp bookmarks stored locally on the TV. */
final class PlaybackBookmarks {
    static final int MAX_BOOKMARKS=20;
    private static final long MERGE_WINDOW_MS=3000L;

    static final class Bookmark {
        final long positionMs;
        final String label;

        Bookmark(long positionMs,String label){
            this.positionMs=positionMs;
            this.label=label==null?"":label;
        }
    }

    private final SharedPreferences settings;
    private final String resourceKey;
    private List<Bookmark> items;

    PlaybackBookmarks(Context context,String mediaKey,String variant){
        settings=context.getSharedPreferences("tv-playback-bookmarks",Context.MODE_PRIVATE);
        resourceKey=CloudProgressData.key(mediaKey,variant);
        items=decode(settings.getString(resourceKey,""));
    }

    List<Bookmark> list(){return Collections.unmodifiableList(items);}

    boolean add(long positionMs,long durationMs,String label){
        List<Bookmark> next=insert(items,positionMs,durationMs,label);
        if(next==null)return false;
        items=next;
        persist();
        return true;
    }

    boolean removeAt(int index){
        if(index<0||index>=items.size())return false;
        List<Bookmark> next=new ArrayList<>(items);
        next.remove(index);
        items=next;
        persist();
        return true;
    }

    void clear(){
        items=new ArrayList<>();
        settings.edit().remove(resourceKey).apply();
    }

    private void persist(){
        if(items.isEmpty())settings.edit().remove(resourceKey).apply();
        else settings.edit().putString(resourceKey,encode(items)).apply();
    }

    static List<Bookmark> insert(List<Bookmark> existing,long positionMs,long durationMs,String label){
        if(positionMs<0)return null;
        if(durationMs>0&&positionMs>durationMs)positionMs=durationMs;
        List<Bookmark> next=new ArrayList<>(existing);
        String clean=label==null?"":label.trim();
        for(int i=0;i<next.size();i++){
            if(Math.abs(next.get(i).positionMs-positionMs)<=MERGE_WINDOW_MS){
                next.set(i,new Bookmark(positionMs,clean));
                sort(next);
                return next;
            }
        }
        if(next.size()>=MAX_BOOKMARKS)return null;
        next.add(new Bookmark(positionMs,clean));
        sort(next);
        return next;
    }

    private static void sort(List<Bookmark> list){
        Collections.sort(list,(a,b)->Long.compare(a.positionMs,b.positionMs));
    }

    static String encode(List<Bookmark> list){
        JSONArray array=new JSONArray();
        for(Bookmark item:list){
            JSONObject obj=new JSONObject();
            Json.put(obj,"pos",item.positionMs);
            if(!item.label.isEmpty())Json.put(obj,"label",item.label);
            array.put(obj);
        }
        return array.toString();
    }

    static List<Bookmark> decode(String raw){
        List<Bookmark> list=new ArrayList<>();
        if(raw==null||raw.trim().isEmpty())return list;
        try{
            JSONArray array=new JSONArray(raw);
            for(int i=0;i<array.length()&&list.size()<MAX_BOOKMARKS;i++){
                JSONObject obj=array.optJSONObject(i);
                if(obj==null)continue;
                long pos=obj.optLong("pos",-1);
                if(pos>=0)list.add(new Bookmark(pos,obj.optString("label","")));
            }
            sort(list);
        }catch(Exception ignored){}
        return list;
    }
}
