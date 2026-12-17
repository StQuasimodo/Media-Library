package io.mycinema.tv;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.GridView;
import android.widget.ListView;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Disposable-emulator UI regression; restores the original database and preferences. */
final class FrontendScenario {
    private final Instrumentation test;
    private final Context context;
    private MainActivity activity;
    private final List<String> checks=new ArrayList<>();
    private final List<File> owned=new ArrayList<>();
    FrontendScenario(Instrumentation test){this.test=test;context=test.getTargetContext();}
    private void ui(Runnable action){test.runOnMainSync(action);}
    private void check(boolean value,String label){if(!value)throw new AssertionError(label);checks.add(label);}
    private void idle()throws Exception{test.waitForIdleSync();Thread.sleep(400);}
    private View view(int id){return activity.findViewById(id);}
    private TextView label(View root,String value){if(root instanceof TextView&&((TextView)root).getText().toString().equals(value))return (TextView)root;if(root instanceof ViewGroup)for(int n=0;n<((ViewGroup)root).getChildCount();n++){TextView found=label(((ViewGroup)root).getChildAt(n),value);if(found!=null)return found;}return null;}
    private int images(View root){int total=root instanceof android.widget.ImageView?1:0;if(root instanceof ViewGroup)for(int n=0;n<((ViewGroup)root).getChildCount();n++)total+=images(((ViewGroup)root).getChildAt(n));return total;}
    private String asset(String name,String kind)throws Exception{
        String path=kind+"/manual/frontend-"+name.replace('/','-')+".img";File file=new File(context.getFilesDir(),"images/"+path);file.getParentFile().mkdirs();owned.add(file);
        copyAsset(name,file);return path;
    }
    private void copyAsset(String name,File target)throws Exception{
        try(InputStream input=test.getContext().getAssets().open("frontend-artwork/"+name);FileOutputStream out=new FileOutputStream(target)){
            byte[] buffer=new byte[8192];int length;while((length=input.read(buffer))!=-1)out.write(buffer,0,length);
        }
    }
    private void nav(int id)throws Exception{ui(()->view(id).performClick());idle();}
    private void shot(String name)throws Exception{Bitmap image=test.getUiAutomation().takeScreenshot();if(image==null)throw new AssertionError("screenshot");try(FileOutputStream out=new FileOutputStream(new File(context.getFilesDir(),"frontend-"+name+".png"))){image.compress(Bitmap.CompressFormat.PNG,100,out);}image.recycle();}
    private void tap(View view){
        final int[] bounds=new int[4];
        ui(()->{
            view.getLocationOnScreen(bounds);
            bounds[2]=view.getWidth();bounds[3]=view.getHeight();
        });
        float x=bounds[0]+bounds[2]/2f,y=bounds[1]+bounds[3]/2f;
        long now=android.os.SystemClock.uptimeMillis();
        for(int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}){
            MotionEvent event=MotionEvent.obtain(now,android.os.SystemClock.uptimeMillis(),action,x,y,0);
            try{test.sendPointerSync(event);}finally{event.recycle();}
        }
    }

    private void libraryControls()throws Exception{
        Button works=(Button)view(R.id.library_view_works),wall=(Button)view(R.id.library_view_wall),folders=(Button)view(R.id.library_view_folders);
        final boolean[] equal={false},touched={false};
        ui(()->equal[0]=works.getWidth()>0&&works.getWidth()==wall.getWidth()&&wall.getWidth()==folders.getWidth()
                &&wall.getHeight()==folders.getHeight()&&works.getGravity()==android.view.Gravity.CENTER
                &&wall.getGravity()==android.view.Gravity.CENTER&&folders.getGravity()==android.view.Gravity.CENTER
                &&!works.getIncludeFontPadding()&&!wall.getIncludeFontPadding()&&!folders.getIncludeFontPadding()&&works.isSelected());
        check(equal[0],"work, season and folder controls share centered, equally sized native hit targets");

        final int[] workIndex={-1};
        ui(()->{
            GridView grid=(GridView)view(R.id.library_grid);
            for(int i=0;i<grid.getCount();i++){
                Library.Item cover=(Library.Item)grid.getItemAtPosition(i);
                if(WorkGroup.key(cover).equals("tmdb:tv:1396")){workIndex[0]=i;grid.performItemClick(null,i,i);return;}
            }
        });
        idle();check(workIndex[0]>=0,"one poster represents the fixture TV work");
        ui(()->{
            GridView grid=(GridView)view(R.id.library_grid);
            touched[0]=grid.getCount()==2&&((Library.Item)grid.getItemAtPosition(0)).order()==1
                    &&((Library.Item)grid.getItemAtPosition(1)).order()==2;
        });
        check(touched[0],"opening a work expands its collected seasons in numeric order");shot("seasons");
        test.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);idle();
        final String[] restoredState={""};
        ui(()->{
            GridView restored=(GridView)view(R.id.library_grid);Object selected=restored.getSelectedItem();
            String key=selected instanceof Library.Item?WorkGroup.key((Library.Item)selected):"unselected";
            restoredState[0]=key+", focus="+restored.hasFocus()+", position="+restored.getSelectedItemPosition();
            touched[0]=restored.hasFocus()&&key.equals("tmdb:tv:1396");
        });
        if(!touched[0]){shot("work-return-failure");throw new AssertionError("Back did not restore the grouped poster: "+restoredState[0]);}
        checks.add("Back returns to the original grouped poster");

        folderAndDensity((Button)view(R.id.library_view_wall),(Button)view(R.id.library_view_folders));
    }

    private void folderAndDensity(Button wall,Button folders)throws Exception{
        View cursor=view(R.id.library_view_cursor),results=view(R.id.library_results);
        final boolean[] touched={false};
        tap(folders);idle();
        ui(()->touched[0]=folders.isSelected()&&!wall.isSelected()&&view(R.id.library_view_cursor)==cursor
                &&view(R.id.library_results)==results&&((GridView)view(R.id.library_grid)).getAdapter().getItem(0) instanceof FranchiseFolders.Folder);
        check(touched[0],"touch switches to folder view without rebuilding the selection controls");
        shot("folders");
        tap(wall);idle();
        ui(()->touched[0]=wall.isSelected()&&view(R.id.library_results)==results);
        check(touched[0],"touch returns to the poster wall");
        // The window only exits touch mode after it receives a navigation key.
        test.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP);idle();
        ui(()->touched[0]=!folders.isInTouchMode()&&folders.requestFocus());
        check(touched[0],"remote navigation exits touch mode and reaches the folder segment");
        test.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER);idle();
        ui(()->touched[0]=folders.hasFocus()&&folders.isSelected());
        check(touched[0],"remote confirmation retains focus on the active segment");
        test.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);idle();
        ui(()->touched[0]=view(R.id.library_grid).hasFocus());
        check(touched[0],"remote Down reaches the grid from the active segment");
        final String[] focusedFolder={null};
        ui(()->{
            GridView grid=(GridView)view(R.id.library_grid);
            for(int i=0;i<grid.getAdapter().getCount();i++){
                FranchiseFolders.Folder item=(FranchiseFolders.Folder)grid.getAdapter().getItem(i);
                if(!item.standalone){
                    focusedFolder[0]=item.key;
                    grid.performItemClick(null,i,i);
                    return;
                }
            }
        });
        check(focusedFolder[0]!=null,"fixture contains a multi-title series folder");
        idle();
        test.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);idle();
        ui(()->{
            GridView restored=(GridView)view(R.id.library_grid);
            Object selected=restored.getSelectedItem();
            touched[0]=restored.hasFocus()&&selected instanceof FranchiseFolders.Folder
                    &&focusedFolder[0].equals(((FranchiseFolders.Folder)selected).key);
        });
        check(touched[0],"ending a series visit restores the original folder and remote focus");
        ui(()->view(R.id.library_view_wall).performClick());idle();
        TextView density=label(view(R.id.scene_body),"仅海报");
        ui(density::performClick);idle();check(view(R.id.library_focus_dock)!=null,"dense grid shows focused title and facts");
        shot("dense");ui(density::performClick);idle();
    }

    private void filmDetail(String id)throws Exception{
        ui(()->{
            GridView grid=(GridView)view(R.id.library_grid);
            for(int i=0;i<grid.getAdapter().getCount();i++){
                if(((Library.Item)grid.getAdapter().getItem(i)).id().equals(id)){
                    grid.performItemClick(null,i,i);
                    return;
                }
            }
        });
        idle();
        check(view(R.id.detail_title)!=null,"poster selection opens the native detail stage");
        for(int i=0;i<25&&((android.widget.ImageView)view(R.id.detail_logo)).getDrawable()==null;i++)Thread.sleep(80);
        check(((android.widget.ImageView)view(R.id.detail_logo)).getDrawable()!=null,"offline detail loads the same TMDB logo artwork as Windows");
        shot("detail");
        test.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);idle();
    }

    private void globalSearch()throws Exception{
        View button=view(R.id.nav_search);
        ui(()->button.requestFocus());test.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER);idle();
        AccessibilityNodeInfo root=test.getUiAutomation().getRootInActiveWindow();
        AccessibilityNodeInfo field=root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        check(field!=null&&"android.widget.EditText".contentEquals(field.getClassName()),"global search opens in the native palette with no automatic keyboard");
        android.os.Bundle text=new android.os.Bundle();
        text.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,"沙丘");
        check(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,text),"search input accepts a local collection query");idle();
        root=test.getUiAutomation().getRootInActiveWindow();
        check(!root.findAccessibilityNodeInfosByText("沙丘 2").isEmpty(),"palette lists the matching poster title");
        shot("search");
        test.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);idle();
        // The API 22 input method can consume the first Back after editing text.
        if(!activity.hasWindowFocus()){test.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);idle();}
        check(activity.hasWindowFocus()&&button.hasFocus(),"closing the search palette returns focus to its icon");
    }

    List<String> run()throws Exception{
        JSONObject snapshot;try(Library library=new Library(context)){snapshot=library.snapshot();}
        SharedPreferences prefs=context.getSharedPreferences("MainActivity",Context.MODE_PRIVATE);
        int mode=prefs.getInt("wallView",-1);boolean compact=prefs.getBoolean("compactWall",false),dock=prefs.getBoolean("wallInfoDock",true);
        JSONObject report=new JSONObject();List<String> ids=new ArrayList<>();String duneId;
        try{
            String[] keys={"inception","matrix","fight","interstellar"},titles={"盗梦空间","黑客帝国","搏击俱乐部","星际穿越"};int[] years={2010,1999,1999,2014};
            String backdrop=asset("backdrop.jpg","backdrop");
            try(Library library=new Library(context)){
                for(Library.Item old:library.list("","","","","recent"))library.remove(old.id());
                for(int n=0;n<keys.length;n++){JSONObject film=new JSONObject();Json.put(film,"title",titles[n]);Json.put(film,"year",years[n]);Json.put(film,"mediaType","movie");Json.put(film,"overview","界面验收使用的独立收藏，不是用户实际收藏。");Library.Item item=library.saveCandidate(film);ids.add(item.id());library.setArtwork(item.id(),"poster",asset(keys[n]+".jpg","poster"));library.setArtwork(item.id(),"backdrop",backdrop);}
                library.assignFranchise(ids.subList(0,2),"franchise:manual:artwork-fixture","记忆与现实");
                String seasonPoster=asset("composition/breaking.jpg","poster");
                for(int season=1;season<=2;season++){
                    JSONObject film=new JSONObject();Json.put(film,"title","绝命毒师 · 第"+season+"季");Json.put(film,"mediaType","tv");
                    Json.put(film,"externalId","1396:season:"+season);Json.put(film,"series",TmdbClient.series("tmdb:tv:1396","绝命毒师",season));
                    Library.Item item=library.saveCandidate(film);library.setArtwork(item.id(),"poster",seasonPoster);
                }
                JSONObject dune=new JSONObject();Json.put(dune,"title","沙丘 2");Json.put(dune,"mediaType","movie");
                Json.put(dune,"externalId","693134");Json.put(dune,"year",2024);Json.put(dune,"originalTitle","Dune: Part Two");
                Json.put(dune,"runtime",166);Json.put(dune,"overview","保罗与弗雷曼人结盟。在预言、战争与家族命运的交汇处，他必须在私人情感和整个宇宙的未来之间作出选择。");
                Library.Item duneItem=library.saveCandidate(dune);duneId=duneItem.id();
                library.setArtwork(duneId,"poster",asset("composition/dune2.jpg","poster"));
                library.setArtwork(duneId,"backdrop",asset("composition/dune2-backdrop.jpg","backdrop"));
                JSONObject resource=new JSONObject();
                Json.put(resource,"resourceName","Dune: Part Two 2160p HDR10");
                Json.put(resource,"shareUrl","https://pan.quark.cn/s/composition-fixture");
                Json.put(resource,"qualityLabel","4K");Json.put(resource,"versionLabel","HDR10 · HEVC");
                Json.put(resource,"audioLabel","Dolby Atmos");library.saveResource(duneId,resource);
                library.saveCollection("","夜色与霓虹 · 界面验收","在记忆、城市与光影之间，收藏愿意再次重看的作品。");
                java.util.Set<String> members=new java.util.HashSet<>();for(JSONObject collection:library.collections())if(Json.text(collection,"name").equals("夜色与霓虹 · 界面验收"))members.add(Json.text(collection,"id"));for(String id:ids)library.setMemberships(id,members);
            }
            String logoPath="logo/3f5d97de50407ac45ac7c4421d43eb0602062fd2d39da1ed1d823aa73b86416c.img";
            File logo=new File(context.getFilesDir(),"images/"+logoPath);logo.getParentFile().mkdirs();owned.add(logo);
            copyAsset("composition/dune2-logo-en.png",logo);
            File presentation=new File(context.getCacheDir(),"presentation/movie-693134-zh.json");
            presentation.getParentFile().mkdirs();owned.add(presentation);
            JSONObject extra=new JSONObject();Json.put(extra,"logoPath",logoPath);Json.put(extra,"episodes",new JSONArray());
            Json.put(extra,"credits",new JSONArray("[{\"name\":\"丹尼斯·维伦纽瓦\",\"role\":\"导演\"},{\"name\":\"提莫西·查拉梅\",\"role\":\"保罗·厄崔迪\"}]"));
            try(FileOutputStream out=new FileOutputStream(presentation)){out.write(extra.toString().getBytes(StandardCharsets.UTF_8));}
            prefs.edit().putInt("wallView",0).putBoolean("compactWall",false).putBoolean("wallInfoDock",true).commit();
            test.setInTouchMode(false);
            activity=(MainActivity)test.startActivitySync(new Intent(context,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TASK));idle();
            final boolean[] geometry={false};ui(()->{int[] rail=new int[2],title=new int[2],curation=new int[2],scene=new int[2];view(R.id.home_rail).getLocationOnScreen(rail);view(R.id.hero_title).getLocationOnScreen(title);view(R.id.home_curation).getLocationOnScreen(curation);view(R.id.scene_body).getLocationOnScreen(scene);geometry[0]=rail[1]<title[1]&&curation[1]>=scene[1]+view(R.id.scene_body).getHeight();});
            check(geometry[0],"home keeps the rail and title within the full stage, with curation below");shot("home");
            ui(()->label(view(R.id.scene_body),"专题与想看  ↓").performClick());idle();
            ui(()->geometry[0]=((CinemaScrollView)view(R.id.home_scroll)).getScrollY()>0&&RemoteUi.keyed(view(R.id.home_curation),"home:collections").hasFocus());
            check(geometry[0],"home curation action scrolls and focuses the collections shelf");shot("home-curation");
            globalSearch();
            nav(R.id.nav_library);final int[] columns={0};ui(()->columns[0]=((GridView)view(R.id.library_grid)).getNumColumns());check(columns[0]>=3&&columns[0]<=6,"comfortable poster density uses larger covers");shot("library");libraryControls();filmDetail(duneId);
            nav(R.id.nav_collections);final boolean[] covers={false};ui(()->covers[0]=images(view(R.id.scene_body))>=4&&label(view(R.id.scene_body),"夜色与霓虹 · 界面验收") instanceof Button);check(covers[0],"collections expose cover mosaics and a named remote action");shot("collections");
            nav(R.id.nav_watchlist);final int[] before={0},index={-1};ui(()->{ListView list=(ListView)view(R.id.watchlist_list);before[0]=list.getAdapter().getCount();for(int n=0;n<before[0];n++)if(ids.contains(((Library.Item)list.getAdapter().getItem(n)).id())){index[0]=n;break;}if(index[0]>=0)list.setSelection(index[0]);});check(index[0]>=0,"watchlist renders actual wanted entries in a queue");idle();shot("watchlist");
            final String[] selected={""};ui(()->{ListView list=(ListView)view(R.id.watchlist_list);selected[0]=((Library.Item)list.getAdapter().getItem(index[0])).id();View action=RemoteUi.keyed(list,"watch:"+selected[0]+":watching");if(action==null)throw new AssertionError("visible queue action");action.requestFocus();action.performClick();});idle();
            try(Library library=new Library(context)){check(library.get(selected[0]).status().equals("watching"),"watch queue action commits to SQLite");}
            ui(()->geometry[0]=((ListView)view(R.id.watchlist_list)).getAdapter().getCount()==before[0]-1&&activity.getCurrentFocus()!=null&&String.valueOf(activity.getCurrentFocus().getTag(R.id.remote_focus_key)).startsWith("watch:"));check(geometry[0],"removing a wanted row retains useful remote focus");
            nav(R.id.nav_settings);ui(()->covers[0]=label(view(R.id.scene_body),"海报密度：舒适")!=null);check(covers[0],"poster density is configurable without text entry");shot("settings");
            ui(()->label(view(R.id.scene_body),"海报密度：舒适").performClick());nav(R.id.nav_library);ui(()->geometry[0]=((GridView)view(R.id.library_grid)).getNumColumns()>columns[0]);check(geometry[0],"compact density increases the actual grid column count");
            Json.put(report,"result","passed");return checks;
        }catch(Exception|AssertionError error){Json.put(report,"result","failed");Json.put(report,"error",error.toString());throw error;}
        finally{
            if(activity!=null){ui(activity::finish);test.waitForIdleSync();}
            try(Library library=new Library(context)){library.restore(snapshot);}
            SharedPreferences.Editor edit=prefs.edit().putBoolean("compactWall",compact).putBoolean("wallInfoDock",dock);
            if(mode<0)edit.remove("wallView");else edit.putInt("wallView",mode);
            edit.commit();for(File file:owned)file.delete();
            Json.put(report,"checks",new JSONArray(checks));Json.put(report,"apiLevel",android.os.Build.VERSION.SDK_INT);Json.put(report,"physicalTelevisionVerified",false);
            try(FileOutputStream out=new FileOutputStream(new File(context.getFilesDir(),"frontend-report.json"))){out.write(report.toString(2).getBytes(StandardCharsets.UTF_8));}
        }
    }
}
