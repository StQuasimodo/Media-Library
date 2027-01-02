package io.mycinema.tv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Native remote-first TV presentation; collection storage is independent of playback. */
public final class MainActivity extends Activity {
    static final int SPACE=0xff101216,CONTENT=0xff171a21,PRIMARY=0xffe9ecf2,SECONDARY=0xff9299a6,ACCENT=0xff8ab4ff;
    private Library library;
    private TvUpdates updates;
    private java.io.File downloadedUpdate;
    private Artwork artwork;
    private SecretStore secrets;
    private final ExecutorService jobs=Executors.newSingleThreadExecutor();
    private final ExecutorService presentationJobs=Executors.newSingleThreadExecutor();
    private NetworkScope detailMetadata;
    private final ExecutorService relationJobs=Executors.newSingleThreadExecutor();private boolean relationWorking;private String relationSignature="";
    private final ArrayDeque<Page> history=new ArrayDeque<>();
    private FrameLayout body;
    private BackdropView backdrop;
    private ImageView blurredBackdrop;
    private View backdropShade,backdropDim;
    private SegmentBar navigation;
    private TextView busy;
    private String screen="home",value="",query="",status="",series="",sort="recent",searchType="movie",searchQuery="",focusedFilm="";
    private String language="zh-CN",mediaFilter="",collectionFilter="",focusedWork="",pendingDetailSection="";
    private List<JSONObject> searchResults=new ArrayList<>();
    private JSONObject pendingCandidate,seasonData;
    private String seasonId="";
    private final Set<Integer> selectedSeasons=new TreeSet<>();
    private int generation;
    private int yearFilter;
    private int focusedSeason=-1;private boolean searchJustCompleted;
    private final java.util.Map<String,String> focusMemory=new LinkedHashMap<>();private String focusedFolder="";private static final int VOICE_SEARCH=703;
    private volatile boolean disposed;private boolean working,resumed;
    private static final int EXPORT_BACKUP=701,IMPORT_BACKUP=702;
    private String detailSelectedFilm="",detailSelectedResource="",detailReturnFocus="";
    private static final class Page {
        final String screen,value,film,work,folder;
        Page(String screen,String value,String film,String work,String folder){
            this.screen=screen;this.value=value;this.film=film;this.work=work;this.folder=folder;
        }
    }
    interface Work<T>{T run() throws Exception;}
    interface Done<T>{void run(T value);}

