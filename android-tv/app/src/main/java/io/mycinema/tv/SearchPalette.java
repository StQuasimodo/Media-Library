package io.mycinema.tv;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The desktop command palette adapted to the native remote and input method. */
final class SearchPalette {
    static void open(Activity activity, View trigger, List<Library.Item> entries, Artwork artwork,
                     String[] labels, Runnable[] commands, MainActivity.Done<Library.Item> openFilm) {
        LinearLayout panel=new LinearLayout(activity);panel.setOrientation(LinearLayout.VERTICAL);
        int pad=RemoteUi.dp(activity,16);panel.setPadding(pad,pad,pad,pad);
        EditText input=new EditText(activity);input.setId(R.id.palette_query);input.setSingleLine(true);
        input.setHint("搜索收藏、切换页面…");input.setTextColor(MainActivity.PRIMARY);
        RemoteUi.input(input);input.setContentDescription("全局搜索 · 确认键打开键盘");
        panel.addView(input,new LinearLayout.LayoutParams(-1,-2));
        ListView list=new ListView(activity);list.setId(R.id.palette_results);
        list.setDivider(null);list.setSelector(CinemaUi.solid(activity,0x602c384a,10,MainActivity.ACCENT));
        int height=Math.min(290,Math.max(130,activity.getResources().getConfiguration().screenHeightDp-160));
        FrameLayout results=new FrameLayout(activity);
        results.addView(list,new FrameLayout.LayoutParams(-1,-1));
        TextView empty=new TextView(activity);empty.setText("没有找到符合条件的作品或操作");
        empty.setTextColor(MainActivity.SECONDARY);empty.setGravity(Gravity.CENTER);
        results.addView(empty,new FrameLayout.LayoutParams(-1,-1));
        list.setEmptyView(empty);
        panel.addView(results,new LinearLayout.LayoutParams(-1,RemoteUi.dp(activity,height)));
        AlertDialog dialog=new AlertDialog.Builder(activity).setView(panel).create();
        List<Library.Item> matches=new ArrayList<>();List<Integer> actions=new ArrayList<>();
        BaseAdapter adapter=new BaseAdapter(){
            @Override public int getCount(){return matches.size()+actions.size();}
            @Override public Object getItem(int index){return index<matches.size()?matches.get(index):labels[actions.get(index-matches.size())];}
            @Override public long getItemId(int index){return index;}
            @Override public View getView(int index,View old,ViewGroup parent){
                LinearLayout row=new LinearLayout(activity);row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(pad,RemoteUi.dp(activity,4),pad,RemoteUi.dp(activity,4));
                Object item=getItem(index);
                TextView label=new TextView(activity);label.setTextColor(MainActivity.PRIMARY);label.setTextSize(17);
                label.setGravity(Gravity.CENTER_VERTICAL);label.setMinHeight(RemoteUi.dp(activity,44));
                if(item instanceof Library.Item){
                    Library.Item film=(Library.Item)item;
                    ImageView poster=new ImageView(activity);poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    row.addView(poster,new LinearLayout.LayoutParams(RemoteUi.dp(activity,34),RemoteUi.dp(activity,51)));
                    artwork.load(poster,Json.text(film.film,"posterPath"),34,51);
                    label.setPadding(RemoteUi.dp(activity,10),0,0,0);
                    int year=film.film.optInt("year");label.setText(film.title()+(year>0?"  ·  "+year:""));
                }else label.setText((String)item);
                row.addView(label,new LinearLayout.LayoutParams(0,-2,1));return row;
            }
        };
        Runnable update=()->{
            matches.clear();actions.clear();
            String term=input.getText().toString().trim().toLowerCase(Locale.ROOT);
            if(!term.isEmpty())for(Library.Item entry:entries){
                String text=entry.title()+" "+Json.text(entry.film,"originalTitle")+" "+Json.text(entry.film,"overview");
                if(text.toLowerCase(Locale.ROOT).contains(term))matches.add(entry);
                if(matches.size()==20)break;
            }
            for(int i=0;i<labels.length;i++)if(term.isEmpty()||labels[i].toLowerCase(Locale.ROOT).contains(term))actions.add(i);
            adapter.notifyDataSetChanged();
        };
        list.setAdapter(adapter);update.run();
        list.setOnItemClickListener((parent,row,index,id)->{
            Library.Item item=index<matches.size()?matches.get(index):null;
            Runnable command=item==null?commands[actions.get(index-matches.size())]:null;
            dialog.dismiss();
            if(item!=null)openFilm.run(item);else command.run();
        });
        input.addTextChangedListener(new TextWatcher(){
            @Override public void beforeTextChanged(CharSequence text,int start,int count,int after){}
            @Override public void onTextChanged(CharSequence text,int start,int before,int count){update.run();}
            @Override public void afterTextChanged(Editable editable){}
        });
        input.setNextFocusDownId(R.id.palette_results);
        dialog.setOnShowListener(d->{
            dialog.getWindow().getDecorView().setSystemUiVisibility(activity.getWindow().getDecorView().getSystemUiVisibility());
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                    |WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            input.requestFocus();
        });
        dialog.setOnDismissListener(d->{if(trigger.isAttachedToWindow()&&!trigger.isInTouchMode())trigger.requestFocus();});
        dialog.show();
    }
}
