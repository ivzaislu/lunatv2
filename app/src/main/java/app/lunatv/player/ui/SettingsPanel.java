package app.lunatv.player.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import app.lunatv.player.R;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** Native right-hand settings overlay. One page is visible; backing content cannot take focus. */
public final class SettingsPanel {
    public static final class Row {
        final String title,detail;final Runnable action;
        public Row(String title,String detail,Runnable action){this.title=title;this.detail=detail;this.action=action;}
    }
    private static final class Page {
        final String title;final Supplier<List<Row>> rows;
        Page(String title,Supplier<List<Row>> rows){this.title=title;this.rows=rows;}
    }
    private final Context context;
    private final FrameLayout host,overlay;
    private final ViewGroup content;
    private final LinearLayout panel,items;
    private final ScrollView scroll;
    private final TextView heading,progress;
    private final SettingsStack<Page> stack=new SettingsStack<>();
    private final List<View> buttons=new ArrayList<>();
    private final Runnable visibilityChanged;
    private View oldFocus;
    private int oldFocusMode,oldAccessibility;
    public SettingsPanel(Context context,FrameLayout host,ViewGroup content,Runnable visibilityChanged){
        this.context=context;this.host=host;this.content=content;this.visibilityChanged=visibilityChanged;
        overlay=new FrameLayout(context);overlay.setBackgroundColor(0x44000000);
        overlay.setVisibility(View.GONE);overlay.setClickable(true);
        overlay.setOnClickListener(v->close());
        panel=new LinearLayout(context);panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(color(R.color.panel));panel.setPadding(dp(18),dp(20),dp(18),dp(14));
        panel.setClickable(true);
        int available=context.getResources().getDisplayMetrics().widthPixels;
        int width=Math.min(dp(440),Math.max(dp(280),Math.round(available*.46f)));
        host.addView(overlay,new FrameLayout.LayoutParams(-1,-1));
        FrameLayout.LayoutParams params=new FrameLayout.LayoutParams(width,-1,Gravity.RIGHT|Gravity.TOP);
        overlay.addView(panel,params);
        TextView brand=text("LunaTV",17,color(R.color.accent));brand.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        panel.addView(brand);
        heading=text("",27,color(R.color.text_primary));heading.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        heading.setPadding(0,dp(14),0,dp(18));panel.addView(heading);
        scroll=new ScrollView(context);scroll.setFillViewport(false);scroll.setFocusable(false);
        scroll.setVerticalScrollBarEnabled(false);
        items=new LinearLayout(context);items.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(items,new ScrollView.LayoutParams(-1,-2));
        panel.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        progress=text("",14,color(R.color.accent));progress.setPadding(0,dp(8),0,0);progress.setVisibility(View.GONE);progress.setFocusable(false);panel.addView(progress);
        TextView hint=text(context.getString(R.string.settings_back_hint),13,color(R.color.text_secondary));
        hint.setPadding(0,dp(12),0,0);panel.addView(hint);
    }
    private int dp(int n){return Math.round(n*context.getResources().getDisplayMetrics().density);}
    private int color(int res){return context.getColor(res);}
    private TextView text(String value,int sp,int tint){
        TextView t=new TextView(context);t.setText(value);t.setTextSize(sp);t.setTextColor(tint);return t;
    }
    public boolean isOpen(){return stack.isOpen();}
    public Object pageToken(){return stack.pageToken();}
    public boolean isCurrent(Object token){return stack.isCurrentPage(token);}
    public void open(String title,Supplier<List<Row>> rows){
        if(!isOpen()){
            oldFocus=host.findFocus();oldFocusMode=content.getDescendantFocusability();
            oldAccessibility=content.getImportantForAccessibility();
            if(oldFocus!=null)oldFocus.clearFocus();
            content.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
            content.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            overlay.setVisibility(View.VISIBLE);
        }
        stack.open(new Page(title,rows));render();visibilityChanged.run();
    }
    public void push(String title,Supplier<List<Row>> rows){push(title,rows,0);}
    public void push(String title,Supplier<List<Row>> rows,int selected){
        if(!isOpen()){open(title,rows);stack.remember(selected);render();return;}
        remember();stack.push(new Page(title,rows),selected);render();
    }
    /** Status updates do not rebuild the page or change focus. */
    public void setProgress(String label){progress.setText(label==null?"":label);progress.setVisibility(label==null||label.isEmpty()?View.GONE:View.VISIBLE);}
    public void refresh(){if(isOpen()){remember();render();}}
    public void back(){
        if(!isOpen())return;
        if(stack.back())render();else hide();
    }
    public void close(){if(!isOpen())return;stack.close();hide();}
    private void hide(){
        overlay.setVisibility(View.GONE);items.removeAllViews();buttons.clear();panel.setFocusable(false);
        content.setDescendantFocusability(oldFocusMode);
        content.setImportantForAccessibility(oldAccessibility);
        if(oldFocus!=null&&oldFocus.isShown()&&oldFocus.isEnabled())oldFocus.requestFocus();
        else content.requestFocus();
        oldFocus=null;visibilityChanged.run();
    }
    private void remember(){
        int index=buttons.indexOf(host.findFocus());
        if(index>=0)stack.remember(index);
    }
    public void move(int direction){
        if(!isOpen()||buttons.isEmpty())return;
        int index=buttons.indexOf(host.findFocus());
        int next=SettingsStack.clamp(index<0?stack.current().focus:index+direction,buttons.size());
        buttons.get(next).requestFocus();
    }
    private GradientDrawable shape(int fill,int outline){
        GradientDrawable d=new GradientDrawable();d.setColor(fill);d.setCornerRadius(dp(7));
        d.setStroke(dp(2),outline);return d;
    }
    private StateListDrawable background(){
        StateListDrawable d=new StateListDrawable();
        d.addState(new int[]{android.R.attr.state_focused},shape(color(R.color.card),color(R.color.accent)));
        d.addState(new int[]{android.R.attr.state_pressed},shape(color(R.color.card),color(R.color.accent)));
        d.addState(new int[]{},shape(color(R.color.panel),Color.TRANSPARENT));return d;
    }
    private void render(){
        SettingsStack.Entry<Page> current=stack.current();if(current==null)return;
        Object renderToken=stack.beginRender();
        heading.setText(current.page.title);items.removeAllViews();buttons.clear();
        List<Row> rows=current.page.rows.get();
        for(Row row:rows){
            LinearLayout button=new LinearLayout(context);button.setOrientation(LinearLayout.VERTICAL);
            button.setGravity(Gravity.CENTER_VERTICAL);button.setMinimumHeight(dp(54));
            button.setPadding(dp(14),dp(9),dp(14),dp(9));
            button.setFocusable(true);button.setClickable(true);button.setBackground(background());
            button.setContentDescription(row.detail==null?row.title:row.title+". "+row.detail);
            TextView title=text(row.title,19,color(R.color.text_primary));title.setMaxLines(2);button.addView(title);
            if(row.detail!=null&&!row.detail.isEmpty()){
                TextView detail=text(row.detail,14,color(R.color.text_secondary));detail.setMaxLines(3);button.addView(detail);
            }
            button.setOnClickListener(v->{if(!stack.isCurrentRender(renderToken))return;remember();row.action.run();});
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);params.bottomMargin=dp(4);
            items.addView(button,params);buttons.add(button);
        }
        int focus=SettingsStack.clamp(current.focus,buttons.size());
        panel.setFocusable(focus<0);
        if(focus>=0){
            stack.remember(focus);View target=buttons.get(focus);target.requestFocus();
            target.post(()->{if(stack.isCurrentRender(renderToken)&&target.hasFocus())scroll.smoothScrollTo(0,target.getTop());});
        }else{panel.requestFocus();scroll.scrollTo(0,0);}
    }
}
