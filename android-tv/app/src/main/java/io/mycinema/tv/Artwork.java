package io.mycinema.tv;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.net.URL;
import java.security.MessageDigest;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.net.ssl.HttpsURLConnection;

/** Bounded bitmap memory and background decoding for 1 GB-era televisions. */
final class Artwork implements AutoCloseable {
    private final File root;
    private final NetworkScope scanScope;
    private final ExecutorService workers=Executors.newFixedThreadPool(2);
    private final Handler main=new Handler(Looper.getMainLooper());
    private final LruCache<String,Bitmap> bitmaps=new LruCache<String,Bitmap>(8*1024*1024){@Override protected int sizeOf(String key,Bitmap value){return value.getAllocationByteCount();}};
    private static volatile boolean playbackActive;
    static void setPlaybackActive(boolean active){playbackActive=active;}
    static boolean isPlaybackActive(){return playbackActive;}
    private volatile boolean closed;
    interface TransientTransport {byte[] read(URL address) throws Exception;}
    private final TransientTransport transientTransport;
    Artwork(Context context){this(context,Artwork::readTransient);}
    Artwork(Context context,NetworkScope scope){this(context,Artwork::readTransient,scope);}
    Artwork(Context context,TransientTransport transport){this(context,transport,null);}
    private Artwork(Context context,TransientTransport transport,NetworkScope scope){scanScope=scope;root=new File(context.getFilesDir(),"images");transientTransport=transport;}
    private static byte[] readTransient(URL url) throws Exception {HttpsURLConnection connection=(HttpsURLConnection)url.openConnection();try{connection.setUseCaches(false);connection.setRequestProperty("Cache-Control","no-store");connection.setConnectTimeout(12000);connection.setReadTimeout(12000);connection.setInstanceFollowRedirects(false);if(connection.getResponseCode()!=200)throw new java.io.IOException();return TmdbClient.read(connection.getInputStream(),8*1024*1024);}finally{connection.disconnect();}}

    private File resolve(String path){return path.matches("(?:(?:poster|backdrop)/(?:[a-f0-9]{64}|manual/[A-Za-z0-9_-]{1,180}\\.(?:jpg|png|webp)|(?:season/[0-9]+-[0-9]+|series/[0-9]+)/[a-f0-9]{64})|logo/[a-f0-9]{64})\\.img")?new File(root,path):null;}
    private String store(String address,String kind) throws Exception {return store(address,kind,false);}
    String storePresentation(String address,boolean logo,NetworkScope scope) throws Exception {
        return store(address,logo?"logo":"poster",false,scope);
    }
    String storeManual(String address,String kind) throws Exception {return store(address,kind,true);}
    private String manualUrl(String path,String kind){String prefix=kind+"/manual/";return path.startsWith(prefix)&&resolve(path)!=null?"https://image.tmdb.org/t/p/"+(kind.equals("poster")?"w780":"w1280")+"/"+path.substring(prefix.length(),path.length()-4):null;}
    private String store(String address,String kind,boolean manual) throws Exception {
        return store(address,kind,manual,scanScope);
    }
    private String store(String address,String kind,boolean manual,NetworkScope scope) throws Exception {
        URL url=new URL(address);if(!url.getProtocol().equals("https")||!url.getHost().equals("image.tmdb.org")||url.getPort()!=-1)throw new IllegalArgumentException("图片地址无效。");
        byte[] digest=MessageDigest.getInstance("SHA-256").digest(address.getBytes(java.nio.charset.StandardCharsets.UTF_8));StringBuilder hash=new StringBuilder();for(byte value:digest)hash.append(String.format(java.util.Locale.US,"%02x",value&255));
        String filename=url.getPath().substring(url.getPath().lastIndexOf('/')+1);if(manual&&!filename.matches("[A-Za-z0-9_-]{1,180}\\.(jpg|png|webp)"))throw new IllegalArgumentException("图片标识无效。");
        String relative=kind+"/"+(manual?"manual/"+filename:hash.toString())+".img";File file=resolve(relative);if(file.isFile())return relative;
        if(playbackActive&&!manual)throw new java.io.IOException("playback-active");
        byte[] bytes;
        if(scope!=null){
            okhttp3.Request request=new okhttp3.Request.Builder().url(address).build();
            try(NetworkScope.Exchange exchange=scope.open(MediaSources.HTTP,request)){
                if(exchange.response.code()!=200||exchange.response.body()==null)throw new java.io.IOException();
                bytes=TmdbClient.read(exchange.response.body().byteStream(),12*1024*1024);
                scope.check();
            }
        }else{
            HttpsURLConnection connection=(HttpsURLConnection)url.openConnection();
            try{connection.setConnectTimeout(12000);connection.setReadTimeout(12000);connection.setInstanceFollowRedirects(false);if(connection.getResponseCode()!=200)throw new java.io.IOException();bytes=TmdbClient.read(connection.getInputStream(),12*1024*1024);}finally{connection.disconnect();}
        }
        BitmapFactory.Options bounds=new BitmapFactory.Options();bounds.inJustDecodeBounds=true;BitmapFactory.decodeByteArray(bytes,0,bytes.length,bounds);
        if(bounds.outWidth<=0||bounds.outHeight<=0||bounds.outWidth>10000||bounds.outHeight>10000)throw new IllegalArgumentException("图片格式无效。");
        File parent=file.getParentFile();if(!parent.isDirectory()&&!parent.mkdirs())throw new java.io.IOException();
        File temporary=File.createTempFile("art-",".tmp",parent);try{try(FileOutputStream output=new FileOutputStream(temporary)){output.write(bytes);}if(!temporary.renameTo(file))throw new java.io.IOException();}finally{temporary.delete();}return relative;
    }
    private String scoped(String path,String external,String scope) throws Exception {
        if(!external.matches("[0-9]+:season:[0-9]+"))return path;String[] id=external.split(":");String relative="backdrop/"+(scope.equals("series")?"series/"+id[0]:"season/"+id[0]+"-"+id[2])+"/"+path.substring(path.lastIndexOf('/')+1);File target=resolve(relative);if(target.isFile())return relative;File parent=target.getParentFile();if(!parent.isDirectory()&&!parent.mkdirs())throw new java.io.IOException();File temporary=File.createTempFile("scope-",".tmp",parent);try{try(java.io.InputStream input=new java.io.FileInputStream(resolve(path));FileOutputStream output=new FileOutputStream(temporary)){byte[] buffer=new byte[32768];for(int n;(n=input.read(buffer))!=-1;)output.write(buffer,0,n);}if(!temporary.renameTo(target))throw new java.io.IOException();}finally{temporary.delete();}return relative;
    }
    JSONObject cacheMetadata(JSONObject candidate,JSONObject previous){
        JSONObject result=Json.copy(candidate);
        for(String kind:new String[]{"poster","backdrop"}){
            String url=Json.text(candidate,kind+"Url"),old=previous==null?"":Json.text(previous,kind+"Path");
            String locked=manualUrl(old,kind);String path=null;if(locked!=null){try{path=store(locked,kind,true);}catch(Exception ignored){path=old;}}else if(!url.isEmpty()){try{path=store(url,kind);if(kind.equals("backdrop"))path=scoped(path,Json.text(candidate,"externalId"),Json.text(candidate,"backdropScope"));}catch(Exception ignored){path=old.isEmpty()?null:old;}}
            else if(previous!=null){
                String selection=Json.text(candidate,kind+"Selection");
                boolean clear=selection.equals("resolved")||(selection.isEmpty()&&kind.equals("backdrop")&&Json.text(candidate,"externalId").contains(":season:"));
                if(!clear)path=old.isEmpty()?null:old;
            }
            Json.put(result,kind+"Path",path);
        }return result;
    }
    void load(ImageView target,String path,int width,int height){
        load(target,path,width,height,false,null);
    }

