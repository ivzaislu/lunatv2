package app.lunatv.player.ui;

import android.content.Context;
import android.app.AlertDialog;
import android.os.Handler;
import android.os.Looper;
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
import app.lunatv.player.model.EpgProgramme;
import app.lunatv.player.data.EpgCoordinator;
import app.lunatv.player.data.EpgSettings;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.TimeZone;
import java.util.Date;
import java.text.DateFormat;
import app.lunatv.player.model.StoredChannel;
import java.util.Collections;
import java.util.List;

/** Native left overlay. Virtualized ListView; only visible rows have View instances. */
public final class ChannelDrawer {
    public interface Listener {void selected(StoredChannel row);void closed();default boolean programme(StoredChannel row,EpgProgramme programme,String text){return false;} default void context(StoredChannel row){} }
    private final Context context;
    private final ViewGroup content;
    private final FrameLayout host,overlay;
    private final LinearLayout panel,channelColumn,guideColumn;
    private final ListView programmes;
    private final TextView guideDay,guideStatus,channelHint;
    private final ProgrammeDetailsView details;
    private final EpgCoordinator guide;
    private final EpgSettings guideSettings;
    private final DrawerGuideState guideState=new DrawerGuideState(TimeZone.getDefault());
    private final ExecutorService guideWorker=Executors.newSingleThreadExecutor();
    private final Handler main=new Handler(Looper.getMainLooper());
    private Future<?> guideTask;
    private Runnable pendingGuide;
    private boolean guideRendering;
    private int zone; // 0 channels/groups, 1 programmes, 2 details
    private GuideDensity density=GuideDensity.NORMAL;
    private boolean logosEnabled=true;
    private List<String> channelLogos=Collections.emptyList();
    private final VisibleArtwork visibleLogos=new VisibleArtwork(this::updateVisibleLogoViews);
    public void channelArtwork(app.lunatv.player.data.SourceService source){visibleLogos.channelSource(source);}
    private final TextView heading,subtitle;
    private final ListView list;
    private final ChannelNavigation navigation;
    private final ChannelDrawerState state;
    private final Listener listener;
    private final ChannelOkPress channelOk=new ChannelOkPress();
    public void cancelChannelOk(){channelOk.cancel();}
    private List<ChannelNavigation.Group> groups=Collections.emptyList();
    private List<StoredChannel> channels=Collections.emptyList();
    private View oldFocus;
    private int oldFocusMode,oldAccessibility;
    private boolean open,rendering;
    private final int width,channelWidth;
    public ChannelDrawer(Context context,FrameLayout host,ViewGroup content,ChannelNavigation navigation,EpgCoordinator guide,EpgSettings guideSettings,Listener listener){
        this.context=context;this.host=host;this.content=content;this.navigation=navigation;this.listener=listener;this.guide=guide;this.guideSettings=guideSettings;
        state=new ChannelDrawerState(navigation);
        overlay=new FrameLayout(context);overlay.setBackgroundColor(0x33000000);
        overlay.setVisibility(View.GONE);overlay.setClickable(true);overlay.setOnClickListener(v->close());
        host.addView(overlay,new FrameLayout.LayoutParams(-1,-1));
        panel=new LinearLayout(context);panel.setOrientation(LinearLayout.HORIZONTAL);panel.setClickable(true);
        int screen=context.getResources().getDisplayMetrics().widthPixels;
        width=Math.max(1,Math.round(screen*.96f));channelWidth=Math.max(1,Math.round(width*.27f));
        overlay.addView(panel,new FrameLayout.LayoutParams(width,-1,Gravity.LEFT|Gravity.TOP));
        channelColumn=new LinearLayout(context);channelColumn.setOrientation(LinearLayout.VERTICAL);
        channelColumn.setBackgroundColor(color(R.color.panel));channelColumn.setPadding(dp(8),dp(12),dp(8),dp(8));
        panel.addView(channelColumn,new LinearLayout.LayoutParams(channelWidth,-1));
        heading=text(context.getString(R.string.drawer_channels),22,color(R.color.text_primary));heading.setTypeface(Typeface.DEFAULT_BOLD);channelColumn.addView(heading);
        subtitle=text("",15,color(R.color.accent));subtitle.setSingleLine(true);subtitle.setEllipsize(android.text.TextUtils.TruncateAt.END);channelColumn.addView(subtitle);
        list=new ListView(context);list.setDivider(null);list.setFocusable(true);list.setItemsCanFocus(false);
        list.setSelector(selector());list.setDrawSelectorOnTop(true);
        channelColumn.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        channelHint=text(context.getString(R.string.drawer_epg_hint),12,color(R.color.text_secondary));channelColumn.addView(channelHint);
        guideColumn=new LinearLayout(context);guideColumn.setOrientation(LinearLayout.VERTICAL);
        guideColumn.setBackgroundColor(color(R.color.panel));guideColumn.setPadding(dp(8),dp(12),dp(8),dp(8));
        LinearLayout.LayoutParams guideParams=new LinearLayout.LayoutParams(0,-1,55);guideParams.leftMargin=dp(3);panel.addView(guideColumn,guideParams);
        TextView epgHeading=text(context.getString(R.string.epg_title),22,color(R.color.text_primary));epgHeading.setTypeface(Typeface.DEFAULT_BOLD);guideColumn.addView(epgHeading);
        guideDay=text("",15,color(R.color.accent));guideColumn.addView(guideDay);
        guideStatus=text("",14,color(R.color.text_secondary));guideColumn.addView(guideStatus);
        programmes=new ListView(context);programmes.setDivider(null);programmes.setFocusable(true);programmes.setItemsCanFocus(false);
        programmes.setSelector(selector());programmes.setDrawSelectorOnTop(true);
        guideColumn.addView(programmes,new LinearLayout.LayoutParams(-1,0,1));
        guideColumn.addView(text(context.getString(R.string.drawer_programme_hint),12,color(R.color.text_secondary)));
        details=new ProgrammeDetailsView(context);details.setFocusable(true);
        LinearLayout.LayoutParams detailParams=new LinearLayout.LayoutParams(0,-1,45);detailParams.leftMargin=dp(3);panel.addView(details,detailParams);
        programmes.setOnItemClickListener((parent,v,pos,id)->activateProgramme(pos));
        programmes.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onItemSelected(AdapterView<?> parent,View view,int pos,long id){
                if(open&&!guideRendering&&zone==1&&pos==programmes.getSelectedItemPosition())selectProgramme(pos);
            }
            public void onNothingSelected(AdapterView<?> parent){}
        });
        list.setOnScrollListener(new android.widget.AbsListView.OnScrollListener(){
            public void onScrollStateChanged(android.widget.AbsListView view,int state){}
            public void onScroll(android.widget.AbsListView view,int first,int count,int total){updateLogoViewport(first,count);}
        });
        list.setOnItemClickListener((parent,v,pos,id)->activate(pos));
        list.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onItemSelected(AdapterView<?> parent,View view,int pos,long id){
                if(open&&!rendering&&zone==0&&!state.showingGroups()&&pos==list.getSelectedItemPosition()){
                    state.remember(pos);focusGuide(false);
                }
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
        state.open();zone=0;oldFocus=host.findFocus();oldFocusMode=content.getDescendantFocusability();oldAccessibility=content.getImportantForAccessibility();
        if(oldFocus!=null)oldFocus.clearFocus();
        content.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        content.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        open=true;overlay.setVisibility(View.VISIBLE);
        panel.animate().cancel();panel.setTranslationX(-width);panel.animate().translationX(0).setDuration(180).start();
        render();
    }
    public void close(){
        if(!open)return;
        channelOk.cancel();open=false;zone=0;visibleLogos.clear();details.setArtworkActive(false);details.show("",null,true);cancelGuide();guideState.clear();panel.animate().cancel();panel.setTranslationX(0);overlay.setVisibility(View.GONE);
        content.setDescendantFocusability(oldFocusMode);content.setImportantForAccessibility(oldAccessibility);
        if(oldFocus!=null&&oldFocus.isShown()&&oldFocus.isEnabled())oldFocus.requestFocus();else content.requestFocus();
        oldFocus=null;listener.closed();
    }
    public void applyAppearance(GuideDensity value,boolean artwork,boolean logos){
        density=value;logosEnabled=logos;details.setDensity(value);details.setArtworkEnabled(artwork);
        if(!logos)visibleLogos.clear();
        if(open)render();
    }
    public void refresh(){
        if(!open)return;
        // Never leave programme/details focus on a different channel after a catalogue change.
        if(state.reconcile())zone=0;
        render();
    }
    public void refreshGuide(){if(open&&!state.showingGroups())focusGuide(true);}
    public void destroy(){close();cancelGuide();guideWorker.shutdownNow();}
    public void back(){channelOk.cancel();if(zone==2){zone=1;programmes.requestFocus();}else if(zone==1){zone=0;list.requestFocus();}else close();}
    /** The Activity owns key dispatch so no underlying OSD or zap action sees these keys. */
    public boolean handleKey(int key,KeyEvent event){
        if(!open)return false;
        if(event.getAction()==KeyEvent.ACTION_DOWN&&!ChannelOkPress.isOk(key))channelOk.cancel();
        if(key==KeyEvent.KEYCODE_BACK)return false;
        if(ChannelOkPress.isOk(key)&&zone==0&&!state.showingGroups()){
            if(event.getAction()==KeyEvent.ACTION_DOWN){
                if(event.getRepeatCount()==0){
                    channelOk.cancel();int pos=focusedChannelPosition();
                    if(pos>=0&&pos<channels.size()){
                        final StoredChannel target=channels.get(pos);final int index=pos;
                        channelOk.begin(event,()->{if(currentChannel(index,target))activate(index);},()->{if(currentChannel(index,target))listener.context(target);});
                    }
                }else channelOk.repeat(event);
            }else if(event.getAction()==KeyEvent.ACTION_UP)channelOk.release(event);
            return true;
        }
        if(key==KeyEvent.KEYCODE_INFO){
            if(event.getAction()==KeyEvent.ACTION_DOWN&&event.getRepeatCount()==0&&zone==0&&!state.showingGroups()){
                int pos=focusedChannelPosition();
                // Use the rendered row, never choose() (which changes the playback group).
                if(pos>=0&&pos<channels.size())listener.context(channels.get(pos));
            }
            return true;
        }
        if(key==KeyEvent.KEYCODE_DPAD_UP||key==KeyEvent.KEYCODE_DPAD_DOWN){
            if(event.getAction()==KeyEvent.ACTION_DOWN){
                int direction=key==KeyEvent.KEYCODE_DPAD_UP?-1:1;
                if(zone==2)details.scrollByStep(direction);
                else if(zone==1){int pos=move(programmes,direction);if(pos>=0)selectProgramme(pos);}
                else{
                    int pos=move(list,direction);
                    if(pos>=0&&!state.showingGroups()){state.remember(pos);focusGuide(false);}
                }
            }
            return true;
        }
        if(key==KeyEvent.KEYCODE_PAGE_UP||key==KeyEvent.KEYCODE_PAGE_DOWN){
            if(zone==1&&event.getAction()==KeyEvent.ACTION_DOWN&&event.getRepeatCount()==0)stepDay(key==KeyEvent.KEYCODE_PAGE_UP?-1:1);
            return true;
        }
        if(key==KeyEvent.KEYCODE_DPAD_LEFT||key==KeyEvent.KEYCODE_DPAD_RIGHT||key==KeyEvent.KEYCODE_DPAD_CENTER||key==KeyEvent.KEYCODE_ENTER){
            if(event.getAction()==KeyEvent.ACTION_DOWN&&event.getRepeatCount()==0){
                if(key==KeyEvent.KEYCODE_DPAD_LEFT){
                    if(zone==2){zone=1;programmes.requestFocus();}
                    else if(zone==1){zone=0;list.requestFocus();}
                    else if(!state.showingGroups()){state.showGroups();render();}
                }else if(key==KeyEvent.KEYCODE_DPAD_RIGHT){
                    if(zone==0){if(state.showingGroups())activate(list.getSelectedItemPosition());else if(guideState.channel()!=null){zone=1;programmes.requestFocus();}}
                    else if(zone==1){zone=2;details.requestFocus();}
                }else if(zone==0)activate(list.getSelectedItemPosition());
                else if(zone==1)activateProgramme(programmes.getSelectedItemPosition());
                else showFullDetails();
            }
            return true;
        }
        // Block only explicit player shortcuts. System and unrecognized keys stay with Android.
        return DrawerKeyPolicy.blocksPlayerShortcut(key);
    }
    private int focusedChannelPosition(){int pos=list.getSelectedItemPosition();return pos<0?state.focusedIndex():pos;}
    private boolean currentChannel(int index,StoredChannel target){return open&&zone==0&&!state.showingGroups()&&index==focusedChannelPosition()&&index>=0&&index<channels.size()&&channels.get(index)==target;}
    private int move(ListView target,int delta){
        if(target.getCount()==0)return -1;
        int pos=target.getSelectedItemPosition();
        int next=Math.max(0,Math.min(target.getCount()-1,pos<0?0:pos+delta));
        target.setSelection(next);return next;
    }
    private void cancelGuide(){
        if(pendingGuide!=null){main.removeCallbacks(pendingGuide);pendingGuide=null;}
        if(guideTask!=null){guideTask.cancel(true);guideTask=null;}
    }
    private void focusGuide(boolean force){
        int index=state.focusedIndex();StoredChannel row=state.showingGroups()||index<0||index>=channels.size()?null:channels.get(index);
        if(row==null){cancelGuide();guideState.clear();renderGuide();return;}
        DrawerGuideState.Request request=guideState.focus(row,System.currentTimeMillis(),guideSettings.pastDays(),guideSettings.futureDays(),force);
        if(request!=null)requestGuide(request);
    }
    private void stepDay(int delta){
        DrawerGuideState.Request request=guideState.step(delta,System.currentTimeMillis());if(request!=null)requestGuide(request);
    }
    private void requestGuide(DrawerGuideState.Request request){
        cancelGuide();renderGuide();
        pendingGuide=()->{
            pendingGuide=null;
            guideTask=guideWorker.submit(()->{
                List<EpgProgramme> result=null;
                try{result=guide.channelDay(request.row,request.from,request.until);}catch(RuntimeException ignored){}
                if(Thread.currentThread().isInterrupted())return;
                final List<EpgProgramme> loaded=result;
                main.post(()->{if(open&&guideState.accept(request.ticket,loaded,System.currentTimeMillis()))renderGuide();});
            });
        };
        main.postDelayed(pendingGuide,120);
    }
    private int programmeOffset(){return guideState.previous()?1:0;}
    private int programmeCount(){return programmeOffset()+guideState.entries().size()+(guideState.next()?1:0);}
    private EpgProgramme programmeAt(int pos){
        int index=pos-programmeOffset();return index<0||index>=guideState.entries().size()?null:guideState.entries().get(index);
    }
    private void selectProgramme(int pos){
        EpgProgramme p=programmeAt(pos);guideState.select(p);
        details.show(guideState.channel()==null?"":guideState.channel().displayChannel().name,p,!guideState.loading(),guideState.failed());
    }
    private void activateProgramme(int pos){
        if(guideState.channel()==null||guideState.loading()||pos<0||pos>=programmeCount())return;
        if(guideState.previous()&&pos==0){stepDay(-1);return;}
        if(guideState.next()&&pos==programmeCount()-1){stepDay(1);return;}
        EpgProgramme programme=programmeAt(pos);if(programme==null)return;
        long now=System.currentTimeMillis();
        if(programme.startMillis<=now&&now<programme.endMillis){
            StoredChannel row=state.choose(state.focusedIndex());
            if(row!=null){close();listener.selected(row);}
        }else{selectProgramme(pos);showFullDetails();}
    }
    private void showFullDetails(){
        EpgProgramme p=details.programme();if(p==null)return;
        if(!listener.programme(guideState.channel(),p,details.fullText()))new AlertDialog.Builder(context).setTitle(p.title).setMessage(details.fullText()).setPositiveButton(android.R.string.ok,null).show();
    }
    private void renderGuide(){
        guideRendering=true;
        StoredChannel row=guideState.channel();
        guideDay.setText(row==null?"":DateFormat.getDateInstance(DateFormat.MEDIUM,context.getResources().getConfiguration().getLocales().get(0)).format(new Date(guideState.from())));
        guideStatus.setVisibility(View.VISIBLE);
        if(guideState.loading())guideStatus.setText(R.string.loading);
        else if(guideState.failed())guideStatus.setText(R.string.epg_failed);
        else if(guideState.entries().isEmpty())guideStatus.setText(R.string.guide_no_data);
        else guideStatus.setVisibility(View.GONE);
        List<EpgProgramme> entries=guideState.entries();
        boolean previous=guideState.previous(),next=guideState.next();
        DateFormat clock=android.text.format.DateFormat.getTimeFormat(context);
        programmes.setAdapter(new BaseAdapter(){
            public int getCount(){return (previous?1:0)+entries.size()+(next?1:0);}
            public Object getItem(int i){int index=i-(previous?1:0);return index>=0&&index<entries.size()?entries.get(index):null;}
            public long getItemId(int i){return i;}
            public View getView(int i,View convert,ViewGroup parent){
                TextView v=convert instanceof TextView?(TextView)convert:text("",16,color(R.color.text_primary));
                v.setTextSize(density.scaled(16));v.setMinHeight(dp(density.scaled(54)));v.setMaxLines(2);v.setEllipsize(android.text.TextUtils.TruncateAt.END);
                EpgProgramme p=(EpgProgramme)getItem(i);
                long now=System.currentTimeMillis();boolean live=p!=null&&p.startMillis<=now&&now<p.endMillis;
                v.setText(p==null?context.getString(previous&&i==0?R.string.guide_previous_day:R.string.guide_next_day):
                    clock.format(new Date(p.startMillis))+" – "+clock.format(new Date(p.endMillis))+(live?"  ·  "+context.getString(R.string.player_live):"")+"\n"+p.title);
                v.setTextColor(color(live?R.color.accent:R.color.text_primary));v.setBackgroundColor(color(R.color.card));return v;
            }
        });
        int selected=guideState.selectedIndex();
        if(programmes.getCount()>0)programmes.setSelection(selected>=0?selected+programmeOffset():0);
        details.show(row==null?"":row.displayChannel().name,guideState.loading()?null:guideState.selected(),!guideState.loading(),guideState.failed());
        if(zone==1)programmes.requestFocus();else if(zone==2)details.requestFocus();
        guideRendering=false;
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
    private void updateLogoViewport(int first,int count){
        if(open&&logosEnabled&&!state.showingGroups())visibleLogos.update(channelLogos,first,count);else visibleLogos.clear();
    }
    private void bindLogo(TextView view,String url){
        android.graphics.Bitmap bitmap=logosEnabled?visibleLogos.get(url):null;
        android.graphics.drawable.Drawable drawable=null;
        if(bitmap!=null){
            drawable=new android.graphics.drawable.BitmapDrawable(context.getResources(),bitmap);
            int size=dp(density.scaled(28));float factor=Math.min((float)size/bitmap.getWidth(),(float)size/bitmap.getHeight());
            drawable.setBounds(0,0,Math.max(1,Math.round(bitmap.getWidth()*factor)),Math.max(1,Math.round(bitmap.getHeight()*factor)));
        }
        view.setCompoundDrawablePadding(dp(6));view.setCompoundDrawables(drawable,null,null,null);
    }
    private void updateVisibleLogoViews(){
        if(!open||state.showingGroups())return;
        int first=list.getFirstVisiblePosition();
        for(int i=0;i<list.getChildCount();i++){
            View child=list.getChildAt(i);int index=first+i;
            if(child instanceof TextView&&index>=0&&index<channelLogos.size())bindLogo((TextView)child,channelLogos.get(index));
        }
    }
    private void render(){
        channelOk.cancel();rendering=true;
        boolean groupPage=state.showingGroups();groups=navigation.groups();channels=state.rows();
        List<String> urls=new java.util.ArrayList<>();if(!groupPage)for(StoredChannel row:channels)urls.add(row.channel.logo);channelLogos=urls;
        if(groupPage)visibleLogos.clear();
        guideColumn.setVisibility(groupPage?View.GONE:View.VISIBLE);details.setVisibility(groupPage?View.GONE:View.VISIBLE);
        if(groupPage)details.setArtworkActive(false);
        FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)panel.getLayoutParams();lp.width=groupPage?channelWidth:width;panel.setLayoutParams(lp);
        channelHint.setText(groupPage?R.string.drawer_hint:R.string.drawer_epg_hint);
        if(groupPage){zone=0;cancelGuide();guideState.clear();}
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
                v.setTextSize(density.scaled(18));v.setMinHeight(dp(density.scaled(48)));v.setGravity(Gravity.CENTER_VERTICAL);v.setSingleLine(true);
                v.setEllipsize(android.text.TextUtils.TruncateAt.END);
                boolean active;String title;
                if(groupPage){ChannelNavigation.Group g=groups.get(i);active=g.id.equals(state.group());title=groupLabel(g)+" ("+g.count+")";}
                else{StoredChannel row=channels.get(i);Channel c=row.displayChannel();active=ChannelNavigation.identity(row).equals(ChannelNavigation.identity(navigation.playing()));
                    title=(active?"▶  ":"")+(row.preferences.favorite?"★  ":"")+(c.number.isEmpty()?"":c.number+"  ")+c.name;}
                v.setText(title);v.setTextColor(color(active?R.color.accent:R.color.text_primary));v.setTypeface(active?Typeface.DEFAULT_BOLD:Typeface.DEFAULT);
                v.setBackgroundColor(color(R.color.card));bindLogo(v,groupPage?null:channelLogos.get(i));return v;
            }
        });
        int index=groupPage?state.groupIndex():state.focusedIndex();
        if(zone==0)list.requestFocus();
        if(index>=0)list.setSelection(index);
        rendering=false;
        if(!groupPage){focusGuide(false);details.setArtworkActive(open);list.post(()->{if(open&&!state.showingGroups())updateLogoViewport(list.getFirstVisiblePosition(),list.getChildCount());});}
    }
}
