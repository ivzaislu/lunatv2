package app.lunatv.player.playback;

/** Stable persisted OSD options. Essential controls cannot be hidden. */
public final class OsdPreferences {
    private OsdPreferences(){}
    public static final int PREVIOUS=1, NEXT=2, AUDIO=4, SUBTITLES=8, INFO=16;
    public static final int ALL=PREVIOUS|NEXT|AUDIO|SUBTITLES|INFO;
    public static int actions(int mask){return mask&ALL;}
    public static boolean visible(int mask,int bit){return bit==0||(actions(mask)&bit)!=0;}
    public static int timeout(int seconds){
        switch(seconds){case 0:case 3:case 5:case 10:case 15:return seconds;default:return 5;}
    }
    public static int opacity(int percent){
        switch(percent){case 60:case 80:case 95:case 100:return percent;default:return 95;}
    }
    public static int alpha(int percent){return Math.round(opacity(percent)*255f/100);}
}
