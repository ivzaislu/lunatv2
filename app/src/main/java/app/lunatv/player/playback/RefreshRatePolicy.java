package app.lunatv.player.playback;

import java.util.List;

/** Selects a display mode with an integral refresh/content cadence, at unchanged resolution. */
public final class RefreshRatePolicy {
    private RefreshRatePolicy(){}
    public static final class Mode {
        public final int id,width,height;
        public final float hz;
        public Mode(int id,int width,int height,float hz){
            this.id=id;this.width=width;this.height=height;this.hz=hz;
        }
    }
    public static boolean validFps(float fps){return Float.isFinite(fps)&&fps>=15f&&fps<=120f;}
    private static double error(float fps,float hz){
        if(!validFps(fps)||!Float.isFinite(hz)||hz<=0)return Double.POSITIVE_INFINITY;
        int multiple=Math.round(hz/fps);
        if(multiple<1||multiple>8)return Double.POSITIVE_INFINITY;
        double target=(double)fps*multiple;
        double difference=Math.abs(hz-target);
        // Keep fractional NTSC rates distinct from integer rates; allow small metadata rounding.
        return difference<=Math.max(0.018,target*0.00055)?difference:Double.POSITIVE_INFINITY;
    }
    public static Mode choose(float fps,Mode current,List<Mode> supported){
        if(!validFps(fps)||current==null)return null;
        if(Double.isFinite(error(fps,current.hz)))return current;
        Mode best=null;double bestError=Double.POSITIVE_INFINITY;
        for(Mode mode:supported){
            if(mode==null||mode.width!=current.width||mode.height!=current.height)continue;
            double e=error(fps,mode.hz);
            if(!Double.isFinite(e))continue;
            // Prefer at least 48 Hz where a clean multiple exists, then precise and lower rates.
            if(best==null||
                (mode.hz>=48&&best.hz<48)||
                ((mode.hz>=48)==(best.hz>=48)&&(e<bestError-0.005||
                    (Math.abs(e-bestError)<=0.005&&mode.hz<best.hz)))){
                best=mode;bestError=e;
            }
        }
        return best;
    }
}
