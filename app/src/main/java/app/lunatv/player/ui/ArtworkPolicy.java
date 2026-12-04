package app.lunatv.player.ui;

import okhttp3.HttpUrl;

/** Provider-supplied raster images only; reject credentials in URL authority. */
final class ArtworkPolicy {
    static final int MAX_BYTES=2*1024*1024,MAX_EDGE=1024,LOGO_EDGE=128,POSTER_EDGE=256,MAX_INPUT_EDGE=16384;
    static final long MAX_INPUT_PIXELS=64L*1024*1024;
    static HttpUrl url(String value){
        if(value==null||value.trim().isEmpty()||value.length()>8192)return null;
        HttpUrl url=HttpUrl.parse(value);
        return url==null||!url.username().isEmpty()||!url.password().isEmpty()?null:url.newBuilder().fragment(null).build();
    }
    static int sample(int width,int height){return sample(width,height,MAX_EDGE);}
    static int sample(int width,int height,int maxEdge){
        if(maxEdge!=MAX_EDGE&&maxEdge!=LOGO_EDGE&&maxEdge!=POSTER_EDGE)throw new IllegalArgumentException("Invalid artwork edge");
        if(width<=0||height<=0||width>MAX_INPUT_EDGE||height>MAX_INPUT_EDGE||
            (long)width*height>MAX_INPUT_PIXELS)return 0;
        int n=1;
        while((Math.max(width,height)+n-1)/n>maxEdge)n*=2;
        return n;
    }
}
