package io.mycinema.tv;

import java.io.Closeable;
import java.io.IOException;
import java.util.HashSet;
import java.util.ArrayList;
import java.util.Set;
import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** One connection attempt or HTTP request owns its calls, including response-body reads. */
final class NetworkScope implements Closeable {
    private final Set<Call> calls=new HashSet<>();
    private final Set<Closeable> resources=new HashSet<>();
    private boolean closed;
    private volatile int quarkPriority=QuarkRequestGate.INTERACTIVE;
    int quarkPriority(){return quarkPriority;}
    NetworkScope background(){quarkPriority=QuarkRequestGate.BACKGROUND;return this;}

    synchronized void check() throws IOException {
        if(closed||Thread.currentThread().isInterrupted())throw new IOException("Request cancelled");
    }
    synchronized boolean cancelled(){return closed||Thread.currentThread().isInterrupted();}

    void own(Closeable resource) throws IOException {
        synchronized(this){if(!closed&&!Thread.currentThread().isInterrupted()){resources.add(resource);return;}}
        resource.close();throw new IOException("Request cancelled");
    }
    synchronized void disown(Closeable resource){resources.remove(resource);}

    Exchange open(OkHttpClient client,Request request) throws IOException {
        Call call=client.newCall(request);
        synchronized(this){check();calls.add(call);}
        try{
            Response response=call.execute();
            synchronized(this){if(closed){response.close();throw new IOException("Request cancelled");}}
            return new Exchange(call,response);
        }catch(IOException|RuntimeException failure){synchronized(this){calls.remove(call);}call.cancel();throw failure;}
    }

    final class Exchange implements Closeable {
        final Response response;
        private final Call call;
        private boolean released;
        private Exchange(Call call,Response response){this.call=call;this.response=response;}
        /** Only for a response whose complete body was consumed or a bodyless HEAD. */
        void complete(){release(false);}
        @Override public void close(){release(true);}
        private void release(boolean abandon){
            synchronized(this){if(released)return;released=true;}
            synchronized(NetworkScope.this){calls.remove(call);}
            if(abandon)call.cancel();
            response.close();
        }
    }

    @Override public void close(){
        ArrayList<Call> active;ArrayList<Closeable> owned;
        synchronized(this){if(closed)return;closed=true;active=new ArrayList<>(calls);calls.clear();owned=new ArrayList<>(resources);resources.clear();}
        for(Call call:active)call.cancel();
        // Never invoke another owner's close while holding this scope's monitor.
        for(Closeable resource:owned)try{resource.close();}catch(IOException ignored){}
    }
}
