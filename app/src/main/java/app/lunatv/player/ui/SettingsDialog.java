package app.lunatv.player.ui;

import android.app.AlertDialog;
import android.content.DialogInterface;

/** Main-thread one-shot ownership of a dialog and its visible settings page visit. */
final class SettingsDialog {
    private final SettingsPanel panel;
    private AlertDialog current;
    private Object visit;
    private boolean closed;
    SettingsDialog(SettingsPanel panel){this.panel=panel;}
    private void dismiss(){
        AlertDialog old=current;current=null;visit=null;
        if(old!=null)old.dismiss();
    }
    void show(AlertDialog next){
        if(closed||!panel.isOpen())return;
        dismiss();current=next;visit=panel.pageToken();
        next.setOnDismissListener(d->{if(current==d){current=null;visit=null;}});
        next.show();
    }
    boolean take(DialogInterface result){
        if(closed||current==null||current!=result||!current.isShowing()||!panel.isCurrent(visit))return false;
        dismiss();return true;
    }
    void close(){closed=true;dismiss();}
}
