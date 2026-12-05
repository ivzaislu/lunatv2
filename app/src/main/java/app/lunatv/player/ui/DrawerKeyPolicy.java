package app.lunatv.player.ui;

import android.view.KeyEvent;

/** Only player shortcuts belong to the modal drawer; leave other keys to Android. */
final class DrawerKeyPolicy {
    private DrawerKeyPolicy(){}
    static boolean blocksPlayerShortcut(int key){
        switch(key){
            case KeyEvent.KEYCODE_CHANNEL_UP:case KeyEvent.KEYCODE_CHANNEL_DOWN:
            case KeyEvent.KEYCODE_INFO:
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:case KeyEvent.KEYCODE_MEDIA_PLAY:case KeyEvent.KEYCODE_MEDIA_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_STOP:case KeyEvent.KEYCODE_MEDIA_NEXT:case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
            case KeyEvent.KEYCODE_MEDIA_REWIND:case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
            case KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD:case KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD:
            case KeyEvent.KEYCODE_MEDIA_STEP_FORWARD:case KeyEvent.KEYCODE_MEDIA_STEP_BACKWARD:return true;
            default:return false;
        }
    }
}
