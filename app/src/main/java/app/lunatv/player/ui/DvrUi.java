package app.lunatv.player.ui;
import android.app.Activity;
import android.content.*;
import android.content.res.Configuration;
import android.graphics.drawable.*;
import android.widget.*;
import app.lunatv.player.R;
import app.lunatv.player.data.*;
import app.lunatv.player.model.DvrJob;
import java.text.DateFormat;
import java.util.*;
final class DvrUi {
    static Context localized(Context base){Locale locale=new AppearanceSettings(base.getSharedPreferences("appearance",0)).language().locale();if(locale==null)return base;Configuration c=new Configuration(base.getResources().getConfiguration());c.setLocale(locale);c.setLayoutDirection(locale);return base.createConfigurationContext(c);}
    static int dp(Activity a,int value){return Math.round(value*a.getResources().getDisplayMetrics().density);}
    static LinearLayout root(Activity a){LinearLayout root=new LinearLayout(a);root.setOrientation(1);root.setPadding(dp(a,20),dp(a,12),dp(a,20),dp(a,12));root.setBackgroundColor(a.getColor(R.color.background));return root;}
    static TextView label(Activity a,LinearLayout root){TextView v=new TextView(a);v.setTextColor(a.getColor(R.color.text_primary));v.setTextSize(18);root.addView(v);return v;}
    static Button button(Activity a,LinearLayout bar,int text,Runnable action){
        Button b=new Button(a);b.setText(text);b.setAllCaps(false);b.setTextSize(15);b.setMaxLines(2);b.setMinWidth(0);b.setTextColor(a.getColor(R.color.text_primary));
        StateListDrawable background=new StateListDrawable();for(boolean focus:new boolean[]{true,false}){GradientDrawable d=new GradientDrawable();d.setColor(focus?0xFF007D75:a.getColor(R.color.card));d.setStroke(dp(a,2),a.getColor(focus?R.color.accent:R.color.card));d.setCornerRadius(dp(a,6));background.addState(focus?new int[]{android.R.attr.state_focused}:new int[]{},d);}b.setBackground(background);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(a,56),1);lp.setMargins(dp(a,4),dp(a,4),dp(a,4),dp(a,4));bar.addView(b,lp);b.setOnClickListener(v->action.run());return b;
    }
    static int state(DvrJob.State state){switch(state){case SCHEDULED:return R.string.dvr_scheduled;case RECORDING:return R.string.dvr_recording;case COMPLETED:return R.string.dvr_completed;case CANCELLED:return R.string.dvr_cancelled;case FAILED:return R.string.dvr_failed;case MISSED:return R.string.dvr_missed;default:return R.string.dvr_interrupted;}}
    static int reason(DvrJob.Reason reason){switch(reason){case NONE:return R.string.dvr_reason_none;case USER:return R.string.dvr_reason_user;case DISABLED:return R.string.dvr_reason_disabled;case SOURCE_UNAVAILABLE:return R.string.dvr_reason_source;case SOURCE_CHANGED:return R.string.dvr_reason_changed;case WINDOW_EXPIRED:case TOO_LATE:return R.string.dvr_reason_late;case PROCESS_RESTART:return R.string.dvr_reason_restart;case NETWORK:return R.string.dvr_reason_network;case STORAGE:return R.string.dvr_reason_storage;case UNSUPPORTED:return R.string.dvr_reason_format;case SYSTEM_RESTRICTED:return R.string.dvr_reason_system;default:return R.string.dvr_reason_incomplete;}}
    static String details(Activity a,DvrJob job){DateFormat date=DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT,a.getResources().getConfiguration().getLocales().get(0));return job.title+"\n"+job.channelName+" · "+a.getString(state(job.state))+"\n"+date.format(new Date(job.captureStartMs))+" — "+date.format(new Date(job.captureEndMs))+"\n"+String.format(a.getResources().getConfiguration().getLocales().get(0),"%.1f MiB",job.bytesWritten/1048576d)+" · "+a.getString(reason(job.reason));}
    static void toast(Activity a,int text){Toast.makeText(a,text,Toast.LENGTH_LONG).show();}
}
