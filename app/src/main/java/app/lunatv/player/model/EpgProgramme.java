package app.lunatv.player.model;
public final class EpgProgramme {
    public final String channelId,title,description,category,icon;
    public final long startMillis,endMillis;
    public EpgProgramme(String channelId,long startMillis,long endMillis,String title,String description,String category,String icon){
        this.channelId=channelId;this.startMillis=startMillis;this.endMillis=endMillis;this.title=title;
        this.description=description;this.category=category;this.icon=icon;
    }
}
