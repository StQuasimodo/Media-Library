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
    private static final Pattern MOVIE_FOLDER=Pattern.compile("(?i)^(?:电影|movies?)$");
    private static final Pattern NUMBER_ONLY=Pattern.compile("(?i)^(?:EP?\\s*)?(\\d{1,3})$");
    private static final Pattern SEASON_CROSS=Pattern.compile("(?i)(?<![a-z0-9])(\\d{1,2})x(\\d{1,3})(?![a-z0-9])");

    private QuarkMatch(){}

    static JSONObject hint(String filename,List<String> parents){
        JSONObject info=ResourceName.parse(filename);
        String bare=filename.replaceFirst("\\.[^.]+$","").trim();
        Matcher cross=SEASON_CROSS.matcher(bare);
        String title=Json.text(info,"title");
        boolean tv=false,movie=false;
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
            movie|=MOVIE_FOLDER.matcher(folder).matches();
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
            if(parentTitle.isEmpty() || parentTitle.matches("(?i)^(?:s\\d+|season[ ._-]*\\d+|第.+季|\\d{4})$"))continue;
            if(!info.has("directoryTitle"))Json.put(info,"directoryTitle",parentTitle);
            if(title.isEmpty()||GENERIC.matcher(title).matches())title=parentTitle;
            if(normal(title).equals(normal(parentTitle))){
                if(Json.text(info,"year").isEmpty())Json.put(info,"year",Json.text(facts,"year"));
                break;
            }
        }
        Json.put(info,"title",title);
        Json.put(info,"mediaType",tv||info.optBoolean("seasonKnown")||info.optBoolean("episodeKnown")?"tv":movie?"movie":"all");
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

    static String existing(JSONObject hint,List<Library.Item> collection,Set<String> remembered,String mode,JSONObject policy) {
        List<JSONObject> rows=new ArrayList<>();
        List<Library.Item> items=new ArrayList<>();
        String typeHint=Json.text(hint,"mediaType");
        int season=season(hint);
        for(Library.Item item:collection){
            String type=Json.text(item.film,"mediaType");
            if(!"all".equals(typeHint)&&!typeHint.equals(type))continue;
            if("tv".equals(type)){
                int storedSeason=DetailPlayback.season(item);
                if(storedSeason!=season||season<0&&hint.optBoolean("episodeKnown"))continue;
            }else if(season>=0)continue;
            int year=hint.optInt("year",-1),storedYear=item.film.optInt("year",-1);
            if(year>=0&&storedYear>=0&&year!=storedYear)continue;
            JSONObject row=Json.copy(item.film);
            Json.put(row,"externalId",String.valueOf(items.size()+1));
            Json.put(row,"title",Json.text(ResourceName.parse(item.title()),"title"));
            Json.put(row,"originalTitle",Json.text(ResourceName.parse(Json.text(item.film,"originalTitle")),"title"));
            Json.put(row,"aliases",new JSONArray().put(item.seriesTitle()));
            rows.add(row);
            items.add(item);
        }
        JSONArray ranked=rank(rows,hint,mode,policy);
        JSONObject top=ranked.optJSONObject(0);
        String match="";
        int plausible=0;
        for(int i=0;i<rows.size();i++){
            JSONObject row=rows.get(i);
            boolean named=exactNames(row).contains(normal(Json.text(hint,"title")));
            boolean memory=remembered.contains(items.get(i).id());
            if(named||memory)plausible++;
            if(memory)match=items.get(i).id();
        }
        if(plausible==1&&!match.isEmpty())return match;
        return top!=null&&top.optBoolean("high")?items.get(Integer.parseInt(Json.text(top,"externalId"))-1).id():"";
    }

    private static Set<String> exactNames(JSONObject row){
        Set<String> names=new HashSet<>();
        names.add(normal(Json.text(row,"title")));
        names.add(normal(Json.text(row,"originalTitle")));
        JSONArray aliases=Json.array(row,"aliases");
        for(int i=0;i<aliases.length();i++)names.add(normal(aliases.optString(i)));
        names.remove("");
        return names;
    }

    static JSONObject relatedSeason(JSONObject hint,List<Library.Item> collection,Set<String> remembered,String mode){
        if(season(hint)<0 || hint.optInt("year",-1)>=0)return null;
        String title=normal(Json.text(hint,"title")),show="";
        JSONObject choice=null;
        for(Library.Item item:collection){
            if(!"tv".equals(Json.text(item.film,"mediaType")))continue;
            String id=Json.text(item.film,"externalId").split(":",-1)[0];
            if(!id.matches("[1-9][0-9]{0,9}"))continue;
            boolean memory=remembered.contains(item.id());
            if(!memory){
                if("cautious".equals(mode))continue;
                String name=normal(Json.text(ResourceName.parse(item.title()),"title"));
                String original=normal(Json.text(ResourceName.parse(Json.text(item.film,"originalTitle")),"title"));
                if(!title.equals(name)&&!title.equals(original)&&!title.equals(normal(item.seriesTitle())))continue;
            }
            if(!show.isEmpty()&&!show.equals(id))return null;
            show=id;choice=Json.copy(item.film);
        }
        if(choice!=null){
            Json.put(choice,"externalId",show);
            Json.put(choice,"title",Json.text(hint,"title"));
            Json.put(choice,"score",95);
            Json.put(choice,"high",true);
            Json.put(choice,"reason","已有同系列收藏 · 有明确季号");
        }
        return choice;
    }

    private static Set<String> bigrams(String text){
        Set<String> pairs=new HashSet<>();
        int prior=-1;
        for(int i=0;i<text.length();){
            int point=text.codePointAt(i);
            if(prior>=0)pairs.add(new String(new int[]{prior,point},0,2));
            prior=point;i+=Character.charCount(point);
        }
        return pairs;
    }

    static JSONArray rank(List<JSONObject> candidates,JSONObject hint,String mode,JSONObject policy){
        String title=normal(Json.text(hint,"title")),directory=normal(Json.text(hint,"directoryTitle"));
        String expectedType=Json.text(hint,"mediaType");
        int year=hint.optInt("year",-1);
        Set<String> words=bigrams(title);
        Set<String> seen=new HashSet<>();
        List<JSONObject> matches=new ArrayList<>();
        for(JSONObject row:candidates){
            String type=Json.text(row,"mediaType"),id=Json.text(row,"externalId");
            if(!id.matches("[1-9][0-9]{0,9}")||!seen.add(type+":"+id))continue;
            boolean typed="tv".equals(expectedType)||"movie".equals(expectedType);
            if(typed&&!expectedType.equals(type))continue;
            Set<String> names=exactNames(row);
            boolean exact=title.length()>=2&&names.contains(title);
            boolean primary=exact&&(title.equals(normal(Json.text(row,"title")))||title.equals(normal(Json.text(row,"originalTitle"))));
            int otherYear=row.optInt("year",-1);
            boolean sameYear=year>=0&&year==otherYear;
            boolean hasSeason="tv".equals(type)&&season(hint)>=0;
            boolean badYear=year>=0&&otherYear>=0&&!sameYear&&!hasSeason;
            boolean folder=directory.length()>=2&&names.contains(directory);
            int fuzzy=0;
            if(!exact)for(String name:names){
                Set<String> other=bigrams(name);int common=0;
                for(String pair:words)if(other.contains(pair))common++;
                if(common>0)fuzzy=Math.max(fuzzy,Math.round(96f*common/(words.size()+other.size())));
            }
            JSONObject candidate=Json.copy(row);
            int score=(primary?76:exact?72:fuzzy)+(sameYear?22:badYear?-32:0)+(typed?8:0)+(hasSeason?14:0)+(folder?10:0);
            boolean unknownSeason="tv".equals(type)&&hint.optBoolean("episodeKnown")&&!hasSeason;
            boolean possibleHigh=exact&&!badYear&&!unknownSeason&&!(title.matches("[a-z0-9]{1,2}")&&!sameYear)
                &&(!"cautious".equals(mode)||sameYear||folder&&typed);
            String reason=(primary?"片名或原名一致":exact?"别名一致":"片名待核对")
                +(sameYear?" · 年份一致":badYear?" · 年份冲突":"")+(folder?" · 目录一致":"")
                +(typed?" · 类型一致":"")+(hasSeason?" · 有明确季号":unknownSeason?" · 季号不明":"");
            Json.put(candidate,"score",score);
            Json.put(candidate,"high",possibleHigh);
            Json.put(candidate,"reason",reason);
            matches.add(candidate);
        }
        java.util.Collections.sort(matches,(left,right)->Integer.compare(right.optInt("score"),left.optInt("score")));
        JSONObject thresholds=policy==null?null:policy.optJSONObject(mode);
        int threshold=thresholds==null?88:thresholds.optInt("score",88);
        int margin=thresholds==null?14:thresholds.optInt("margin",14);
        JSONArray result=new JSONArray();
        for(int i=0;i<Math.min(12,matches.size());i++){
            JSONObject row=matches.get(i);
            int gap=matches.size()==1?Integer.MAX_VALUE:row.optInt("score")-matches.get(1).optInt("score");
            Json.put(row,"high",i==0&&row.optBoolean("high")&&row.optInt("score")>=threshold&&gap>=margin);
            if(i==0&&gap<margin)Json.put(row,"reason",Json.text(row,"reason")+" · 候选分差小");
            result.put(row);
        }
        return result;
    }
}
