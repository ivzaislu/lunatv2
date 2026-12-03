package app.lunatv.player.model;
public final class MediaEntry {
    public enum Kind { MOVIE, SERIES, EPISODE }
    public final Kind kind;
    public final String id,name,categoryId,poster,plot,extension,url,seriesId;
    public final int season,episode;
    public MediaEntry(Kind kind,String id,String name,String categoryId,String poster,String plot,
                      String extension,String url,String seriesId,int season,int episode) {
        this.kind=kind;this.id=id;this.name=name;this.categoryId=categoryId;this.poster=poster;
        this.plot=plot;this.extension=extension;this.url=url;this.seriesId=seriesId;
        this.season=season;this.episode=episode;
    }
}
