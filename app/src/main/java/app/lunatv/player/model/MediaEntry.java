package app.lunatv.player.model;
public final class MediaEntry {
    public enum Kind { MOVIE, SERIES, EPISODE }
    public final Kind kind;
    public final String id,name,categoryId,poster,plot,extension,url,seriesId;
    public final int season,episode;
    public final String command;
    public final java.util.Map<String,String> headers,metadata;
    public MediaEntry(Kind kind,String id,String name,String categoryId,String poster,String plot,
                      String extension,String url,String seriesId,int season,int episode) {
        this(kind,id,name,categoryId,poster,plot,extension,url,seriesId,season,episode,"",java.util.Collections.emptyMap());
    }
    public MediaEntry(Kind kind,String id,String name,String categoryId,String poster,String plot,
                      String extension,String url,String seriesId,int season,int episode,String command,java.util.Map<String,String> headers){
        this(kind,id,name,categoryId,poster,plot,extension,url,seriesId,season,episode,command,headers,java.util.Collections.emptyMap());
    }
    public MediaEntry(Kind kind,String id,String name,String categoryId,String poster,String plot,String extension,String url,String seriesId,int season,int episode,String command,java.util.Map<String,String> headers,java.util.Map<String,String> metadata){
        this.metadata=java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(metadata));
        this.command=command;this.headers=java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(headers));
        this.kind=kind;this.id=id;this.name=name;this.categoryId=categoryId;this.poster=poster;
        this.plot=plot;this.extension=extension;this.url=url;this.seriesId=seriesId;
        this.season=season;this.episode=episode;
    }
}
