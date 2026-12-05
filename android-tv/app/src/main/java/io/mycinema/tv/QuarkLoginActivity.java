package io.mycinema.tv;

import android.app.Activity;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import okhttp3.HttpUrl;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Official web login with TV-sized layout and remote scrolling. */
public final class QuarkLoginActivity extends Activity {
    private static final String HOST="pan.quark.cn";
    private static final String LOGIN_URL="https://"+HOST+"/list";
    private static final String SCAN_HINT="用夸克 App 扫码。手机确认后，选择「检查并保存登录」。";
    private WebView web;
    private TextView status;
    private Button verify;
    private boolean disposed;
    private final ExecutorService jobs=Executors.newSingleThreadExecutor();

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        UiMotion.activityWindow(this);
        LinearLayout layout=new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setBackgroundColor(MainActivity.SPACE);
        status=new TextView(this);
        status.setTextColor(MainActivity.PRIMARY);
        status.setTextSize(17);
        status.setPadding(dp(20),dp(8),dp(20),dp(4));
        status.setText(SCAN_HINT);
        layout.addView(status);

        LinearLayout buttons=new LinearLayout(this);
        buttons.setPadding(dp(16),0,dp(16),dp(6));
        verify=action(buttons,R.id.quark_login_verify,"检查并保存登录",this::verify);
        action(buttons,R.id.quark_login_reload,"刷新页面",this::openLogin);
        action(buttons,R.id.quark_login_back,"返回",this::finish);
        layout.addView(buttons);

        web=new LoginWebView();
        web.setId(R.id.quark_login_web);
        web.setFocusable(true);
        web.setNextFocusUpId(R.id.quark_login_verify);
        WebSettings settings=web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setUserAgentString(MediaSources.UA);
        settings.setSupportMultipleWindows(false);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        settings.setSupportZoom(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web,false);
        String adaptation=layoutScript();
        web.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView view,String url){return !allowed(url);}
            @Override public boolean shouldOverrideUrlLoading(WebView view,WebResourceRequest request){return !allowed(request.getUrl().toString());}
            @Override public void onPageStarted(WebView view,String url,Bitmap icon){
                if(!allowed(url)){view.stopLoading();status.setText("已阻止非夸克登录页面。请返回后重试。");}
            }
            @Override public void onPageFinished(WebView view,String url){
                if(!disposed&&!adaptation.isEmpty()&&isLoginHost(url)&&isLoginHost(view.getUrl()))
                    view.evaluateJavascript(adaptation,null);
            }
            @Override public void onReceivedError(WebView view,int code,String description,String failingUrl){
                status.setText("官方登录页面加载失败，请检查网络并刷新。");
            }
        });
        layout.addView(web,new LinearLayout.LayoutParams(-1,0,1));
        setContentView(layout);
        verify.requestFocus();
        openLogin();
    }

    private int dp(int size){return RemoteUi.dp(this,size);}
    private Button action(LinearLayout row,int id,String label,Runnable onClick){
        Button button=new Button(this);
        button.setId(id);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(16);
        button.setTextColor(MainActivity.PRIMARY);
        RemoteUi.button(button);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(14),0,dp(14),0);
        button.setNextFocusDownId(R.id.quark_login_web);
        button.setOnClickListener(view->onClick.run());
        LinearLayout.LayoutParams bounds=new LinearLayout.LayoutParams(-2,dp(48));
        bounds.rightMargin=dp(8);
        row.addView(button,bounds);
        return button;
    }

    private void openLogin(){
        status.setText(SCAN_HINT);
        web.loadUrl(LOGIN_URL);
    }

    private String layoutScript(){
        try(InputStream input=getAssets().open("quark-tv-login.js")){
            return new String(TmdbClient.read(input,16384),StandardCharsets.UTF_8);
        }catch(Exception error){return "";}
    }

    private static boolean isLoginHost(String value){
        HttpUrl url=value==null?null:HttpUrl.parse(value);
        return secure(url)&&HOST.equals(url.host());
    }

    private static boolean allowed(String value){
        HttpUrl url=value==null?null:HttpUrl.parse(value);
        return secure(url)&&(url.host().equals("quark.cn")||url.host().endsWith(".quark.cn"));
    }

    private static boolean secure(HttpUrl url){
        return url!=null&&url.isHttps()&&url.port()==443&&url.username().isEmpty()&&url.password().isEmpty();
    }

    private final class LoginWebView extends WebView {
        LoginWebView(){super(QuarkLoginActivity.this);}

        @Override public boolean onKeyDown(int code,KeyEvent event){
            int x=code==KeyEvent.KEYCODE_DPAD_LEFT?-1:code==KeyEvent.KEYCODE_DPAD_RIGHT?1:0;
            int y=code==KeyEvent.KEYCODE_DPAD_UP?-1:code==KeyEvent.KEYCODE_DPAD_DOWN?1:0;
            if(x!=0&&canScrollHorizontally(x)){
                int limit=computeHorizontalScrollRange()-computeHorizontalScrollExtent();
                scrollTo(clamp(getScrollX()+x*getWidth()/2,limit),getScrollY());
                return true;
            }
            if(y!=0&&canScrollVertically(y)){
                int limit=computeVerticalScrollRange()-computeVerticalScrollExtent();
                scrollTo(getScrollX(),clamp(getScrollY()+y*getHeight()/2,limit));
                return true;
            }
            return super.onKeyDown(code,event);
        }

        private int clamp(int position,int limit){return Math.max(0,Math.min(limit,position));}
    }

    private void verify(){
        CookieManager cookies=CookieManager.getInstance();
        String cookie=cookies.getCookie("https://drive-pc.quark.cn/");
        if(cookie==null||cookie.isEmpty())cookie=cookies.getCookie("https://"+HOST+"/");
        String captured=cookie==null?"":cookie;
        verify.setEnabled(false);
        status.setText("正在验证目录权限并加密保存…");
        jobs.execute(()->{
            try{
                new MediaSources(this).saveQuark(captured);
                runOnUiThread(()->{
                    if(disposed)return;
                    verify.setEnabled(true);
                    cookies.removeAllCookies(removed->{
                        cookies.flush();
                        if(!disposed){setResult(RESULT_OK);finish();}
                    });
                });
            }catch(Exception error){
                String message=error instanceof IllegalStateException||error instanceof IllegalArgumentException
                    ?error.getMessage():"登录验证失败，请检查网络或官方页面后重试。";
                runOnUiThread(()->{
                    if(disposed)return;
                    verify.setEnabled(true);
                    status.setText(message);
                });
            }
        });
    }

    @Override protected void onPause(){if(web!=null)web.onPause();super.onPause();}
    @Override protected void onResume(){super.onResume();if(web!=null)web.onResume();}
    @Override protected void onDestroy(){
        disposed=true;
        jobs.shutdownNow();
        if(web!=null){web.stopLoading();web.destroy();web=null;}
        CookieManager.getInstance().removeAllCookies(removed->CookieManager.getInstance().flush());
        super.onDestroy();
    }
}