    interface Visibility {void changed(boolean ready);}

    void load(ImageView target,String path,int width,int height,Visibility visibility){
        load(target,path,width,height,false,visibility);
    }

    private void load(ImageView target,String path,int width,int height,boolean blur,Visibility visibility){
        String key=imageKey(path,width,height,blur);
        if(key.equals(target.getTag())&&target.getDrawable()!=null){
            if(visibility!=null)visibility.changed(true);
            return;
        }
        target.setTag(key);
        target.setImageDrawable(null);
        if(visibility!=null)visibility.changed(false);
        decode(target,path,key,width,height,blur,bitmap->{
            if(bitmap!=null)target.setImageBitmap(bitmap);
            if(visibility!=null)visibility.changed(bitmap!=null);
        });
    }

    private interface Ready {void show(Bitmap bitmap);}

    private static String imageKey(String path,int width,int height,boolean blur){
        return path+(blur?":blur":"")+":"+width+":"+height;
    }

    private void decode(ImageView target,String path,String key,int width,int height,boolean blur,Ready ready){
        if(closed)return;
        if(path.isEmpty()){ready.show(null);return;}
        Bitmap cached=bitmaps.get(key);
        if(cached!=null){ready.show(cached);return;}
        workers.execute(()->{
            if(closed||!key.equals(target.getTag()))return;File file=resolve(path);Bitmap bitmap=null;
            if(file!=null&&!file.isFile()&&!playbackActive){
                String kind=path.startsWith("poster/manual/")?"poster":path.startsWith("backdrop/manual/")?"backdrop":null;
                String url=kind!=null?manualUrl(path,kind):null;
                if(url!=null){try{store(url,kind,true);}catch(Exception ignored){}}
            }
            if(file!=null&&file.isFile()){
                BitmapFactory.Options options=new BitmapFactory.Options();options.inJustDecodeBounds=true;BitmapFactory.decodeFile(file.getPath(),options);
                options.inSampleSize=1;while(options.outWidth/options.inSampleSize>width*2||options.outHeight/options.inSampleSize>height*2)options.inSampleSize*=2;
                options.inJustDecodeBounds=false;options.inPreferredConfig=path.startsWith("logo/")?Bitmap.Config.ARGB_8888:Bitmap.Config.RGB_565;bitmap=BitmapFactory.decodeFile(file.getPath(),options);
                if(bitmap!=null&&blur){Bitmap softened=softened(bitmap);bitmap.recycle();bitmap=softened;}
            }
            if(closed){if(bitmap!=null)bitmap.recycle();return;}final Bitmap result=bitmap;if(result!=null)bitmaps.put(key,result);
            main.post(()->{if(!closed&&key.equals(target.getTag()))ready.show(result);});
        });
    }
    static Bitmap softened(Bitmap source){
        float ratio=Math.min(160f/source.getWidth(),90f/source.getHeight());int width=Math.max(1,Math.round(source.getWidth()*ratio)),height=Math.max(1,Math.round(source.getHeight()*ratio));Bitmap small=Bitmap.createScaledBitmap(source,width,height,false);int[] pixels=new int[width*height],temp=new int[pixels.length];small.getPixels(pixels,0,width,0,0,width,height);if(small!=source)small.recycle();
        for(int pass=0;pass<2;pass++)for(int axis=0;axis<2;axis++){
            int length=axis==0?width:height,lines=axis==0?height:width;
            for(int line=0;line<lines;line++){
                int red=0,green=0,blue=0;
                for(int offset=-3;offset<=3;offset++){int point=Math.max(0,Math.min(length-1,offset)),color=pixels[axis==0?line*width+point:point*width+line];red+=(color>>16)&255;green+=(color>>8)&255;blue+=color&255;}
                for(int point=0;point<length;point++){
                    temp[axis==0?line*width+point:point*width+line]=0xff000000|(red/7<<16)|(green/7<<8)|blue/7;
                    int left=Math.max(0,point-3),right=Math.min(length-1,point+4),remove=pixels[axis==0?line*width+left:left*width+line],add=pixels[axis==0?line*width+right:right*width+line];red+=((add>>16)&255)-((remove>>16)&255);green+=((add>>8)&255)-((remove>>8)&255);blue+=(add&255)-(remove&255);
                }
            }
            int[] swap=pixels;pixels=temp;temp=swap;
        }
        return Bitmap.createBitmap(pixels,width,height,Bitmap.Config.RGB_565);
    }
    static String backgroundPath(JSONObject film){String path=Json.text(film,"backdropPath"),external=Json.text(film,"externalId");if(!path.startsWith("backdrop/"))return "";if(external.matches("[0-9]+:season:[0-9]+")){String[] id=external.split(":");if(!path.startsWith("backdrop/manual/")&&!path.startsWith("backdrop/season/"+id[0]+"-"+id[2]+"/")&&!path.startsWith("backdrop/series/"+id[0]+"/"))return "";}return path;}
    void background(BackdropView view,JSONObject film){
        String path=backgroundPath(film),key=imageKey(path,960,540,false);
        if(key.equals(view.getTag()))return;
        view.setTag(key);
        view.awaitingImage();
        decode(view,path,key,960,540,false,bitmap->{
            if(bitmap==null&&!path.isEmpty())view.setTag(null);
            view.present(bitmap);
        });
    }
    void blurredBackground(ImageView view,JSONObject film){load(view,backgroundPath(film),160,90,true,null);}
    void preview(ImageView view,String address,int width,int height){
        view.setImageDrawable(null);String key="preview:"+address;view.setTag(key);if(closed||address.isEmpty())return;
        workers.execute(()->{if(closed||!key.equals(view.getTag()))return;try{String path=store(address,"poster");main.post(()->{if(!closed&&key.equals(view.getTag()))load(view,path,width,height);});}catch(Exception ignored){}});
    }
    void transientImage(ImageView view,String address,int width,int height){
        final String key="transient:"+address+System.nanoTime();view.setTag(key);view.setImageDrawable(null);if(closed)return;
        workers.execute(()->{Bitmap bitmap=null;try{
            URL url=new URL(address);if(!url.getProtocol().equals("https")||!url.getHost().equals("image.tmdb.org")||url.getPort()!=-1)throw new java.io.IOException();
            byte[] bytes=transientTransport.read(url);if(bytes.length>8*1024*1024)throw new java.io.IOException();
            BitmapFactory.Options options=new BitmapFactory.Options();options.inJustDecodeBounds=true;BitmapFactory.decodeByteArray(bytes,0,bytes.length,options);if(options.outWidth<=0||options.outHeight<=0||options.outWidth>10000||options.outHeight>10000)return;
            options.inSampleSize=1;while(options.outWidth/options.inSampleSize>width*2||options.outHeight/options.inSampleSize>height*2)options.inSampleSize*=2;options.inJustDecodeBounds=false;options.inPreferredConfig=Bitmap.Config.RGB_565;bitmap=BitmapFactory.decodeByteArray(bytes,0,bytes.length,options);
            final Bitmap ready=bitmap;main.post(()->{if(ready==null)return;if(!closed&&key.equals(view.getTag()))view.setImageBitmap(ready);else ready.recycle();});
        }catch(Exception ignored){if(bitmap!=null)bitmap.recycle();}});
    }
    @Override public void close(){closed=true;workers.shutdownNow();main.removeCallbacksAndMessages(null);bitmaps.evictAll();}
}
