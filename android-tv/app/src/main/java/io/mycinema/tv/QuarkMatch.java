package io.mycinema.tv;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class QuarkMatch {
    private static final Pattern GENERIC=Pattern.compile(
        "(?i)^(?:夸克网盘|影视|电影|剧集|电视剧|tv|series|movies?|videos?|4k|(?:720|1080|2160)p)$");
    private static final Pattern TV_FOLDER=Pattern.compile("(?i)^(?:电视剧|剧集|tv|series)$");
    private static final Pattern NUMBER_ONLY=Pattern.compile("(?i)^(?:EP?\\s*)?(\\d{1,3})$");
    private static final Pattern SEASON_CROSS=Pattern.compile("(?i)(?<![a-z0-9])(\\d{1,2})x(\\d{1,3})(?![a-z0-9])");

    private QuarkMatch(){}

    static JSONObject hint(String filename,List<String> parents){
        JSONObject info=ResourceName.parse(filename);
        String bare=filename.replaceFirst("\\.[^.]+$","").trim();
        Matcher cross=SEASON_CROSS.matcher(bare);
        String title=Json.text(info,"title");
        boolean tv=false;
        if(cross.find()){
            Json.put(info,"season",Integer.parseInt(cross.group(1)));
            Json.put(info,"episode",Integer.parseInt(cross.group(2)));
            Json.put(info,"seasonKnown",true);
            Json.put(info,"episodeKnown",true);
            title=Json.text(ResourceName.parse(bare.substring(0,cross.start())),"title");
        }
        for(int i=parents.size()-1;i>=0;i--){
            String folder=parents.get(i);
            JSONObject facts=ResourceName.parse(folder);
            if(facts.optBoolean("seasonKnown")){
                tv=true;
                if(!info.optBoolean("seasonKnown")){
                    Json.put(info,"season",facts.optInt("season"));
                    Json.put(info,"seasonKnown",true);
                }
            }
            tv|=TV_FOLDER.matcher(folder).matches();
        }
        Matcher numbered=NUMBER_ONLY.matcher(title);
        if(tv&&!info.optBoolean("episodeKnown")&&numbered.matches()){
            Json.put(info,"episode",Integer.parseInt(numbered.group(1)));
            Json.put(info,"episodeKnown",true);
            title="";
        }
        for(int i=parents.size()-1;i>=0;i--){
            String folder=parents.get(i);
            if(GENERIC.matcher(folder).matches())continue;
            JSONObject facts=ResourceName.parse(folder);
            String parentTitle=Json.text(facts,"title");
            if(parentTitle.isEmpty())continue;
            if(title.isEmpty()||GENERIC.matcher(title).matches())title=parentTitle;
            if(normal(title).equals(normal(parentTitle))){
                if(Json.text(info,"year").isEmpty())Json.put(info,"year",Json.text(facts,"year"));
                break;
            }
        }
        Json.put(info,"title",title);
        Json.put(info,"mediaType",tv||info.optBoolean("seasonKnown")||info.optBoolean("episodeKnown")?"tv":"all");
        return info;
    }

    static String normal(String value){
        return ResourceName.normalized(Normalizer.normalize(value,Normalizer.Form.NFKC));
    }

    static String group(JSONObject hint){
        return new JSONArray().put(normal(Json.text(hint,"title"))).put(Json.text(hint,"year"))
            .put(Json.text(hint,"mediaType")).put(season(hint)).toString();
    }

    static int season(JSONObject hint){return hint.optBoolean("seasonKnown")?hint.optInt("season"):-1;}

    static String queryKey(JSONObject hint){
        return new JSONArray().put(normal(Json.text(hint,"title"))).put(Json.text(hint,"mediaType")).toString();
    }

    static String existing(JSONObject hint,List<Library.Item> collection) {
        String title=normal(Json.text(hint,"title")),year=Json.text(hint,"year"),found="";
        if(title.length()<2)return found;
        int season=season(hint);
        for(Library.Item item:collection){
            String type=Json.text(item.film,"mediaType");
            if("tv".equals(Json.text(hint,"mediaType"))&&!"tv".equals(type))continue;
            if("tv".equals(type)){
                int storedSeason=DetailPlayback.season(item);
                if(storedSeason!=season||season<0&&hint.optBoolean("episodeKnown"))continue;
            }
            String itemTitle=Json.text(ResourceName.parse(item.title()),"title");
            String original=Json.text(ResourceName.parse(Json.text(item.film,"originalTitle")),"title");
            if(!title.equals(normal(itemTitle))&&!title.equals(normal(original))&&!title.equals(normal(item.seriesTitle())))continue;
            if(!"tv".equals(type)&&!year.isEmpty()&&item.film.optInt("year",0)>0
                &&!year.equals(String.valueOf(item.film.optInt("year"))))continue;
            if(!found.isEmpty())return "";
            found=item.id();
        }
        return found;
    }

    /** Windows parity: exact title or original title is 100, matching year is 25. */
    static JSONArray rank(List<JSONObject> candidates,JSONObject hint){
        String title=normal(Json.text(hint,"title")),year=Json.text(hint,"year");
        Set<String> seen=new HashSet<>();
        List<JSONObject> matches=new ArrayList<>();
        int high=0;
        for(JSONObject row:candidates){
            String type=Json.text(row,"mediaType"),id=Json.text(row,"externalId");
            if(!id.matches("[1-9][0-9]{0,9}")||!seen.add(type+":"+id))continue;
            if("tv".equals(Json.text(hint,"mediaType"))&&!"tv".equals(type))continue;
            boolean exact=!title.isEmpty()&&(title.equals(normal(Json.text(row,"title")))||title.equals(normal(Json.text(row,"originalTitle"))));
            boolean sameYear=!year.isEmpty()&&year.equals(String.valueOf(row.optInt("year",-1)));
            JSONObject candidate=Json.copy(row);
            int score=(exact?100:0)+(sameYear?25:0);
            boolean possibleHigh=exact&&sameYear&&(!"tv".equals(type)||season(hint)>=0);
            if(exact&&sameYear)high++;
            Json.put(candidate,"score",score);
            Json.put(candidate,"high",possibleHigh);
            Json.put(candidate,"reason",exact?(sameYear?"片名与年份一致":"片名一致，年份待核对"):(sameYear?"年份一致，片名待核对":"片名与年份待核对"));
            matches.add(candidate);
        }
        java.util.Collections.sort(matches,(left,right)->Integer.compare(right.optInt("score"),left.optInt("score")));
        JSONArray result=new JSONArray();
        for(int i=0;i<Math.min(12,matches.size());i++){
            JSONObject row=matches.get(i);
            Json.put(row,"high",high==1&&row.optBoolean("high"));
            result.put(row);
        }
        return result;
    }
}
