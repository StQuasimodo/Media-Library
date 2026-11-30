package io.mycinema.tv;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.view.KeyEvent;
import android.widget.TextView;
import org.json.JSONObject;
import org.json.JSONArray;
import okhttp3.Request;
import okhttp3.Response;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

final class QuarkScanScenario {
    private final Instrumentation test;
    private final Context context;
    private final QuarkScanner scanner;
    private static final String ROOT="scan-root", MATRIX="quark:scan-matrix", EPISODE="quark:scan-episode",
        REVIEW="quark:scan-review", MANUAL="quark:scan-manual", IGNORED="quark:scan-ignored";
    QuarkScanScenario(Instrumentation test){
        this.test=test;context=test.getTargetContext();scanner=CinemaApplication.scanner(context);
    }
    private interface Ready { boolean get()throws Exception; }
    private static void check(boolean passed,String where){if(!passed)throw new AssertionError(where);}
    private static void await(Ready ready,String where)throws Exception{
        long until=android.os.SystemClock.elapsedRealtime()+25_000;
        while(android.os.SystemClock.elapsedRealtime()<until){
            if(ready.get())return;
            Thread.sleep(100);
        }
        throw new AssertionError("timeout: "+where);
    }
    private JSONObject control(String change)throws Exception{
        try(Response response=MediaSources.HTTP.newCall(new Request.Builder()
                .url("http://10.0.2.2:8765/"+(change.isEmpty()?"":"control?"+change)).build()).execute()){
            check(response.isSuccessful(),"scan fixture mode");
            return Json.object(response.body().string());
        }
    }
    private JSONObject complete(QuarkScanStore store,String expected)throws Exception{
        await(()->!scanner.busy(),"scan finishes");
        JSONObject row=store.history(ROOT).getJSONObject(0);
        check(expected.equals(Json.text(row,"result")),"scan "+expected+": "+row);
        return row;
    }
    private File artwork(JSONObject film,String kind){
        return new File(new File(context.getFilesDir(),"images"),Json.text(film,kind+"Path"));
    }

    private int verifyPolicy()throws Exception{
        String fixtures=new String(TmdbClient.read(test.getContext().getAssets().open("quark-match-cases.json"),20_000),StandardCharsets.UTF_8);
        JSONObject policy=Json.object(new String(TmdbClient.read(context.getAssets().open("quark-match-policy.json"),4096),StandardCharsets.UTF_8));
        JSONArray cases=new JSONArray(fixtures);
        for(int i=0;i<cases.length();i++){
            JSONObject sample=cases.getJSONObject(i);
            JSONArray candidates=sample.getJSONArray("candidates");
            List<JSONObject> rows=new ArrayList<>();
            for(int j=0;j<candidates.length();j++)rows.add(candidates.getJSONObject(j));
            for(String mode:new String[]{"cautious","smart","fast"}){
                JSONObject top=QuarkMatch.rank(rows,sample.getJSONObject("hint"),mode,policy).getJSONObject(0);
                boolean eligible=false;
                JSONArray expected=sample.getJSONArray("auto");
                for(int n=0;n<expected.length();n++)eligible|=mode.equals(expected.getString(n));
                check(Json.text(top,"externalId").equals(Json.text(sample,"top"))&&top.optBoolean("high")==eligible,
                    "shared matching fixture "+Json.text(sample,"name")+" "+mode+" "+top);
            }
        }
        return cases.length();
    }