    @Override public void onCreate(Bundle state){
        super.onCreate(state);UiMotion.activityWindow(this);getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN,WindowManager.LayoutParams.FLAG_FULLSCREEN);
        immersive();
        library=new Library(this);updates=new TvUpdates(this);downloadedUpdate=updates.cached();artwork=new Artwork(this);secrets=new SecretStore(this);
        language=getPreferences(0).getString("language","zh-CN");
        FrameLayout root=new FrameLayout(this);root.setBackgroundColor(SPACE);
        backdrop=new BackdropView(this);backdrop.setId(R.id.cinema_backdrop);root.addView(backdrop,new FrameLayout.LayoutParams(-1,-1));
        blurredBackdrop=new ImageView(this);blurredBackdrop.setId(R.id.cinema_blurred_backdrop);blurredBackdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);blurredBackdrop.setAlpha(0);root.addView(blurredBackdrop,new FrameLayout.LayoutParams(-1,-1));
        backdropShade=new View(this);backdropShade.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,new int[]{0xf5101216,0xc0101216,0x99101216}));root.addView(backdropShade,new FrameLayout.LayoutParams(-1,-1));
        backdropDim=new View(this);backdropDim.setId(R.id.cinema_backdrop_dim);backdropDim.setBackgroundColor(SPACE);backdropDim.setAlpha(0);root.addView(backdropDim,new FrameLayout.LayoutParams(-1,-1));
        int width=getResources().getConfiguration().screenWidthDp;
        int gutter=width<640?12:32,brandWidth=width<450?80:width<640?104:width<1000?150:250;
        int utilityWidth=width<450?32:width<640?36:48;
        int navWidth=Math.min(87,Math.max(33,(width-gutter*2-brandWidth-utilityWidth*3-12)/4));
        LinearLayout layout=column();layout.setPadding(dp(gutter),dp(12),dp(gutter),dp(16));
        root.addView(layout,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout topbar=row();topbar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout brandGroup=row();brandGroup.setGravity(Gravity.CENTER_VERTICAL);
        TextView brand=text("My Cinema",width<450?16:width<640?19:27,PRIMARY);
        brand.setSingleLine(true);brand.setTypeface(Typeface.create("serif",Typeface.ITALIC));
        brandGroup.addView(brand);
        if(width>=1000){TextView label=text("私人电影收藏",14,SECONDARY);label.setSingleLine(true);label.setPadding(dp(9),0,0,0);brandGroup.addView(label);}
        brandGroup.setFocusable(true);brandGroup.setContentDescription("My Cinema 首页");
        brandGroup.setBackground(CinemaUi.pillControl(this,true));brandGroup.setOnClickListener(v->top("home"));
        topbar.addView(brandGroup,new LinearLayout.LayoutParams(dp(brandWidth),-2));
        topbar.addView(new View(this),new LinearLayout.LayoutParams(0,1,1));
        navigation=new SegmentBar(this,R.id.nav_cursor);
        String[] labels={"首页","影视库","专题","想看"},routes={"home","library","collections","watchlist"};
        int[] ids={R.id.nav_home,R.id.nav_library,R.id.nav_collections,R.id.nav_watchlist};
        for(int i=0;i<labels.length;i++){
            final String route=routes[i];Button control=button(labels[i],()->top(route));
            control.setId(ids[i]);control.setTextSize(width<640?14:16);
            navigation.add(control,dp(navWidth));
        }
        topbar.addView(navigation,new LinearLayout.LayoutParams(dp(navWidth)*4+dp(3)*2,dp(54)));
        topbar.addView(new View(this),new LinearLayout.LayoutParams(0,1,1));
        if(width>=800)topbar.addView(new View(this),new LinearLayout.LayoutParams(dp(Math.max(0,brandWidth-utilityWidth*3-6)),1));
        LinearLayout utilities=row();utilities.setGravity(Gravity.RIGHT|Gravity.CENTER_VERTICAL);
        utilities.setPadding(dp(3),dp(3),dp(3),dp(3));utilities.setBackground(CinemaUi.glass(this,false,CinemaUi.PILL_RADIUS));
        ImageButton find=navAction(utilities,R.id.nav_search,R.drawable.ic_nav_search,"全局搜索",utilityWidth);
        find.setOnClickListener(anchor->SearchPalette.open(this,anchor,library.list("","","","","recent",0,false),artwork,
                new String[]{"添加影视作品","前往首页","前往影视库","前往专题","前往想看","前往设置"},
                new Runnable[]{()->push("search",""),()->top("home"),()->top("library"),()->top("collections"),
                        ()->top("watchlist"),()->top("settings")},item->push("film",item.id())));
        navAction(utilities,R.id.nav_add,R.drawable.ic_nav_add,"添加作品",utilityWidth).setOnClickListener(v->push("search",""));
        navAction(utilities,R.id.nav_settings,R.drawable.ic_nav_settings,"设置",utilityWidth).setOnClickListener(v->top("settings"));
        topbar.addView(utilities,new LinearLayout.LayoutParams(-2,dp(54)));
        layout.addView(topbar,new LinearLayout.LayoutParams(-1,dp(56)));
        busy=text("",14,SECONDARY);busy.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
        busy.setPadding(dp(12),dp(5),dp(12),dp(5));busy.setBackground(CinemaUi.glass(this,true,20));
        FrameLayout.LayoutParams busyBounds=new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.RIGHT);
        busyBounds.setMargins(dp(gutter),dp(70),dp(gutter),0);root.addView(busy,busyBounds);
        busy.addTextChangedListener(new android.text.TextWatcher(){
            @Override public void beforeTextChanged(CharSequence text,int start,int count,int after){}
            @Override public void onTextChanged(CharSequence text,int start,int before,int count){busy.setVisibility(text.length()==0?View.GONE:View.VISIBLE);}
            @Override public void afterTextChanged(android.text.Editable text){}
        });
        busy.setVisibility(View.GONE);
        body=new FrameLayout(this);body.setId(R.id.scene_body);layout.addView(body,new LinearLayout.LayoutParams(-1,0,1));setContentView(root);body.postDelayed(()->{if(!disposed&&updates.due())updates.background(next->runOnUiThread(()->{if(!disposed&&resumed&&!isFinishing()&&!working&&next!=null)updateAvailable(next);}));},2500);
        if(state!=null){screen=state.getString("screen","home");value=state.getString("value","");focusedFilm=state.getString("focused","");homeFocus=state.getString("homeFocus","");focusedWork=state.getString("focusedWork","");detailSelectedFilm=state.getString("detailFilm","");detailSelectedResource=state.getString("detailResource","");detailReturnFocus=state.getString("detailReturn","");if(screen.equals("candidate")||screen.equals("seasons"))screen="home";}
        show(screen,value);
    }
    private int scannerCollectionRevision;
    private final Runnable scanLibraryRefresh=new Runnable(){
        @Override public void run(){
            if(!resumed||disposed||body==null)return;
            int latest=CinemaApplication.scanner(MainActivity.this).collectionRevision();
            if(latest!=scannerCollectionRevision&&hasWindowFocus()&&!working
                    &&(screen.equals("home")||screen.equals("library")||screen.equals("watchlist")||screen.equals("collection")||screen.equals("folder")||screen.equals("work"))){
                scannerCollectionRevision=latest;
                show(screen,value);
            }
            body.postDelayed(this,1500);
        }
    };
    @Override protected void onPause(){cancelDetailMetadata();resumed=false;if(body!=null)body.removeCallbacks(scanLibraryRefresh);super.onPause();}
    @Override protected void onResume(){
        super.onResume();
        resumed=true;
        if(body!=null)body.post(scanLibraryRefresh);
        if(body==null||!screen.equals("film"))return;
        show(screen,value);
        String restore=detailReturnFocus;
        detailReturnFocus="";
        int owner=generation;
        if(!restore.isEmpty())body.post(()->{
            if(generation==owner){
                View control=RemoteUi.keyed(body,restore);
                if(control!=null)control.requestFocus();
            }
        });
    }
    @Override protected void onSaveInstanceState(Bundle out){super.onSaveInstanceState(out);out.putString("screen",screen);out.putString("value",value);out.putString("focused",focusedFilm);out.putString("homeFocus",homeFocus);out.putString("focusedWork",focusedWork);out.putString("detailFilm",detailSelectedFilm);out.putString("detailResource",detailSelectedResource);out.putString("detailReturn",detailReturnFocus);}
    @Override public void onWindowFocusChanged(boolean focused){super.onWindowFocusChanged(focused);if(focused)immersive();}
    private void immersive(){getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY|View.SYSTEM_UI_FLAG_LAYOUT_STABLE|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);}
    @Override protected void onDestroy(){cancelDetailMetadata();presentationJobs.shutdownNow();disposed=true;if(updates!=null)updates.close();jobs.shutdownNow();relationJobs.shutdownNow();if(artwork!=null)artwork.close();if(library!=null)library.close();super.onDestroy();}
    @Override public void onBackPressed(){
        if(!history.isEmpty()){
            Page page=history.pop();focusedFilm=page.film;focusedWork=page.work;focusedFolder=page.folder;
            show(page.screen,page.value);
        }else if(!screen.equals("home"))top("home");else confirm("退出 My Cinema？","收藏已保存在电视本机。",this::finish);
    }
    private ImageButton navAction(LinearLayout group,int id,int image,String label,int width){
        ImageButton control=new ImageButton(this);
        control.setId(id);control.setImageResource(image);control.setContentDescription(label);
        control.setBackground(CinemaUi.pillControl(this,false));control.setPadding(0,0,0,0);
        control.setFocusable(true);group.addView(control,new LinearLayout.LayoutParams(dp(width),-1));
        return control;
    }
    private void clearWallFilters(){query="";status="";series="";yearFilter=0;mediaFilter="";collectionFilter="";}
    private void top(String route){history.clear();clearWallFilters();show(route,"");}
    private void push(String route,String id){
        history.push(new Page(screen,value,focusedFilm,focusedWork,focusedFolder));
        if(route.equals("collection"))clearWallFilters();show(route,id);
    }
    private void cancelDetailMetadata(){
        if(detailMetadata!=null){detailMetadata.close();detailMetadata=null;}
    }
    private void show(String route,String id){
        boolean resourceJump=route.equals("film")&&id.equals(pendingDetailSection);
        cancelDetailMetadata();
        String priorFocus=RemoteUi.focusKey(getCurrentFocus(),body);if(!priorFocus.isEmpty())focusMemory.put(screen+":"+value,priorFocus);
        boolean changed=!screen.equals(route)||!value.equals(id);
        screen=route;value=id;generation++;
        UiMotion.Scene transition=UiMotion.scene(body);
        boolean animate=transition.begin(changed||body.getChildCount()>0);
        backdrop.setTranslationY(0);backdrop.setScaleX(1);backdrop.setScaleY(1);
        blurredBackdrop.setTag(null);blurredBackdrop.setImageDrawable(null);blurredBackdrop.setAlpha(0);
        blurredBackdrop.setTranslationY(0);blurredBackdrop.setScaleX(1);blurredBackdrop.setScaleY(1);backdropDim.setAlpha(0);
        boolean wall=route.equals("library")||route.equals("folder")||route.equals("collection")||route.equals("work");
        if(!route.equals("home")&&!route.equals("film")&&!wall)backdrop.clearArtwork();
        else if(wall)backdrop.setTag(null);
        backdropShade.setBackground(stageShade(route,wall));
        int selected=route.equals("home")?R.id.nav_home:route.equals("collections")||route.equals("collection")?R.id.nav_collections:route.equals("watchlist")?R.id.nav_watchlist:route.equals("settings")?R.id.nav_settings:R.id.nav_library;
        findViewById(R.id.nav_settings).setSelected(route.equals("settings"));
        navigation.select(route.equals("settings")||route.equals("search")?null:findViewById(selected),changed);
        try{
            switch(route){case "home":home();break;case "watchlist":watchlist();break;case "library":case "collection":case "folder":case "work":wall();break;case "film":detail(id);break;case "collections":collections();break;case "settings":settings();break;case "search":search();break;case "seasons":seasons();break;case "candidate":candidate();break;default:top("home");}
        }catch(Exception error){LinearLayout content=page("暂时无法显示","");content.addView(text(message(error),18,SECONDARY));content.addView(button("返回首页",()->top("home")));}
        transition.end(animate);
        final int owner=generation;final String restore=searchJustCompleted&&route.equals("search")?"first-result":focusMemory.get(route+":"+id);searchJustCompleted=false;body.post(()->{if(generation==owner&&!resourceJump&&restore!=null&&!body.isInTouchMode()){View target=RemoteUi.keyed(body,restore);if(target!=null)target.requestFocus();}});
        if(route.equals("home")||route.equals("library"))scheduleRelatedSeries();
    }
    private android.graphics.drawable.Drawable stageShade(String route,boolean wall){
        if(wall)return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{0x94101216,0xd9101216,SPACE});
        boolean detail=route.equals("film");
        GradientDrawable reading=new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{detail?0xf0101216:0xd7101216,0x72101216,0x10101216});
        int[] verticalStops=detail
                ?new int[]{0x78101216,0x28101216,0x00101216,0x00101216,0x20101216,0x9a101216,SPACE,SPACE,SPACE}
                :new int[]{0x78101216,0x00101216,0x20101216,0xf5101216};
        GradientDrawable vertical=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,verticalStops);
        return new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{reading,vertical});
    }
    private void scheduleRelatedSeries(){
        if(disposed||relationWorking||!secrets.exists())return;StringBuilder signature=new StringBuilder(language);for(Library.Item item:library.list("","","","","recent")){if(!Json.text(item.film,"metadataSource").equals("tmdb"))continue;signature.append('|').append(item.id()).append(':').append(Json.text(item.film,"externalId")).append(':').append(item.title()).append(':').append(Json.text(item.film,"originalTitle")).append(':').append(Json.text(item.film,"metadataUpdatedAt"));}
        if(signature.toString().equals(relationSignature))return;relationSignature=signature.toString();relationWorking=true;
        relationJobs.execute(()->{int updated=0;try{updated=RelatedSeries.resolve(library,tmdb(),new FranchiseFolders(this),()->!disposed&&!Thread.currentThread().isInterrupted());}catch(Exception ignored){/* An incomplete lookup preserves existing associations. Explicit metadata refresh permits another attempt. */}final int changed=updated;runOnUiThread(()->{if(disposed)return;relationWorking=false;if(changed>0&&(screen.equals("library")||screen.equals("home")))show(screen,value);else if(screen.equals("library")||screen.equals("home"))scheduleRelatedSeries();});});
    }
    @Override public boolean onKeyDown(int code,android.view.KeyEvent event){if(code==android.view.KeyEvent.KEYCODE_MENU){if(event.getRepeatCount()==0)choose("遥控器快捷操作",new String[]{"搜索收藏","添加作品","切换影视库视图","整理系列文件夹","媒体源","设置"},n->{if(n==0){if(!screen.equals("library"))top("library");searchCollection();}else if(n==1)push("search","");else if(n==2){setWallMode((wallMode()+1)%WALL_VIEWS.length);top("library");}else if(n==3)organizeFolders();else if(n==4)mediaSources();else top("settings");});return true;}return super.onKeyDown(code,event);}
    private void runSearch(String value){String term=value.trim();if(term.isEmpty()||term.length()>120){toast("请输入1至120字的片名。");return;}searchQuery=term;new SearchHistory(this).add(term);job("搜索TMDB…",()->tmdb().search(term,searchType),result->{searchResults=result;searchJustCompleted=true;show("search","");if(result.isEmpty())toast("没有找到匹配资料，可调整片名或手动添加。");});}
    private void recentSearch(){List<String> recent=new SearchHistory(this).list();if(recent.isEmpty()){toast("搜索过的片名会保存在这里，可直接选取。");return;}List<String> labels=new ArrayList<>(recent);labels.add("清空搜索历史");choose("最近搜索",labels.toArray(new String[0]),n->{if(n==recent.size()){new SearchHistory(this).clear();toast("搜索历史已清空。");}else runSearch(recent.get(n));});}
    private void searchFromCollection(){List<String> names=new ArrayList<>();for(Library.Item item:library.list("","","","","title_asc")){String name=Json.text(item.film,"originalTitle");if(name.isEmpty())name=item.title();if(!names.contains(name))names.add(name);if(names.size()==200)break;}if(names.isEmpty()){toast("暂无收藏片名，可先输入或使用语音搜索。");return;}choose("选择已有片名搜索资料",names.toArray(new String[0]),n->runSearch(names.get(n)));}
    private void searchCollection(){List<String> terms=new ArrayList<>();for(Library.Item item:library.list("","","","","title_asc"))if(!terms.contains(item.title())&&terms.size()<200)terms.add(item.title());List<String> options=new ArrayList<>();options.add("按收藏片名选取");options.add("输入其他关键词");if(!query.isEmpty())options.add("清除搜索");choose("搜索收藏",options.toArray(new String[0]),n->{if(n==0){if(terms.isEmpty()){toast("暂无可选片名。");return;}choose("选择收藏片名",terms.toArray(new String[0]),index->{query=terms.get(index);show(screen,value);});}else if(n==1)input("搜索收藏",query,term->{query=term;show(screen,value);});else{query="";show(screen,value);}});}
    private boolean voiceAvailable(){return new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).resolveActivity(getPackageManager())!=null;}
    private void voiceSearch(){Intent intent=new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT,"请说出片名或剧名").putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE,language).putExtra(android.speech.RecognizerIntent.EXTRA_MAX_RESULTS,5);try{startActivityForResult(intent,VOICE_SEARCH);}catch(android.content.ActivityNotFoundException unavailable){toast("这台电视没有语音识别服务，请使用最近搜索或键盘。");}catch(SecurityException denied){toast("系统不允许启动语音服务，请使用最近搜索或键盘。");}}
    private TmdbClient tmdb(){return new TmdbClient(secrets,language);}
    private <T> void job(String label,Work<T> work,Done<T> done){
        if(disposed||isFinishing())return;
        if(working){toast("上一项操作仍在进行，请稍候。");return;}working=true;busy.setText(label);int owner=generation;
        jobs.execute(()->{T result=null;Exception failure=null;try{result=work.run();}catch(Exception error){failure=error;}final T answer=result;final Exception error=failure;
            runOnUiThread(()->{if(disposed)return;working=false;busy.setText("");if(error!=null){toast(message(error));return;}if(owner==generation)done.run(answer);else toast("操作已完成，请返回原页面查看。");});
        });
    }
    private static String message(Exception error){String text=error.getMessage();return error instanceof IllegalArgumentException||error instanceof IllegalStateException?text==null?"操作失败，请重试。":text:"操作未完成，请检查网络、存储空间或输入内容。";}
    private int dp(float size){return Math.round(getResources().getDisplayMetrics().density*size);}
    private LinearLayout column(){LinearLayout view=new LinearLayout(this);view.setOrientation(LinearLayout.VERTICAL);return view;}
    private LinearLayout row(){LinearLayout view=new LinearLayout(this);view.setOrientation(LinearLayout.HORIZONTAL);return view;}
    private TextView text(String value,int size,int color){TextView view=new TextView(this);view.setText(value);view.setTextSize(Math.max(14,size));view.setTextColor(color);view.setPadding(0,dp(4),0,dp(4));return view;}
    private GradientDrawable surface(int color,int stroke){return CinemaUi.solid(this,color,8,stroke);}
    private StateListDrawable focusBackground(){StateListDrawable states=new StateListDrawable();states.addState(new int[]{android.R.attr.state_focused},surface(0xff282f3b,ACCENT));states.addState(new int[]{android.R.attr.state_selected},surface(0x301d222c,0));states.addState(new int[]{},surface(0x00101216,0));return states;}
    private Button button(String label){
        Button view=new Button(this);
        view.setAllCaps(false);view.setText(label);view.setTextSize(16);
        view.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);view.setTextColor(PRIMARY);
        RemoteUi.button(view);view.setPadding(dp(13),dp(6),dp(13),dp(6));
        return view;
    }
    private Button button(String label,Runnable action){
        Button view=button(label);
        view.setOnClickListener(v->action.run());
        return view;
    }
    private void toast(String text){Toast.makeText(this,text,Toast.LENGTH_LONG).show();}
    private LinearLayout page(String title,String eyebrow){
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);LinearLayout content=column();content.setPadding(dp(4),dp(12),dp(4),dp(24));scroll.addView(content);body.addView(scroll,new FrameLayout.LayoutParams(-1,-1));
        TextView heading=text(title,32,PRIMARY);heading.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));content.addView(heading);return content;
    }
    private String meta(Library.Item item){String year=item.film.isNull("year")?"":String.valueOf(item.film.optInt("year"));int runtime=item.film.optInt("runtime");String rating=item.entry.isNull("personalRating")?"":"  ·  ★ "+item.entry.optDouble("personalRating");return year+(runtime>0?"  ·  "+runtime+" 分钟":"")+rating;}
    private static String statusLabel(String status){switch(status){case "watching":return "观看中";case "watched":return "已看完";case "dropped":return "暂不观看";default:return "想看";}}
    private ImageView cover(){
        ImageView image=new ImageView(this);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setBackground(CinemaUi.solid(this,CONTENT,CinemaUi.POSTER_RADIUS,0));
        image.setClipToOutline(true);
        return image;
    }

    private FrameLayout poster(Library.Item item,int width){
        FrameLayout frame=new FrameLayout(this);
        ImageView image=cover();frame.addView(image,new FrameLayout.LayoutParams(-1,-1));
        TextView label=text(item.title(),15,PRIMARY);
        label.setGravity(Gravity.CENTER);label.setMaxLines(2);
        label.setPadding(dp(6),dp(6),dp(6),dp(6));
        frame.addView(label,new FrameLayout.LayoutParams(-1,-2,Gravity.CENTER));
        posterArtwork(image,label,item,width,width*3/2);
        frame.setContentDescription(item.title());
        return frame;
    }

    private void posterArtwork(ImageView image,TextView fallback,Library.Item item,int width,int height){
        artwork.load(image,Json.text(item.film,"posterPath"),width,height,
                ready->fallback.setVisibility(ready?View.GONE:View.VISIBLE));
    }

    private static final class PosterHolder {
        final FrameLayout art;
        final ImageView image;
        final TextView placeholder,title,facts,count;
        PosterHolder(FrameLayout art,ImageView image,TextView placeholder,TextView title,TextView facts,TextView count){
            this.art=art;this.image=image;this.placeholder=placeholder;this.title=title;this.facts=facts;this.count=count;
        }
    }

    private View gridPoster(Library.Item item,WorkGroup group,View recycled,int width,boolean compact){
        LinearLayout card=recycled instanceof LinearLayout?(LinearLayout)recycled:null;
        int height=width*3/2;
        if(card==null){
            card=column();card.setClipChildren(false);
            card.setPadding(dp(4),dp(4),dp(4),dp(4));
            FrameLayout art=new FrameLayout(this);
            ImageView image=cover();art.addView(image,new FrameLayout.LayoutParams(-1,-1));
            TextView placeholder=text("",15,PRIMARY);placeholder.setGravity(Gravity.CENTER);
            placeholder.setMaxLines(2);placeholder.setPadding(dp(8),0,dp(8),0);
            art.addView(placeholder,new FrameLayout.LayoutParams(-1,-2,Gravity.CENTER));
            TextView count=text("",14,PRIMARY);count.setPadding(dp(8),dp(3),dp(8),dp(3));
            count.setBackground(CinemaUi.solid(this,0xdd141821,6,0));
            FrameLayout.LayoutParams badge=new FrameLayout.LayoutParams(-2,-2,Gravity.END|Gravity.BOTTOM);
            badge.setMargins(dp(4),0,dp(7),dp(7));art.addView(count,badge);
            card.addView(art,new LinearLayout.LayoutParams(-1,height));
            TextView title=text("",16,PRIMARY);
            title.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
            title.setSingleLine(true);title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            TextView facts=text("",14,SECONDARY);
            facts.setSingleLine(true);facts.setEllipsize(android.text.TextUtils.TruncateAt.END);
            if(!compact){card.addView(title);card.addView(facts);}
            card.setTag(new PosterHolder(art,image,placeholder,title,facts,count));
            card.setLayoutParams(new android.widget.AbsListView.LayoutParams(-1,-2));
        }
        PosterHolder holder=(PosterHolder)card.getTag();
        holder.art.animate().cancel();holder.art.setAlpha(1);holder.art.setScaleX(1);holder.art.setScaleY(1);
        String name=group==null?item.title():group.title;
        holder.title.setText(name);holder.placeholder.setText(name);
        holder.facts.setText(meta(item));
        String count=group==null?"":group.seasons.size()+" 条";
        holder.count.setText(count);holder.count.setVisibility(group==null?View.GONE:View.VISIBLE);
        posterArtwork(holder.image,holder.placeholder,item,width,height);
        card.setContentDescription(count.isEmpty()?name:name+"，"+count);
        return card;
    }
    private String homeFocus="";
    private void home(){
        List<Library.Item> items=library.list("","","","","recent",0,false);
        if(items.isEmpty()){
            backdrop.clearArtwork();
            LinearLayout content=page("为你的电影，留一个安静的位置。","");
            content.addView(text("从一部想留下的作品开始，慢慢收集属于自己的电影时刻。",18,SECONDARY));
            Button start=button("添加第一部作品",()->push("search",""));CinemaUi.primary(start);
            content.addView(start,new LinearLayout.LayoutParams(-2,dp(48)));
            content.addView(button("配置 TMDB Key",()->top("settings")));
            return;
        }
        CinemaScrollView scroll=new CinemaScrollView(this);scroll.setId(R.id.home_scroll);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout whole=column();scroll.addView(whole);body.addView(scroll,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout layout=column();
        int height=getResources().getConfiguration().screenHeightDp;
        boolean shortHome=height<=470;
        int stage=body.getHeight()>0?body.getHeight():dp(height-84);
        whole.addView(layout,new LinearLayout.LayoutParams(-1,Math.max(stage,dp(310))));
        scroll.addOnLayoutChangeListener((view,left,top,right,bottom,oldLeft,oldTop,oldRight,oldBottom)->{
            int viewport=Math.max(dp(310),bottom-top);
            ViewGroup.LayoutParams bounds=layout.getLayoutParams();
            if(bounds.height!=viewport){bounds.height=viewport;layout.setLayoutParams(bounds);}
        });
        LinearLayout hero=column();hero.setGravity(Gravity.BOTTOM);
        hero.setPadding(0,0,0,dp(shortHome?6:14));
        int copyWidth=Math.min(585,getResources().getConfiguration().screenWidthDp-40);
        FrameLayout copy=new FrameLayout(this);
        hero.addView(copy,new LinearLayout.LayoutParams(-1,-2));
        UiMotion.Scene copyTransition=UiMotion.scene(copy);
        int railWidth=Math.min(wallWidth(),dp(getResources().getConfiguration().screenWidthDp>=1000?810:680));
        HorizontalScrollView rail=new HorizontalScrollView(this);
        rail.setId(R.id.home_rail);rail.setClipToPadding(false);rail.setHorizontalScrollBarEnabled(false);
        LinearLayout posters=row();posters.setPadding(dp(5),dp(9),dp(5),dp(6));posters.setClipChildren(false);
        rail.addView(posters);
        LinearLayout railHead=row();railHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView railTitle=text("最近收藏",14,0xffc0c8d5),ordinal=text("",14,SECONDARY);
        ordinal.setPadding(dp(12),0,0,0);
        railHead.addView(railTitle);railHead.addView(ordinal);
        railHead.addView(new View(this),new LinearLayout.LayoutParams(0,1,1));
        railHead.addView(button("全部收藏  ›",()->top("library")),new LinearLayout.LayoutParams(-2,dp(shortHome?42:48)));
        layout.addView(railHead,new LinearLayout.LayoutParams(railWidth,-2));
        int posterWidth=shortHome?58:104;
        layout.addView(rail,new LinearLayout.LayoutParams(railWidth,dp(posterWidth*3/2+(shortHome?16:26))));
        layout.addView(hero,new LinearLayout.LayoutParams(dp(copyWidth),0,1));

        LinearLayout actions=row();
        Button open=button("进入这部作品  ›",()->push("film",homeFocus));CinemaUi.primary(open);
        open.setTag(R.id.remote_focus_key,"home:open");
        actions.addView(open,new LinearLayout.LayoutParams(-2,dp(48)));
        Button resources=button("夸克资源",()->{pendingDetailSection=homeFocus;push("film",homeFocus);});
        resources.setTag(R.id.remote_focus_key,"home:resources");
        FrameLayout secondary=new FrameLayout(this);secondary.setBackground(CinemaUi.glass(this,false,CinemaUi.PILL_RADIUS));
        secondary.addView(resources,new FrameLayout.LayoutParams(-2,-1));
        LinearLayout.LayoutParams secondBounds=new LinearLayout.LayoutParams(-2,dp(48));
        secondBounds.setMarginStart(dp(8));actions.addView(secondary,secondBounds);
        hero.addView(actions,new LinearLayout.LayoutParams(-2,dp(48)));

        LinearLayout curation=column();curation.setId(R.id.home_curation);
        curation.setPadding(0,dp(18),0,dp(32));curation.setBackgroundColor(SPACE);
        LinearLayout footer=row();footer.setGravity(Gravity.CENTER_VERTICAL);
        footer.addView(text("私人收藏 · "+items.size()+" 部作品",14,SECONDARY),new LinearLayout.LayoutParams(0,-2,1));
        Button more=button("专题与想看  ↓",()->{
            View target=RemoteUi.keyed(curation,"home:collections");
            if(target!=null)target.requestFocus();
            if(UiMotion.enabled(this))scroll.smoothScrollTo(0,curation.getTop());else scroll.scrollTo(0,curation.getTop());
        });
        more.setTag(R.id.remote_focus_key,"home:curation");
        footer.addView(more,new LinearLayout.LayoutParams(-2,dp(shortHome?38:48)));layout.addView(footer);
        whole.addView(curation);homeCuration(curation,items);

        UiMotion.FocusScroll focusScroll=new UiMotion.FocusScroll(rail);
        List<Library.Item> recent=items.subList(0,Math.min(items.size(),12));
        Library.Item initial=recent.get(0);
        for(Library.Item item:recent)if(!Artwork.backgroundPath(item.film).isEmpty()){initial=item;break;}
        for(Library.Item item:recent)if(item.id().equals(homeFocus)){initial=item;break;}
        final Library.Item selected=initial;
        String[] shown={null};
        Done<Library.Item> focus=item->{
            if(item.id().equals(shown[0]))return;
            boolean animate=copyTransition.begin(shown[0]!=null);
            shown[0]=item.id();homeFocus=item.id();
            LinearLayout words=column();
            TextView state=text(statusLabel(item.status()),14,PRIMARY),title=text(item.title(),shortHome?30:56,PRIMARY);
            title.setId(R.id.hero_title);title.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
            title.setMaxLines(shortHome?1:2);title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            TextView original=text("",16,SECONDARY),metadata=text("",16,0xffc0c8d5),overview=text("",16,PRIMARY);
            overview.setMaxLines(shortHome?1:2);overview.setEllipsize(android.text.TextUtils.TruncateAt.END);
            if(!shortHome)words.addView(state);
            words.addView(title);
            if(!shortHome)words.addView(original);
            words.addView(metadata);words.addView(overview);
            String alt=Json.text(item.film,"originalTitle");
            original.setText(alt);original.setVisibility(alt.isEmpty()||alt.equals(item.title())?View.GONE:View.VISIBLE);
            metadata.setText(filmFacts(item)+(shortHome?"  ·  "+statusLabel(item.status()):""));
            String synopsis=Json.text(item.film,"overview");
            overview.setText(synopsis.isEmpty()?Json.text(item.entry,"favoriteReason"):synopsis);
            overview.setVisibility(overview.length()==0?View.GONE:View.VISIBLE);
            copy.addView(words,new FrameLayout.LayoutParams(-1,-2));
            copyTransition.end(animate);
            ordinal.setText(String.format(java.util.Locale.ROOT,"%02d / %02d",recent.indexOf(item)+1,recent.size()));
            artwork.background(backdrop,item.film);
        };
        focus.run(initial);
        for(Library.Item item:recent){
            FrameLayout card=poster(item,posterWidth);card.setForeground(homePosterOutline());
            card.setTag(R.id.remote_focus_key,"home:film:"+item.id());
            card.setFocusable(true);card.setFocusableInTouchMode(true);
            LinearLayout.LayoutParams bounds=new LinearLayout.LayoutParams(dp(posterWidth),dp(posterWidth*3/2));
            bounds.setMarginEnd(dp(shortHome?10:16));posters.addView(card,bounds);
            card.setSelected(item.id().equals(selected.id()));
            UiMotion.railArt(card,card.isSelected(),false);
            card.setOnFocusChangeListener((view,hasFocus)->{
                if(!hasFocus)return;
                for(int i=0;i<posters.getChildCount();i++){
                    View neighbor=posters.getChildAt(i);
                    if(neighbor.isSelected()==(neighbor==view))continue;
                    neighbor.setSelected(neighbor==view);UiMotion.railArt(neighbor,neighbor==view,true);
                }
                focus.run(item);focusScroll.to(view.getLeft()-dp(170));
            });
            card.setOnClickListener(v->{focus.run(item);push("film",item.id());});
            if(item==selected&&!body.isInTouchMode()&&!focusMemory.containsKey("home:"))card.post(card::requestFocus);
        }
    }

    private StateListDrawable homePosterOutline(){
        StateListDrawable outline=new StateListDrawable();
        outline.addState(new int[]{android.R.attr.state_focused},surface(Color.TRANSPARENT,ACCENT));
        outline.addState(new int[]{android.R.attr.state_selected},surface(Color.TRANSPARENT,0xb0f8fcff));
        outline.addState(new int[]{},surface(Color.TRANSPARENT,0));
        return outline;
    }

    private String filmFacts(Library.Item item){
        List<String> facts=new ArrayList<>();
        int year=item.film.optInt("year");
        if(year>0)facts.add(String.valueOf(year));
        facts.add("tv".equals(Json.text(item.film,"mediaType"))?"剧集":"电影");
        int runtime=item.film.optInt("runtime");
        if(runtime>0)facts.add(runtime+" 分钟");
        JSONArray genres=Json.array(item.film,"genres");
        if(genres.length()>0)facts.add(genres.optString(0));
        if(!item.entry.isNull("personalRating"))facts.add("☆ "+item.entry.optDouble("personalRating"));
        return android.text.TextUtils.join("  ·  ",facts);
    }

    private void homeCuration(LinearLayout content,List<Library.Item> items){
        LinearLayout heading=row();heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.addView(text("专题",24,PRIMARY),new LinearLayout.LayoutParams(0,-2,1));
        Button groups=button("全部专题",()->top("collections"));
        groups.setTag(R.id.remote_focus_key,"home:collections");heading.addView(groups);content.addView(heading);
        List<JSONObject> collections=library.collections();
        if(collections.isEmpty())content.addView(button("创建第一个专题",()->top("collections")));
        else{
            HorizontalScrollView scroller=new HorizontalScrollView(this);scroller.setHorizontalScrollBarEnabled(false);
            LinearLayout shelf=row();scroller.addView(shelf);content.addView(scroller);
            for(int i=0;i<Math.min(8,collections.size());i++){
                JSONObject group=collections.get(i);
                LinearLayout.LayoutParams size=new LinearLayout.LayoutParams(dp(252),-2);
                size.setMarginEnd(dp(18));shelf.addView(collectionCard(group,104,"home:collection:"),size);
            }
        }
        LinearLayout queue=row();queue.setGravity(Gravity.CENTER_VERTICAL);
        queue.addView(text("想看",24,PRIMARY),new LinearLayout.LayoutParams(0,-2,1));
        queue.addView(button("打开清单",()->top("watchlist")));content.addView(queue);
        int added=0;
        for(Library.Item item:items){
            if(!"want".equals(item.status()))continue;
            if(added++==6)break;
            LinearLayout line=row();line.setGravity(Gravity.CENTER_VERTICAL);
            line.addView(text(String.format(java.util.Locale.ROOT,"%02d",added),14,SECONDARY),new LinearLayout.LayoutParams(dp(36),-2));
            line.addView(poster(item,36),new LinearLayout.LayoutParams(dp(36),dp(54)));
            Button title=button(item.title()+"   ›",()->push("film",item.id()));
            title.setTag(R.id.remote_focus_key,"home:watch:"+item.id());title.setSingleLine(true);
            line.addView(title,new LinearLayout.LayoutParams(0,dp(54),1));content.addView(line);
        }
    }

    private int posterColumns(){
        return Math.max(2,wallWidth()/dp(getPreferences(0).getBoolean("compactWall",false)?148:200));
    }

    private int wallWidth(){
        return body.getWidth()>0?body.getWidth():dp(getResources().getConfiguration().screenWidthDp-(getResources().getConfiguration().screenWidthDp<640?32:64));
    }

    private int posterWidth(int columns){
        return (wallWidth()-dp(16)-dp(14)*(columns-1))/columns-dp(8);
    }

    private void chooseWallSort(){choose("排序",new String[]{"最近收藏","最早收藏","标题 A→Z","标题 Z→A","年份新→旧","年份旧→新","评分高→低"},n->{sort=new String[]{"recent","collected_asc","title_asc","title_desc","year_desc","year_asc","rating"}[n];show(screen,value);});}
    private static final class QueueHolder {TextView number,meta;ImageView image;Button title,watching,watched;}
    private String watchFocus="";
    private void watchlist(){
        LinearLayout layout=column();layout.setPadding(dp(4),dp(8),dp(4),0);body.addView(layout,new FrameLayout.LayoutParams(-1,-1));layout.addView(text("想看清单",28,PRIMARY));
        LinearLayout tools=row();tools.setBackground(CinemaUi.glass(this,false,CinemaUi.PILL_RADIUS));tools.addView(button("搜索",this::searchCollection));tools.addView(button("排序",this::chooseWallSort));tools.addView(button("筛选",()->choose("筛选",new String[]{"年份","系列","清除筛选"},n->{if(n==0)chooseYear();else if(n==1)chooseSeries();else{query="";series="";yearFilter=0;show("watchlist","");}})));layout.addView(tools,new LinearLayout.LayoutParams(-2,dp(54)));
        final List<Library.Item> items=library.list(query,"want","",series,sort,yearFilter);layout.addView(text(items.size()+" 部作品，留给下一次观影。",16,SECONDARY));
        if(items.isEmpty()){watchFocus="";layout.addView(text("想看的作品会出现在这里。",18,SECONDARY));Button empty=button("浏览影视库",()->top("library"));empty.setTag(R.id.remote_focus_key,"watch:empty");layout.addView(empty);empty.post(empty::requestFocus);return;}
        android.widget.ListView list=new android.widget.ListView(this);list.setId(R.id.watchlist_list);list.setItemsCanFocus(true);list.setDivider(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));list.setDividerHeight(dp(12));
        list.setAdapter(new BaseAdapter(){
            public int getCount(){return items.size();}public Object getItem(int n){return items.get(n);}public long getItemId(int n){return n;}
            public View getView(int n,View recycled,ViewGroup parent){
                LinearLayout row=recycled instanceof LinearLayout?(LinearLayout)recycled:null;QueueHolder holder;
                if(row==null){
                    holder=new QueueHolder();row=row();row.setPadding(dp(8),dp(8),dp(8),dp(8));holder.number=text("",16,SECONDARY);row.addView(holder.number,new LinearLayout.LayoutParams(dp(40),-2));
                    holder.image=new ImageView(MainActivity.this);holder.image.setScaleType(ImageView.ScaleType.CENTER_CROP);row.addView(holder.image,new LinearLayout.LayoutParams(dp(68),dp(102)));
                    LinearLayout copy=column();copy.setPadding(dp(12),0,dp(12),0);holder.title=button("");holder.title.setTextSize(20);holder.title.setMaxLines(2);holder.title.setEllipsize(android.text.TextUtils.TruncateAt.END);copy.addView(holder.title);holder.meta=text("",16,SECONDARY);copy.addView(holder.meta);row.addView(copy,new LinearLayout.LayoutParams(0,-2,1));
                    holder.watching=button("标记在看");holder.watched=button("已看完");row.addView(holder.watching);row.addView(holder.watched);row.setTag(holder);
                }else holder=(QueueHolder)row.getTag();
                Library.Item item=items.get(n);holder.number.setText(String.format(java.util.Locale.ROOT,"%02d",n+1));holder.title.setText(item.title());holder.title.setContentDescription("查看 "+item.title());holder.title.setTag(R.id.remote_focus_key,"watch:"+item.id()+":open");holder.title.setOnClickListener(v->{focusedFilm=item.id();push("film",item.id());});
                holder.meta.setText((item.film.isNull("year")?"":item.film.optInt("year")+"  ")+(Json.text(item.film,"mediaType").equals("tv")?"剧集":"电影"));artwork.load(holder.image,Json.text(item.film,"posterPath"),68,102);
                holder.watching.setTag(R.id.remote_focus_key,"watch:"+item.id()+":watching");holder.watched.setTag(R.id.remote_focus_key,"watch:"+item.id()+":watched");holder.watching.setOnClickListener(v->watchStatus(items,n,"watching"));holder.watched.setOnClickListener(v->watchStatus(items,n,"watched"));return row;
            }
        });
        layout.addView(list,new LinearLayout.LayoutParams(-1,0,1));int selection=0;for(int n=0;n<items.size();n++)if(items.get(n).id().equals(focusedFilm))selection=n;list.setSelection(selection);final int selected=selection;
        list.getViewTreeObserver().addOnGlobalLayoutListener(new android.view.ViewTreeObserver.OnGlobalLayoutListener(){public void onGlobalLayout(){View target=RemoteUi.keyed(list,watchFocus.isEmpty()?"watch:"+items.get(selected).id()+":open":watchFocus);if(target!=null){target.requestFocus();watchFocus="";list.getViewTreeObserver().removeOnGlobalLayoutListener(this);}}});
    }
    private void watchStatus(List<Library.Item> items,int index,String state){
        Library.Item item=items.get(index);JSONObject patch=new JSONObject();Json.put(patch,"watchStatus",state);library.updateEntry(item.id(),patch);
        Library.Item next=index+1<items.size()?items.get(index+1):index>0?items.get(index-1):null;focusedFilm=next==null?"":next.id();watchFocus=next==null?"":"watch:"+next.id()+":"+state;show("watchlist","");
    }
    private static final int WORKS=0,SEASONS=1,FOLDERS=2;
    private static final String[] WALL_VIEWS={"按作品","逐季","系列文件夹"};
    private static final String[] WATCH_VALUES={"","want","watching","watched","dropped"};
    private static final String[] WATCH_LABELS={"全部状态","想看","观看中","已看完","暂不观看"};

    private void wall(){
        boolean collection=screen.equals("collection"),folder=screen.equals("folder"),work=screen.equals("work");
        boolean topLevel=!collection&&!folder&&!work;
        String collectionId=collection?value:collectionFilter;
        FranchiseFolders groups=new FranchiseFolders(this);
        List<Library.Item> visible=library.list(query,status,collectionId,series,sort,yearFilter,false);
        if(!mediaFilter.isEmpty()){
            java.util.Iterator<Library.Item> iterator=visible.iterator();
            while(iterator.hasNext())if(!mediaFilter.equals(Json.text(iterator.next().film,"mediaType")))iterator.remove();
        }
        String heading=collection?collectionName(collectionId):"影视库";
        if(folder){
            for(FranchiseFolders.Folder group:groups.groups(visible))if(group.key.equals(value))heading=FolderTitle.label(group.title);
            java.util.Iterator<Library.Item> iterator=visible.iterator();
            while(iterator.hasNext())if(!groups.key(iterator.next()).equals(value))iterator.remove();
        }
        if(work){
            for(WorkGroup group:WorkGroup.of(visible))if(group.key.equals(value)){heading=group.title;break;}
            java.util.Iterator<Library.Item> iterator=visible.iterator();
            while(iterator.hasNext())if(!WorkGroup.key(iterator.next()).equals(value))iterator.remove();
            Collections.sort(visible,(a,b)->Integer.compare(a.order(),b.order()));
        }
        LinearLayout layout=column();layout.setPadding(0,dp(9),0,0);
        body.addView(layout,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout headingRow=row();headingRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView title=text(heading,32,PRIMARY);title.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        title.setSingleLine(true);title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        headingRow.addView(title,new LinearLayout.LayoutParams(-2,-2));
        TextView count=text("",14,SECONDARY);count.setPadding(dp(12),0,0,0);
        headingRow.addView(count,new LinearLayout.LayoutParams(0,-2,1));
        if(collection){
            headingRow.addView(button("添加作品",()->addToCollection(collectionId)));
            headingRow.addView(button("编辑专题",()->editCollection(collectionId)));
        }
        if(folder||work)headingRow.addView(button(folder?"返回系列文件夹":"全部作品",this::onBackPressed));
        layout.addView(headingRow);
        if(collection){
            for(JSONObject group:library.collections()){
                if(!collectionId.equals(Json.text(group,"id")))continue;
                String intro=Json.text(group,"description");
                if(!intro.isEmpty()){
                    TextView summary=text(intro,16,PRIMARY);summary.setMaxLines(2);
                    summary.setEllipsize(android.text.TextUtils.TruncateAt.END);layout.addView(summary);
                }
                break;
            }
        }

        LinearLayout tools=row();tools.setGravity(Gravity.CENTER_VERTICAL);tools.setPadding(0,0,dp(6),0);
        HorizontalScrollView toolScroll=new HorizontalScrollView(this);
        toolScroll.setHorizontalScrollBarEnabled(false);toolScroll.addView(tools);layout.addView(toolScroll);
        FrameLayout results=new FrameLayout(this);results.setId(R.id.library_results);
        if(topLevel){
            SegmentBar modes=new SegmentBar(this,R.id.library_view_cursor);
            int[] modeIds={R.id.library_view_works,R.id.library_view_wall,R.id.library_view_folders};
            for(int i=0;i<WALL_VIEWS.length;i++){
                final int mode=i;
                Button control=button(WALL_VIEWS[mode]);control.setId(modeIds[mode]);
                control.setTag(R.id.remote_focus_key,"wall-mode:"+mode);
                control.setNextFocusDownId(R.id.library_grid);modes.add(control,dp(94));
                if(mode==wallMode())modes.select(control,false);
                control.setOnClickListener(v->{
                    if(mode==wallMode())return;
                    setWallMode(mode);modes.select(control,true);
                    fillWall(results,count,visible,groups,mode,true,false);
                });
            }
            addTool(tools,modes);
        }

        LinearLayout search=row();search.setBackground(CinemaUi.glass(this,false,CinemaUi.PILL_RADIUS));
        Button searchButton=button("搜索",this::searchCollection);
        searchButton.setContentDescription(query.isEmpty()?"搜索收藏":"搜索收藏，当前关键词："+query);
        searchButton.setTag(R.id.remote_focus_key,"wall-search");searchButton.setNextFocusDownId(R.id.library_grid);
        searchButton.setSingleLine(true);searchButton.setEllipsize(android.text.TextUtils.TruncateAt.END);
        search.addView(searchButton,new LinearLayout.LayoutParams(dp(96),dp(50)));addTool(tools,search);

        LinearLayout filters=row();filters.setBackground(CinemaUi.glass(this,false,CinemaUi.PILL_RADIUS));
        Button sortButton=button("排序");
        sortButton.setTag(R.id.remote_focus_key,"wall-sort");sortButton.setNextFocusDownId(R.id.library_grid);
        sortButton.setOnClickListener(v->RemoteUi.menu(sortButton,new String[]{"最近收藏","最早收藏","标题 A→Z","标题 Z→A","年份新→旧","年份旧→新","评分高→低"},n->{
            sort=new String[]{"recent","collected_asc","title_asc","title_desc","year_desc","year_asc","rating"}[n];show(screen,value);
        }));
        filters.addView(sortButton);
        Button filter=button("筛选");
        filter.setTag(R.id.remote_focus_key,"wall-filter");filter.setNextFocusDownId(R.id.library_grid);
        filter.setOnClickListener(v->RemoteUi.menu(filter,new String[]{"观看状态","年份","专题","系列","清除筛选"},n->{
            if(n==0)RemoteUi.menu(filter,WATCH_LABELS,index->{status=WATCH_VALUES[index];show(screen,value);});
            else if(n==1)chooseYear(filter);
            else if(n==2)chooseCollectionFilter(filter);
            else if(n==3)chooseSeries(filter);
            else{clearWallFilters();show(screen,value);}
        }));
        filters.addView(filter);addTool(tools,filters);

        LinearLayout actions=row();actions.setBackground(CinemaUi.glass(this,false,CinemaUi.PILL_RADIUS));
        Button density=button("仅海报");
        density.setTag(R.id.remote_focus_key,"wall-density");
        density.setSelected(compactWall());density.setNextFocusDownId(R.id.library_grid);
        density.setOnClickListener(v->{
            getPreferences(0).edit().putBoolean("compactWall",!compactWall()).apply();
            density.setSelected(compactWall());fillWall(results,count,visible,groups,topLevel?wallMode():SEASONS,true,work);
        });
        actions.addView(density);
        Button more=button("更多操作");more.setTag(R.id.remote_focus_key,"wall-more");
        more.setOnClickListener(v->RemoteUi.menu(more,new String[]{"添加作品","媒体源","整理文件夹","补全收藏图片",
                showInfoDock()?"隐藏底部资料":"显示底部资料"},n->{
            if(n==0)push("search","");else if(n==1)mediaSources();else if(n==2)organizeFolders();else if(n==3)fillArtwork();
            else{
                getPreferences(0).edit().putBoolean("wallInfoDock",!showInfoDock()).apply();
                fillWall(results,count,visible,groups,topLevel?wallMode():SEASONS,false,work);
                if(!more.isInTouchMode())more.requestFocus();
            }
        }));
        actions.addView(more);addTool(tools,actions);
        if(topLevel)addQuickFilters(layout);
        List<String> applied=new ArrayList<>();
        if(!query.isEmpty())applied.add(query);
        if(yearFilter>0)applied.add(String.valueOf(yearFilter));
        if(!series.isEmpty()&&!visible.isEmpty())applied.add(FolderTitle.label(visible.get(0).seriesTitle()));
        if(!collectionFilter.isEmpty()&&!collection)applied.add(collectionName(collectionFilter));
        if(!applied.isEmpty()){
            TextView selected=text(android.text.TextUtils.join("  ·  ",applied),14,SECONDARY);
            selected.setSingleLine(true);selected.setEllipsize(android.text.TextUtils.TruncateAt.END);layout.addView(selected);
        }
        layout.addView(results,new LinearLayout.LayoutParams(-1,0,1));
        fillWall(results,count,visible,groups,topLevel?wallMode():SEASONS,false,work);
    }

    private void addQuickFilters(LinearLayout layout){
        LinearLayout quick=row();
        String[] labels={"全部","电影","剧集","想看","观看中"};
        for(int i=0;i<labels.length;i++){
            final int option=i;
            String criterion=i<3?new String[]{"","movie","tv"}[i]:WATCH_VALUES[i-2];
            Button filter=button(labels[i],()->{
                if(option==0){mediaFilter="";status="";}
                else if(option<3)mediaFilter=criterion.equals(mediaFilter)?"":criterion;
                else status=criterion.equals(status)?"":criterion;
                show(screen,value);
            });
            filter.setTag(R.id.remote_focus_key,"wall-quick:"+i);filter.setNextFocusDownId(R.id.library_grid);
            filter.setSelected(i==0?mediaFilter.isEmpty()&&status.isEmpty():criterion.equals(i<3?mediaFilter:status));
            quick.addView(filter,new LinearLayout.LayoutParams(-2,dp(48)));
        }
        layout.addView(quick);
    }

    private void chooseCollectionFilter(View anchor){
        List<JSONObject> groups=library.collections();
        String[] labels=new String[groups.size()+1];labels[0]="全部专题";
        for(int i=0;i<groups.size();i++)labels[i+1]=Json.text(groups.get(i),"name");
        RemoteUi.menu(anchor,labels,n->{collectionFilter=n==0?"":Json.text(groups.get(n-1),"id");show(screen,value);});
    }

    private void addTool(LinearLayout toolbar,View group){
        LinearLayout.LayoutParams bounds=new LinearLayout.LayoutParams(-2,dp(54));
        bounds.setMarginEnd(dp(8));toolbar.addView(group,bounds);
    }

    private int wallMode(){return getPreferences(0).getInt("wallView",getPreferences(0).getBoolean("folderView",false)?FOLDERS:WORKS);}
    private void setWallMode(int mode){getPreferences(0).edit().putInt("wallView",mode).apply();}
    private boolean compactWall(){return getPreferences(0).getBoolean("compactWall",false);}
    private boolean showInfoDock(){return getPreferences(0).getBoolean("wallInfoDock",true);}

    private void fillWall(FrameLayout results,TextView count,List<Library.Item> items,FranchiseFolders groups,int mode,boolean animate,boolean seasonOrder){
        UiMotion.Scene transition=UiMotion.scene(results);
        boolean crossfade=transition.begin(animate);
        FrameLayout presentation=new FrameLayout(this);
        results.addView(presentation,new FrameLayout.LayoutParams(-1,-1));
        count.setText(items.size()+" 部");
        if(items.isEmpty()){
            backdrop.setTag(null);backdrop.present(null);
            LinearLayout empty=column();presentation.addView(empty,new FrameLayout.LayoutParams(-1,-2));
            empty.addView(text("没有符合条件的作品。",18,SECONDARY));
            empty.addView(button("清除筛选",()->{clearWallFilters();show(screen,value);}));
            empty.addView(button("手动添加",this::manual));
        }else if(mode==FOLDERS){
            List<FranchiseFolders.Folder> grouped=groups.groups(items);
            count.setText(grouped.size()+" 项");
            folderWall(presentation,grouped,!animate);
        }else if(mode==WORKS){
            List<Library.Item> covers=new ArrayList<>();
            java.util.Map<String,WorkGroup> groupsByCover=new LinkedHashMap<>();
            for(WorkGroup group:WorkGroup.of(items)){
                covers.add(group.cover);
                if(group.seasons.size()>1)groupsByCover.put(group.cover.id(),group);
            }
            count.setText(covers.size()+" 部");
            posterWall(presentation,covers,groupsByCover,!animate);
        }else posterWall(presentation,seasonOrder?items:Library.groupSeries(items),Collections.emptyMap(),!animate);
        transition.end(crossfade);
    }

    private GridView wallGrid(int columns){
        GridView grid=new GridView(this);
        grid.setId(R.id.library_grid);grid.setTag(R.id.remote_focus_key,"poster-grid");
        grid.setFocusableInTouchMode(true);grid.setNumColumns(columns);
        grid.setHorizontalSpacing(dp(14));grid.setVerticalSpacing(dp(14));
        grid.setSelector(surface(0x0a8ab4ff,ACCENT));grid.setDrawSelectorOnTop(true);
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);grid.setPadding(dp(8),dp(7),dp(8),dp(12));
        grid.setClipToPadding(false);grid.setVerticalScrollBarEnabled(false);
        return grid;
    }

    private void posterWall(FrameLayout results,List<Library.Item> items,java.util.Map<String,WorkGroup> groups,boolean giveFocus){
        int columns=posterColumns(),width=posterWidth(columns);boolean compact=compactWall();
        GridView grid=wallGrid(columns);
        grid.setAdapter(new BaseAdapter(){
            public int getCount(){return items.size();}
            public Object getItem(int p){return items.get(p);}
            public long getItemId(int p){return p;}
            public View getView(int p,View convert,ViewGroup parent){Library.Item item=items.get(p);return gridPoster(item,groups.get(item.id()),convert,width,compact);}
        });
        int selection=0;
        for(int i=0;i<items.size();i++){
            String id=items.get(i).id();
            WorkGroup group=groups.get(id);
            if((group!=null&&group.key.equals(focusedWork))||id.equals(focusedFilm))selection=i;
        }
        TextView dock=compact&&showInfoDock()?text("",16,PRIMARY):null;
        selectWallPoster(items.get(selection),groups,dock);
        final View[] last={null};
        grid.setOnItemClickListener((parent,view,position,id)->{
            focusedFilm=items.get(position).id();
            WorkGroup work=groups.get(focusedFilm);
            if(work==null)push("film",focusedFilm);
            else{focusedWork=work.key;push("work",work.key);}
        });
        grid.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
            public void onItemSelected(android.widget.AdapterView<?> p,View view,int position,long id){
                Library.Item item=items.get(position);
                if(!inBody(grid))return;
                focusedFilm=item.id();
                if(screen.equals("library")){
                    WorkGroup group=groups.get(item.id());focusedWork=group==null?"":group.key;
                }
                selectWallPoster(item,groups,dock);
                View cover=view==null?null:((PosterHolder)view.getTag()).art;
                if(cover!=last[0]){UiMotion.focus(last[0],false);UiMotion.focus(cover,true);last[0]=cover;}
            }
            public void onNothingSelected(android.widget.AdapterView<?> p){}
        });
        mountGrid(results,grid,selection,giveFocus);
        if(dock!=null){
            dock.setId(R.id.library_focus_dock);dock.setSingleLine(true);
            dock.setEllipsize(android.text.TextUtils.TruncateAt.END);
            dock.setPadding(dp(16),dp(5),dp(16),dp(5));dock.setMaxWidth(wallWidth()-dp(24));
            dock.setBackground(CinemaUi.glass(this,true,24));
            FrameLayout.LayoutParams bounds=new FrameLayout.LayoutParams(-2,dp(40),Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
            bounds.bottomMargin=dp(4);results.addView(dock,bounds);
            FrameLayout.LayoutParams gridBounds=(FrameLayout.LayoutParams)grid.getLayoutParams();
            gridBounds.bottomMargin=dp(40);grid.setLayoutParams(gridBounds);
        }
    }

    private void selectWallPoster(Library.Item item,java.util.Map<String,WorkGroup> groups,TextView dock){
        artwork.background(backdrop,item.film);
        if(dock!=null){
            WorkGroup group=groups.get(item.id());
            dock.setText((group==null?item.title():group.title)+"  ·  "+filmFacts(item));
        }
    }

    private void folderWall(FrameLayout results,List<FranchiseFolders.Folder> folders,boolean giveFocus){
        int columns=posterColumns(),width=posterWidth(columns);
        GridView grid=wallGrid(columns);
        grid.setAdapter(new BaseAdapter(){
            public int getCount(){return folders.size();}
            public Object getItem(int n){return folders.get(n);}
            public long getItemId(int n){return n;}
            public View getView(int n,View recycled,ViewGroup parent){
                FranchiseFolders.Folder folder=folders.get(n);
                LinearLayout card=column();card.setPadding(dp(4),dp(4),dp(4),dp(4));
                FrameLayout covers=new FrameLayout(MainActivity.this);
                covers.setClipChildren(false);
                int size=folder.standalone?width:Math.round(width*.83f);
                for(int i=Math.min(3,folder.items.size())-1;i>=0;i--){
                    FrameLayout poster=poster(folder.items.get(i),size);
                    int inset=Math.round((width-size)*i*.46f);
                    FrameLayout.LayoutParams bounds=new FrameLayout.LayoutParams(size,size*3/2,Gravity.LEFT|Gravity.BOTTOM);
                    bounds.leftMargin=inset;bounds.bottomMargin=dp(4*i);
                    if(i>0)poster.setAlpha(1f-.10f*i);
                    covers.addView(poster,bounds);
                }
                card.addView(covers,new LinearLayout.LayoutParams(-1,width*3/2));
                String name=FolderTitle.label(folder.title);
                TextView label=text(name,17,PRIMARY);
                label.setSingleLine(true);label.setEllipsize(android.text.TextUtils.TruncateAt.END);
                card.addView(label);
                String facts=folder.standalone?meta(folder.items.get(0)):folder.items.size()+" 部作品";
                card.addView(text(facts,14,SECONDARY));card.setContentDescription(name+" "+facts);
                card.setLayoutParams(new android.widget.AbsListView.LayoutParams(-1,-2));
                return card;
            }
        });
        int selection=0;
        for(int i=0;i<folders.size();i++)if(folders.get(i).key.equals(focusedFolder))selection=i;
        artwork.background(backdrop,folders.get(selection).items.get(0).film);
        grid.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
            public void onItemSelected(android.widget.AdapterView<?> p,View view,int index,long id){
                if(!inBody(grid))return;
                FranchiseFolders.Folder folder=folders.get(index);focusedFolder=folder.key;
                artwork.background(backdrop,folder.items.get(0).film);
            }
            public void onNothingSelected(android.widget.AdapterView<?> p){}
        });
        grid.setOnItemClickListener((parent,view,index,id)->{
            FranchiseFolders.Folder folder=folders.get(index);focusedFolder=folder.key;
            push(folder.standalone?"film":"folder",folder.standalone?folder.items.get(0).id():folder.key);
        });
        mountGrid(results,grid,selection,giveFocus);
    }

    private boolean inBody(View view){
        for(android.view.ViewParent at=view.getParent();at!=null;at=at.getParent())if(at==body)return true;
        return false;
    }

    private void mountGrid(FrameLayout results,GridView grid,int selection,boolean giveFocus){
        results.addView(grid,new FrameLayout.LayoutParams(-1,-1));
        grid.setSelection(selection);
        if(giveFocus&&!body.isInTouchMode())grid.post(()->{
            if(!inBody(grid))return;
            grid.requestFocus();grid.setSelection(selection);
        });
    }
    private void organizeFolders(){organizeFolders(true);}
    private void organizeFolders(boolean grouped){List<Library.Item> items=library.list("","","","","recent");if(items.isEmpty()){toast("先添加作品。");return;}LinkedHashMap<String,List<Library.Item>> groups=new LinkedHashMap<>();for(Library.Item item:items){String key=grouped&&!item.seriesKey().isEmpty()?item.seriesKey():"film:"+item.id();if(!groups.containsKey(key))groups.put(key,new ArrayList<>());groups.get(key).add(item);}List<List<Library.Item>> rows=new ArrayList<>(groups.values());String[] labels=new String[rows.size()];boolean[] selected=new boolean[rows.size()];for(int i=0;i<rows.size();i++){Library.Item item=rows.get(i).get(0);labels[i]=(grouped&&!item.seriesTitle().isEmpty()?FolderTitle.label(item.seriesTitle()):item.title())+" · "+rows.get(i).size()+" 部";}AlertDialog dialog=RemoteUi.dialog(this).setTitle(grouped?"按系列选择 · 一次选中所有季":"逐部选择作品").setMultiChoiceItems(labels,selected,(d,n,on)->selected[n]=on).setNeutralButton(grouped?"逐部选择":"按系列选择",(d,n)->organizeFolders(!grouped)).setNegativeButton("取消",null).setPositiveButton("选择文件夹",(d,n)->{List<String> ids=new ArrayList<>();Library.Item first=null;for(int i=0;i<rows.size();i++)if(selected[i])for(Library.Item item:rows.get(i)){ids.add(item.id());if(first==null)first=item;}if(first==null){toast("请选择作品。");return;}folderDestination(ids,first,items);}).create();dialog.setOnShowListener(d->RemoteUi.listFocus(dialog,0));dialog.show();}
    private void folderDestination(List<String> ids,Library.Item first,List<Library.Item> items){String suggested=(first.seriesTitle().isEmpty()?first.title():first.seriesTitle());if(suggested.length()>90)suggested=suggested.substring(0,90);if(!suggested.endsWith("宇宙"))suggested+="宇宙";final String suggestion=suggested;List<String> names=new ArrayList<>(),titles=new ArrayList<>();names.add("直接创建："+suggestion);for(FranchiseFolders.Folder folder:new FranchiseFolders(this).groups(items))if(!folder.standalone&&!titles.contains(folder.title))titles.add(folder.title);for(String name:titles)names.add("放入："+FolderTitle.label(name));names.add("移出影视宇宙（保留原系列）");names.add("自定义文件夹名称");choose("选择文件夹 · 无需输入名称",names.toArray(new String[0]),n->{if(n==0)assignFolder(ids,suggestion,items);else if(n<=titles.size())assignFolder(ids,titles.get(n-1),items);else if(n==titles.size()+1){library.clearFranchise(ids);show(screen,value);}else input("文件夹名称",suggestion,title->assignFolder(ids,title,items));});}
    private void assignFolder(List<String> ids,String title,List<Library.Item> items){try{FranchiseFolders folders=new FranchiseFolders(this);library.assignFranchise(ids,folders.assignmentKey(title,items),title);show(screen,value);toast("已放入同一文件夹，原系列与个人记录保留。");}catch(Exception error){toast(message(error));}}
    private String collectionName(String id){for(JSONObject group:library.collections())if(Json.text(group,"id").equals(id))return Json.text(group,"name");return "专题";}
    private void chooseSeries(){chooseSeries(null);}
    private void chooseSeries(View anchor){LinkedHashMap<String,String> options=new LinkedHashMap<>();options.put("","全部系列");for(Library.Item item:library.list("","","","","recent"))if(!item.seriesKey().isEmpty())options.put(item.seriesKey(),FolderTitle.label(item.seriesTitle()));List<String> keys=new ArrayList<>(options.keySet());String[] labels=options.values().toArray(new String[0]);if(anchor==null)choose("按系列筛选",labels,n->{series=keys.get(n);show(screen,value);});else RemoteUi.menu(anchor,labels,n->{series=keys.get(n);show(screen,value);});}
    private void chooseYear(){chooseYear(null);}
    private void chooseYear(View anchor){TreeSet<Integer> years=new TreeSet<>(Collections.reverseOrder());for(Library.Item item:library.list("","","","","recent")){int year=item.film.optInt("year",0);if(year>0)years.add(year);}List<Integer> values=new ArrayList<>();values.add(0);values.addAll(years);String[] labels=new String[values.size()];for(int i=0;i<labels.length;i++)labels[i]=i==0?"全部年份":String.valueOf(values.get(i));if(anchor==null)choose("按年份筛选",labels,n->{yearFilter=values.get(n);show(screen,value);});else RemoteUi.menu(anchor,labels,n->{yearFilter=values.get(n);show(screen,value);});}
    private void detail(String id){
        Library.Item item=library.get(id);
        artwork.background(backdrop,item.film);artwork.blurredBackground(blurredBackdrop,item.film);
        CinemaScrollView scroll=new CinemaScrollView(this);scroll.setId(R.id.detail_scroll);scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout whole=column();scroll.addView(whole);body.addView(scroll,new FrameLayout.LayoutParams(-1,-1));

        int screenHeight=getResources().getConfiguration().screenHeightDp;
        boolean shortStage=screenHeight<=470;
        int usable=body.getHeight()>0?body.getHeight():dp(screenHeight-84);
        DetailPlayback playback;
        try(MediaCatalog catalog=new MediaCatalog(this)){playback=new DetailPlayback(item,catalog.forFilm(id));}
        int heroHeight=Math.max(dp(shortStage?248:295),Math.round(usable*(playback.episodes.isEmpty()?.72f:.80f)));

        FrameLayout hero=new FrameLayout(this);hero.setId(R.id.detail_hero);
        whole.addView(hero,new LinearLayout.LayoutParams(-1,heroHeight));
        Button back=button("‹  返回",this::onBackPressed);back.setTag(R.id.remote_focus_key,"detail-back");
        hero.addView(back,new FrameLayout.LayoutParams(-2,dp(48),Gravity.TOP|Gravity.LEFT));
        LinearLayout copy=column();
        copy.setPadding(0,0,0,dp(shortStage?8:18));
        int copyWidth=Math.min(getResources().getConfiguration().screenWidthDp-42,playback.files.isEmpty()?650:730);
        hero.addView(copy,new FrameLayout.LayoutParams(dp(copyWidth),-2,Gravity.LEFT|Gravity.BOTTOM));
        FrameLayout identity=new FrameLayout(this);copy.addView(identity,new LinearLayout.LayoutParams(-1,-2));
        TextView heading=text(item.title(),shortStage?30:49,PRIMARY);heading.setId(R.id.detail_title);
        heading.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));heading.setMaxLines(shortStage?1:2);
        heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        heading.setShadowLayer(dp(8),0,dp(3),0xc0000000);
        identity.addView(heading,new FrameLayout.LayoutParams(-1,-2));
        ImageView logo=new ImageView(this);logo.setScaleType(ImageView.ScaleType.FIT_START);
        logo.setId(R.id.detail_logo);logo.setVisibility(View.GONE);logo.setContentDescription(item.title());
        identity.addView(logo,new FrameLayout.LayoutParams(dp(Math.min(copyWidth,390)),dp(shortStage?42:72)));
        String original=Json.text(item.film,"originalTitle");
        if(!shortStage&&!original.isEmpty()&&!original.equals(item.title()))copy.addView(text(original,16,0xffc0c8d5));
        copy.addView(text(filmFacts(item),16,0xffc0c8d5));
        List<JSONObject> manualResources=library.resources(id);
        if(playback.files.isEmpty()&&!manualResources.isEmpty()){
            JSONObject first=manualResources.get(0);
            List<String> specs=new ArrayList<>();
            for(String key:new String[]{"qualityLabel","versionLabel","audioLabel"})if(!Json.text(first,key).isEmpty())specs.add(Json.text(first,key));
            if(!specs.isEmpty())copy.addView(text(android.text.TextUtils.join("  ·  ",specs),14,PRIMARY));
        }
        String synopsis=Json.text(item.film,"overview");
        if(!synopsis.isEmpty()){
            TextView lead=text(synopsis,16,PRIMARY);lead.setMaxLines(shortStage?1:playback.files.isEmpty()?3:2);
            lead.setEllipsize(android.text.TextUtils.TruncateAt.END);copy.addView(lead);
        }

        DetailControls playbackControls=new DetailControls(item,playback,copy);
        Button primary=playbackControls.play;
        LinearLayout content=column();content.setPadding(0,dp(13),0,dp(38));content.setBackgroundColor(SPACE);
        whole.addView(content);
        final boolean motion=UiMotion.enabled(this);
        scroll.onScroll(top->{
            if(!motion)return;
            float progress=Math.max(0,Math.min(1,top/(heroHeight*.65f)));
            float shift=-dp(24)*progress,scale=1f+.08f*progress;
            blurredBackdrop.setAlpha(progress);backdropDim.setAlpha(.68f*progress);
            backdrop.setTranslationY(shift);blurredBackdrop.setTranslationY(shift);
            backdrop.setScaleX(scale);backdrop.setScaleY(scale);
            blurredBackdrop.setScaleX(scale);blurredBackdrop.setScaleY(scale);
            identity.setTranslationY(dp(25)*progress);identity.setAlpha(1-.12f*progress);
        });

        HorizontalScrollView sectionRail=new HorizontalScrollView(this);sectionRail.setHorizontalScrollBarEnabled(false);
        LinearLayout sections=row();sectionRail.addView(sections);content.addView(sectionRail);
        LinearLayout seasons=column(),related=column(),source=column(),credits=column(),record=column();
        content.addView(seasons);content.addView(related);content.addView(source);content.addView(credits);content.addView(record);
        seasons.setVisibility(View.GONE);related.setVisibility(View.GONE);credits.setVisibility(View.GONE);
        Button episodesTab=sectionLink(sections,"分季与分集",seasons);
        Button relatedTab=sectionLink(sections,"系列作品",related);
        Button creditsTab=sectionLink(sections,"演职员",credits);
        sectionLink(sections,"资源",source);sectionLink(sections,"我的记录",record);
        episodesTab.setVisibility(View.GONE);relatedTab.setVisibility(View.GONE);creditsTab.setVisibility(View.GONE);

        List<Library.Item> entries=library.list("","","","","recent",0,false);
        List<Library.Item> otherSeasons=new ArrayList<>();
        if("tv".equals(Json.text(item.film,"mediaType"))){
            String key=WorkGroup.key(item);
            for(Library.Item entry:entries)if(!entry.id().equals(id)&&WorkGroup.key(entry).equals(key))otherSeasons.add(entry);
            Collections.sort(otherSeasons,(a,b)->Integer.compare(a.order(),b.order()));
        }
        if(!otherSeasons.isEmpty()||!playback.episodes.isEmpty()){
            seasons.addView(sectionTitle("分季与分集"));
            seasons.setVisibility(View.VISIBLE);episodesTab.setVisibility(View.VISIBLE);
        }
        if(!otherSeasons.isEmpty()){
            HorizontalScrollView seasonRail=new HorizontalScrollView(this);seasonRail.setHorizontalScrollBarEnabled(false);
            LinearLayout links=row();seasonRail.addView(links);seasons.addView(seasonRail);
            for(Library.Item season:otherSeasons){
                int order=DetailPlayback.season(season);
                String label=order==0?"特别篇":order>0?"第 "+order+" 季":season.title();
                links.addView(button(label,()->push("film",season.id())));
            }
        }
        LinearLayout episodeDetails=column();seasons.addView(episodeDetails);
        renderEpisodeDetails(episodeDetails,playbackControls,new JSONArray());

        FranchiseFolders folders=new FranchiseFolders(this);String seriesKey=folders.key(item);
        List<Library.Item> relatedEntries=new ArrayList<>();
        if(!seriesKey.startsWith("film:")){
            for(Library.Item candidate:entries)if(!candidate.id().equals(id)&&folders.key(candidate).equals(seriesKey)
                    &&!WorkGroup.key(candidate).equals(WorkGroup.key(item)))relatedEntries.add(candidate);
        }
        if(!relatedEntries.isEmpty()){
            Collections.sort(relatedEntries,(a,b)->Integer.compare(a.order(),b.order()));
            related.addView(sectionTitle(item.seriesTitle().isEmpty()?"系列作品":FolderTitle.label(item.seriesTitle())));
            HorizontalScrollView relatedRail=new HorizontalScrollView(this);relatedRail.setHorizontalScrollBarEnabled(false);
            LinearLayout cards=row();relatedRail.addView(cards);related.addView(relatedRail);
            for(Library.Item entry:relatedEntries.subList(0,Math.min(20,relatedEntries.size()))){
                LinearLayout card=column();
                ImageView landscape=cover();
                card.addView(landscape,new LinearLayout.LayoutParams(-1,dp(92)));
                artwork.load(landscape,Artwork.backgroundPath(entry.film),180,100);
                Button link=button(entry.title(),()->push("film",entry.id()));
                link.setSingleLine(true);link.setEllipsize(android.text.TextUtils.TruncateAt.END);card.addView(link);
                LinearLayout.LayoutParams bounds=new LinearLayout.LayoutParams(dp(168),-2);
                bounds.setMarginEnd(dp(12));cards.addView(card,bounds);
            }
            related.setVisibility(View.VISIBLE);relatedTab.setVisibility(View.VISIBLE);
        }

        // Playback and stored links retain their existing resource identities and resume paths.
        TextView resources=sectionTitle("播放资源");resources.setId(R.id.resources_section);resources.setFocusableInTouchMode(true);
        resources.setBackground(focusBackground());source.addView(resources);
        for(DetailPlayback.Resource resource:playback.files){
            String facts=ResourceName.description(resource.file);
            String label=(resource.position>0?"续播  ":"播放  ")+Json.text(resource.file,"name");
            Button file=button(facts.isEmpty()?label:label+"  "+facts,()->playbackControls.openResource(resource,""));
            file.setTag(R.id.remote_focus_key,"resource:"+resource.key);source.addView(file);
        }
        source.addView(button("关联夸克 / WebDAV 文件",this::mediaSources));
        if(!manualResources.isEmpty())source.addView(sectionTitle("夸克资源记录"));
        for(JSONObject resource:manualResources){
            source.addView(button(Json.text(resource,"resourceName")+"  "+Json.text(resource,"qualityLabel")+"  "+Json.text(resource,"versionLabel"),
                    ()->resourceActions(id,resource)));
        }
        source.addView(button("添加资源记录",()->editResource(id,new JSONObject())));

        record.addView(sectionTitle("我的记录"));
        LinearLayout quick=row();
        Button quickStatus=button("观看状态："+statusLabel(item.status()),()->choose("快速设置观看状态",
                new String[]{"想看","观看中","已看完","暂不观看"},n->{
                    JSONObject patch=new JSONObject();Json.put(patch,"watchStatus",WATCH_VALUES[n+1]);library.updateEntry(id,patch);show("film",id);
                }));
        quickStatus.setId(R.id.detail_watch_status);quickStatus.setTag(R.id.remote_focus_key,"detail-watch-status");quick.addView(quickStatus);
        Button quickRating=button("个人评分："+(item.entry.isNull("personalRating")?"未评分":item.entry.optDouble("personalRating")),
                ()->RemoteUi.rating(this,item.entry.isNull("personalRating")?null:item.entry.optDouble("personalRating"),rating->{
                    JSONObject patch=new JSONObject();Json.put(patch,"personalRating",rating);library.updateEntry(id,patch);show("film",id);
                }));
        quickRating.setId(R.id.detail_rating);quickRating.setTag(R.id.remote_focus_key,"detail-rating");quick.addView(quickRating);
        record.addView(quick);
        playbackControls.focusDownTo(quickStatus);
        quickStatus.setNextFocusRightId(R.id.detail_rating);quickRating.setNextFocusLeftId(R.id.detail_watch_status);
        quickStatus.setNextFocusUpId(R.id.detail_primary);quickRating.setNextFocusUpId(R.id.detail_primary);
        String reason=Json.text(item.entry,"favoriteReason"),review=Json.text(item.entry,"personalReview");
        if(!reason.isEmpty())record.addView(text("“"+reason+"”",20,PRIMARY));
        if(!review.isEmpty())record.addView(text(review,16,PRIMARY));
        LinearLayout edit=row();
        edit.addView(button("编辑观影记录",()->editEntry(id)));edit.addView(button("加入专题",()->memberships(id)));
        edit.addView(button("更多操作",()->choose("作品操作",new String[]{"编辑影视资料","刷新TMDB资料","移除收藏"},n->{
            if(n==0)editFilm(id);else if(n==1)refresh(id);
            else confirm("移除《"+item.title()+"》？","本机的个人记录与资源记录会同时移除。",()->{library.remove(id);onBackPressed();});
        })));
        record.addView(edit);
        if("tmdb".equals(Json.text(item.film,"metadataSource"))){
            LinearLayout arts=row();arts.addView(button("选择海报",()->artGallery(id,"poster")));
            arts.addView(button("选择背景宣传图",()->artGallery(id,"backdrop")));arts.addView(button("在线剧照",()->artGallery(id,"still")));record.addView(arts);
        }
        if(!synopsis.isEmpty()){
            record.addView(sectionTitle("关于这部作品"));record.addView(text(synopsis,16,SECONDARY));
        }

        final int owner=generation;
        boolean seekResources=id.equals(pendingDetailSection);
        pendingDetailSection="";
        primary.post(()->{if(generation==owner){if(seekResources)focusDetailSection(resources);else primary.requestFocus();}});
        if("tmdb".equals(Json.text(item.film,"metadataSource"))){
            NetworkScope scope=new NetworkScope().background();
            detailMetadata=scope;
            String requestLanguage=language;
            presentationJobs.execute(()->{
                JSONObject data=DetailPresentation.load(this,item,requestLanguage,secrets,artwork,scope);
                if(scope.cancelled()||data==null)return;
                runOnUiThread(()->{
                    if(generation!=owner||disposed||detailMetadata!=scope)return;
                    String logoPath=Json.text(data,"logoPath");
                    if(!logoPath.isEmpty())artwork.load(logo,logoPath,390,84,ready->{
                        logo.setVisibility(ready?View.VISIBLE:View.GONE);
                        heading.setAlpha(ready?0f:1f);
                        heading.setImportantForAccessibility(ready?View.IMPORTANT_FOR_ACCESSIBILITY_NO:View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
                    });
                    JSONArray episodes=Json.array(data,"episodes");
                    if(episodes.length()>0){
                        if(seasons.getVisibility()==View.GONE)seasons.addView(sectionTitle("分季与分集"),0);
                        episodesTab.setVisibility(View.VISIBLE);seasons.setVisibility(View.VISIBLE);
                        renderEpisodeDetails(episodeDetails,playbackControls,episodes);
                    }
                    JSONArray people=Json.array(data,"credits");
                    if(people.length()>0){
                        credits.addView(sectionTitle("演职员"));addCredits(credits,people);
                        creditsTab.setVisibility(View.VISIBLE);credits.setVisibility(View.VISIBLE);
                    }
                });
            });
        }
    }

    private TextView sectionTitle(String label){
        TextView heading=text(label,22,PRIMARY);heading.setPadding(0,dp(18),0,dp(8));
        heading.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        return heading;
    }

    private Button sectionLink(LinearLayout bar,String label,LinearLayout section){
        Button link=button(label,()->{
            View heading=section.getChildAt(0);
            if(heading!=null)focusDetailSection(heading);
        });
        bar.addView(link,new LinearLayout.LayoutParams(-2,dp(48)));
        return link;
    }

    private void focusDetailSection(View heading){
        CinemaScrollView scroll=findViewById(R.id.detail_scroll);
        if(scroll==null)return;
        heading.setFocusableInTouchMode(true);heading.requestFocus();
        android.graphics.Rect section=new android.graphics.Rect();
        heading.getDrawingRect(section);scroll.offsetDescendantRectToMyCoords(heading,section);
        int top=Math.max(0,section.top-dp(12));
        if(UiMotion.enabled(this))scroll.smoothScrollTo(0,top);else scroll.scrollTo(0,top);
    }

    private void renderEpisodeDetails(LinearLayout host,DetailControls controls,JSONArray info){
        host.removeAllViews();
        UiMotion.fadeIn(host);
        int currentSeason=controls.playback.season;
        int metadataSeason=currentSeason>=0?currentSeason:1;
        java.util.TreeMap<Integer,java.util.TreeMap<Integer,JSONObject>> seasons=new java.util.TreeMap<>();
        java.util.TreeMap<Integer,JSONObject> editorial=new java.util.TreeMap<>();
        for(int i=0;i<info.length();i++){
            JSONObject row=info.optJSONObject(i);if(row!=null)editorial.put(row.optInt("number"),row);
        }
        if(!editorial.isEmpty())seasons.put(metadataSeason,editorial);
        java.util.Map<String,DetailPlayback.Episode> playable=new LinkedHashMap<>();
        for(DetailPlayback.Episode episode:controls.playback.episodes){
            int season=episode.season>=0?episode.season:metadataSeason;
            java.util.TreeMap<Integer,JSONObject> episodes=seasons.get(season);
            if(episodes==null)seasons.put(season,episodes=new java.util.TreeMap<>());
            if(!episodes.containsKey(episode.number))episodes.put(episode.number,new JSONObject());
            String key=season+":"+episode.number;
            if(!playable.containsKey(key)||episode.season>=0)playable.put(key,episode);
        }
        List<View.OnClickListener> actions=new ArrayList<>();
        List<String> labels=new ArrayList<>();
        for(java.util.Map.Entry<Integer,java.util.TreeMap<Integer,JSONObject>> season:seasons.entrySet()){
            for(java.util.Map.Entry<Integer,JSONObject> entry:season.getValue().entrySet()){
                JSONObject metadata=entry.getValue();
                int number=entry.getKey(),runtime=metadata.optInt("runtime");
                String name=Json.text(metadata,"title"),description=Json.text(metadata,"overview");
                String prefix=seasons.size()==1?"":season.getKey()==0?"特别篇  ·  ":"第 "+season.getKey()+" 季  ·  ";
                String label=prefix+"第 "+number+" 集"+(name.isEmpty()?"":"  "+name)+(runtime>0?"  ·  "+runtime+" 分钟":"");
                DetailPlayback.Episode episode=playable.get(season.getKey()+":"+number);
                labels.add(episode==null?label:label+"   播放");
                if(episode!=null)actions.add(v->{controls.selectEpisode(episode);controls.openResource(controls.resource,"");});
                else actions.add(description.isEmpty()?null:v->RemoteUi.dialog(this).setTitle(label)
                        .setMessage(description).setPositiveButton("关闭",null).show());
            }
        }
        appendEpisodePage(host,labels,actions,0);
    }

    private void appendEpisodePage(LinearLayout host,List<String> labels,List<View.OnClickListener> actions,int start){
        int end=Math.min(labels.size(),start+24);
        View firstFocusable=null;
        for(int i=start;i<end;i++){
            View.OnClickListener action=actions.get(i);
            if(action==null){host.addView(text(labels.get(i),16,PRIMARY));continue;}
            Button episode=button(labels.get(i));episode.setOnClickListener(action);host.addView(episode);
            if(firstFocusable==null)firstFocusable=episode;
        }
        if(end<labels.size()){
            Button next=button("显示更多分集");
            next.setOnClickListener(v->{host.removeView(next);appendEpisodePage(host,labels,actions,end);});
            host.addView(next);
            if(firstFocusable==null)firstFocusable=next;
        }
        if(start>0&&firstFocusable!=null&&!host.isInTouchMode())firstFocusable.requestFocus();
    }

    private void addCredits(LinearLayout host,JSONArray people){
        HorizontalScrollView rail=new HorizontalScrollView(this);rail.setHorizontalScrollBarEnabled(false);
        rail.setFocusable(true);host.addView(rail);
        LinearLayout strip=row();rail.addView(strip);
        for(int i=0;i<people.length();i++){
            JSONObject person=people.optJSONObject(i);if(person==null)continue;
            LinearLayout card=column();String name=Json.text(person,"name"),role=Json.text(person,"role");
            ImageView photo=cover();photo.setBackground(CinemaUi.solid(this,0xff252d39,40,0));
            card.addView(photo,new LinearLayout.LayoutParams(dp(74),dp(74)));
            artwork.load(photo,Json.text(person,"profilePath"),84,84);
            TextView caption=text(name,15,PRIMARY);caption.setMaxLines(2);card.addView(caption);
            if(!role.isEmpty())card.addView(text(role,14,SECONDARY));
            LinearLayout.LayoutParams width=new LinearLayout.LayoutParams(dp(124),-2);
            width.setMarginEnd(dp(12));strip.addView(card,width);
        }
    }
    private final class DetailControls {
        private final Library.Item film;
        private final DetailPlayback playback;
        private final LinearLayout actions;
        private final List<Button> cards=new ArrayList<>();
        private final List<Library.Item> seasons;
        private final TextView selection;
        private final Button play,version,seasonButton;
        private DetailPlayback.Resource resource;

        DetailControls(Library.Item film,DetailPlayback playback,LinearLayout copy){
            this.film=film;
            this.playback=playback;
            seasons=playbackSeasons(film);
            resource=playback.initial(film.id().equals(detailSelectedFilm)?detailSelectedResource:"");
            selection=text("",15,SECONDARY);
            if(resource!=null){
                selection.setSingleLine(true);
                selection.setEllipsize(android.text.TextUtils.TruncateAt.END);
                copy.addView(selection);
            }
            actions=row();
            play=action("查看资源",R.id.detail_primary,"detail-play",()->{
                if(resource!=null)openResource(resource,"");
                else{
                    View section=findViewById(R.id.resources_section);
                    if(section!=null)focusDetailSection(section);
                }
            });
            play.setFocusableInTouchMode(true);
            CinemaUi.primary(play);
            if(resource!=null){
                action("音轨",R.id.detail_audio,"detail-audio",()->openResource(resource,PlayerActivity.OPEN_AUDIO));
                action("字幕",R.id.detail_subtitles,"detail-subtitles",()->openResource(resource,PlayerActivity.OPEN_SUBTITLES));
            }
            if(!playback.episodes.isEmpty())action("选集",R.id.detail_episodes,"detail-episodes",this::chooseEpisode);
            version=playback.files.size()>1?action("版本",R.id.detail_version,"detail-version",this::chooseVersion):null;
            actions.setPadding(dp(3),dp(3),dp(3),dp(3));
            actions.setBackground(CinemaUi.glass(MainActivity.this,false,CinemaUi.PILL_RADIUS));
            HorizontalScrollView actionRail=new HorizontalScrollView(MainActivity.this);
            actionRail.setHorizontalScrollBarEnabled(false);actionRail.addView(actions);
            copy.addView(actionRail,new LinearLayout.LayoutParams(-2,-2));
            if(seasons.size()>1){
                String label=playback.season==0?"特别篇":playback.season>0?"第 "+playback.season+" 季":"选择季";
                seasonButton=button(label+" ▾",this::chooseSeason);
                seasonButton.setId(R.id.detail_season);
                seasonButton.setTag(R.id.remote_focus_key,"detail-season");
                seasonButton.setNextFocusUpId(R.id.detail_primary);
            }else seasonButton=null;
            if(!playback.episodes.isEmpty()||seasonButton!=null)addEpisodeRail(copy);
            updateSelection();
        }

        private Button action(String label,int id,String focus,Runnable command){
            Button control=button(label,command);
            control.setId(id);
            control.setTag(R.id.remote_focus_key,focus);
            control.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-2,dp(48));
            params.setMargins(0,0,dp(6),0);
            actions.addView(control,params);
            return control;
        }

        private void addEpisodeRail(LinearLayout copy){
            LinearLayout track=row();
            if(seasonButton!=null)track.addView(seasonButton,new LinearLayout.LayoutParams(-2,dp(48)));
            if(playback.episodes.isEmpty()){
                copy.addView(track);
                return;
            }
            HorizontalScrollView rail=new HorizontalScrollView(MainActivity.this);
            rail.setHorizontalScrollBarEnabled(false);
            rail.setId(R.id.detail_episode_rail);
            rail.setFocusable(false);
            LinearLayout episodes=row();
            episodes.setClipChildren(false);
            rail.addView(episodes,new android.widget.FrameLayout.LayoutParams(-2,-2));
            for(DetailPlayback.Episode episode:playback.episodes){
                Button card=button(episode.label(playback.season<0),()->{
                    selectEpisode(episode);
                    openResource(resource,"");
                });
                card.setId(View.generateViewId());
                card.setTag(R.id.remote_focus_key,"episode:"+episode.key());
                card.setGravity(Gravity.CENTER);
                StateListDrawable appearance=new StateListDrawable();
                appearance.addState(new int[]{android.R.attr.state_focused},surface(0xff282f3b,ACCENT));
                appearance.addState(new int[]{android.R.attr.state_selected},surface(0xff282f3b,0));
                appearance.addState(new int[]{},surface(0xdb171a21,0));
                card.setBackground(appearance);
                LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-2,dp(48));
                params.setMargins(0,dp(4),dp(8),0);
                episodes.addView(card,params);
                card.setNextFocusUpId(R.id.detail_primary);
                View.OnFocusChangeListener base=card.getOnFocusChangeListener();
                card.setOnFocusChangeListener((view,focused)->{
                    if(base!=null)base.onFocusChange(view,focused);
                    if(focused)selectEpisode(episode);
                });
                cards.add(card);
            }
            if(seasonButton!=null){
                seasonButton.setNextFocusRightId(cards.get(0).getId());
                cards.get(0).setNextFocusLeftId(R.id.detail_season);
            }
            track.addView(rail,new LinearLayout.LayoutParams(0,-2,1));
            copy.addView(track,new LinearLayout.LayoutParams(-1,-2));
        }

        private void selectEpisode(DetailPlayback.Episode episode){
            if(episode==playback.episode(resource))return;
            resource=episode.versions.get(0);
            for(DetailPlayback.Resource candidate:episode.versions)if(candidate.position>0){resource=candidate;break;}
            rememberResource();
            updateSelection();
        }

        private void rememberResource(){
            detailSelectedFilm=film.id();
            detailSelectedResource=resource.key;
        }

        private List<DetailPlayback.Resource> versions(){
            DetailPlayback.Episode episode=playback.episode(resource);
            if(episode!=null)return episode.versions;
            return playback.episodes.isEmpty()?playback.files:Collections.emptyList();
        }

        private void updateSelection(){
            if(resource==null)return;
            DetailPlayback.Episode episode=playback.episode(resource);
            play.setText((resource.position>0?"继续播放":"播放")+(episode==null?"":episode.label(false)));
            String facts=ResourceName.description(resource.file);
            String progress=resource.position>0?"已看 "+(resource.position<60000?"不到 1 分钟":resource.position/60000+" 分钟"):"";
            String summary=facts.isEmpty()?Json.text(resource.file,"name"):facts;
            if(episode!=null&&playback.season<0&&episode.season>=0)summary=episode.label(true)+"  ·  "+summary;
            selection.setText(progress.isEmpty()?summary:summary+"  ·  "+progress);
            if(version!=null)version.setVisibility(versions().size()>1?View.VISIBLE:View.GONE);
            for(int index=0;index<cards.size();index++)cards.get(index).setSelected(playback.episodes.get(index)==episode);
        }

        private void chooseEpisode(){
            List<DetailPlayback.Episode> episodes=playback.episodes;
            String[] labels=new String[episodes.size()];
            for(int i=0;i<labels.length;i++)labels[i]=episodes.get(i).label(playback.season<0);
            RemoteUi.showList(RemoteUi.dialog(MainActivity.this).setTitle("选集").setItems(labels,(dialog,index)->{
                selectEpisode(episodes.get(index));
                cards.get(index).requestFocus();
            }).setNegativeButton("返回",null),episodes.indexOf(playback.episode(resource)));
        }

        private void chooseVersion(){
            List<DetailPlayback.Resource> variants=versions();
            if(variants.size()<2)return;
            String[] labels=new String[variants.size()];
            for(int i=0;i<labels.length;i++)labels[i]=variants.get(i).versionLabel();
            RemoteUi.showList(RemoteUi.dialog(MainActivity.this).setTitle("选择播放版本").setItems(labels,(dialog,index)->{
                resource=variants.get(index);
                rememberResource();
                updateSelection();
                version.requestFocus();
            }).setNegativeButton("返回",null),variants.indexOf(resource));
        }

        private void chooseSeason(){
            String[] labels=new String[seasons.size()];
            for(int i=0;i<labels.length;i++){
                int number=DetailPlayback.season(seasons.get(i));
                labels[i]=number==0?"特别篇":"第 "+number+" 季";
            }
            RemoteUi.showList(RemoteUi.dialog(MainActivity.this).setTitle("选择季").setItems(labels,(dialog,index)->{
                String selected=seasons.get(index).id();
                if(!selected.equals(film.id()))push("film",selected);
            }).setNegativeButton("返回",null),indexOfSeason());
        }

        private int indexOfSeason(){
            for(int i=0;i<seasons.size();i++)if(seasons.get(i).id().equals(film.id()))return i;
            return 0;
        }

        private void focusDownTo(Button quickStatus){
            for(int i=0;i<actions.getChildCount();i++)down(actions.getChildAt(i),()->{
                int selected=playback.episodes.indexOf(playback.episode(resource));
                if(!cards.isEmpty())cards.get(Math.max(0,selected)).requestFocus();
                else if(seasonButton!=null)seasonButton.requestFocus();
                else quickStatus.requestFocus();
            });
            for(Button card:cards)down(card,quickStatus::requestFocus);
            if(seasonButton!=null)down(seasonButton,quickStatus::requestFocus);
        }

        private void down(View view,Runnable move){
            view.setOnKeyListener((v,key,event)->{
                if(key!=android.view.KeyEvent.KEYCODE_DPAD_DOWN)return false;
                if(event.getAction()==android.view.KeyEvent.ACTION_DOWN&&event.getRepeatCount()==0)move.run();
                return true;
            });
        }

        private void openResource(DetailPlayback.Resource selected,String openPanel){
            resource=selected;
            rememberResource();
            DetailPlayback.Episode episode=playback.episode(selected);
            if(PlayerActivity.OPEN_AUDIO.equals(openPanel))detailReturnFocus="detail-audio";
            else if(PlayerActivity.OPEN_SUBTITLES.equals(openPanel))detailReturnFocus="detail-subtitles";
            else detailReturnFocus=episode==null?"detail-play":"episode:"+episode.key();
            startActivity(new Intent(MainActivity.this,PlayerActivity.class)
                .putExtra("mediaKey",selected.key).putExtra(PlayerActivity.OPEN_PANEL,openPanel));
        }
    }

    private List<Library.Item> playbackSeasons(Library.Item film){
        List<Library.Item> result=new ArrayList<>();
        String key=film.seriesKey();
        if(!"tv".equals(Json.text(film.film,"mediaType"))||!key.startsWith("tmdb:tv:"))return result;
        for(Library.Item candidate:library.list("","","",key,"title_asc")){
            if("tv".equals(Json.text(candidate.film,"mediaType"))
                &&Json.text(candidate.film,"externalId").startsWith(key.substring(8)+":season:")
                &&DetailPlayback.season(candidate)>=0)result.add(candidate);
        }
        Collections.sort(result,(a,b)->Integer.compare(DetailPlayback.season(a),DetailPlayback.season(b)));
        return result;
    }

    private void artGallery(String id,String kind){Library.Item item=library.get(id);job("读取图片库…",()->tmdb().artwork(Json.text(item.film,"externalId"),Json.text(item.film,"mediaType")),rows->{
        List<JSONObject> choices=new ArrayList<>();List<String> names=new ArrayList<>();if(!kind.equals("still"))names.add("恢复自动选图");for(int j=0;j<rows.length();j++){JSONObject choice=rows.optJSONObject(j);if(choice!=null&&Json.text(choice,"kind").equals(kind)){choices.add(choice);names.add((kind.equals("poster")?"海报 ":kind.equals("backdrop")?"背景画面 ":"剧照 ")+choices.size());}}
        if(names.isEmpty()){toast("暂无可用剧照。");return;}choose(kind.equals("still")?"在线剧照":kind.equals("poster")?"选择海报":"选择背景画面",names.toArray(new String[0]),n->{if(!kind.equals("still")&&n==0){resetArtwork(id,kind);return;}JSONObject selected=choices.get(n-(kind.equals("still")?0:1));ImageView image=new ImageView(this);image.setAdjustViewBounds(true);image.setScaleType(ImageView.ScaleType.FIT_CENTER);LinearLayout panel=column();panel.addView(image,new LinearLayout.LayoutParams(-1,dp(390)));artwork.transientImage(image,Json.text(selected,"url"),960,540);
            AlertDialog.Builder builder=RemoteUi.dialog(this).setTitle(names.get(n)).setView(panel).setNegativeButton("返回图库",(dialog,k)->artGallery(id,kind));
            if(!kind.equals("still"))builder.setPositiveButton("选用并锁定",(dialog,k)->job("保存选图…",()->artwork.storeManual(Json.text(selected,"url"),kind),path->{library.setArtwork(id,kind,path);show("film",id);toast("选图已锁定，刷新资料会保留。");}));
            AlertDialog dialog=builder.create();dialog.setOnDismissListener(d->{image.setTag(null);image.setImageDrawable(null);});dialog.show();
        });
    });}
    private void resetArtwork(String id,String kind){Library.Item old=library.get(id);job("恢复自动选图…",()->{JSONObject candidate=tmdb().candidate(Json.text(old.film,"externalId"),Json.text(old.film,"mediaType"));if(Json.text(candidate,kind+"Selection").equals("unavailable"))throw new IllegalStateException("图片库暂不可用，原选图保留。");JSONObject previous=Json.copy(old.film);previous.remove(kind+"Path");return artwork.cacheMetadata(candidate,previous);},candidate->{library.setArtwork(id,kind,candidate.isNull(kind+"Path")?null:Json.text(candidate,kind+"Path"));show("film",id);});}
    private void refresh(String id){Library.Item old=library.get(id);if(!Json.text(old.film,"metadataSource").equals("tmdb")){toast("手动作品没有可刷新的TMDB资料。");return;}job("刷新资料…",()->library.refresh(id,artwork.cacheMetadata(tmdb().candidate(Json.text(old.film,"externalId"),Json.text(old.film,"mediaType")),old.film)),item->{show("film",id);toast("资料已刷新，个人记录保留。");});}
    private void editEntry(String id){Library.Item item=library.get(id);String[] states={"want","watching","watched","dropped"};
        LinearLayout form=column();Button state=button(statusLabel(item.status()));final int[] choice={0};for(int i=0;i<states.length;i++)if(states[i].equals(item.status()))choice[0]=i;state.setOnClickListener(v->{choice[0]=(choice[0]+1)%states.length;state.setText(statusLabel(states[choice[0]]));});form.addView(text("观影状态（确认键切换）",13,SECONDARY));form.addView(state);
        EditText rating=field(form,"个人评分（0–10，留空为未评分）",item.entry.isNull("personalRating")?"":String.valueOf(item.entry.optDouble("personalRating")),false);rating.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);
        EditText reason=field(form,"收藏理由",Json.text(item.entry,"favoriteReason"),true),review=field(form,"个人短评",Json.text(item.entry,"personalReview"),true);
        formDialog("观影记录",form,()->{JSONObject patch=new JSONObject();Json.put(patch,"watchStatus",states[choice[0]]);String number=rating.getText().toString().trim();Json.put(patch,"personalRating",number.isEmpty()?null:Double.valueOf(number));Json.put(patch,"favoriteReason",reason.getText().toString());Json.put(patch,"personalReview",review.getText().toString());library.updateEntry(id,patch);show("film",id);});
    }
    private JSONObject manualSeries(JSONObject old,String title,String order){
        title=title.trim();if(title.isEmpty())return null;Integer number=order.trim().isEmpty()?null:Integer.valueOf(order.trim());if(number!=null&&(number<0||number>9999))throw new IllegalArgumentException("系列序号范围是0至9999。");
        String key="manual:"+title.toLowerCase(java.util.Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]","");JSONObject previous=old.optJSONObject("series");if(previous!=null&&Json.text(previous,"title").equalsIgnoreCase(title))key=Json.text(previous,"key");
        else for(Library.Item item:library.list("","","","","recent"))if(item.seriesTitle().equalsIgnoreCase(title)){key=item.seriesKey();break;}
        JSONObject result=TmdbClient.series(key,title,number);Json.put(result,"customOrder",true);return result;
    }
    private void manual(){editFilm("");}
    private void editFilm(String id){
        JSONObject old=id.isEmpty()?new JSONObject():library.get(id).film;LinearLayout form=column();EditText title=field(form,"片名",Json.text(old,"title"),false),original=field(form,"原名",Json.text(old,"originalTitle"),false),year=field(form,"年份",old.isNull("year")?"":old.has("year")?String.valueOf(old.optInt("year")):"",false),overview=field(form,"简介",Json.text(old,"overview"),true);
        JSONObject series=old.optJSONObject("series");EditText seriesTitle=field(form,"系列名称",series==null?"":Json.text(series,"title"),false),order=field(form,"系列序号",series==null||series.isNull("order")?"":String.valueOf(series.optInt("order")),false);
        final String[] type={id.isEmpty()?"movie":Json.text(old,"mediaType")};if(id.isEmpty()){Button switchType=button("电影");switchType.setOnClickListener(v->{type[0]=type[0].equals("movie")?"tv":"movie";switchType.setText(type[0].equals("tv")?"剧集":"电影");});form.addView(switchType);}
        formDialog(id.isEmpty()?"手动添加":"编辑影视资料",form,()->{
            JSONObject patch=new JSONObject();Json.put(patch,"title",title.getText().toString());Json.put(patch,"originalTitle",original.getText().toString());String number=year.getText().toString().trim();Integer y=number.isEmpty()?null:Integer.valueOf(number);if(y!=null&&(y<1800||y>2200))throw new IllegalArgumentException("年份范围是1800至2200。");Json.put(patch,"year",y);Json.put(patch,"overview",overview.getText().toString());
            String enteredTitle=seriesTitle.getText().toString(),enteredOrder=order.getText().toString();
            if(series==null||!enteredTitle.equals(Json.text(series,"title"))||!enteredOrder.equals(series.isNull("order")?"":String.valueOf(series.optInt("order"))))Json.put(patch,"series",manualSeries(old,enteredTitle,enteredOrder));
            if(id.isEmpty()){Json.put(patch,"mediaType",type[0]);Json.put(patch,"externalId","");Library.Item item=library.saveCandidate(patch);push("film",item.id());}else{library.editFilm(id,patch);show("film",id);}
        });
    }
    private void collections(){
        LinearLayout content=page("我的专题","");
        LinearLayout intro=row();intro.setGravity(Gravity.CENTER_VERTICAL);
        intro.addView(text("沿着导演、情绪或一段记忆，重新编排收藏。",16,SECONDARY),new LinearLayout.LayoutParams(0,-2,1));
        intro.addView(button("创建专题",()->editCollection("")));content.addView(intro);
        List<JSONObject> groups=library.collections();
        if(groups.isEmpty()){
            content.addView(sectionTitle("还没有专题"));
            content.addView(button("创建第一个专题",()->editCollection("")));
            return;
        }
        int columns=wallWidth()>=dp(920)?3:2;
        for(int n=0;n<groups.size();n+=columns){
            LinearLayout cards=row();content.addView(cards);
            for(int at=n;at<n+columns;at++){
                LinearLayout.LayoutParams bounds=new LinearLayout.LayoutParams(0,-2,1);
                bounds.setMarginEnd(dp(12));bounds.bottomMargin=dp(14);
                if(at<groups.size())cards.addView(collectionCard(groups.get(at),dp(148)>wallWidth()/columns?102:148,"collection:"),bounds);
                else cards.addView(new View(this),bounds);
            }
        }
    }

    private LinearLayout collectionCard(JSONObject group,int coverHeight,String keyPrefix){
        String id=Json.text(group,"id"),name=Json.text(group,"name");
        List<Library.Item> members=library.list("","",id,"","recent");
        LinearLayout card=column();
        LinearLayout covers=row();covers.setBackground(CinemaUi.solid(this,CONTENT,8,0));covers.setClipToOutline(true);
        int count=Math.min(4,members.size());
        for(int n=0;n<count;n++){
            ImageView image=new ImageView(this);image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            covers.addView(image,new LinearLayout.LayoutParams(0,-1,1));
            artwork.load(image,Json.text(members.get(n).film,"posterPath"),96,coverHeight);
        }
        if(count==0){
            TextView placeholder=text(name,18,SECONDARY);placeholder.setGravity(Gravity.CENTER);
            covers.addView(placeholder,new LinearLayout.LayoutParams(-1,-1));
        }
        card.addView(covers,new LinearLayout.LayoutParams(-1,dp(coverHeight)));
        Button label=button(name,()->push("collection",id));
        label.setTextSize(20);label.setSingleLine(true);label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        label.setTag(R.id.remote_focus_key,keyPrefix+id);card.addView(label);
        String description=Json.text(group,"description");
        if(!description.isEmpty()){
            TextView note=text(description,15,SECONDARY);note.setMaxLines(2);note.setEllipsize(android.text.TextUtils.TruncateAt.END);card.addView(note);
        }
        card.addView(text(members.size()+" 部作品",14,SECONDARY));
        return card;
    }

    private void addToCollection(String group){
        List<Library.Item> available=new ArrayList<>();
        for(Library.Item item:library.list("","","","","title_asc",0,false)){
            if(!library.memberships(item.id()).contains(group))available.add(item);
        }
        if(available.isEmpty()){toast("暂无可加入此专题的作品。");return;}
        String[] labels=new String[available.size()];
        for(int i=0;i<available.size();i++)labels[i]=available.get(i).title();
        choose("添加到专题",labels,n->{
            String id=available.get(n).id();Set<String> memberships=new HashSet<>(library.memberships(id));
            memberships.add(group);library.setMemberships(id,memberships);show("collection",group);
        });
    }

    private void editCollection(String id){JSONObject group=new JSONObject();for(JSONObject item:library.collections())if(Json.text(item,"id").equals(id))group=item;LinearLayout form=column();EditText name=field(form,"名称",Json.text(group,"name"),false),description=field(form,"介绍",Json.text(group,"description"),true);final AlertDialog[] editor={null};if(!id.isEmpty())form.addView(button("删除专题",()->confirm("删除专题？","专题里的作品会保留。",()->{library.removeCollection(id);if(editor[0]!=null)editor[0].dismiss();top("collections");})));
        editor[0]=formDialog(id.isEmpty()?"创建专题":"编辑专题",form,()->{library.saveCollection(id,name.getText().toString(),description.getText().toString());show(screen,value);});}
    private void memberships(String id){List<JSONObject> groups=library.collections();if(groups.isEmpty()){toast("请先在专题页面创建专题。");return;}String[] names=new String[groups.size()];boolean[] checked=new boolean[groups.size()];Set<String> selection=new HashSet<>(library.memberships(id));for(int i=0;i<groups.size();i++){names[i]=Json.text(groups.get(i),"name");checked[i]=selection.contains(Json.text(groups.get(i),"id"));}
        RemoteUi.dialog(this).setTitle("加入专题").setMultiChoiceItems(names,checked,(dialog,n,on)->{String key=Json.text(groups.get(n),"id");if(on)selection.add(key);else selection.remove(key);}).setPositiveButton("保存",(dialog,n)->{library.setMemberships(id,selection);show("film",id);}).setNegativeButton("取消",null).show();}
    private void resourceActions(String filmId,JSONObject resource){choose("资源记录",new String[]{"查看与编辑","打开分享页面","删除记录"},n->{if(n==0)editResource(filmId,resource);if(n==1){try{Uri uri=Uri.parse(Json.text(resource,"shareUrl"));if(!"https".equals(uri.getScheme())&&!"http".equals(uri.getScheme()))throw new IllegalArgumentException();startActivity(new Intent(Intent.ACTION_VIEW,uri));}catch(Exception error){toast("电视上没有可用浏览器，或分享地址无效。");}}if(n==2)confirm("删除资源记录？","作品会保留。",()->{library.removeResource(Json.text(resource,"id"));show("film",filmId);});});}
    private void editResource(String filmId,JSONObject resource){LinearLayout form=column();String[] keys={"resourceName","shareUrl","accessCode","qualityLabel","versionLabel","subtitleLabel","audioLabel","notes"},labels={"资源名称","夸克分享链接","提取码","画质","版本 / 编码","字幕","音轨","备注"};EditText[] fields=new EditText[keys.length];for(int i=0;i<keys.length;i++)fields[i]=field(form,labels[i],Json.text(resource,keys[i]),i==7);formDialog("夸克资源记录",form,()->{JSONObject data=Json.copy(resource);for(int i=0;i<keys.length;i++)Json.put(data,keys[i],fields[i].getText().toString());library.saveResource(filmId,data);show("film",filmId);});}
    private void search(){
        LinearLayout content=page("发现下一部收藏","TMDB");EditText input=new EditText(this);input.setId(R.id.search_query);input.setSingleLine(true);input.setHint("输入片名或剧名");input.setText(searchQuery);input.setTextColor(PRIMARY);RemoteUi.input(input);input.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);input.setOnEditorActionListener((view,action,event)->{if(action==android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH){runSearch(input.getText().toString());return true;}return false;});LinearLayout.LayoutParams inputBounds=new LinearLayout.LayoutParams(-1,dp(54));inputBounds.bottomMargin=dp(10);content.addView(input,inputBounds);
        LinearLayout actions=row();actions.setBackground(CinemaUi.glass(this,false,CinemaUi.PILL_RADIUS));actions.addView(button(searchType.equals("tv")?"类型：剧集":"类型：电影",()->{searchQuery=input.getText().toString();searchType=searchType.equals("tv")?"movie":"tv";searchResults.clear();show("search","");}));
        Button submit=button("搜索",()->runSearch(input.getText().toString()));submit.setId(R.id.search_submit);CinemaUi.primary(submit);actions.addView(submit);actions.addView(button("手动添加",this::manual));content.addView(actions,new LinearLayout.LayoutParams(-2,dp(54)));LinearLayout shortcuts=row();shortcuts.addView(button("最近搜索",this::recentSearch));shortcuts.addView(button("按收藏片名搜索",this::searchFromCollection));if(voiceAvailable())shortcuts.addView(button("语音搜索",this::voiceSearch));content.addView(shortcuts);content.addView(text("方向键选择，确认键打开键盘；可使用最近搜索或语音减少输入。",12,SECONDARY));
        if(!secrets.exists())content.addView(button("先配置TMDB API Key",()->top("settings")));
        for(JSONObject item:searchResults){LinearLayout row=row();row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(0,dp(8),0,dp(8));ImageView image=cover();row.addView(image,new LinearLayout.LayoutParams(dp(54),dp(80)));artwork.preview(image,Json.text(item,"posterUrl"),54,80);Button select=button(Json.text(item,"title")+"  "+(item.isNull("year")?"":item.optInt("year"))+(searchType.equals("tv")?"  ·  选择季":"  ·  查看资料"),()->{
                String id=Json.text(item,"externalId");if(searchType.equals("tv"))job("读取季列表…",()->tmdb().seasonList(id),data->{seasonData=data;seasonId=id;selectedSeasons.clear();focusedSeason=-1;push("seasons",id);});else fetchCandidate(id,"movie");
            });row.addView(select,new LinearLayout.LayoutParams(0,dp(80),1));content.addView(row);if(item==searchResults.get(0)){select.setTag(R.id.remote_focus_key,"first-result");select.post(select::requestFocus);}
        }
    }
    private void fetchCandidate(String id,String type){job("读取影视资料…",()->tmdb().candidate(id,type),data->{pendingCandidate=data;push("candidate",id);});}
    private void candidate(){if(pendingCandidate==null){top("home");return;}LinearLayout content=page(Json.text(pendingCandidate,"title"),"确认收藏");content.addView(text(Json.text(pendingCandidate,"overview").isEmpty()?"暂无简介。":Json.text(pendingCandidate,"overview"),16,SECONDARY));content.addView(button("确认导入并缓存图片",()->{JSONObject chosen=Json.copy(pendingCandidate);job("导入收藏…",()->library.saveCandidate(artwork.cacheMetadata(chosen,null)),item->{show("film",item.id());toast("已加入收藏。");});}));}
    private void seasons(){
        if(seasonData==null){top("home");return;}LinearLayout content=page(Json.text(seasonData,"name"),"选择季");
        LinearLayout actions=row();Button importSelected=button("导入所选季",()->importSeasons());actions.addView(importSelected);actions.addView(button("收藏整剧",()->fetchCandidate(seasonId,"tv")));actions.addView(button("手动补季",this::manual));content.addView(actions);
        List<JSONObject> rows=new ArrayList<>();Set<Integer> seen=new HashSet<>();JSONArray source=Json.array(seasonData,"seasons");for(int i=0;i<source.length();i++){JSONObject item=source.optJSONObject(i);if(item==null)continue;int n=item.optInt("season_number",-1);if(n>=0&&n<=9999&&seen.add(n))rows.add(item);}Collections.sort(rows,(a,b)->Integer.compare(a.optInt("season_number"),b.optInt("season_number")));
        Set<String> collected=new HashSet<>();for(Library.Item item:library.list("","","","","recent"))if(Json.text(item.film,"mediaType").equals("tv"))collected.add(Json.text(item.film,"externalId"));
        boolean focusAssigned=false;
        for(JSONObject item:rows){int n=item.optInt("season_number");String label=n==0?"特别篇":"第"+n+"季",external=seasonId+":season:"+n;boolean exists=collected.contains(external);LinearLayout line=row();
            Button toggle=button(exists?"已收藏":selectedSeasons.contains(n)?"✓ 已选":"选择",()->{if(selectedSeasons.contains(n))selectedSeasons.remove(n);else selectedSeasons.add(n);focusedSeason=n;show("seasons",seasonId);});toggle.setEnabled(!exists);line.addView(toggle,new LinearLayout.LayoutParams(dp(90),dp(48)));
            if(!exists&&((focusedSeason<0&&!focusAssigned)||focusedSeason==n)){toggle.setFocusableInTouchMode(true);toggle.post(toggle::requestFocus);focusAssigned=true;}
            line.addView(button(label+"  "+Json.text(item,"air_date")+"  ·  "+item.optInt("episode_count")+" 集",()->fetchCandidate(external,"tv")),new LinearLayout.LayoutParams(0,dp(48),1));content.addView(line);content.addView(text(Json.text(item,"overview").isEmpty()?"本季暂无简介。":Json.text(item,"overview"),13,SECONDARY));
        }
        if(!focusAssigned){importSelected.setFocusableInTouchMode(true);importSelected.post(importSelected::requestFocus);}
    }
    private void importSeasons(){
        if(selectedSeasons.isEmpty()){toast("请先选择要导入的季。");return;}List<Integer> requested=new ArrayList<>(selectedSeasons);String id=seasonId;
        job("批量导入…",()->{List<Integer> completed=new ArrayList<>();String failure="";for(int n:requested){try{library.saveCandidate(artwork.cacheMetadata(tmdb().candidate(id+":season:"+n,"tv"),null));completed.add(n);}catch(Exception error){failure=message(error);break;}}return new Batch(completed,failure);},batch->{selectedSeasons.removeAll(batch.completed);show("seasons",id);toast("已处理 "+batch.completed.size()+" 季"+(batch.failure.isEmpty()?"。":"；"+batch.failure+" 已完成项保留，可重试剩余季。"));});
    }
    private static final class Batch{final List<Integer> completed;final String failure;Batch(List<Integer> completed,String failure){this.completed=completed;this.failure=failure;}}
    private void mediaSources(){startActivity(new Intent(this,MediaBrowserActivity.class));}
    private void settings(){
        LinearLayout content=page("放映室设置","");
        content.addView(text("元数据、夸克目录与本机收藏。",16,SECONDARY));
        LinearLayout metadata=settingsSection(content,"影视元数据");
        metadata.addView(button(secrets.exists()?"TMDB配置：已保存 · 重新配置":"配置TMDB API Key",this::configureKey));
        if(secrets.exists())metadata.addView(button("清除TMDB配置",()->confirm("清除TMDB配置？","本地收藏和图片会保留。",()->{secrets.clear();show("settings","");})));
        metadata.addView(button("资料语言："+(language.equals("zh-CN")?"简体中文":"English"),()->{
            language=language.equals("zh-CN")?"en-US":"zh-CN";getPreferences(0).edit().putString("language",language).apply();show("settings","");
        }));

        LinearLayout sources=settingsSection(content,"夸克网盘");
        sources.addView(button("媒体源 · 夸克 / WebDAV",this::mediaSources));

        LinearLayout appearance=settingsSection(content,"外观与行为");
        appearance.addView(button(compactWall()?"海报密度：紧凑":"海报密度：舒适",()->{
            getPreferences(0).edit().putBoolean("compactWall",!compactWall()).apply();show("settings","");
        }));
        appearance.addView(button(UiMotion.reduced(this)?"动效：减少":"动效：完整",()->{
            UiMotion.setReduced(this,!UiMotion.reduced(this));UiMotion.activityWindow(this);show("settings","");
        }));

        LinearLayout lanSync=settingsSection(content,"局域网同步");
        String savedHost=getPreferences(0).getString("lanSyncHost","");
        lanSync.addView(text(savedHost.isEmpty()
            ?"从同一局域网内的电脑端增量拉取收藏、手动选图映射、夸克匹配与时间轴预计算缩略图，保留电视端播放进度与本地手动标记。"
            :"上次同步电脑："+savedHost+" · 仅拉取增量变更，保留电视端播放进度与本地手动标记。",14,SECONDARY));
        lanSync.addView(button("从电脑局域网同步",this::openLanSyncDialog));

        LinearLayout data=settingsSection(content,"数据与备份");
        data.addView(text("备份包含收藏、媒体关联和播放进度。换机后需重新连接媒体源。",14,SECONDARY));
        data.addView(button("创建本机备份",()->job("备份收藏与播放记录…",()->{
            TvBackup backup=new TvBackup(this);backup.writeLocal("collection-backup.json",backup.snapshot());return true;
        },done->toast("已保存本机备份，包含媒体关联与播放进度。"))));
        data.addView(text("电脑端「导出到电视」生成的迁移文件可从备份入口导入（离线兜底）。",14,SECONDARY));
        data.addView(button("补全收藏图片",this::fillArtwork));
        data.addView(button("导出备份文件",()->backupDocument(true)));data.addView(button("从备份文件恢复",()->backupDocument(false)));
        if(android.os.Build.VERSION.SDK_INT<=22){
            data.addView(button("导出到下载目录",()->job("导出备份…",()->new TvBackup(this).exportDownloads(),
                    file->toast("已导出到 下载/MyCinema/"+file.getName()+"，可用文件管理器复制到U盘。"))));
            data.addView(button("从下载目录恢复",this::downloadBackups));
        }
        data.addView(button("恢复上次本机备份",()->restoreLocal("collection-backup.json")));
        data.addView(button("恢复操作前备份",()->restoreLocal("before-restore.json")));
        data.addView(button("恢复更新前备份",()->restoreLocal("before-update.json")));

        LinearLayout about=settingsSection(content,"关于");
        about.addView(text("Android "+android.os.Build.VERSION.RELEASE+" / API "+android.os.Build.VERSION.SDK_INT
                +"  ·  My Cinema TV "+BuildConfig.VERSION_NAME,14,SECONDARY));
        about.addView(text("应用更新",18,PRIMARY));
        if(downloadedUpdate!=null){
            about.addView(button("安装已下载更新",()->installDownloadedUpdate(downloadedUpdate)));
            about.addView(button("导出到下载目录（文件管理器安装）",()->exportDownloadedUpdate(downloadedUpdate)));
        }
        about.addView(button("检查更新",()->job("检查更新…",updates::check,next->{if(next==null)toast("当前已是最新版本。");else updateAvailable(next);})));
        about.addView(button(updates.automatic()?"自动检查更新：开启":"自动检查更新：关闭",()->{
            updates.automatic(!updates.automatic());show("settings","");
        }));
        about.addView(button("更新来源："+mirrorName(),this::chooseUpdateMirror));
        about.addView(text("安装包须通过更新清单签名、文件哈希与应用身份校验。若电视仅允许文件管理器安装，可在下载后于 Download/MyCinema/ 目录点击安装。影视资料与图片来自 TMDB。",14,SECONDARY));
    }

    private LinearLayout settingsSection(LinearLayout content,String title){
        LinearLayout group=column();
        group.setPadding(dp(16),dp(3),dp(16),dp(12));
        group.setBackground(CinemaUi.solid(this,0xff161b23,16,0x16dce7f8));
        LinearLayout.LayoutParams bounds=new LinearLayout.LayoutParams(-1,-2);
        bounds.topMargin=dp(16);content.addView(group,bounds);
        group.addView(sectionTitle(title));return group;
    }

    private void openLanSyncDialog(){
        LinearLayout form=column();
        form.setPadding(dp(20),dp(12),dp(20),dp(8));
        String savedHost=getPreferences(0).getString("lanSyncHost","");
        EditText hostInput=field(form,"电脑地址（例如 192.168.1.10:37890）",savedHost,false);
        EditText pinInput=field(form,"6 位配对码","",false);
        pinInput.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        RemoteUi.show(RemoteUi.dialog(this)
            .setTitle("局域网增量同步")
            .setView(form)
            .setNegativeButton("取消",null)
            .setPositiveButton("开始同步",(d,w)->{
                final String host=hostInput.getText().toString().trim();
                final String pin=pinInput.getText().toString().trim();
                job("正在从电脑同步…",()->{
                    LanSyncClient.Result res=new LanSyncClient().sync(this,host,pin);
                    getPreferences(0).edit().putString("lanSyncHost",host).apply();
                    return res;
                },res->{
                    String summary="同步完成：已合并 "+res.filmsCount+" 部作品"
                        +(res.precomputeSynced>0?"，新增 "+res.precomputeSynced+" 项预计算预览":"");
                    toast(summary);
                    show("settings","");
                });
            }));
    }
    private String mirrorName(){String selected=updates.mirror();if(selected.equals("auto"))return "GitHub优先 · 自动镜像回退";if(selected.isEmpty())return "仅GitHub";JSONArray presets=TvUpdates.mirrorPresets(this);for(int i=0;i<presets.length();i++){JSONObject item=presets.optJSONObject(i);if(item!=null&&selected.equals(Json.text(item,"url")))return Json.text(item,"label");}return "自定义镜像";}
    private void chooseUpdateMirror(){List<String> names=new ArrayList<>(),values=new ArrayList<>();names.add("自动回退（推荐）");values.add("auto");names.add("仅GitHub");values.add("");JSONArray presets=TvUpdates.mirrorPresets(this);for(int i=0;i<presets.length();i++){JSONObject item=presets.optJSONObject(i);if(item!=null){names.add(Json.text(item,"label"));values.add(Json.text(item,"url"));}}names.add("自定义HTTPS镜像");choose("更新下载来源 · GitHub优先",names.toArray(new String[0]),n->{if(n==values.size())input("HTTPS镜像前缀或包含{url}的模板",updates.mirror().equals("auto")?"":updates.mirror(),value->{updates.mirror(value);show("settings","");});else{updates.mirror(values.get(n));show("settings","");}});}
    private boolean artworkWorking;
    private void fillArtwork(){
        if(artworkWorking){toast("正在补全图片，请稍候。");return;}
        if(!secrets.exists()){toast("请先配置TMDB API Key，再补全图片。");return;}
        artworkWorking=true;final int[] processed={0};
        job("补全缺失的海报与背景…",()->{
            try{return TransferArtwork.fill(library,film->{
                final int number=++processed[0];runOnUiThread(()->{if(!disposed)busy.setText("补全图片 · 正在处理第 "+number+" 部");});
                JSONObject candidate=tmdb().candidate(Json.text(film,"externalId"),Json.text(film,"mediaType"));
                for(String kind:new String[]{"poster","backdrop"})if(!Json.text(film,kind+"Path").isEmpty()){candidate.remove(kind+"Url");candidate.remove(kind+"Selection");}
                return artwork.cacheMetadata(candidate,null);
            },()->{if(disposed||Thread.currentThread().isInterrupted())throw new InterruptedException();});}
            finally{runOnUiThread(()->artworkWorking=false);}
        },counts->{show(screen,value);toast((counts[3]>0?"补图已暂停：":"补图完成：")+counts[0]+" 部获得图片，"+counts[1]+" 部请求失败，"+counts[2]+" 部未找到新图。个人记录与匹配保留，可稍后继续补图。");});
    }
    private void installDownloadedUpdate(java.io.File file){
        if(android.os.Build.VERSION.SDK_INT>=26&&!getPackageManager().canRequestPackageInstalls()){startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,android.net.Uri.parse("package:"+getPackageName())));toast("允许本应用安装后请返回重试。");return;}
        job("备份并校验安装包…",()->{TvUpdates.PreparedInstall prepared=updates.prepareInstall(file);TvBackup backup=new TvBackup(this);backup.writeLocal("before-update.json",backup.snapshot());return prepared;},prepared->{
            try{startActivity(prepared.installer);}
            catch(Exception error){showFileManagerInstallGuide(prepared.exportedApk,prepared.displayPath,"系统拦截了直接安装，请使用电视自带文件管理器完成覆盖安装。");}
        });
    }
    private void exportDownloadedUpdate(java.io.File file){
        job("备份并导出安装包…",()->{TvBackup backup=new TvBackup(this);backup.writeLocal("before-update.json",backup.snapshot());return updates.exportForFileManager(file);},
            exported->showFileManagerInstallGuide(exported,"Download/MyCinema/"+exported.getName(),"已通过安全校验并导出到公共下载目录。"));
    }
    private void showFileManagerInstallGuide(java.io.File exported,String displayPath,String lead){
        String path=displayPath==null||displayPath.isEmpty()?"Download/MyCinema/":displayPath;
        android.app.AlertDialog.Builder dialog=RemoteUi.dialog(this).setTitle("使用文件管理器安装")
            .setMessage(lead+"\n\n文件位置：\n内部存储 / "+path+"\n\n打开电视「文件管理器」，进入该目录点击安装包即可覆盖更新，原收藏与账号保留。")
            .setNegativeButton("关闭",null);
        Intent fm=updates.fileManagerIntent(exported);
        if(fm!=null)dialog.setPositiveButton("打开文件管理器",(d,w)->{try{startActivity(fm);}catch(Exception ignored){toast("请手动打开电视文件管理器，进入 "+path);}});
        dialog.show();
    }
    private void updateAvailable(JSONObject next){RemoteUi.dialog(this).setTitle("发现新版本 "+Json.text(next,"version")).setMessage("下载完成后会校验签名与哈希，并同步导出到 Download/MyCinema/ 供文件管理器安装，原收藏与账号数据保留。\n"+(next.optJSONObject("asset")==null?"":next.optJSONObject("asset").optLong("bytes")/1024/1024+" MB")).setNegativeButton("稍后",null).setPositiveButton("下载更新",(dialog,n)->job("下载更新…",()->updates.download((done,total)->runOnUiThread(()->{if(!disposed)busy.setText("更新下载 "+done/1024/1024+" / "+total/1024/1024+" MB");})),file->{downloadedUpdate=file;java.io.File exported=updates.exportedFile();android.app.AlertDialog.Builder done=RemoteUi.dialog(this).setTitle("更新已验证").setMessage(exported==null?"开始系统安装？":"安装包已校验并保存到：\n内部存储 / Download/MyCinema/"+exported.getName()+"\n\n若电视仅允许文件管理器安装，请选择「文件管理器安装」。").setNegativeButton("稍后",null).setPositiveButton("直接安装",(d,k)->installDownloadedUpdate(file));if(exported!=null)done.setNeutralButton("文件管理器安装",(d,k)->showFileManagerInstallGuide(exported,"Download/MyCinema/"+exported.getName(),"安装包已就绪。"));done.show();})).show();}
    private void configureKey(){LinearLayout form=column();EditText field=field(form,"TMDB API Key / Read Access Token","",false);field.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);form.addView(text("验证成功后由Android Keystore保护保存。",13,SECONDARY));formDialog("配置TMDB",form,()->{String key=field.getText().toString().trim();if(key.isEmpty())throw new IllegalArgumentException("请输入TMDB凭据。");job("验证TMDB…",()->{TmdbClient.verifyKey(key,language);secrets.save(key);return true;},done->{show("settings","");toast("TMDB配置已验证并安全保存。");});});}
    private void backupDocument(boolean export){
        if(disposed||isFinishing()||working){toast("请等待当前操作完成。");return;}
        Intent request=new Intent(export?Intent.ACTION_CREATE_DOCUMENT:Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(export?"application/json":"*/*");
        if(export)request.putExtra(Intent.EXTRA_TITLE,TvBackup.filename());
        try{startActivityForResult(request,export?EXPORT_BACKUP:IMPORT_BACKUP);}catch(android.content.ActivityNotFoundException unavailable){toast(android.os.Build.VERSION.SDK_INT<=22?"电视没有系统文件选择器，请使用下载目录备份入口。":"未找到系统文件选择器，请启用可用的文件服务。");}
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);if(request==VOICE_SEARCH){if(result==RESULT_OK&&data!=null&&screen.equals("search")){ArrayList<String> results=data.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS);if(results!=null&&!results.isEmpty())choose("选择识别到的片名",results.subList(0,Math.min(5,results.size())).toArray(new String[0]),n->runSearch(results.get(n)));}return;}if(request!=EXPORT_BACKUP&&request!=IMPORT_BACKUP||disposed||isFinishing())return;if(result!=RESULT_OK||data==null||data.getData()==null)return;
        final Uri uri=data.getData();if(request==EXPORT_BACKUP)job("导出备份…",()->{new TvBackup(this).exportDocument(uri);return true;},done->toast("备份文件已导出。"));
        else job("读取备份…",()->new TvBackup(this).readDocument(uri),this::confirmRestore);
    }
    private void confirmRestore(JSONObject data){
        if(DesktopTransfer.matches(data)){
            int ignored=0;org.json.JSONArray files=Json.array(data.optJSONObject("quarkTransfer"),"files");for(int n=0;n<files.length();n++)if(files.optJSONObject(n)!=null&&files.optJSONObject(n).optBoolean("ignored"))ignored++;
            String message="导入 "+Json.array(data,"films").length()+" 部作品、"+(files.length()-ignored)+" 个关联文件及 "+ignored+" 个忽略文件。\n\n电视已有收藏会保留；相同TMDB作品合并，资料与个人记录以电脑为准，同名专题合并。电视登录和播放进度保留。\n\n请在电视连接与电脑相同的夸克账号，并选择原影视目录，再扫描一次。迁移的匹配和忽略按目录及文件ID生效，不按相似片名套用。图片需重新获取，登录凭据不会复制。\n\n操作前会完整备份，可从“恢复操作前备份”撤回。";
            confirm("从电脑合并收藏？",message,()->job("导入电脑收藏与匹配…",()->{new TvBackup(this).restore(data);return true;},done->{show("settings","");toast("电脑收藏已导入，连接原夸克目录并扫描即可复用匹配与忽略记录。");}));return;
        }
        boolean media=TvBackup.includesMedia(data),cloud=TvBackup.includesCloudProgress(data);
        String message=cloud?"备份将替换当前收藏、媒体关联、原文件与云端播放进度。":media?"备份将替换当前收藏、媒体关联和原文件进度。旧备份不含云端进度，本机云端进度保留。":"旧格式仅恢复收藏，现有媒体关联、原文件与云端进度保留，部分关联可能需要重新选择。";
        confirm(media?"恢复完整备份？":"恢复旧版收藏备份？",message+"当前内容会先保存为恢复前备份，已有登录配置保留。",()->job("恢复备份…",()->{new TvBackup(this).restore(data);return true;},done->{show("settings","");toast(cloud?"收藏、媒体关联及两类播放进度已恢复。":media?"收藏、媒体关联和原文件进度已恢复，本机云端进度保留。":"旧版收藏已恢复，现有媒体关联和进度保留。");}));
    }
    private void restoreLocal(String name){job("读取备份…",()->new TvBackup(this).readLocal(name),this::confirmRestore);}
    private void downloadBackups(){job("读取下载目录备份…",()->new TvBackup(this).downloadBackups(),files->{if(files.isEmpty()){toast("下载/MyCinema目录中没有可用备份，可用文件管理器将备份复制到这里。");return;}String[] labels=new String[files.size()];for(int i=0;i<files.size();i++)labels[i]=files.get(i).getName();choose("选择下载目录备份",labels,index->job("读取备份…",()->new TvBackup(this).readFile(files.get(index)),this::confirmRestore));});}
    private EditText field(LinearLayout form,String label,String initial,boolean multiple){form.addView(text(label,13,SECONDARY));EditText input=new EditText(this);input.setText(initial);input.setTextColor(PRIMARY);input.setTextSize(16);RemoteUi.input(input);input.setHint(label);input.setContentDescription(label+" · 确认键打开键盘");input.setSingleLine(!multiple);if(multiple)input.setMaxLines(3);form.addView(input,new LinearLayout.LayoutParams(-1,-2));return input;}
    private AlertDialog formDialog(String title,LinearLayout form,Runnable save){ScrollView scroll=new ScrollView(this);scroll.setPadding(dp(20),0,dp(20),0);scroll.addView(form);AlertDialog dialog=RemoteUi.dialog(this).setTitle(title).setView(scroll).setPositiveButton("保存",null).setNegativeButton("取消",null).create();dialog.setOnShowListener(ignored->{dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{try{save.run();dialog.dismiss();}catch(Exception error){toast(message(error));}});dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);});dialog.show();return dialog;}
    private void confirm(String title,String description,Runnable action){AlertDialog prompt=RemoteUi.dialog(this).setTitle(title).setMessage(description).setNegativeButton("取消",null).setPositiveButton("确认",(dialog,n)->{try{action.run();}catch(Exception error){toast(message(error));}}).create();prompt.setOnShowListener(d->prompt.getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus());prompt.show();}
    private void input(String title,String initial,Done<String> done){LinearLayout form=column();EditText input=field(form,title,initial,false);formDialog(title,form,()->done.run(input.getText().toString()));}
    private void choose(String title,String[] labels,Done<Integer> done){AlertDialog prompt=RemoteUi.dialog(this).setTitle(title).setItems(labels,(dialog,n)->done.run(n)).setNegativeButton("取消",null).create();prompt.setOnShowListener(d->RemoteUi.listFocus(prompt,0));prompt.show();}
}
