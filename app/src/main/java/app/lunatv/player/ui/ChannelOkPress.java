package app.lunatv.player.ui;

import android.view.KeyEvent;
import android.view.ViewConfiguration;

/** One physical channel OK press. Short acts on release; long acts once on repeat or release. */
public final class ChannelOkPress {
    private int key;
    private long downTime;
    private Runnable shortAction,longAction;
    public static boolean isOk(int key){return key==KeyEvent.KEYCODE_DPAD_CENTER||key==KeyEvent.KEYCODE_ENTER;}
    public void begin(KeyEvent event,Runnable shortAction,Runnable longAction){
        cancel();
        if(event.getAction()!=KeyEvent.ACTION_DOWN||event.getRepeatCount()!=0||event.isCanceled()||!isOk(event.getKeyCode()))return;
        key=event.getKeyCode();downTime=event.getDownTime();this.shortAction=shortAction;this.longAction=longAction;
    }
    private boolean matches(KeyEvent event){return shortAction!=null&&key==event.getKeyCode()&&downTime==event.getDownTime();}
    private boolean held(KeyEvent event){return event.isLongPress()||event.getEventTime()-downTime>=ViewConfiguration.getLongPressTimeout();}
    public void repeat(KeyEvent event){
        if(!matches(event))return;
        if(event.isCanceled()){cancel();return;}
        if(event.getAction()==KeyEvent.ACTION_DOWN&&event.getRepeatCount()>0&&held(event))run(true);
    }
    public void release(KeyEvent event){
        if(!matches(event)||event.getAction()!=KeyEvent.ACTION_UP)return;
        if(event.isCanceled())cancel();else run(held(event));
    }
    private void run(boolean held){Runnable action=held?longAction:shortAction;cancel();if(action!=null)action.run();}
    public void cancel(){shortAction=null;longAction=null;}
}
