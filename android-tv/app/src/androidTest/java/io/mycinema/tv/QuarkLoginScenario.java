package io.mycinema.tv;

import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import android.webkit.WebView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The disposable API 22 guest routes the official origin to a credential-free layout fixture. */
final class QuarkLoginScenario {
    private final Instrumentation test;

    QuarkLoginScenario(Instrumentation test){this.test=test;}

    void run(JSONObject report)throws Exception{
        String initialSize=shell("wm size");
        Matcher override=Pattern.compile("Override size:\\s*(\\d+x\\d+)").matcher(initialSize);
        String restore=override.find()?override.group(1):"reset";
        verifyViewport(1280,false);
        try{
            shell("wm size 720x540");
            verifyViewport(720,true);
        }finally{shell("wm size "+restore);}
        Json.put(report,"quarkLoginQrFitsViewport",true);
        Json.put(report,"quarkLoginRemotePanAndReload",true);
    }

    private void verifyViewport(int width,boolean testRemote)throws Exception{
        Intent intent=new Intent(test.getTargetContext(),QuarkLoginActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        QuarkLoginActivity activity=(QuarkLoginActivity)test.startActivitySync(intent);
        try{
            WebView web=activity.findViewById(R.id.quark_login_web);
            await(()->web.getWidth()<=width&&web.getWidth()>=width-96,"expected TV viewport width "+width);
            await(()->qrFits(web,1),"complete centered synthetic QR inside "+width+"px viewport");
            if(!testRemote)return;

            test.runOnMainSync(()->{
                for(int id:new int[]{R.id.quark_login_verify,R.id.quark_login_reload,R.id.quark_login_back}){
                    View button=activity.findViewById(id);
                    Bitmap pixels=Bitmap.createBitmap(button.getWidth(),button.getHeight(),Bitmap.Config.ARGB_8888);
                    try{
                        button.draw(new Canvas(pixels));
                        int letters=0;
                        for(int y=4;y<pixels.getHeight()-4;y++)for(int x=4;x<pixels.getWidth()-4;x++){
                            int color=pixels.getPixel(x,y);
                            if(((color>>16)&255)>180&&((color>>8)&255)>180&&(color&255)>180)letters++;
                        }
                        check(letters>5,"toolbar label is drawn on the narrow TV");
                    }finally{pixels.recycle();}
                }
            });
            Thread.sleep(200);
            screenshot("quark-login-4x3.png");
            test.setInTouchMode(false);
            test.runOnMainSync(()->activity.findViewById(R.id.quark_login_verify).requestFocus());
            key(KeyEvent.KEYCODE_DPAD_RIGHT);
            check(activity.findViewById(R.id.quark_login_reload).hasFocus(),"remote finds refresh");
            key(KeyEvent.KEYCODE_DPAD_CENTER);
            await(()->qrFits(web,2),"refresh reloads the scanner");

            test.runOnMainSync(()->web.loadUrl("https://pan.quark.cn/tv-layout-unknown"));
            await(()->"true".equals(evaluate(web,"!!document.getElementById('wide-fallback')&&location.pathname==='/tv-layout-unknown' && !document.documentElement.hasAttribute('data-cinema-tv-login')")),
                "unrecognized official layout keeps its own styles");
            await(()->canPan(web),"wide fallback can pan");
            test.runOnMainSync(()->activity.findViewById(R.id.quark_login_verify).requestFocus());
            key(KeyEvent.KEYCODE_DPAD_DOWN);
            check(web.hasFocus(),"remote enters the web page from the toolbar");
            key(KeyEvent.KEYCODE_DPAD_RIGHT);
            await(()->web.getScrollX()>0,"remote pans right");
            key(KeyEvent.KEYCODE_DPAD_LEFT);
            await(()->web.getScrollX()==0,"remote pans back left");
            key(KeyEvent.KEYCODE_BACK);
            await(activity::isDestroyed,"remote Back exits");
        }finally{
            if(!activity.isDestroyed()){
                test.runOnMainSync(activity::finish);
                await(activity::isDestroyed,"closes controlled login");
            }
        }
    }

    private boolean qrFits(WebView web,int visits)throws Exception{
        String measured=evaluate(web,"(function(){var qr=document.querySelector('.qrcode-display');"
            +"if(!qr||!document.body||document.body.getAttribute('data-fixture')!=='quark-login'||"
            +"!document.documentElement.hasAttribute('data-cinema-tv-login')||!(window.fixtureVisits>="+visits+"))return null;"
            +"var r=qr.getBoundingClientRect();return [r.left,r.right,r.top,r.bottom,innerWidth,innerHeight];}())");
        if("null".equals(measured))return false;
        JSONArray rect=new JSONArray(measured);
        double left=rect.getDouble(0),right=rect.getDouble(1),top=rect.getDouble(2),bottom=rect.getDouble(3);
        double width=rect.getDouble(4),height=rect.getDouble(5);
        return right-left>=180&&bottom-top>=180&&Math.abs((right-left)-(bottom-top))<2
            &&left>=0&&right<=width&&top>=0&&bottom<=height
            &&Math.abs((left+right)/2-width/2)<3;
    }

    private boolean canPan(WebView web){
        boolean[] ready={false};
        test.runOnMainSync(()->ready[0]=web.canScrollHorizontally(1));
        return ready[0];
    }

    private String evaluate(WebView web,String script)throws Exception{
        AtomicReference<String> value=new AtomicReference<>("null");
        CountDownLatch done=new CountDownLatch(1);
        test.runOnMainSync(()->web.evaluateJavascript(script,result->{value.set(result);done.countDown();}));
        check(done.await(3,TimeUnit.SECONDS),"WebView geometry callback");
        return value.get();
    }

    private String shell(String command)throws Exception{
        ParcelFileDescriptor descriptor=test.getUiAutomation().executeShellCommand(command);
        try(InputStream input=new ParcelFileDescriptor.AutoCloseInputStream(descriptor)){
            return new String(TmdbClient.read(input,4096),StandardCharsets.UTF_8);
        }
    }

    private void screenshot(String name)throws Exception{
        Bitmap image=test.getUiAutomation().takeScreenshot();
        check(image!=null,"fixture screenshot");
        try(FileOutputStream output=new FileOutputStream(new File(test.getTargetContext().getFilesDir(),name))){
            check(image.compress(Bitmap.CompressFormat.PNG,100,output),"writes fixture screenshot");
        }finally{image.recycle();}
    }

    private void key(int code){test.sendKeyDownUpSync(code);test.waitForIdleSync();}

    private interface Condition{boolean ready()throws Exception;}
    private void await(Condition condition,String label)throws Exception{
        long until=SystemClock.elapsedRealtime()+12000;
        do{if(condition.ready())return;Thread.sleep(100);}while(SystemClock.elapsedRealtime()<until);
        check(false,label);
    }

    private static void check(boolean ok,String label){
        if(!ok)throw new AssertionError("Quark TV login: "+label);
    }
}
