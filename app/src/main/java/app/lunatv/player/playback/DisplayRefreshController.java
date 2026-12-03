package app.lunatv.player.playback;

import android.app.Activity;
import android.view.Display;
import android.view.Window;
import android.view.WindowManager;
import java.util.ArrayList;
import java.util.List;

/** Main-thread-only AFR session. Requests supported same-resolution display modes. */
public final class DisplayRefreshController {
    private final Activity activity;
    private final FrameRateStability stability=new FrameRateStability();
    private boolean active;
    private int baselineMode,requestedMode;
    private float requestedHz=-1;
    public DisplayRefreshController(Activity activity){this.activity=activity;}
    public void setActive(boolean enabled){
        if(active==enabled)return;
        if(!enabled){restore();active=false;stability.reset();return;}
        Window w=activity.getWindow();
        baselineMode=w.getAttributes().preferredDisplayModeId;
        requestedMode=baselineMode;requestedHz=-1;stability.reset();active=true;
    }
    public void newSource(){stability.reset();}
    public void idle(){if(active){restore();stability.reset();}}
    public void sample(float fps){
        if(!active)return;
        float stable=stability.sample(fps);
        if(stability.missingForLong()){restore();return;}
        if(stable<=0)return;
        Display display=activity.getWindowManager().getDefaultDisplay();
        if(display==null)return;
        Display.Mode current=display.getMode();
        if(current==null)return;
        List<RefreshRatePolicy.Mode> modes=new ArrayList<>();
        for(Display.Mode mode:display.getSupportedModes())modes.add(convert(mode));
        RefreshRatePolicy.Mode target=RefreshRatePolicy.choose(stable,convert(current),modes);
        if(target==null){restore();return;}
        if(target.id==requestedMode&&requestedHz>0)return;
        if(request(target.id)){requestedMode=target.id;requestedHz=target.hz;}
    }
    private static RefreshRatePolicy.Mode convert(Display.Mode mode){
        return new RefreshRatePolicy.Mode(mode.getModeId(),mode.getPhysicalWidth(),
            mode.getPhysicalHeight(),mode.getRefreshRate());
    }
    private boolean request(int id){
        try{
            Window w=activity.getWindow();WindowManager.LayoutParams params=w.getAttributes();
            if(params.preferredDisplayModeId!=id){params.preferredDisplayModeId=id;w.setAttributes(params);}
            return true;
        }catch(RuntimeException unsupported){return false;}
    }
    private void restore(){
        if(!active)return;
        if(requestedMode!=baselineMode&&request(baselineMode))requestedMode=baselineMode;
        requestedHz=-1;
    }
    public float requestedHz(){return requestedHz;}
    public float actualHz(){
        Display display=activity.getWindowManager().getDefaultDisplay();
        return display==null?-1:display.getRefreshRate();
    }
}
