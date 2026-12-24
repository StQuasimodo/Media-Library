package io.mycinema.tv;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.os.Handler;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class QuarkScanActivity extends Activity {
    private final Handler ui=new Handler();
    private final ExecutorService reader=Executors.newSingleThreadExecutor();
    private final NetworkScope reads=new NetworkScope();
    private QuarkScanner scanner;
    private Artwork artwork;
    private String root;
    private TextView summary,status;
    private Button incremental,full,cancel,retry;
    private int seen=-1;
    private final java.util.Map<String,QuarkScanner.Approval> approvals=new java.util.LinkedHashMap<>();

    private interface Read<T>{T run(QuarkScanStore store)throws Exception;}
    private interface Show<T>{void show(T answer);}

    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        scanner=CinemaApplication.scanner(this);
        QuarkDavManager mount=CinemaApplication.dav(this);
        root=mount.rootId();
        if(!mount.enabled()){finish();return;}
        artwork=new Artwork(this);
        ScrollView scroll=new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout panel=column();
        panel.setPadding(dp(40),dp(24),dp(40),dp(24));
        panel.setBackgroundColor(MainActivity.SPACE);
        scroll.addView(panel);
        panel.addView(text("夸克扫描与匹配",30));
        panel.addView(text(mount.name(),17));
        summary=text("正在读取扫描记录…",16);
        panel.addView(summary);
        status=text("",16);
        panel.addView(status);
        LinearLayout actions=new LinearLayout(this);
        panel.addView(actions);
        incremental=button(actions,"增量扫描",()->run(scanner.scan(false)));
        incremental.setFocusableInTouchMode(true);
        full=button(actions,"全量扫描",()->run(scanner.scan(true)));
        cancel=button(actions,"取消扫描",scanner::cancel);
        retry=button(actions,"重试待匹配",()->run(scanner.retry()));
        button(panel,"待确认匹配",()->queue(true));
        button(panel,"未匹配资源",()->queue(false));
        button(panel,"已忽略资源",this::ignored);
        button(panel,"扫描历史",this::history);
        button(panel,"自动匹配历史",this::matchHistory);
        button(panel,"自动扫描设置",this::settings);
        button(panel,"返回影视源",this::finish);
        setContentView(scroll);
        incremental.requestFocus();
    }

    @Override protected void onStart(){super.onStart();ui.removeCallbacks(tick);ui.post(tick);}
    @Override protected void onStop(){ui.removeCallbacks(tick);super.onStop();}
    @Override public void onWindowFocusChanged(boolean focused){
        super.onWindowFocusChanged(focused);
        if(focused)getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }
    @Override protected void onDestroy(){ui.removeCallbacksAndMessages(null);reads.close();reader.shutdownNow();if(artwork!=null)artwork.close();super.onDestroy();}

    private final Runnable tick=new Runnable(){
        @Override public void run(){
            if(isFinishing())return;
            boolean active=scanner.busy();
            View focus=getCurrentFocus();
            if(active&&(focus==incremental||focus==full||focus==retry)){
                cancel.setEnabled(true);cancel.requestFocus();
            }else if(!active&&focus==cancel){
                incremental.setEnabled(true);incremental.requestFocus();
            }
            incremental.setEnabled(!active);full.setEnabled(!active);retry.setEnabled(!active);cancel.setEnabled(active);
            status.setText(scanner.status());
            if(seen!=scanner.revision()){
                seen=scanner.revision();
                read(store->{
                    JSONObject value=store.totals(root);
                    JSONArray history=store.history(root);
                    for(int i=0;i<history.length();i++){
                        JSONObject row=history.getJSONObject(i);
                        if(("增量扫描".equals(Json.text(row,"mode"))||"全量扫描".equals(Json.text(row,"mode")))
                            &&row.optBoolean("inventoryComplete")){
                            Json.put(value,"last",row.optLong("at"));
                            break;
                        }
                    }
                    return value;
                },value->summary.setText((value.optLong("last")>0?"上次扫描 "+date(value.optLong("last")):"尚未完成扫描")+
                    "  ·  "+value.optInt("total")+" 个视频  ·  "+value.optInt("matched")+" 已关联  ·  "+value.optInt("unmatched")+" 待处理  ·  "+value.optInt("ignored")+" 已忽略"));
            }
            ui.postDelayed(this,400);
        }
    };
    private void run(boolean started){
        if(!started)status.setText(scanner.busy()?"已有扫描任务正在进行。":scanner.status());
    }
    private int dp(int value){return RemoteUi.dp(this,value);}
    private LinearLayout column(){LinearLayout view=new LinearLayout(this);view.setOrientation(LinearLayout.VERTICAL);return view;}
    private TextView text(String words,int size){
        TextView view=new TextView(this);
        view.setText(words);view.setTextSize(size);view.setTextColor(MainActivity.PRIMARY);
        view.setPadding(0,dp(6),0,dp(6));
        return view;
    }
    private Button button(LinearLayout panel,String words,Runnable click){
        Button view=new Button(this);
        view.setAllCaps(false);view.setText(words);view.setTextSize(16);view.setTextColor(MainActivity.PRIMARY);
        RemoteUi.button(view);view.setOnClickListener(v->click.run());panel.addView(view);
        return view;
    }
    private String date(long time){return DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(new Date(time));}

    private <T> void read(Read<T> job,Show<T> callback){
        reader.execute(()->{
            try(MediaCatalog catalog=new MediaCatalog(this)){
                T answer=job.run(new QuarkScanStore(catalog));
                ui.post(()->{if(!isFinishing()&&!isDestroyed())callback.show(answer);});
            }catch(Exception failure){
                ui.post(()->{if(!isFinishing()&&!isDestroyed())status.setText(failure instanceof IllegalArgumentException
                    ?failure.getMessage():"无法读取扫描详情，请稍后重试。");});
            }
        });
    }

    private static final class Pending {
        final QuarkScanStore.Group group;
        final List<QuarkScanStore.Member> files;
        Pending(QuarkScanStore.Group group,List<QuarkScanStore.Member> files){this.group=group;this.files=files;}
        String title(){
            String title=Json.text(group.hint,"title");
            int season=QuarkMatch.season(group.hint);
            return (title.isEmpty()?Json.text(files.get(0).file,"name"):title)
                +(season<0?"":season==0?" · 特别篇":" · 第 "+season+" 季");
        }
    }
    private void queue(boolean review){
        if(scanner.busy()){status.setText("请等待当前任务完成后打开列表。");return;}
        read(store->{
            List<Pending> result=new ArrayList<>();
            for(QuarkScanStore.Group group:store.groups(root)){
                if(review!="review".equals(group.state))continue;
                List<QuarkScanStore.Member> unlinked=new ArrayList<>();
                for(QuarkScanStore.Member member:store.members(root,group.key))if(member.film.isEmpty()&&!member.ignored())unlinked.add(member);
                if(!unlinked.isEmpty())result.add(new Pending(group,unlinked));
            }
            return result;
        },pending->{
            List<String> labels=new ArrayList<>();
            if(review&&!approvals.isEmpty())labels.add("确认已选的 "+approvals.size()+" 组候选");
            int first=labels.size();
            boolean high=false;
            for(Pending item:pending){
                JSONObject candidate=QuarkScanner.high(item.group.candidates);
                high|=candidate!=null;
                labels.add(item.title()+" · "+item.files.size()+" 个资源"
                    +(approvals.containsKey(item.group.key)?" · 已选":candidate==null?"":" · 高置信度"));
            }
            AlertDialog.Builder dialog=new AlertDialog.Builder(this).setTitle(review?"待确认匹配":"未匹配资源").setNegativeButton("返回",null);
            if(labels.isEmpty())dialog.setMessage("当前列表为空。");
            else dialog.setItems(labels.toArray(new String[0]),(view,index)->{
                if(index<first)confirmSelected();
                else pending(pending.get(index-first),0);
            });
            if(review&&high)dialog.setNeutralButton("批量确认高置信度",(v,n)->new AlertDialog.Builder(this)
                .setTitle("确认所有高置信度候选？").setNegativeButton("返回",null)
                .setPositiveButton("确认并入库",(d,k)->run(scanner.confirmHigh())).show());
            RemoteUi.showList(dialog,0);
        });
    }

    private void pending(Pending item,int index){
        QuarkScanStore.Group group=item.group;
        JSONObject choice=group.candidates.optJSONObject(index);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(item.title()).create();
        ScrollView scroll=new ScrollView(this);
        LinearLayout panel=column();
        panel.setPadding(dp(22),0,dp(22),dp(12));
        scroll.addView(panel);
        if(choice!=null){
            LinearLayout top=new LinearLayout(this);
            ImageView poster=new ImageView(this);
            poster.setScaleType(ImageView.ScaleType.FIT_CENTER);
            top.addView(poster,new LinearLayout.LayoutParams(dp(80),dp(116)));
            LinearLayout details=column();
            details.setPadding(dp(14),0,0,0);
            top.addView(details,new LinearLayout.LayoutParams(-1,-2));
            details.addView(text(Json.text(choice,"title"),20));
            int year=choice.optInt("year",0),season=QuarkMatch.season(group.hint);
            String meta=(year>0?year+" 年  ·  ":"")+("tv".equals(Json.text(choice,"mediaType"))?"剧集":"电影");
            if(season>=0)meta+=season==0?"  ·  特别篇":"  ·  第 "+season+" 季";
            details.addView(text(meta,15));
            details.addView(text(choice.optInt("score")+" 分 · "+Json.text(choice,"reason"),16));
            panel.addView(top);
            artwork.transientImage(poster,Json.text(choice,"posterUrl"),160,232);
            button(panel,"确认此候选",()->{dialog.dismiss();confirm(group,choice,false);});
            if("review".equals(group.state)){
                if(approvals.containsKey(group.key))button(panel,"从批量选择中移除",()->{
                    approvals.remove(group.key);dialog.dismiss();queue(true);
                });
                button(panel,"加入批量确认",()->{dialog.dismiss();confirm(group,choice,true);});
            }
            if(group.candidates.length()>1)button(panel,"切换候选 "+(index+1)+"/"+group.candidates.length(),()->{
                dialog.dismiss();
                String[] candidates=new String[group.candidates.length()];
                for(int i=0;i<candidates.length;i++){
                    JSONObject row=group.candidates.optJSONObject(i);
                    candidates[i]=Json.text(row,"title")+(row.optInt("year",0)>0?" · "+row.optInt("year"):"");
                }
                RemoteUi.showList(new AlertDialog.Builder(this).setTitle("选择影视候选").setItems(candidates,(d,i)->pending(item,i))
                    .setNegativeButton("返回",(d,n)->pending(item,index)),index);
            });
        }else panel.addView(text("未找到可靠候选，可搜索片名或关联已有收藏。",16));
        panel.addView(text(item.files.size()+" 个资源 · "+Json.text(item.files.get(0).file,"name"),14));
        button(panel,"手动搜索 TMDB",()->{dialog.dismiss();manualSearch(group);});
        button(panel,"重新匹配",()->{dialog.dismiss();run(scanner.rematch(group.key));});
        button(panel,"关联已有收藏",()->{dialog.dismiss();linkExisting(group.key);});
        button(panel,"忽略资源",()->{dialog.dismiss();ignoreMembers(item.files);});
        button(panel,"返回",dialog::dismiss);
        dialog.setView(scroll);dialog.show();
        if(panel.getChildCount()>1)panel.getChildAt(1).requestFocus();
    }

    private void confirmSelected(){
        List<QuarkScanner.Approval> selected=new ArrayList<>(approvals.values());
        new AlertDialog.Builder(this).setTitle("确认 "+selected.size()+" 组已选候选？")
            .setMessage("会按所选作品和季度入库并关联资源。")
            .setNegativeButton("返回",(d,n)->queue(true)).setPositiveButton("确认并入库",(d,n)->{
                boolean started=scanner.confirmBatch(selected);
                run(started);
                if(started)approvals.clear();
            }).show();
    }

    private void decide(String group,String type,String id,int season,boolean batch){
        QuarkScanner.Approval approval=new QuarkScanner.Approval(group,type,id,season);
        if(batch){approvals.put(group,approval);queue(true);}
        else run(scanner.confirm(approval));
    }

    private void confirm(QuarkScanStore.Group group,JSONObject candidate,boolean batch){
        String type=Json.text(candidate,"mediaType"),id=Json.text(candidate,"externalId");
        if(!"tv".equals(type)||QuarkMatch.season(group.hint)>=0){
            decide(group.key,type,id,-1,batch);
            return;
        }
        read(store->{
            String locale=getSharedPreferences("MainActivity",0).getString("language","zh-CN");
            return Json.array(new TmdbClient(new SecretStore(this),locale,reads).seasonList(id),"seasons");
        },rows->{
            List<Integer> seasons=new ArrayList<>();
            List<String> labels=new ArrayList<>();
            for(int i=0;i<rows.length();i++){
                JSONObject row=rows.optJSONObject(i);
                if(row==null||row.optInt("season_number",-1)<0)continue;
                int number=row.optInt("season_number");
                seasons.add(number);labels.add(number==0?"特别篇":"第 "+number+" 季");
            }
            if(labels.isEmpty()){status.setText("此剧没有可确认的季度资料，请关联已有收藏。");return;}
            RemoteUi.showList(new AlertDialog.Builder(this).setTitle("确认这批文件对应的季")
                .setItems(labels.toArray(new String[0]),(d,n)->decide(group.key,type,id,seasons.get(n),batch))
                .setNegativeButton("返回",null),0);
        });
    }

    private void manualSearch(QuarkScanStore.Group group){
        EditText query=new EditText(this);
        query.setSingleLine(true);query.setText(Json.text(group.hint,"title"));RemoteUi.input(query);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("手动搜索 TMDB").setView(query)
            .setNegativeButton("取消",null).setPositiveButton("搜索",null).create();
        dialog.setOnShowListener(d->{dialog.getButton(AlertDialog.BUTTON_POSITIVE).requestFocus();
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
                String title=query.getText().toString().trim();
                if(title.isEmpty()||title.length()>200){query.setError("请输入 1 至 200 字的片名");return;}
                dialog.dismiss();run(scanner.search(group.key,title));
            });
        });
        dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        dialog.show();
    }
    private void linkExisting(String group){
        read(store->{try(Library library=new Library(this)){return library.list("","","","","title_asc");}},rows->{
            if(rows.isEmpty()){status.setText("收藏中暂时没有作品。");return;}
            String[] names=new String[rows.size()];
            for(int i=0;i<names.length;i++)names[i]=rows.get(i).title();
            RemoteUi.showList(new AlertDialog.Builder(this).setTitle("选择收藏作品")
                .setItems(names,(d,n)->run(scanner.link(group,rows.get(n).id()))).setNegativeButton("返回",null),0);
        });
    }
    private void ignoreMembers(List<QuarkScanStore.Member> members){
        String[] names=new String[members.size()];
        for(int i=0;i<names.length;i++)names[i]=Json.text(members.get(i).file,"name");
        RemoteUi.showList(new AlertDialog.Builder(this).setTitle("选择要忽略的文件").setItems(names,(d,n)->run(scanner.ignore(members.get(n).id,true)))
            .setNegativeButton("返回",null),0);
    }
    private void ignored(){
        read(store->{List<QuarkScanStore.Member> rows=new ArrayList<>();
            for(QuarkScanStore.Member member:store.members(root,null))if(member.ignored())rows.add(member);return rows;
        },rows->{
            AlertDialog.Builder list=new AlertDialog.Builder(this).setTitle("已忽略资源").setNegativeButton("返回",null);
            if(rows.isEmpty())list.setMessage("当前没有忽略的资源。");
            else{
                String[] names=new String[rows.size()];
                for(int i=0;i<names.length;i++)names[i]=Json.text(rows.get(i).file,"name");
                list.setItems(names,(d,n)->new AlertDialog.Builder(this).setTitle("恢复此文件匹配？")
                    .setNegativeButton("返回",null).setPositiveButton("恢复",(view,k)->run(scanner.ignore(rows.get(n).id,false))).show());
            }
            RemoteUi.showList(list,0);
        });
    }
    private void history(){
        read(store->store.history(root),rows->{
            String[] labels=new String[rows.length()];
            for(int i=0;i<labels.length;i++){
                JSONObject row=rows.optJSONObject(i);
                labels[i]=date(row.optLong("at"))+"  ·  "+Json.text(row,"mode")+"  ·  "+Json.text(row,"result")
                    +"\n新增 "+row.optInt("new")+" · 变化 "+row.optInt("changed")+" · 移出 "+row.optInt("missing")+" · 解析 "+row.optInt("parsed");
            }
            AlertDialog.Builder dialog=new AlertDialog.Builder(this).setTitle("扫描历史").setNegativeButton("返回",null);
            if(labels.length==0)dialog.setMessage("暂无扫描记录。");
            else dialog.setItems(labels,(d,n)->new AlertDialog.Builder(this).setTitle(Json.text(rows.optJSONObject(n),"mode"))
                .setMessage(Json.text(rows.optJSONObject(n),"message")).setPositiveButton("返回",(v,k)->history()).show());
            RemoteUi.showList(dialog,0);
        });
    }
    private void settings(){
        String[] labels={"应用内自动增量扫描："+(scanner.enabled()?"开启":"关闭"),
            "扫描间隔："+scanner.interval()+" 分钟","高置信度自动入库："+(scanner.autoImport()?"开启":"关闭"),
            "匹配模式："+modeLabel(scanner.mode())};
        RemoteUi.showList(new AlertDialog.Builder(this).setTitle("自动扫描设置").setItems(labels,(d,n)->{
            if(n==0){scanner.configure(!scanner.enabled(),scanner.autoImport(),scanner.interval());settings();}
            if(n==1){
                int[] minutes={15,30,60,180,360};
                String[] values={"15 分钟","30 分钟","1 小时","3 小时","6 小时"};
                RemoteUi.showList(new AlertDialog.Builder(this).setTitle("扫描间隔").setItems(values,(v,i)->{
                    scanner.configure(scanner.enabled(),scanner.autoImport(),minutes[i]);settings();
                }).setNegativeButton("返回",(v,k)->settings()),2);
            }
            if(n==2){scanner.configure(scanner.enabled(),!scanner.autoImport(),scanner.interval());settings();}
            if(n==3){
                String[] modes={"cautious","smart","fast"};
                String[] options={"谨慎 · 优先确认年份与目录","智能 · 综合年份和季号","快速 · 接受更多唯一片名"};
                RemoteUi.showList(new AlertDialog.Builder(this).setTitle("匹配模式").setItems(options,(v,i)->{
                    scanner.mode(modes[i]);settings();
                }).setNegativeButton("返回",(v,k)->settings()),java.util.Arrays.asList(modes).indexOf(scanner.mode()));
            }
        }).setNegativeButton("返回",null),0);
    }

    private String modeLabel(String mode){return "cautious".equals(mode)?"谨慎":"fast".equals(mode)?"快速":"智能";}

    private void matchHistory(){
        read(store->store.matchHistory(root),rows->{
            AlertDialog.Builder dialog=new AlertDialog.Builder(this).setTitle("自动匹配历史").setNegativeButton("返回",null);
            if(rows.length()==0){dialog.setMessage("暂无自动匹配记录。");RemoteUi.showList(dialog,0);return;}
            String[] labels=new String[rows.length()];
            for(int i=0;i<labels.length;i++){
                JSONObject row=rows.optJSONObject(i);
                labels[i]=Json.text(row,"title")+" · "+row.optInt("count")+" 个资源"
                    +(row.optBoolean("undone")?" · 已撤销":row.optBoolean("created")?" · 新入库":"")
                    +"\n"+date(row.optLong("at"));
            }
            dialog.setItems(labels,(v,index)->{
                JSONObject row=rows.optJSONObject(index);
                AlertDialog.Builder detail=new AlertDialog.Builder(this).setTitle(Json.text(row,"title"))
                    .setMessage(Json.text(row,"reason")).setNegativeButton("返回",(d,n)->matchHistory());
                if(!row.optBoolean("undone"))detail.setPositiveButton("撤销匹配",(d,n)->run(scanner.undo(row.optLong("id"))));
                detail.show();
            });
            RemoteUi.showList(dialog,0);
        });
    }
}
