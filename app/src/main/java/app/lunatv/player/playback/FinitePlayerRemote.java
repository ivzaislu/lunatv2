package app.lunatv.player.playback;
import android.view.KeyEvent;
import java.util.*;
/** One command per physical media press; unrelated keys remain with Android/native TV focus. */
public final class FinitePlayerRemote {
    public interface Actions {void toggle();void play();void pause();void seekBy(long offsetMs);}
    private final Actions actions;private final Map<Integer,Long> pressed=new HashMap<>();
    public FinitePlayerRemote(Actions actions){this.actions=Objects.requireNonNull(actions);}
    private static boolean media(int key){return key==KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE||key==KeyEvent.KEYCODE_MEDIA_PLAY||key==KeyEvent.KEYCODE_MEDIA_PAUSE||key==KeyEvent.KEYCODE_MEDIA_REWIND||key==KeyEvent.KEYCODE_MEDIA_FAST_FORWARD;}
    public boolean dispatch(KeyEvent event,boolean available){
        int key=event.getKeyCode();if(!media(key))return false;if(!available){clear();return false;}
        long stamp=event.getDownTime();
        if(event.getAction()==KeyEvent.ACTION_UP||event.isCanceled()){if(Objects.equals(pressed.get(key),stamp))pressed.remove(key);return true;}
        if(event.getAction()!=KeyEvent.ACTION_DOWN||event.getRepeatCount()!=0)return true;
        Long previous=pressed.get(key);if(previous!=null&&stamp<=previous)return true;pressed.put(key,stamp);
        switch(key){case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:actions.toggle();break;case KeyEvent.KEYCODE_MEDIA_PLAY:actions.play();break;case KeyEvent.KEYCODE_MEDIA_PAUSE:actions.pause();break;case KeyEvent.KEYCODE_MEDIA_REWIND:actions.seekBy(-30000);break;default:actions.seekBy(30000);}
        return true;
    }
    public void clear(){pressed.clear();}
}
