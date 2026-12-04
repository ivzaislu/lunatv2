package app.lunatv.player.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.KeyEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.TextView;
import app.lunatv.player.R;
import app.lunatv.player.model.EpgProgramme;
import java.text.DateFormat;
import java.util.Date;

/** Shared, scrollable source-derived programme information for both guide layouts. */
public final class ProgrammeDetailsView extends ScrollView {
    private final LinearLayout body;
    private final TextView heading,name,channel,time,category,description;
    private final ImageView image;
    private final ProgrammeArtwork artwork;
    private boolean artworkEnabled=true,artworkActive;
    private EpgProgramme programme;
    private String channelName="";
    private final DateFormat date,clock;
    public ProgrammeDetailsView(Context context){
        super(context);
        date=DateFormat.getDateInstance(DateFormat.MEDIUM,context.getResources().getConfiguration().getLocales().get(0));
        clock=android.text.format.DateFormat.getTimeFormat(context);
        setFillViewport(true);setBackgroundColor(context.getColor(R.color.panel));
        body=new LinearLayout(context);body.setOrientation(LinearLayout.VERTICAL);body.setPadding(dp(12),dp(10),dp(12),dp(12));
        addView(body,new LayoutParams(-1,-2));
        heading=add(18,R.color.text_secondary,true);heading.setText(R.string.guide_details);
        image=new ImageView(context);image.setScaleType(ImageView.ScaleType.FIT_CENTER);image.setVisibility(View.GONE);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        body.addView(image,new LinearLayout.LayoutParams(-1,dp(110)));artwork=new ProgrammeArtwork(image);
        name=add(20,R.color.text_primary,true);
        channel=add(15,R.color.accent,false);time=add(15,R.color.text_secondary,false);
        category=add(15,R.color.text_secondary,false);description=add(16,R.color.text_primary,false);
        show("",null,true);
    }
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private TextView add(int size,int color,boolean bold){
        TextView v=new TextView(getContext());v.setTextSize(size);v.setTextColor(getContext().getColor(color));
        v.setTypeface(Typeface.DEFAULT,bold?Typeface.BOLD:Typeface.NORMAL);v.setPadding(0,dp(4),0,dp(5));
        body.addView(v,new LinearLayout.LayoutParams(-1,-2));return v;
    }
    public void show(String nameOfChannel,EpgProgramme p,boolean loaded){show(nameOfChannel,p,loaded,false);}
    public void show(String nameOfChannel,EpgProgramme p,boolean loaded,boolean failed){
        boolean changed=!channelName.equals(nameOfChannel)||!DrawerGuideState.same(programme,p);
        channelName=nameOfChannel;programme=p;
        channel.setText(nameOfChannel);
        name.setText(p==null?getContext().getString(failed?R.string.epg_failed:loaded?R.string.guide_no_data:R.string.loading):p.title);
        time.setVisibility(p==null?View.GONE:View.VISIBLE);
        category.setVisibility(p!=null&&!p.category.isEmpty()?View.VISIBLE:View.GONE);
        description.setVisibility(p==null?View.GONE:View.VISIBLE);
        if(p!=null){
            time.setText(date.format(new Date(p.startMillis))+"\n"+clock.format(new Date(p.startMillis))+" – "+clock.format(new Date(p.endMillis))
                +" · "+getContext().getString(R.string.guide_duration,Math.max(1,(p.endMillis-p.startMillis)/60000L)));
            category.setText(p.category);
            description.setText(p.description.isEmpty()?getContext().getString(R.string.guide_no_description):p.description);
        }
        if(changed)scrollTo(0,0);updateArtwork();
    }
    public void setDensity(GuideDensity value){
        heading.setTextSize(value.scaled(18));name.setTextSize(value.scaled(20));
        channel.setTextSize(value.scaled(15));time.setTextSize(value.scaled(15));category.setTextSize(value.scaled(15));description.setTextSize(value.scaled(16));
        LinearLayout.LayoutParams lp=(LinearLayout.LayoutParams)image.getLayoutParams();lp.height=dp(value.scaled(110));image.setLayoutParams(lp);
    }
    public void setArtworkEnabled(boolean value){artworkEnabled=value;updateArtwork();}
    public void setArtworkActive(boolean value){artworkActive=value;updateArtwork();}
    private void updateArtwork(){if(artworkEnabled&&artworkActive&&programme!=null)artwork.show(programme.icon);else artwork.clear();}
    @Override protected void onDetachedFromWindow(){artwork.clear();super.onDetachedFromWindow();}
    @Override protected void onAttachedToWindow(){super.onAttachedToWindow();updateArtwork();}
    public EpgProgramme programme(){return programme;}
    public String fullText(){
        if(programme==null)return name.getText().toString();
        return channelName+"\n"+time.getText()+(programme.category.isEmpty()?"":"\n"+programme.category)+"\n\n"+description.getText();
    }
    /** Main guide: explicit remote focus and return, without affecting drawer navigation. */
    public void setGuideActions(Runnable back,Runnable action){
        setFocusable(true);setFocusableInTouchMode(true);setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
        GradientDrawable outline=new GradientDrawable();outline.setColor(Color.TRANSPARENT);
        outline.setStroke(dp(2),getContext().getColor(R.color.accent));
        StateListDrawable foreground=new StateListDrawable();
        foreground.addState(new int[]{android.R.attr.state_focused},outline);
        foreground.addState(new int[]{},new ColorDrawable(Color.TRANSPARENT));
        setForeground(foreground);
        setOnKeyListener((v,key,event)->{
            switch(key){
                case KeyEvent.KEYCODE_DPAD_UP:case KeyEvent.KEYCODE_DPAD_DOWN:
                    if(event.getAction()==KeyEvent.ACTION_DOWN)scrollByStep(key==KeyEvent.KEYCODE_DPAD_UP?-1:1);
                    return true;
                case KeyEvent.KEYCODE_DPAD_LEFT:
                    if(event.getAction()==KeyEvent.ACTION_DOWN&&event.getRepeatCount()==0)back.run();
                    return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT:return true;
                case KeyEvent.KEYCODE_DPAD_CENTER:case KeyEvent.KEYCODE_ENTER:case KeyEvent.KEYCODE_INFO:
                    if(event.getAction()==KeyEvent.ACTION_DOWN&&event.getRepeatCount()==0)action.run();
                    return true;
                default:return false;
            }
        });
    }
    public void scrollByStep(int direction){smoothScrollBy(0,direction*Math.max(dp(40),getHeight()*2/3));}
}
