package app.lunatv.player.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.text.TextPaint;
import android.view.KeyEvent;
import android.view.View;
import app.lunatv.player.R;
import app.lunatv.player.model.EpgProgramme;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.HashMap;

/** Canvas grid: fixed channel column, two-hour UTC window, visible rows only. */
public final class GuideGridView extends View {
    public interface Listener {
        void request(long ticket,long from,long until,int first,int count);
        void focused(int row,EpgProgramme programme,boolean loaded);
        void activated(int row,EpgProgramme programme,boolean live);
        void groups();
        default void details(){}
        default void focusDetails(){}
        default void channelContext(int row){}
    }
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint text=new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final DateFormat clock,day;
    private final int panel,card,accent,primary,secondary,background;
    private final Listener listener;
    private final ChannelOkPress channelOk=new ChannelOkPress();
    public void cancelChannelOk(){channelOk.cancel();}
    private List<String> names=Collections.emptyList();
    private final Map<Integer,List<GuideTimeline.Cell>> data=new HashMap<>();
    private long from,anchor,minFrom,maxFrom;
    private int first,row,playing=-1;
    private boolean ready;
    private final GuideViewportState viewport=new GuideViewportState();
    private GuideDensity density=GuideDensity.NORMAL;
    private List<String> logos=Collections.emptyList();
    private final VisibleArtwork visibleLogos=new VisibleArtwork(this::invalidate);
    public void channelArtwork(app.lunatv.player.data.SourceService source){visibleLogos.channelSource(source);}
    private boolean logosEnabled=true,logosActive;
    public GuideGridView(Context context,Listener listener){
        super(context);this.listener=listener;
        clock=android.text.format.DateFormat.getTimeFormat(context);
        day=DateFormat.getDateInstance(DateFormat.SHORT,context.getResources().getConfiguration().getLocales().get(0));
        panel=context.getColor(R.color.panel);card=context.getColor(R.color.card);
        accent=context.getColor(R.color.accent);primary=context.getColor(R.color.text_primary);
        secondary=context.getColor(R.color.text_secondary);background=context.getColor(R.color.background);
        setFocusable(true);setFocusableInTouchMode(true);setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        long now=System.currentTimeMillis();from=GuideTimeline.aligned(now);anchor=now;setBounds(now,7,7);
    }
    private float dp(float n){return n*getResources().getDisplayMetrics().density;}
    private float sp(float n){return n*density.textScale*getResources().getDisplayMetrics().scaledDensity;}
    private float header(){return dp(density.scaled(34));}
    private float rowHeight(){return dp(density.rowDp);}
    public void setDensity(GuideDensity value){if(value!=density){density=value;ensureVisible();reload();}}
    private float channelWidth(){return Math.min(dp(190),getWidth()*.30f);}
    private int visible(){return Math.max(1,Math.min(16,(int)Math.ceil(Math.max(0,getHeight()-header())/rowHeight())));}
    private int fullRows(){return Math.max(1,Math.min(16,(int)Math.floor(Math.max(0,getHeight()-header())/rowHeight())));}
    private boolean updateBounds(long now,int past,int future){
        GuideTimeline.Window window=GuideTimeline.boundedWindow(now,past,future,from,anchor);
        boolean changed=window.from!=from||window.anchor!=anchor;
        minFrom=window.min;maxFrom=window.max;from=window.from;anchor=window.anchor;
        return changed;
    }
    public void setBounds(long now,int past,int future){
        if(updateBounds(now,past,future))reload();
    }
    /** Replace bounds and row identities together, with no intermediate focus notification. */
    public void setCatalogue(long now,int past,int future,List<String> labels,List<String> artwork,int selectedRow,boolean preserveScroll){
        updateBounds(now,past,future);
        setChannels(labels,artwork,selectedRow,preserveScroll);
    }
    public void setChannels(List<String> labels,int selectedRow){setChannels(labels,selectedRow,false);}
    public void setChannels(List<String> labels,int selectedRow,boolean preserveScroll){setChannels(labels,Collections.emptyList(),selectedRow,preserveScroll);}
    public void setChannels(List<String> labels,List<String> artwork,int selectedRow,boolean preserveScroll){
        channelOk.cancel();names=new ArrayList<>(labels);logos=new ArrayList<>(artwork);
        row=Math.max(0,Math.min(names.size()-1,selectedRow));playing=-1;
        if(!preserveScroll)first=Math.min(row,Math.max(0,names.size()-fullRows()));
        ensureVisible();ready=true;
        reload();
    }
    public void setLogosEnabled(boolean enabled){logosEnabled=enabled;updateLogos();invalidate();}
    public void setLogosActive(boolean active){logosActive=active;updateLogos();invalidate();}
    private void updateLogos(){
        if(logosEnabled&&logosActive&&isShown()&&getWidth()>0&&getHeight()>0)visibleLogos.update(logos,first,visible());
        else visibleLogos.clear();
    }
    @Override protected void onDetachedFromWindow(){channelOk.cancel();visibleLogos.clear();super.onDetachedFromWindow();}
    public void setPlaying(int index){playing=index;invalidate();}
    public void focusRow(int index){
        if(index<0||index>=names.size())return;
        if(index!=row)channelOk.cancel();
        int previous=first;row=index;ensureVisible();
        if(previous!=first)reload();else{invalidate();notifyFocus();}
    }
    public void showNow(){
        channelOk.cancel();long now=System.currentTimeMillis();
        from=Math.max(minFrom,Math.min(maxFrom,GuideTimeline.aligned(now)));anchor=Math.max(from,Math.min(from+GuideTimeline.WINDOW-1,now));
        if(playing>=0&&playing<names.size())row=playing;
        ensureVisible();reload();
    }
    private void ensureVisible(){
        if(row<first)first=row;
        if(row>=first+fullRows())first=row-fullRows()+1;
        first=Math.max(0,Math.min(first,Math.max(0,names.size()-fullRows())));
    }
    public void reload(){
        data.clear();
        int count=ready&&getWidth()>0&&getHeight()>0&&isShown()?Math.min(visible(),Math.max(0,names.size()-first)):0;
        long id=viewport.begin(first,count);updateLogos();invalidate();notifyFocus();
        if(viewport.loading())listener.request(id,from,from+GuideTimeline.WINDOW,first,count);
    }
    public void accept(long id,int start,List<List<EpgProgramme>> rows){
        if(start!=first||!viewport.accept(id,start,rows))return;
        data.clear();
        if(!viewport.failed())for(int i=0;i<rows.size();i++)
            data.put(start+i,GuideTimeline.cells(from,from+GuideTimeline.WINDOW,rows.get(i)));
        invalidate();notifyFocus();
    }
    @Override protected void onSizeChanged(int w,int h,int oldw,int oldh){super.onSizeChanged(w,h,oldw,oldh);ensureVisible();reload();}
    public boolean loadFailed(){return viewport.failed();}
    public void deactivate(){channelOk.cancel();viewport.deactivate();data.clear();visibleLogos.clear();invalidate();}
    private List<GuideTimeline.Cell> rowCells(int index){
        List<GuideTimeline.Cell> cells=data.get(index);
        return cells==null?GuideTimeline.cells(from,from+GuideTimeline.WINDOW,Collections.emptyList()):cells;
    }
    private EpgProgramme focusedProgramme(){
        if(names.isEmpty()||!data.containsKey(row))return null;
        List<GuideTimeline.Cell> cells=rowCells(row);return cells.get(GuideTimeline.cellAt(cells,anchor)).programme;
    }
    private void notifyFocus(){
        if(names.isEmpty()){listener.focused(-1,null,false);setContentDescription(getContext().getString(R.string.no_channels));return;}
        EpgProgramme p=focusedProgramme();
        listener.focused(row,p,data.containsKey(row));
        setContentDescription(names.get(row)+(p==null?"":" · "+p.title));
    }
    private void vertical(int delta){
        int next=row+delta;
        if(next<0||next>=names.size())return;
        int previous=first;row=next;ensureVisible();
        if(first!=previous)reload();else{invalidate();notifyFocus();}
    }
    private void horizontal(int delta){
        if(names.isEmpty())return;
        List<GuideTimeline.Cell> cells=rowCells(row);
        int next=GuideTimeline.cellAt(cells,anchor)+delta;
        if(next>=0&&next<cells.size()){
            GuideTimeline.Cell c=cells.get(next);anchor=c.start+(c.end-c.start)/2;invalidate();notifyFocus();return;
        }
        long target=Math.max(minFrom,Math.min(maxFrom,from+delta*GuideTimeline.WINDOW));
        if(target==from)return;
        long previous=from;
        from=target;anchor=delta>0?Math.max(from,previous+GuideTimeline.WINDOW):Math.min(from+GuideTimeline.WINDOW-1,previous-1);
        reload();
    }
    @Override public boolean onKeyDown(int key,KeyEvent e){
        if(!ChannelOkPress.isOk(key))channelOk.cancel();
        switch(key){
            case KeyEvent.KEYCODE_DPAD_UP:if(row==0)return super.onKeyDown(key,e);vertical(-1);return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:vertical(1);return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:horizontal(-1);return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:horizontal(1);return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:case KeyEvent.KEYCODE_ENTER:
                if(e.getRepeatCount()==0){
                    channelOk.cancel();
                    if(!names.isEmpty()&&!e.isCanceled()){
                        EpgProgramme p=focusedProgramme();long now=System.currentTimeMillis();
                        // A missing schedule must never prevent tuning the selected channel.
                        boolean live=p==null||p.startMillis<=now&&now<p.endMillis;
                        int target=row;
                        if(live)channelOk.begin(e,()->listener.activated(target,p,true),()->listener.channelContext(target));
                        else listener.activated(target,p,false);
                    }
                }else channelOk.repeat(e);
                return true;
            case KeyEvent.KEYCODE_PAGE_UP:listener.groups();return true;
            case KeyEvent.KEYCODE_PAGE_DOWN:if(e.getRepeatCount()==0)listener.focusDetails();return true;
            case KeyEvent.KEYCODE_INFO:if(e.getRepeatCount()==0)listener.details();return true;
            default:return super.onKeyDown(key,e);
        }
    }
    @Override public boolean onKeyUp(int key,KeyEvent e){
        if(ChannelOkPress.isOk(key)){channelOk.release(e);return true;}
        return super.onKeyUp(key,e);
    }
    @Override protected void onFocusChanged(boolean gain,int direction,android.graphics.Rect old){
        super.onFocusChanged(gain,direction,old);if(!gain)channelOk.cancel();invalidate();if(gain)notifyFocus();
    }
    @Override public void onWindowFocusChanged(boolean focused){super.onWindowFocusChanged(focused);if(!focused)channelOk.cancel();}
    private void fill(Canvas c,float l,float t,float r,float b,int color){
        paint.setStyle(Paint.Style.FILL);paint.setColor(color);if(r>l&&b>t)c.drawRect(l,t,r,b,paint);
    }
    private void outline(Canvas c,float l,float t,float r,float b,int color){
        paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(2));paint.setColor(color);
        if(r-l>dp(2)&&b-t>dp(2))c.drawRect(l+dp(1),t+dp(1),r-dp(1),b-dp(1),paint);
        paint.setStyle(Paint.Style.FILL);
    }
    private void drawText(Canvas c,String s,float x,float y,float width,float height,int color,float size,boolean bold){
        if(width<=dp(8))return;
        text.setColor(color);text.setTextSize(sp(size));text.setTypeface(bold?Typeface.DEFAULT_BOLD:Typeface.DEFAULT);
        CharSequence value=TextUtils.ellipsize(s==null?"":s,text,width,TextUtils.TruncateAt.END);
        c.drawText(value.toString(),x,y+height/2-(text.ascent()+text.descent())/2,text);
    }
    private float x(long time){return channelWidth()+(getWidth()-channelWidth())*(float)((time-from)/(double)GuideTimeline.WINDOW);}
    @Override protected void onDraw(Canvas c){
        super.onDraw(c);float left=channelWidth(),h=header(),rh=rowHeight();long now=System.currentTimeMillis();
        c.drawColor(background);fill(c,0,0,getWidth(),h,panel);
        drawText(c,day.format(new Date(from)),dp(10),0,left-dp(16),h,secondary,14,true);
        for(int i=0;i<4;i++){long time=from+i*GuideTimeline.HALF_HOUR;float xx=x(time);
            drawText(c,clock.format(new Date(time)),xx+dp(8),0,(getWidth()-left)/4-dp(10),h,primary,14,true);}
        if(names.isEmpty()){drawText(c,getContext().getString(R.string.no_channels),dp(12),h,getWidth()-dp(24),rh,secondary,17,false);return;}
        c.save();c.clipRect(0,h,getWidth(),getHeight());
        int count=Math.min(visible(),names.size()-first);
        for(int i=0;i<count;i++){
            int index=first+i;float top=h+i*rh,bottom=top+rh-dp(3);
            fill(c,0,top,left-dp(3),bottom,panel);
            if(index==playing)fill(c,0,top,dp(4),bottom,accent);
            float labelStart=dp(10);
            if(logosEnabled&&logosActive&&index<logos.size()&&left>dp(90)){
                android.graphics.Bitmap logo=visibleLogos.get(logos.get(index));
                if(logo!=null){
                    float size=Math.min(dp(34),rh-dp(10));
                    float factor=Math.min(size/logo.getWidth(),size/logo.getHeight());
                    float w=logo.getWidth()*factor,b=logo.getHeight()*factor;
                    paint.setFilterBitmap(true);
                    c.drawBitmap(logo,null,new android.graphics.RectF(dp(8)+(size-w)/2,top+(rh-b)/2,dp(8)+(size+w)/2,top+(rh+b)/2),paint);
                    labelStart=dp(14)+size;
                }
            }
            drawText(c,names.get(index),labelStart,top,left-labelStart-dp(9),rh,index==playing?accent:primary,16,index==playing);
            List<GuideTimeline.Cell> cells=rowCells(index);
            for(GuideTimeline.Cell cell:cells){
                float l=x(cell.start),r=x(cell.end)-dp(2);
                EpgProgramme p=cell.programme;boolean live=p!=null&&p.startMillis<=now&&now<p.endMillis;
                fill(c,l,top,r,bottom,p!=null?card:panel);
                if(live)fill(c,l,top,r,top+dp(3),accent);
                String label=p!=null?p.title:!data.containsKey(index)?getContext().getString(viewport.failed()?R.string.epg_failed:R.string.loading):getContext().getString(R.string.guide_no_data);
                drawText(c,label,l+dp(8),top,r-l-dp(16),rh,p==null?secondary:primary,15,false);
                if(hasFocus()&&index==row&&anchor>=cell.start&&anchor<cell.end)outline(c,l,top,r,bottom,accent);
            }
        }
        if(now>=from&&now<from+GuideTimeline.WINDOW)fill(c,x(now),h,x(now)+dp(2),getHeight(),accent);
        c.restore();
    }
}