    void run(JSONObject report)throws Exception{
        QuarkDavManager mount=CinemaApplication.dav(context);
        SecretStore secret=new SecretStore(context);
        String priorKey=secret.read(),priorRoot=mount.rootId(),priorName=mount.name();
        boolean priorEnabled=mount.enabled(),automatic=scanner.enabled(),importing=scanner.autoImport();
        String priorMode=scanner.mode();
        int interval=scanner.interval();
        QuarkScanActivity dashboard=null;
        try(MediaCatalog catalog=new MediaCatalog(context);Library library=new Library(context)){
            control("mode=scan_initial");
            mount.enable(ROOT,"影视");
            secret.save("tv-fixture-android-quark-scan");
            scanner.configure(false,true,60);
            scanner.mode("smart");
            Json.put(report,"quarkSharedMatchCases",verifyPolicy());
            QuarkScanStore store=new QuarkScanStore(catalog);
            catalog.put(new MediaSources.Entry("quark","scan-manual","Manual.Source.2001.mp4","scan-a",false,1),"");
            catalog.associate(MANUAL,"manually-selected-film");
            catalog.progress(MANUAL,31_000,120_000);
            catalog.put(new MediaSources.Entry("quark","scan-ignored","Unknown.Title.2024.mp4","scan-a",false,1),"");
            catalog.ignore(IGNORED,true);
            dashboard=(QuarkScanActivity)test.startActivitySync(new Intent(context,QuarkScanActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            final QuarkScanActivity page=dashboard;
            test.waitForIdleSync();
            test.runOnMainSync(()->{
                check(page.getCurrentFocus() instanceof TextView&&
                    "增量扫描".contentEquals(((TextView)page.getCurrentFocus()).getText()),"incremental action receives initial D-pad focus");
            });
            test.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER);
            await(()->scanner.busy()||store.history(ROOT).length()>0,"D-pad starts scanning");
            JSONObject first=complete(store,"完成");
            check(first.optInt("new")==6&&first.optInt("parsed")==6&&first.optInt("total")==6,"first complete inventory: "+first);
            String matrixId=Json.text(catalog.get(MATRIX),"filmId"),seasonId=Json.text(catalog.get(EPISODE),"filmId");
            check(!matrixId.isEmpty()&&!seasonId.isEmpty(),"automatic admissions: "+first);
            JSONObject movie=library.get(matrixId).film,season=library.get(seasonId).film;
            check("603".equals(Json.text(movie,"externalId"))&&"9901396:season:2".equals(Json.text(season,"externalId")),"new film and inferred television season");
            check(artwork(movie,"poster").isFile()&&artwork(movie,"backdrop").isFile()&&artwork(season,"poster").isFile(),"new works cache actual artwork");
            JSONObject hint=catalog.get(EPISODE).getJSONObject("info");
            check(hint.optInt("episode")==1&&hint.optInt("season")==2,"bare numbered episode inherits parent season");
            MediaSources.Entry browsed=new MediaSources(context).list("quark","scan-season").get(0);
            catalog.put(browsed,"",ROOT);
            check(catalog.get(EPISODE).getJSONObject("info").optInt("episode")==1,"existing folder scan keeps inferred episode");
            QuarkScanStore.Group review=store.group(ROOT,store.index(ROOT).get(REVIEW).group);
            check("review".equals(review.state)&&review.candidates.length()>0&&QuarkScanner.high(review.candidates)==null,"ambiguous year remains in review");
            check(scanner.confirmBatch(java.util.Collections.singletonList(
                new QuarkScanner.Approval(review.key,"movie","603",-1))),"batch accepts explicit medium confidence choice");
            await(()->!scanner.busy(),"manual candidate completes");
            check(matrixId.equals(Json.text(catalog.get(REVIEW),"filmId"))&&catalog.get(REVIEW).optBoolean("associationManual"),"confirmation reuses existing movie");

            check(scanner.scan(false),"unchanged incremental starts");
            JSONObject unchanged=complete(store,"完成");
            check(unchanged.optInt("parsed",-1)==0&&unchanged.optInt("changed",-1)==0,"unchanged files skip parsing: "+unchanged);
            control("mode=scan_partial");
            check(scanner.scan(false),"partial inventory starts");
            check(!complete(store,"失败").optBoolean("inventoryComplete")&&store.totals(ROOT).optInt("total")==6,"partial directory does not tombstone old index");
            check(Json.text(catalog.get(MATRIX),"name").contains("1080p"),"failed inventory keeps previous filename");

            control("mode=scan_changed");
            new MediaSources(context).saveQuark("__puus=tv-playback-fixture");
            check(scanner.scan(false),"changed incremental starts after reauthentication");
            JSONObject changed=complete(store,"完成");
            check(changed.optInt("new")==1&&changed.optInt("changed")==3&&changed.optInt("missing")==1
                &&changed.optInt("parsed")==4,"incremental delta: "+changed);
            check("manually-selected-film".equals(Json.text(catalog.get(MANUAL),"filmId"))
                &&"scan-b".equals(Json.text(catalog.get(MANUAL),"parent"))&&catalog.position(MANUAL)==31_000,"movement retains manual link and resume");
            check(catalog.get(IGNORED).optBoolean("ignored")&&!store.index(ROOT).get("quark:scan-missing").present,"revision-only update retains ignore and missing file is tombstoned");
            JSONObject added=catalog.get("quark:scan-added");
            check(seasonId.equals(Json.text(added,"filmId"))&&added.getJSONObject("info").optInt("episode")==2
                &&Json.text(catalog.get(MATRIX),"name").contains("2160p"),"numbered version reuses season and updated version is retained");
            try(NetworkScope scope=new NetworkScope();PlaybackRelay.Session playback=mount.openPlayback(catalog.get(MATRIX),scope);
                Response response=MediaSources.HTTP.newCall(new Request.Builder().url(playback.endpoint.url)
                    .header("Authorization",playback.auth).header("Range","bytes=1000-1063").build()).execute()){
                check(response.code()==206&&response.body().bytes().length==64,"new collection link serves actual DAV video bytes");
            }

            int requests=control("fault=slow_list").optInt("slowListStarts");
            check(scanner.scan(true),"full scan with blocked request");
            await(()->control("").optInt("slowListStarts")>requests,"scanner enters blocked Quark call");
            long start=android.os.SystemClock.elapsedRealtime();
            scanner.playerStarted();
            try{
                check(!complete(store,"已取消").optBoolean("inventoryComplete"),"playback cancels inventory before commit");
                check(!scanner.scan(false),"playback blocks scans while active");
            }finally{scanner.playerStopped();}
            Json.put(report,"quarkScanPlaybackCancellationMs",android.os.SystemClock.elapsedRealtime()-start);
            check(store.totals(ROOT).optInt("total")==6,"cancellation leaves prior complete inventory intact");
            control("fault=none");
            check(scanner.scan(true),"full retry starts");
            check(complete(store,"完成").optInt("parsed")==6,"full scan reparses all present videos");
            scanner.configure(true,true,15);
            check(!scanner.busy(),"completed scan is idle");
            scanner.checkAutomatic();
            check(!scanner.busy(),"automatic interval prevents another immediate listing");
            context.getSharedPreferences("quark-scanner",Context.MODE_PRIVATE).edit().putLong("attempt:"+ROOT,0).apply();
            scanner.checkAutomatic();
            check(complete(store,"完成").optInt("parsed",-1)==0,"scheduled scan uses incremental index");
            scanner.configure(false,true,60);
            JSONObject lastMatch=store.matchHistory(ROOT).getJSONObject(0);
            check(lastMatch.optInt("count")==1&&!lastMatch.optBoolean("created"),"records later additions separately");
            check(scanner.undo(lastMatch.optLong("id")),"undo automatic association");
            await(()->!scanner.busy(),"undo finishes");
            check(Json.text(catalog.get("quark:scan-added"),"filmId").isEmpty()&&
                seasonId.equals(Json.text(catalog.get(EPISODE),"filmId")),"undo keeps earlier seasonal associations");
            check(scanner.scan(false),"scan after undo");
            complete(store,"完成");
            check(Json.text(catalog.get("quark:scan-added"),"filmId").isEmpty(),"incremental scan respects undo");
            String group=store.index(ROOT).get("quark:scan-added").group;
            check(scanner.rematch(group),"explicit rematch");
            await(()->!scanner.busy(),"rematch finishes");
            check(seasonId.equals(Json.text(catalog.get("quark:scan-added"),"filmId")),"rematch reuses season");
            Json.put(report,"quarkMatchUndoAndRematch",true);
            test.waitForIdleSync();
            Bitmap screenshot=test.getUiAutomation().takeScreenshot();
            check(screenshot!=null,"scan dashboard screenshot");
            try(FileOutputStream out=new FileOutputStream(new File(context.getFilesDir(),"quark-scan.png"))){
                screenshot.compress(Bitmap.CompressFormat.PNG,100,out);
            }finally{screenshot.recycle();}
            Json.put(report,"quarkScanVerified",true);
            Json.put(report,"quarkScanInitial",first);
            Json.put(report,"quarkScanIncremental",changed);
        }finally{
            if(dashboard!=null)test.runOnMainSync(dashboard::finish);
            scanner.cancel();
            scanner.configure(automatic,importing,interval);
            scanner.mode(priorMode);
            if(priorKey.isEmpty())secret.clear();else secret.save(priorKey);
            if(priorEnabled){control("mode=bridge_tree");mount.enable(priorRoot,priorName);}
            else mount.disable();
            control("mode=normal");
        }
    }
}
