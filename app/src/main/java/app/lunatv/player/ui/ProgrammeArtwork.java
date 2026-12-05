package app.lunatv.player.ui;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.View;
import android.widget.ImageView;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Cancellable, debounced, memory-only artwork loader. No provider headers, cookies or redirects. */
final class ProgrammeArtwork {
    private static final OkHttpClient HTTP=new OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false).connectTimeout(5,TimeUnit.SECONDS)
        .readTimeout(8,TimeUnit.SECONDS).callTimeout(12,TimeUnit.SECONDS).build();
    private static final ExecutorService WORKER=Executors.newFixedThreadPool(2);
    private static final LruCache<String,Bitmap> CACHE=new LruCache<String,Bitmap>(8*1024*1024){
        @Override protected int sizeOf(String key,Bitmap bitmap){return bitmap.getAllocationByteCount();}
    };
    private final Handler main=new Handler(Looper.getMainLooper());
    private final java.util.function.Consumer<Bitmap> sink;
    private final int maxEdge;
    private final java.util.function.Function<String,String> resolver;
    private Runnable pending;
    private Future<?> task;
    private final Object requestLock=new Object();
    private volatile Call call;
    private String current;
    private volatile long ticket;
    ProgrammeArtwork(ImageView view){this(bitmap->{view.setImageBitmap(bitmap);view.setVisibility(bitmap==null?View.GONE:View.VISIBLE);},ArtworkPolicy.MAX_EDGE);}
    ProgrammeArtwork(java.util.function.Consumer<Bitmap> sink,int maxEdge){this(sink,maxEdge,value->value);}
    ProgrammeArtwork(java.util.function.Consumer<Bitmap> sink,int maxEdge,java.util.function.Function<String,String> resolver){this.sink=sink;this.maxEdge=maxEdge;this.resolver=resolver;}
    void clear(){
        synchronized(requestLock){ticket++;if(call!=null){call.cancel();call=null;}}current=null;
        if(pending!=null){main.removeCallbacks(pending);pending=null;}
        if(task!=null){task.cancel(true);task=null;}
        sink.accept(null);
    }
    void show(String value){
        HttpUrl url=ArtworkPolicy.url(value);
        String input=url!=null?url.toString():app.lunatv.player.data.ChannelLogoRef.parse(value)!=null?value:null;
        String key=input==null?null:cacheKey(maxEdge+":"+input);
        if(key==null){clear();return;}
        if(key.equals(current))return;
        clear();current=key;long id=ticket;
        Bitmap cached=CACHE.get(key);
        if(cached!=null){display(cached);return;}
        pending=()->{
            pending=null;
            task=WORKER.submit(()->{
                Bitmap bitmap=null;
                try{
                    HttpUrl resolved=ArtworkPolicy.url(resolver.apply(input));
                    if(id!=ticket||Thread.currentThread().isInterrupted())return;
                    if(resolved!=null){
                        Call request=HTTP.newCall(new Request.Builder().url(resolved).header("Accept","image/*").build());
                        synchronized(requestLock){if(id!=ticket||Thread.currentThread().isInterrupted()){request.cancel();return;}call=request;}
                        bitmap=read(request,maxEdge);if(request.isCanceled())return;
                    }
                }catch(IOException|RuntimeException ignored){}
                if(id!=ticket||Thread.currentThread().isInterrupted())return;
                if(bitmap!=null)CACHE.put(key,bitmap);
                Bitmap result=bitmap;
                main.post(()->{
                    if(id!=ticket||!key.equals(current))return;
                    call=null;task=null;
                    if(result!=null)display(result);else current=null;
                });
            });
        };
        main.postDelayed(pending,180);
    }
    private void display(Bitmap image){sink.accept(image);}
    private static String cacheKey(String value){
        try{
            byte[] hash=MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return android.util.Base64.encodeToString(hash,android.util.Base64.NO_WRAP);
        }catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException("Missing digest");}
    }
    private static Bitmap read(Call call,int maxEdge)throws IOException{
        try(Response response=call.execute()){
            ResponseBody body=response.body();
            if(response.code()!=200||body==null||body.contentLength()>ArtworkPolicy.MAX_BYTES)return null;
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            try(InputStream input=body.byteStream()){
                byte[] chunk=new byte[8192];int count;
                while((count=input.read(chunk))!=-1){
                    if(call.isCanceled()||Thread.currentThread().isInterrupted()||count>ArtworkPolicy.MAX_BYTES-bytes.size())return null;
                    bytes.write(chunk,0,count);
                }
            }
            byte[] encoded=bytes.toByteArray();
            BitmapFactory.Options options=new BitmapFactory.Options();options.inJustDecodeBounds=true;
            BitmapFactory.decodeByteArray(encoded,0,encoded.length,options);
            int sample=ArtworkPolicy.sample(options.outWidth,options.outHeight,maxEdge);
            if(sample==0||call.isCanceled())return null;
            options.inJustDecodeBounds=false;options.inSampleSize=sample;options.inPreferredConfig=Bitmap.Config.ARGB_8888;
            Bitmap result=BitmapFactory.decodeByteArray(encoded,0,encoded.length,options);
            if(result!=null&&(result.getWidth()>maxEdge||result.getHeight()>maxEdge)){result.recycle();return null;}
            return result;
        }
    }
}
