package app.lunatv.player.playback;

/** Requires three consecutive compatible FPS samples before requesting a display change. */
public final class FrameRateStability {
    private float candidate=-1;
    private int count,unknownCount;
    public void reset(){candidate=-1;count=0;unknownCount=0;}
    public float sample(float fps){
        if(!RefreshRatePolicy.validFps(fps)){
            candidate=-1;count=0;unknownCount++;
            return -1;
        }
        unknownCount=0;
        // A 0.01 fps threshold separates 23.976 from 24 and 29.97 from 30.
        if(Math.abs(candidate-fps)>0.01f){candidate=fps;count=1;}
        else if(count<3)count++;
        return count>=3?candidate:-1;
    }
    public boolean missingForLong(){return unknownCount>=8;}
}
