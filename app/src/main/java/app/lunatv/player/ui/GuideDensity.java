package app.lunatv.player.ui;

/** UI sizing for the programme guide and player drawer; video scaling is independent. */
public enum GuideDensity {
    COMPACT(42,0.88f),NORMAL(50,1f),LARGE(62,1.15f);
    public final int rowDp;
    public final float textScale;
    GuideDensity(int rowDp,float textScale){this.rowDp=rowDp;this.textScale=textScale;}
    public static GuideDensity decode(String value){
        if(value!=null)for(GuideDensity d:values())if(d.name().equals(value))return d;
        return NORMAL;
    }
    public int scaled(int base){return Math.max(1,Math.round(base*textScale));}
}
