package io.mycinema.tv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONObject;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;

/** Native folder browser for both sources; does not require a separate gateway for Quark. */
public final class MediaBrowserActivity extends Activity {
    private MediaSources sources;private MediaCatalog catalog;private Library library;
    private FrameLayout pages;
    private LinearLayout content,root;private ScrollView scroll;private TextView status;private String source="",parent="",folder="";private int generation;
    private final java.util.Map<String,Integer> folderSelection=new java.util.HashMap<>();
    private final ArrayDeque<String[]> history=new ArrayDeque<>();private final ExecutorService jobs=Executors.newSingleThreadExecutor();private Future<?> task;private NetworkScope taskScope;private boolean working,disposed,selectingQuark;private AlertDialog cloudDialog;
    interface Work<T>{T run(MediaSources driver,NetworkScope scope) throws Exception;}interface Done<T>{void run(T value);}
    @Override public void onCreate(Bundle state){super.onCreate(state);UiMotion.activityWindow(this);pages=new FrameLayout(this);pages.setBackgroundColor(MainActivity.SPACE);setContentView(pages);sources=new MediaSources(this);catalog=new MediaCatalog(this);library=new Library(this);if(state!=null){source=state.getString("source","");parent=state.getString("parent","");folder=state.getString("folder","");selectingQuark=state.getBoolean("selectingQuark",false);}render();}
    @Override public void onWindowFocusChanged(boolean focus){super.onWindowFocusChanged(focus);if(focus)getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);}
    @Override protected void onSaveInstanceState(Bundle out){super.onSaveInstanceState(out);out.putString("source",source);out.putString("parent",parent);out.putString("folder",folder);out.putBoolean("selectingQuark",selectingQuark);}
    private void cancelTask(){generation++;if(taskScope!=null){taskScope.close();taskScope=null;}if(task!=null){task.cancel(true);task=null;}working=false;}
    private void base(String title){cancelTask();root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(32,12,32,16);root.setBackgroundColor(MainActivity.SPACE);status=text(title,22);root.addView(status);scroll=new ScrollView(this);content=new LinearLayout(this);content.setOrientation(LinearLayout.VERTICAL);scroll.addView(content);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));UiMotion.Scene transition=UiMotion.scene(pages);boolean animate=transition.begin(true);pages.addView(root,new FrameLayout.LayoutParams(-1,-1));transition.end(animate);}
    private TextView text(String value,int size){TextView view=new TextView(this);view.setText(value);view.setTextColor(MainActivity.PRIMARY);view.setTextSize(size);view.setPadding(8,8,8,8);return view;}
    private Button button(String value,Runnable action){Button button=new Button(this);button.setText(value);button.setTextSize(15);button.setAllCaps(false);button.setTextColor(MainActivity.PRIMARY);StateListDrawable states=new StateListDrawable();GradientDrawable focused=new GradientDrawable();focused.setColor(0xff282f3b);focused.setStroke(2,MainActivity.ACCENT);states.addState(new int[]{android.R.attr.state_focused},focused);GradientDrawable normal=new GradientDrawable();normal.setColor(MainActivity.CONTENT);states.addState(new int[]{},normal);button.setBackground(states);button.setPadding(12,8,12,8);RemoteUi.button(button);final int page=generation;button.setOnClickListener(v->{if(!disposed&&!isFinishing()&&!working&&page==generation)action.run();});content.addView(button,new LinearLayout.LayoutParams(-1,-2));return button;}
    private void render(){
        if(disposed||isFinishing())return;
        base(source.isEmpty()?"媒体源":(source.equals("quark")?"夸克网盘":"WebDAV")+" · "+folder);
        if(source.isEmpty()){
            content.addView(text("选择夸克文件夹，电视会自动转换为本机WebDAV影视源并内置播放。无需NAS或电脑。",15));
            button(sources.connected("quark")?(CinemaApplication.dav(this).enabled()?"夸克 WebDAV · 浏览影视源":"选择夸克文件夹并生成WebDAV"):"连接夸克账号，生成WebDAV影视源",()->{if(sources.connected("quark"))open("quark");else startActivityForResult(new Intent(this,QuarkLoginActivity.class),1);});
            if(CinemaApplication.dav(this).enabled()){button("夸克扫描与匹配",this::scanDashboard);content.addView(text("夸克WebDAV："+CinemaApplication.dav(this).name()+" · "+(CinemaApplication.dav(this).running()?"本机服务运行中":"使用时自动启动"),15));button("查看本机WebDAV连接",this::davInfo);button("更换夸克影视文件夹",this::selectQuarkFolder);button("停止夸克WebDAV",()->{CinemaApplication.dav(this).disable();render();});}
            if(sources.connected("quark"))button("重新登录夸克",()->startActivityForResult(new Intent(this,QuarkLoginActivity.class),1));
            button(sources.connected("webdav")?"其他WebDAV服务 · 浏览文件夹":"连接其他WebDAV服务（可选）",()->{if(sources.connected("webdav"))open("webdav");else configureDav();});
            if(sources.connected("webdav"))button("重新配置WebDAV",this::configureDav);
            for(String provider:new String[]{"quark","webdav"})if(sources.connected(provider))button("断开"+(provider.equals("quark")?"夸克":"WebDAV"),()->RemoteUi.dialog(this).setTitle("断开媒体源？").setMessage("清除该媒体源的凭据、文件关联和播放进度。影视收藏保留。").setNegativeButton("取消",null).setPositiveButton("断开",(d,n)->{sources.disconnect(provider);catalog.forget(provider);getPreferences(0).edit().remove(provider+"Folder").remove(provider+"Name").apply();if(provider.equals("quark"))android.webkit.CookieManager.getInstance().removeAllCookies(null);render();}).show());
            content.addView(text("内置播放使用VideoLAN LibVLC 3.7.7（LGPL-2.1）。",13));button("开源许可与源码",()->RemoteUi.dialog(this).setTitle("VideoLAN LibVLC / OkHttp").setMessage("LibVLC 3.7.7 · LGPL-2.1\nhttps://code.videolan.org/videolan/vlc\nhttps://code.videolan.org/videolan/vlc-android\n\nOkHttp 3.12.13 / Okio · Apache-2.0\nhttps://github.com/square/okhttp\n\n许可与完整源码说明见 My Cinema 的 GitHub 项目文档。").setPositiveButton("关闭",null).show());button("返回收藏",this::finish);return;
        }
        button("返回媒体源",()->{source="";history.clear();render();});
        if(source.equals("quark")&&!selectingQuark)button("夸克扫描与匹配",this::scanDashboard);
        if(!source.equals("quark")||!selectingQuark)button("扫描此文件夹并匹配收藏",this::scan);
        if(source.equals("quark")&&selectingQuark)button("将此文件夹转换为WebDAV影视源",()->activateQuark(null));
        if(!source.equals("quark"))button("记住此文件夹",()->{getPreferences(0).edit().putString(source+"Folder",parent).putString(source+"Name",folder).apply();status.setText("已记住文件夹；下次浏览将从这里开始。");});
        if(source.equals("quark")&&!selectingQuark)button("选择其他夸克文件夹",this::selectQuarkFolder);
        button(source.equals("quark")&&!selectingQuark?"回到WebDAV源根目录":"回到网盘根目录",()->{history.clear();final String selectedSource=source;final boolean raw=selectedSource.equals("quark")&&selectingQuark;job("读取根目录…",(driver,scope)->raw?"0":driver.root(selectedSource),root->{parent=root;folder="根目录";render();});});
        scroll.setLayoutParams(new LinearLayout.LayoutParams(-1,-2));
        android.widget.ListView list=new android.widget.ListView(this);root.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        final String selectedSource=source,selectedParent=parent,selectedName=folder;final boolean choosing=selectingQuark;final int page=generation;final java.util.Map<String,String> badges=new java.util.HashMap<>();
        job("读取目录…",(driver,scope)->{
            List<MediaSources.Entry> rows=selectedSource.equals("quark")&&choosing?driver.rawQuarkList(selectedParent):driver.list(selectedSource,selectedParent),visible=new ArrayList<>();List<Library.Item> films=selectedSource.equals("quark")&&choosing?java.util.Collections.emptyList():library.list("","","","","recent");
            for(MediaSources.Entry row:rows)if(row.directory||row.video()){scope.check();visible.add(row);if(row.video()&&!(selectedSource.equals("quark")&&choosing)){JSONObject saved=selectedSource.equals("quark")?catalog.get(row.key()):null;
                JSONObject previous=saved==null?null:saved.optJSONObject("desktopMatch");
                if(saved==null||previous!=null&&previous.optBoolean("pending")){
                    saved=catalog.put(row,ResourceName.match(row.name,selectedName,films));
                }
                JSONObject imported=saved.optJSONObject("desktopMatch");if(imported!=null&&imported.optBoolean("pending"))badges.put(row.key(),"待原目录确认   ");else if(saved.optBoolean("ignored"))badges.put(row.key(),"已忽略匹配   ");}}return visible;
        },rows->{String[] labels=new String[rows.size()];for(int i=0;i<rows.size();i++){MediaSources.Entry row=rows.get(i);labels[i]=(row.directory?"文件夹   ":badges.containsKey(row.key())?badges.get(row.key()):"")+row.name;}
            list.setAdapter(new android.widget.ArrayAdapter<>(this,android.R.layout.simple_list_item_1,labels));
            list.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){public void onItemSelected(android.widget.AdapterView<?> parent,View view,int n,long id){folderSelection.put(selectedSource+":"+choosing+":"+selectedParent,n);}public void onNothingSelected(android.widget.AdapterView<?> parent){}});list.setSelection(Math.min(Math.max(0,rows.size()-1),folderSelection.containsKey(selectedSource+":"+choosing+":"+selectedParent)?folderSelection.get(selectedSource+":"+choosing+":"+selectedParent):0));
            list.setOnItemClickListener((adapter,view,index,id)->{if(disposed||isFinishing()||working||page!=generation)return;MediaSources.Entry row=rows.get(index);if(row.directory){history.push(new String[]{parent,folder});parent=row.id;folder=row.name;render();}else fileActions(row);});
            if(rows.isEmpty())content.addView(text("此文件夹没有视频文件或子文件夹。",16));status.setText(folder+" · "+rows.size()+" 项");list.requestFocus();});
    }
    private void open(String provider){source=provider;selectingQuark=provider.equals("quark")&&!CinemaApplication.dav(this).enabled();job("打开媒体源…",(driver,scope)->driver.root(provider),root->{parent=provider.equals("quark")?root:getPreferences(0).getString(provider+"Folder",root);folder=provider.equals("quark")&&CinemaApplication.dav(this).enabled()?CinemaApplication.dav(this).name():getPreferences(0).getString(provider+"Name","根目录");history.clear();render();});}
    private <T> void job(String label,Work<T> work,Done<T> done){
        if(disposed||isFinishing()||working)return;
        working=true;status.setText(label);final int owner=generation;final NetworkScope scope=new NetworkScope();taskScope=scope;
        try{task=jobs.submit(()->{
            T answer=null;Exception failure=null;
            try{scope.check();answer=work.run(sources.withScope(scope),scope);scope.check();}catch(Exception error){failure=error;}finally{scope.close();}
            final T value=answer;final Exception error=failure;
            runOnUiThread(()->{
                if(disposed||isFinishing()||owner!=generation||taskScope!=scope)return;
                taskScope=null;task=null;working=false;
                if(error!=null){status.setText(error instanceof IllegalArgumentException||error instanceof IllegalStateException?error.getMessage():"操作失败，请检查网络后重试。");return;}done.run(value);
            });
        });}catch(RejectedExecutionException stopped){scope.close();taskScope=null;working=false;if(!disposed&&!isFinishing())status.setText("目录任务已停止，请返回媒体源后重试。");}
    }
    private EditText field(LinearLayout form,String label,boolean password){form.addView(text(label,14));EditText input=new EditText(this);input.setTextColor(MainActivity.PRIMARY);input.setSingleLine(true);RemoteUi.input(input);if(password)input.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);form.addView(input);return input;}
    private void configureDav(){LinearLayout form=new LinearLayout(this);form.setOrientation(LinearLayout.VERTICAL);form.setPadding(24,0,24,0);EditText url=field(form,"WebDAV目录地址（例如 https://服务地址/dav/）",false),user=field(form,"用户名（匿名可留空）",false),password=field(form,"密码",true);form.addView(text("HTTPS会验证系统证书。HTTP只适合可信局域网，账号和视频将以明文传输。这里只连接已有WebDAV服务，不会把夸克网址自动转换为WebDAV。",14));ScrollView scroll=new ScrollView(this);scroll.addView(form);AlertDialog dialog=RemoteUi.dialog(this).setTitle("连接WebDAV").setView(scroll).setNegativeButton("取消",null).setPositiveButton("验证并保存",null).create();dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{String address=url.getText().toString(),username=user.getText().toString(),secret=password.getText().toString();Runnable save=()->{dialog.dismiss();job("验证WebDAV目录…",(driver,scope)->{driver.saveDav(address,username,secret);return true;},done->{source="";render();});};try{if(!MediaSources.davUrl(address).isHttps())RemoteUi.dialog(this).setTitle("连接HTTP服务？").setMessage("此连接不加密，用户名、密码和视频可能被同一网络中的其他设备读取。建议使用HTTPS。").setNegativeButton("取消",null).setPositiveButton("连接",(confirm,n)->save.run()).show();else save.run();}catch(IllegalArgumentException error){url.setError(error.getMessage());}}));dialog.show();}
    private void fileActions(MediaSources.Entry row){if(source.equals("quark")&&selectingQuark){RemoteUi.dialog(this).setTitle(row.name).setMessage("先将此文件夹转换为WebDAV影视源，再播放该视频。").setNegativeButton("返回",null).setPositiveButton("启用并播放",(dialog,n)->activateQuark(()->{catalog.put(row,ResourceName.match(row.name,folder,library.list("","","","","recent")));startActivity(new Intent(this,PlayerActivity.class).putExtra("mediaKey",row.key()));})).show();return;}JSONObject data=catalog.get(row.key());String film=Json.text(data,"filmId");RemoteUi.dialog(this).setTitle(row.name+(data!=null&&data.optBoolean("ignored")?" · 已忽略匹配":"")).setItems(source.equals("quark")?new String[]{"播放 / 续播",film.isEmpty()?"关联到收藏":"更改作品关联","取消作品关联","检查云端播放版本",data!=null&&data.optBoolean("ignored")?"恢复自动匹配":"忽略自动匹配"}:new String[]{"播放 / 续播",film.isEmpty()?"关联到收藏":"更改作品关联","取消作品关联"},(dialog,n)->{if(n==0)startActivity(new Intent(this,PlayerActivity.class).putExtra("mediaKey",row.key()));if(n==3)inspectCloudVersions(row.key());if(n==4){boolean ignored=data!=null&&data.optBoolean("ignored");catalog.ignore(row.key(),!ignored);status.setText(ignored?"已恢复自动匹配，下次扫描生效。":"已忽略自动匹配，重新扫描仍会保留。");}if(n==1)associate(row.key());if(n==2){catalog.associate(row.key(),"");status.setText("已取消关联，网盘文件保留。");}}).setNegativeButton("返回",null).show();}
    private void inspectCloudVersions(String key){
        JSONObject selected=catalog.get(key);if(selected==null){status.setText("请先重新读取该文件所在目录。");return;}
        job("检查夸克云端播放版本…",(driver,scope)->driver.cloudVersions(selected),versions->{
            status.setText(versions.isEmpty()?"夸克未提供云端版本，原文件入口保留。":"云端版本检查完成 · "+versions.size()+" 项");
            if(cloudDialog!=null)cloudDialog.dismiss();
            if(versions.isEmpty()){cloudDialog=RemoteUi.dialog(this).setTitle("云端播放版本").setMessage("夸克暂未提供该文件的云端播放版本。原文件播放入口保留，未更改资源、画质或进度。").setPositiveButton("返回",null).create();}
            else{String[] labels=new String[versions.size()];for(int i=0;i<labels.length;i++)labels[i]=versions.get(i).label();
                cloudDialog=RemoteUi.dialog(this).setTitle("云端播放版本 · HLS试播").setItems(labels,(dialog,n)->{AlertDialog.Builder details=RemoteUi.dialog(this).setTitle(versions.get(n).label()).setMessage(versions.get(n).details()).setNegativeButton("返回",null);if(versions.get(n).canTrial())details.setPositiveButton("试播此HLS版本",(d,which)->startActivity(new Intent(this,PlayerActivity.class).putExtra("mediaKey",key).putExtra("cloudVariant",versions.get(n).selector())));cloudDialog=details.create();cloudDialog.show();}).setNegativeButton("返回",null).create();}
            cloudDialog.show();
        });
    }
    private void selectQuarkFolder(){source="quark";selectingQuark=true;parent="0";folder="夸克根目录";history.clear();render();}
    private void activateQuark(Runnable after){final String id=parent,name=folder;job("生成夸克WebDAV影视源…",(driver,scope)->{CinemaApplication.dav(this).enable(id,name,scope);return true;},done->{selectingQuark=false;history.clear();parent=id;folder=name;render();if(after!=null)after.run();});}
    private void davInfo(){try{RemoteUi.dialog(this).setTitle("电视本机WebDAV").setMessage(CinemaApplication.dav(this).connectionInfo()+"\n\n内置播放器自动使用此连接，无需另填服务地址。这里的密码是临时本机密码，不是夸克账号密码。").setPositiveButton("关闭",null).show();}catch(Exception error){status.setText("请先连接夸克并选择影视文件夹。");}}
    private void associate(String key){List<Library.Item> films=library.list("","","","","title_asc");if(films.isEmpty()){status.setText("请先在影视库添加作品，再关联文件。");return;}String[] labels=new String[films.size()];for(int i=0;i<labels.length;i++)labels[i]=films.get(i).title();RemoteUi.dialog(this).setTitle("选择收藏作品").setItems(labels,(dialog,n)->{catalog.associate(key,films.get(n).id());status.setText("已关联到《"+films.get(n).title()+"》。");}).setNegativeButton("返回",null).show();}
    private void scanDashboard(){startActivity(new Intent(this,QuarkScanActivity.class));}
    private void scan(){final String selectedSource=source,selectedParent=parent,selectedName=folder;job("扫描目录并匹配收藏…",(driver,scope)->{
        scope.background();
        List<Library.Item> films=library.list("","","","","recent");List<MediaSources.Entry> videos=new ArrayList<>();List<String> matches=new ArrayList<>();ArrayDeque<String[]> queue=new ArrayDeque<>();queue.add(new String[]{selectedParent,selectedName,"0"});Set<String> seen=new HashSet<>();
        while(!queue.isEmpty()){scope.check();String[] current=queue.remove();if(!seen.add(current[0]))continue;int depth=Integer.parseInt(current[2]);if(seen.size()>200||depth>16)throw new IllegalStateException("目录过大或层级过深，请选择更小的影视文件夹。本次扫描未写入。");
            for(MediaSources.Entry row:driver.list(selectedSource,current[0])){scope.check();if(row.directory){JSONObject parsed=ResourceName.parse(row.name);String context=Json.text(parsed,"title").isEmpty()?current[1]+" "+row.name:row.name;queue.add(new String[]{row.id,context,String.valueOf(depth+1)});}else if(row.video()){videos.add(row);matches.add(ResourceName.match(row.name,current[1],films));if(videos.size()>5000)throw new IllegalStateException("视频超过5000项，请选择更小目录。本次扫描未写入。");}}
        }
        scope.check();int linked=0,ignored=0,pending=0;android.database.sqlite.SQLiteDatabase db=catalog.getWritableDatabase();db.beginTransaction();try{for(int i=0;i<videos.size();i++){scope.check();JSONObject saved=catalog.put(videos.get(i),matches.get(i));if(!Json.text(saved,"filmId").isEmpty())linked++;if(saved.optBoolean("ignored"))ignored++;JSONObject imported=saved.optJSONObject("desktopMatch");if(imported!=null&&imported.optBoolean("pending"))pending++;}scope.check();db.setTransactionSuccessful();}finally{db.endTransaction();}return new int[]{videos.size(),linked,ignored,pending};
    },counts->status.setText("扫描完成："+counts[0]+" 个视频，"+counts[1]+" 个已关联，"+counts[2]+" 个已忽略。"+(counts[3]>0?counts[3]+" 个迁移记录等待选择原目录后确认。":"")+"原有记录保留。"));}
    @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);source="";render();}
    @Override public void onBackPressed(){if(working){RemoteUi.dialog(this).setTitle("停止操作并返回收藏？").setMessage("正在读取的请求会停止，已保存的关联保留。尚未完成的批量扫描不会写入。").setNegativeButton("继续等待",null).setPositiveButton("返回收藏",(dialog,n)->{cancelTask();finish();}).show();return;}if(!history.isEmpty()){String[] previous=history.pop();parent=previous[0];folder=previous[1];render();}else if(!source.isEmpty()){source="";render();}else finish();}
    @Override protected void onDestroy(){disposed=true;if(cloudDialog!=null)cloudDialog.dismiss();cancelTask();jobs.shutdownNow();/* Workers own DB handles until their bounded request completes. */jobsShutdown();super.onDestroy();}
    private void jobsShutdown(){new Thread(()->{try{jobs.awaitTermination(35,java.util.concurrent.TimeUnit.SECONDS);}catch(InterruptedException ignored){Thread.currentThread().interrupt();}if(jobs.isTerminated()){catalog.close();library.close();}},"cinema-media-cleanup").start();}
}
