package app.lunatv.player.data;

import app.lunatv.player.model.EpgSource;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.TimeUnit;

/** Download a bounded feed into app-private temporary storage before starting a DB transaction. */
public final class EpgClient {
    private static final long MAX_DOWNLOAD=128L*1024*1024;
    private final OkHttpClient client;
    private final long limit;
    public EpgClient(){
        this(new OkHttpClient.Builder().connectTimeout(15,TimeUnit.SECONDS).readTimeout(45,TimeUnit.SECONDS)
            .callTimeout(5,TimeUnit.MINUTES).build(),MAX_DOWNLOAD);
    }
    EpgClient(OkHttpClient client,long limit){
        if(limit<1||limit>MAX_DOWNLOAD)throw new IllegalArgumentException("Invalid download limit");
        this.client=client.newBuilder().followRedirects(false).followSslRedirects(false)
            .cookieJar(okhttp3.CookieJar.NO_COOKIES).build();this.limit=limit;
    }
    /** Caller owns target file and must delete it after use. */
    public void download(EpgSource source,File target)throws SourceException{
        if(source==null||target==null)throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        HttpUrl url=HttpUrl.parse(source.endpoint);
        if(url==null||!url.username().isEmpty()||!url.password().isEmpty())throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        final boolean originalHasQuery=url.encodedQuery()!=null;
        String tag=Integer.toHexString(source.id.hashCode());
        for(int hops=0;hops<=5;hops++){
            if(Thread.currentThread().isInterrupted())throw new SourceException(SourceException.Kind.CANCELLED);
            android.util.Log.i("LunaEPG","feed="+tag+" stage=http request hop="+hops+" scheme="+url.scheme());
            Request request=new Request.Builder().url(url).header("User-Agent","LunaTV").build();
            try(Response response=client.newCall(request).execute()){
                int code=response.code();
                if(code==301||code==302||code==303||code==307||code==308){
                    String location=response.header("Location");HttpUrl next=location==null?null:url.resolve(location);
                    boolean allowed=next!=null&&hops<5&&EpgCompatibility.redirectAllowed(url.scheme(),url.host(),url.port(),originalHasQuery,url.encodedQuery()!=null,
                        next.scheme(),next.host(),next.port(),!next.username().isEmpty()||!next.password().isEmpty());
                    android.util.Log.i("LunaEPG","feed="+tag+" stage=redirect http="+code+" hop="+hops+" allowed="+allowed+
                        " sameHost="+(next!=null&&url.host().equals(next.host()))+" targetScheme="+(next==null?"unknown":next.scheme()));
                    if(!allowed)throw new SourceException(SourceException.Kind.REDIRECT,code);
                    url=next;continue;
                }
                android.util.Log.i("LunaEPG","feed="+tag+" stage=http response="+code);
                if(code==401||code==403)throw new SourceException(SourceException.Kind.AUTHENTICATION,code);
                ResponseBody body=response.body();
                if(code!=200||body==null)throw new SourceException(SourceException.Kind.HTTP,code);
                if(body.contentLength()>limit)throw new SourceException(SourceException.Kind.TOO_LARGE);
                try(InputStream input=new LimitedInput(body.byteStream(),limit)){
                    FileOutputStream output;
                    try{output=new FileOutputStream(target);}catch(IOException ex){throw new SourceException(SourceException.Kind.LOCAL_STORAGE);}
                    try(FileOutputStream file=output){
                        byte[] buffer=new byte[32768];int n;long count=0;
                        while((n=input.read(buffer))!=-1){
                            try{file.write(buffer,0,n);}catch(IOException ex){throw new SourceException(SourceException.Kind.LOCAL_STORAGE);}
                            count+=n;
                        }
                        if(count==0)throw new SourceException(SourceException.Kind.INVALID_RESPONSE);
                        try{file.flush();}catch(IOException ex){throw new SourceException(SourceException.Kind.LOCAL_STORAGE);}
                        android.util.Log.i("LunaEPG","feed="+tag+" stage=downloaded bytes="+count);
                    }
                }
                return;
            }catch(SourceException failure){throw failure;}
            catch(IOException network){
                android.util.Log.w("LunaEPG","feed="+tag+" stage=http errorClass="+network.getClass().getSimpleName());
                throw new SourceException(Thread.currentThread().isInterrupted()?SourceException.Kind.CANCELLED:SourceException.Kind.NETWORK);
            }
            catch(RuntimeException invalid){
                android.util.Log.w("LunaEPG","feed="+tag+" stage=http errorClass="+invalid.getClass().getSimpleName());
                throw new SourceException(SourceException.Kind.INVALID_RESPONSE);
            }
        }
        throw new SourceException(SourceException.Kind.REDIRECT);
    }
}
