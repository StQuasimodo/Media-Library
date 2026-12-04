package io.mycinema.tv;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/** A detail page groups linked files without changing their identities or progress. */
final class DetailPlayback {
    private static final Pattern MULTIPLE_EPISODES=Pattern.compile("(?i).*(?:S\\d{1,2}E\\d{1,3}|E\\d{1,3})(?:[ ._-]*E\\d{1,3}|[-~–]\\d{1,3}(?=$|[^a-z0-9])).*");

    static final class Resource {
        final JSONObject file;
        final String key;
        final long position;

        Resource(JSONObject file,long position){
            this.file=file;
            this.key=Json.text(file,"key");
            this.position=position;
        }

        String versionLabel(){
            String facts=ResourceName.description(file);
            String source="quark".equals(Json.text(file,"source"))?"夸克":"WebDAV";
            return (facts.isEmpty()?source:facts+" · "+source)+"\n"+Json.text(file,"name");
        }
    }

    static final class Episode {
        final int season,number;
        final List<Resource> versions=new ArrayList<>();

        Episode(int season,int number){
            this.season=season;
            this.number=number;
        }

        String key(){return season+":"+number;}
        String label(boolean includeSeason){
            String label="第 "+number+" 集";
            if(!includeSeason||season<0)return label;
            return (season==0?"特别篇":"第 "+season+" 季")+" · "+label;
        }
    }

    final List<Resource> files=new ArrayList<>();
    final List<Episode> episodes;
    final int season;
    private final Map<String,Episode> byResource=new java.util.HashMap<>();

    DetailPlayback(Library.Item item,List<Resource> files){
        this.files.addAll(files);
        boolean series="tv".equals(Json.text(item.film,"mediaType"));
        season=series?season(item):-1;
        Map<Integer,Map<Integer,Episode>> ordered=new TreeMap<>();
        if(series){
            for(Resource resource:files){
                JSONObject info=resource.file.optJSONObject("info");
                if(info==null)info=ResourceName.parse(Json.text(resource.file,"name"));
                int number=info.optInt("episode",0);
                if(!info.optBoolean("episodeKnown")||number<=0)continue;
                // A single range or multi-episode file has no verified segment boundaries.
                String name=Json.text(resource.file,"name");
                if(MULTIPLE_EPISODES.matcher(name).matches())continue;
                int fileSeason=info.optBoolean("seasonKnown")?info.optInt("season"):season;
                if(season>=0&&fileSeason!=season)continue;
                Map<Integer,Episode> numbers=ordered.get(fileSeason);
                if(numbers==null){numbers=new TreeMap<>();ordered.put(fileSeason,numbers);}
                Episode episode=numbers.get(number);
                if(episode==null){episode=new Episode(fileSeason,number);numbers.put(number,episode);}
                episode.versions.add(resource);
                byResource.put(resource.key,episode);
            }
        }
        episodes=new ArrayList<>();
        for(Map<Integer,Episode> numbers:ordered.values())episodes.addAll(numbers.values());
    }

    static int season(Library.Item item){
        String external=Json.text(item.film,"externalId");
        int before=external.lastIndexOf(":season:");
        if(before<0)return -1;
        String number=external.substring(before+8);
        return number.matches("[0-9]{1,4}")?Integer.parseInt(number):-1;
    }

    Episode episode(Resource resource){return resource==null?null:byResource.get(resource.key);}

    Episode nextContinuousEpisode(Resource resource){
        Episode current=episode(resource);
        int index=episodes.indexOf(current);
        if(index<0||index+1>=episodes.size())return null;
        Episode next=episodes.get(index+1);
        return next.season==current.season&&next.number==current.number+1?next:null;
    }

    Resource initial(String previousKey){
        for(Resource resource:files)if(resource.key.equals(previousKey))return resource;
        if(!episodes.isEmpty()){
            for(Episode episode:episodes)for(Resource resource:episode.versions)if(resource.position>0)return resource;
            return episodes.get(0).versions.get(0);
        }
        for(Resource resource:files)if(resource.position>0)return resource;
        return files.isEmpty()?null:files.get(0);
    }
}
