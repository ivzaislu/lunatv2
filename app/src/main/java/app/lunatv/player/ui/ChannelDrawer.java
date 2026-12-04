package app.lunatv.player.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import app.lunatv.player.R;
import app.lunatv.player.model.Channel;
import app.lunatv.player.model.StoredChannel;
import java.util.Collections;
import java.util.List;

/** Native left overlay. Virtualized ListView; only visible rows have View instances. */
public final class ChannelDrawer {
    public interface Listener {void selected(StoredChannel row);void closed();}
    private final Context context;
    private final ViewGroup content;
    private final FrameLayout host,overlay;
    private final LinearLayout panel;
    private final TextView heading,subtitle;
    private final ListView list;
    private final ChannelNavigation navigation;
    private final ChannelDrawerState state;
    private final Listener listener;
    private List<ChannelNavigation.Group> groups=Collections.emptyList();
    private List<StoredChannel> channels=Collections.emptyList();
    private View oldFocus;
    private int oldFocusMode,oldAccessibility;
    private boolean open,rendering;
    private final int width;
    public ChannelDrawer(Context context,FrameLayout host,ViewGroup content,ChannelNavigation navigation,Listener listener){
        this.context=context;this.host=host;this.content=content;this.navigation=navigation;this.listener=listener;
        state=new ChannelDrawerState(navigation);
        overlay=new FrameLayout(context);overlay.setBackgroundColor(0x33000000);
        overlay.setVisibility(View.GONE);overlay.setClickable(true);overlay.setOnClickListener(v->close());
        host.addView(overlay,new FrameLayout.LayoutParams(-1,-1));
        panel=new LinearLayout(context);panel.setOrientation(LinearLayout.VERTICAL);panel.setClickable(true);
        panel.setBackgroundColor(color(R.color.panel));panel.setPadding(dp(12),dp(18),dp(12),dp(12));
        width=Math.min(dp(420),Math.max(dp(240),Math.round(context.getResources().getDisplayMetrics().widthPixels*.38f)));
        overlay.addView(panel,new FrameLayout.LayoutParams(width,-1,Gravity.LEFT|Gravity.TOP));
        heading=text(context.getString(R.string.drawer_channels),24,color(R.color.text_primary));heading.setTypeface(Typeface.DEFAULT_BOLD);panel.addView(heading);
        subtitle=text("",15,color(R.color.accent));subtitle.setSingleLine(true);subtitle.setEllipsize(android.text.TextUtils.TruncateAt.END);panel.addView(subtitle);
        list=new ListView(context);list.setDivider(null);list.setFocusable(true);list.setItemsCanFocus(false);
        list.setSelector(selector());list.setDrawSelectorOnTop(true);
        panel.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        TextView hint=text(context.getString(R.string.drawer_hint),13,color(R.color.text_secondary));panel.addView(hint);
        list.setOnItemClickListener((parent,v,pos,id)->activate(pos));
        list.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onItemSelected(AdapterView<?> parent,View view,int pos,long id){
                if(open&&!rendering&&!state.showingGroups())state.remember(pos);
            }
            public void onNothingSelected(AdapterView<?> parent){}
        });
    }
    private int dp(int n){return Math.round(n*context.getResources().getDisplayMetrics().density);}
    private int color(int res){return context.getColor(res);}
    private TextView text(String value,int sp,int tint){
        TextView v=new TextView(context);v.setText(value);v.setTextSize(sp);v.setTextColor(tint);v.setPadding(dp(10),dp(7),dp(10),dp(7));return v;
    }
    private GradientDrawable border(int fill,int outline){
        GradientDrawable d=new GradientDrawable();d.setColor(fill);d.setCornerRadius(dp(5));d.setStroke(dp(2),outline);return d;
    }
    private StateListDrawable selector(){
        StateListDrawable d=new StateListDrawable();
        d.addState(new int[]{android.R.attr.state_pressed},border(0x2200B8A9,color(R.color.accent)));
        d.addState(new int[]{android.R.attr.state_focused},border(Color.TRANSPARENT,color(R.color.accent)));
        d.addState(new int[]{android.R.attr.state_selected},border(Color.TRANSPARENT,color(R.color.accent)));
        d.addState(new int[]{},border(Color.TRANSPARENT,Color.TRANSPARENT));return d;
    }
    public boolean isOpen(){return open;}
    public void open(){
        if(open)return;
        state.open();oldFocus=host.findFocus();oldFocusMode=content.getDescendantFocusability();oldAccessibility=content.getImportantForAccessibility();
        if(oldFocus!=null)oldFocus.clearFocus();
        content.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        content.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        open=true;overlay.setVisibility(View.VISIBLE);
        panel.animate().cancel();panel.setTranslationX(-width);panel.animate().translationX(0).setDuration(180).start();
        render();
    }
    public void close(){
        if(!open)return;
        open=false;panel.animate().cancel();panel.setTranslationX(0);overlay.setVisibility(View.GONE);
        content.setDescendantFocusability(oldFocusMode);content.setImportantForAccessibility(oldAccessibility);
        if(oldFocus!=null&&oldFocus.isShown()&&oldFocus.isEnabled())oldFocus.requestFocus();else content.requestFocus();
        oldFocus=null;listener.closed();
    }
    public void refresh(){if(open){state.reconcile();render();}}
    /** The Activity owns key dispatch so no underlying OSD or zap action sees these keys. */
    public boolean handleKey(int key,KeyEvent event){
        if(!open)return false;
        if(key==KeyEvent.KEYCODE_BACK)return false;
        if(key==KeyEvent.KEYCODE_DPAD_UP||key==KeyEvent.KEYCODE_DPAD_DOWN){
            if(event.getAction()==KeyEvent.ACTION_DOWN){
                int count=list.getCount();
                if(count>0){int pos=list.getSelectedItemPosition();int next=Math.max(0,Math.min(count-1,pos<0?0:pos+(key==KeyEvent.KEYCODE_DPAD_UP?-1:1)));list.setSelection(next);if(!state.showingGroups())state.remember(next);}
            }
            return true;
        }
        if(key==KeyEvent.KEYCODE_DPAD_LEFT||key==KeyEvent.KEYCODE_DPAD_RIGHT||key==KeyEvent.KEYCODE_DPAD_CENTER||key==KeyEvent.KEYCODE_ENTER){
            if(event.getAction()==KeyEvent.ACTION_DOWN&&event.getRepeatCount()==0){
                if(key==KeyEvent.KEYCODE_DPAD_LEFT){if(!state.showingGroups()){state.showGroups();render();}}
                else if(key==KeyEvent.KEYCODE_DPAD_RIGHT){if(state.showingGroups())activate(list.getSelectedItemPosition());else close();}
                else activate(list.getSelectedItemPosition());
            }
            return true;
        }
        // Block other player/media shortcuts while the modal drawer owns focus.
        return key!=KeyEvent.KEYCODE_MENU&&key!=KeyEvent.KEYCODE_VOLUME_UP&&key!=KeyEvent.KEYCODE_VOLUME_DOWN&&key!=KeyEvent.KEYCODE_VOLUME_MUTE;
    }
    private void activate(int position){
        if(state.showingGroups()){
            if(position>=0&&position<groups.size()){state.chooseGroup(groups.get(position).id);render();}
            return;
        }
        StoredChannel row=state.choose(position);
        if(row!=null){close();listener.selected(row);}
    }
    private String groupLabel(ChannelNavigation.Group g){
        if(ChannelNavigation.ALL.equals(g.id))return context.getString(R.string.all_channels);
        if(ChannelNavigation.FAVORITES.equals(g.id))return context.getString(R.string.channels_favorites);
        if(ChannelNavigation.HISTORY.equals(g.id))return context.getString(R.string.channels_history);
        if(ChannelNavigation.SEARCH.equals(g.id))return context.getString(R.string.channels_search);
        if(g.entireSource)return g.sourceName;
        return "  "+(g.name.isEmpty()?context.getString(R.string.group_ungrouped):g.name);
    }
    private void render(){
        rendering=true;
        boolean groupPage=state.showingGroups();groups=navigation.groups();channels=state.rows();
        heading.setText(groupPage?R.string.drawer_groups:R.string.drawer_channels);
        String label="";
        for(ChannelNavigation.Group g:groups)if(g.id.equals(state.group())){label=groupLabel(g).trim();break;}
        subtitle.setText(groupPage?context.getString(R.string.drawer_select_group):label+" · "+channels.size());
        list.setAdapter(new BaseAdapter(){
            @Override public int getCount(){return groupPage?groups.size():channels.size();}
            @Override public Object getItem(int i){return groupPage?groups.get(i):channels.get(i);}
            @Override public long getItemId(int i){return i;}
            @Override public View getView(int i,View convert,ViewGroup parent){
                TextView v=convert instanceof TextView?(TextView)convert:text("",18,color(R.color.text_primary));
                v.setMinHeight(dp(48));v.setGravity(Gravity.CENTER_VERTICAL);v.setSingleLine(true);
                v.setEllipsize(android.text.TextUtils.TruncateAt.END);
                boolean active;String title;
                if(groupPage){ChannelNavigation.Group g=groups.get(i);active=g.id.equals(state.group());title=groupLabel(g)+" ("+g.count+")";}
                else{StoredChannel row=channels.get(i);Channel c=row.displayChannel();active=ChannelNavigation.identity(row).equals(ChannelNavigation.identity(navigation.playing()));
                    title=(active?"▶  ":"")+(row.preferences.favorite?"★  ":"")+(c.number.isEmpty()?"":c.number+"  ")+c.name;}
                v.setText(title);v.setTextColor(color(active?R.color.accent:R.color.text_primary));v.setTypeface(active?Typeface.DEFAULT_BOLD:Typeface.DEFAULT);
                v.setBackgroundColor(color(R.color.card));return v;
            }
        });
        int index=groupPage?state.groupIndex():state.focusedIndex();list.requestFocus();
        if(index>=0)list.setSelection(index);
        rendering=false;
    }
}
