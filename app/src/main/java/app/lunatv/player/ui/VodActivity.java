package app.lunatv.player.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.*;
import app.lunatv.player.R;
import app.lunatv.player.data.*;
import app.lunatv.player.model.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Native TV catalog. Network/SQLite work is off the UI thread, pages are bounded. */
public final class VodActivity extends Activity {
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private Future<?> task;
    private long ticket;
    private boolean started,busy,rendering,more,registryReady,failedPage;
    private VodService service;
    private final VodBrowseState state=new VodBrowseState();
    private List<StoredSource> sources=Collections.emptyList();
    private List<ProviderCategory> categories=Collections.emptyList();
    private List<VPortalClient.Section> portalSections=Collections.emptyList();
    private boolean portal,streaming;
    private VodService.SectionSession sectionSession;
    private final java.util.Deque<Integer> portalOffsets=new java.util.ArrayDeque<>();
    private List<Integer> seasons=Collections.emptyList();
    private List<StoredMedia> rows=Collections.emptyList();
    private List<String> urls=Collections.emptyList();
    private StoredMedia selected;
    private ParentalPolicyUi parentalUi;
    private GridView grid;
    private Button live,movies,series,source,category,filter,search,refresh,retry,previous,next,open,favorite,info,parentalButton;
    private AlertDialog catalogueDialog;
    private TextView heading,status,page,title,meta,plot;
    private ScrollView description;
    private ImageView poster;
    private ProgrammeArtwork detailArtwork;
    private boolean images;
    private VisibleArtwork visible;
    private interface Job<T>{T run()throws Exception;}
    private interface Result<T>{void accept(T result);}
    @Override protected void attachBaseContext(Context base){
        Locale locale=new AppearanceSettings(base.getSharedPreferences("appearance",MODE_PRIVATE)).language().locale();
        if(locale==null){super.attachBaseContext(base);return;}
        Configuration c=new Configuration(base.getResources().getConfiguration());c.setLocale(locale);c.setLayoutDirection(locale);
        super.attachBaseContext(base.createConfigurationContext(c));
    }
    @Override protected void onCreate(Bundle saved){
        super.onCreate(saved);getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        AppServices services=AppServices.get(this);service=services.vod;images=services.appearance.artwork();
        state.kind(getIntent().getBooleanExtra("series",false)?MediaEntry.Kind.SERIES:MediaEntry.Kind.MOVIE);
        if(saved!=null)VodBrowseSavedState.restore(state,saved.getBundle("vod_browse"));
        makeUi();
    }
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private int color(int res){return getColor(res);}
    private LinearLayout column(){LinearLayout v=new LinearLayout(this);v.setOrientation(LinearLayout.VERTICAL);return v;}
    private TextView text(int size,int tint){
        TextView v=new TextView(this);v.setTextColor(color(tint));v.setTextSize(size);v.setPadding(dp(8),dp(4),dp(8),dp(4));return v;
    }
    private Button button(LinearLayout bar,int label,Runnable action){
        Button b=new Button(this);b.setAllCaps(false);b.setText(label);b.setOnClickListener(v->{if(started&&!isFinishing())action.run();});
        bar.addView(b,new LinearLayout.LayoutParams(0,-2,1));return b;
    }
    private GradientDrawable shape(int fill,int outline){
        GradientDrawable d=new GradientDrawable();d.setColor(fill);d.setCornerRadius(dp(5));d.setStroke(dp(2),outline);return d;
    }
    private void makeUi(){
        LinearLayout root=column();root.setBackgroundColor(color(R.color.background));root.setPadding(dp(12),dp(8),dp(12),dp(8));
        LinearLayout tabs=new LinearLayout(this);root.addView(tabs);
        live=button(tabs,R.string.live_tv,this::finish);
        movies=button(tabs,R.string.vod_movies,()->changeKind(MediaEntry.Kind.MOVIE));
        series=button(tabs,R.string.vod_series,()->changeKind(MediaEntry.Kind.SERIES));
        source=button(tabs,R.string.settings_playlists,this::chooseSource);
        refresh=button(tabs,R.string.source_refresh,this::refresh);
        heading=text(23,R.color.accent);heading.setTypeface(Typeface.DEFAULT_BOLD);root.addView(heading);
        LinearLayout controls=new LinearLayout(this);root.addView(controls);
        category=button(controls,R.string.vod_all_categories,this::chooseCategory);
        filter=button(controls,R.string.vod_all,this::chooseFilter);
        search=button(controls,R.string.channels_search,this::chooseSearch);
        retry=button(controls,R.string.vod_retry,()->{if(!busy)loadSources();});retry.setVisibility(View.GONE);
        status=text(14,R.color.text_secondary);root.addView(status);
        LinearLayout content=new LinearLayout(this);root.addView(content,new LinearLayout.LayoutParams(-1,0,1));
        grid=new GridView(this);grid.setNumColumns(GridView.AUTO_FIT);grid.setColumnWidth(dp(130));grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setHorizontalSpacing(dp(5));grid.setVerticalSpacing(dp(5));grid.setPadding(dp(4),dp(4),dp(4),dp(4));
        grid.setSelector(shape(0x1600B8A9,color(R.color.accent)));grid.setDrawSelectorOnTop(true);grid.setFocusable(true);
        content.addView(grid,new LinearLayout.LayoutParams(0,-1,64));
        LinearLayout right=column();right.setBackgroundColor(color(R.color.panel));right.setPadding(dp(8),dp(6),dp(8),dp(6));
        LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(0,-1,36);rp.leftMargin=dp(8);content.addView(right,rp);
        description=new ScrollView(this);description.setFillViewport(false);description.setFocusable(false);
        LinearLayout details=column();description.addView(details,new ScrollView.LayoutParams(-1,-2));right.addView(description,new LinearLayout.LayoutParams(-1,0,1));
        title=text(20,R.color.text_primary);title.setTypeface(Typeface.DEFAULT_BOLD);details.addView(title);
        poster=new ImageView(this);poster.setScaleType(ImageView.ScaleType.FIT_CENTER);poster.setVisibility(View.GONE);
        details.addView(poster,new LinearLayout.LayoutParams(-1,dp(135)));detailArtwork=new ProgrammeArtwork(poster);
        meta=text(14,R.color.accent);details.addView(meta);plot=text(16,R.color.text_primary);details.addView(plot);
        LinearLayout actions=new LinearLayout(this);right.addView(actions);
        open=button(actions,R.string.vod_episodes,this::openSelected);
        favorite=button(actions,R.string.channels_add_favorite,this::toggleFavorite);
        info=button(actions,R.string.guide_details,this::showInfo);
        parentalButton=button(right,R.string.settings_parental,this::editParental);
        LinearLayout paging=new LinearLayout(this);root.addView(paging);
        previous=button(paging,R.string.player_previous,()->changePage(-1));
        page=text(16,R.color.text_secondary);page.setGravity(Gravity.CENTER);paging.addView(page,new LinearLayout.LayoutParams(0,-1,1));
        next=button(paging,R.string.player_next,()->changePage(1));
        visible=new VisibleArtwork(this::updatePosters,ArtworkPolicy.POSTER_EDGE);
        grid.setOnScrollListener(new AbsListView.OnScrollListener(){
            public void onScrollStateChanged(AbsListView v,int s){}
            public void onScroll(AbsListView v,int first,int count,int total){updateVisible(first,count);}
        });
        grid.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onItemSelected(AdapterView<?> v,View child,int pos,long id){
                if(started&&!rendering&&pos==grid.getSelectedItemPosition()&&pos>=0&&pos<rows.size())select(rows.get(pos));
            }
            public void onNothingSelected(AdapterView<?> v){}
        });
        grid.setOnItemClickListener((v,child,pos,id)->{if(started&&!isFinishing()&&!busy&&pos>=0&&pos<rows.size()){select(rows.get(pos));if(selected.entry.kind==MediaEntry.Kind.SERIES)openSelected();else showInfo();}});
        setContentView(root);movies.requestFocus();select(null);updateControls();
    }
    private <T> void submit(Job<T> job,Result<T> result){
        if(!started)return;cancel();long id=++ticket;busy=true;failedPage=false;updateControls();status.setText(R.string.loading);
        task=worker.submit(()->{
            T value=null;
            try(CatalogueProgress.Scope progress=CatalogueProgress.capture(update->runOnUiThread(()->{
                if(started&&!isDestroyed()&&busy&&id==ticket)status.setText(CatalogueProgressText.format(this,update));
            }))){value=job.run();}catch(Exception ignored){}
            if(Thread.currentThread().isInterrupted())return;
            final T ready=value;runOnUiThread(()->{
                if(!started||isDestroyed()||id!=ticket)return;
                busy=false;task=null;
                if(ready==null){failedPage=true;status.setText(R.string.load_failed);updateControls();recoverFocus();}
                else result.accept(ready);
            });
        });
    }
    private void cancel(){ticket++;if(task!=null){task.cancel(true);task=null;}busy=false;}
    @Override protected void onStart(){
        super.onStart();started=true;loadSources();
    }
    private void loadSources(){
        if(!started)return;registryReady=false;showRows(Collections.emptyList(),false,null);
        submit(service::sources,items->{
            sources=items;registryReady=true;String id=state.query().source;
            if(items.isEmpty()){state.source(null);showRows(Collections.emptyList(),false,null);status.setText(R.string.vod_no_source);recoverFocus();return;}
            if(items.stream().noneMatch(s->Objects.equals(s.id,id)))state.source(items.get(0).id);
            loadPage(false,true,state.focusedId());
        });
    }
    @Override protected void onSaveInstanceState(Bundle out){out.putBundle("vod_browse",VodBrowseSavedState.write(state));super.onSaveInstanceState(out);}
    private void stopCatalogue(){
        if(!started)return;
        started=false;cancel();
        if(catalogueDialog!=null){catalogueDialog.dismiss();catalogueDialog=null;}
        if(parentalUi!=null)parentalUi.close();visible.clear();detailArtwork.clear();
    }
    @Override public void finish(){stopCatalogue();super.finish();}
    @Override protected void onStop(){stopCatalogue();super.onStop();}
    @Override protected void onDestroy(){cancel();visible.clear();detailArtwork.clear();worker.shutdownNow();super.onDestroy();}
    @Override public void onBackPressed(){if(!started||isFinishing())return;if(state.back())loadPage(false,false,state.restoreId());else finish();}
    private void showDialog(AlertDialog.Builder builder){if(!started)return;if(catalogueDialog!=null)catalogueDialog.dismiss();catalogueDialog=builder.create();catalogueDialog.show();}
    private boolean dialogCurrent(android.content.DialogInterface dialog){return started&&!busy&&catalogueDialog==dialog&&catalogueDialog.isShowing();}
    private void recoverFocus(){if(!started||busy||!rows.isEmpty())return;View target=failedPage?retry:state.query().source==null?live:!state.query().search.isEmpty()?search:state.query().filter!=VodBrowseState.Filter.ALL?filter:(portal&&!portalSections.isEmpty())||state.query().category!=null||state.query().season!=null?category:refresh;if(target.isEnabled()&&target.getVisibility()==View.VISIBLE)target.requestFocus();}
    private void changeKind(MediaEntry.Kind kind){
        if(state.query().kind==kind)return;
        state.kind(kind);loadPage(false,true,null);
    }
    private void changePage(int delta){
        if(busy)return;
        if(streaming){
            if(delta>0){if(!rows.isEmpty())portalOffsets.push(state.query().offset);state.page(state.query().offset+rows.size());}
            else state.page(portalOffsets.isEmpty()?Math.max(0,state.query().offset-VodBrowseState.PAGE):portalOffsets.pop());
        }else state.page(state.query().offset+delta*VodBrowseState.PAGE);
        loadPage(false,false,null);
    }
    private void refresh(){if(streaming)state.page(0);loadPage(true,false,selected==null?null:selected.entry.id);}
    private void chooseSource(){
        if(busy||sources.isEmpty())return;
        String[] names=new String[sources.size()];int active=0;
        for(int i=0;i<names.length;i++){names[i]=sources.get(i).name;if(sources.get(i).id.equals(state.query().source))active=i;}
        showDialog(new AlertDialog.Builder(this).setTitle(R.string.settings_playlists).setSingleChoiceItems(names,active,(d,w)->{
            if(!dialogCurrent(d))return;d.dismiss();state.source(sources.get(w).id);loadPage(false,true,null);
        }).setNegativeButton(android.R.string.cancel,null));
    }
    private void chooseCategory(){
        if(busy)return;
        boolean episode=state.query().kind==MediaEntry.Kind.EPISODE;
        if(portal&&!episode&&!portalSections.isEmpty()){
            String[] labels=new String[portalSections.size()+1];labels[0]=getString(R.string.vod_saved_sections);int checked=0;
            for(int i=0;i<portalSections.size();i++){labels[i+1]=portalSections.get(i).name;if(Objects.equals(state.query().category,portalSections.get(i).id))checked=i+1;}
            showDialog(new AlertDialog.Builder(this).setTitle(R.string.vod_portal_section).setSingleChoiceItems(labels,checked,(d,w)->{
                if(!dialogCurrent(d))return;d.dismiss();state.category(w==0?null:portalSections.get(w-1).id,null);loadPage(false,w>0,null);
            }).setNegativeButton(android.R.string.cancel,null));return;
        }
        String[] names=new String[1+(episode?seasons.size():categories.size())];names[0]=getString(episode?R.string.vod_all_seasons:R.string.vod_all_categories);
        int active=0;
        for(int i=1;i<names.length;i++){
            names[i]=episode?getString(R.string.vod_season,seasons.get(i-1)):categories.get(i-1).name;
            if(episode?Objects.equals(state.query().season,seasons.get(i-1)):Objects.equals(state.query().category,categories.get(i-1).id))active=i;
        }
        showDialog(new AlertDialog.Builder(this).setTitle(names[0]).setSingleChoiceItems(names,active,(d,w)->{
            if(!dialogCurrent(d))return;d.dismiss();state.category(w==0||episode?null:categories.get(w-1).id,w==0||!episode?null:seasons.get(w-1));loadPage(false,false,null);
        }).setNegativeButton(android.R.string.cancel,null));
    }
    private String[] filterNames(){return new String[]{getString(R.string.vod_all),getString(R.string.channels_favorites),getString(R.string.channels_history)};}
    private void chooseFilter(){
        if(busy)return;
        showDialog(new AlertDialog.Builder(this).setTitle(R.string.vod_filter).setSingleChoiceItems(filterNames(),state.query().filter.ordinal(),(d,w)->{
            if(!dialogCurrent(d))return;d.dismiss();state.filter(VodBrowseState.Filter.values()[w]);loadPage(false,false,null);
        }).setNegativeButton(android.R.string.cancel,null));
    }
    private void chooseSearch(){
        if(busy)return;
        EditText input=new EditText(this);input.setSingleLine(true);input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(200)});
        input.setText(state.query().search);input.setHint(R.string.channels_search);
        showDialog(new AlertDialog.Builder(this).setTitle(R.string.channels_search).setView(input)
            .setNegativeButton(android.R.string.cancel,null).setNeutralButton(R.string.channels_clear_search,(d,w)->{if(!dialogCurrent(d))return;state.search("");loadPage(false,false,null);})
            .setPositiveButton(android.R.string.ok,(d,w)->{if(!dialogCurrent(d))return;state.search(input.getText().toString());loadPage(false,false,null);}));
    }
    private static final class Page {
        final List<StoredMedia> rows;final List<ProviderCategory> categories;final List<Integer> seasons;final boolean failed;final boolean portal,streaming,remoteMore;final List<VPortalClient.Section> sections;
        Page(List<StoredMedia> rows,List<ProviderCategory> categories,List<Integer> seasons,boolean failed,boolean portal,List<VPortalClient.Section> sections,boolean streaming,boolean remoteMore){this.rows=rows;this.categories=categories;this.seasons=seasons;this.failed=failed;this.portal=portal;this.sections=sections;this.streaming=streaming;this.remoteMore=remoteMore;}
    }
    private List<StoredMedia> read(VodBrowseState.Query q)throws SourceException{
        boolean fav=q.filter==VodBrowseState.Filter.FAVORITES,hist=q.filter==VodBrowseState.Filter.HISTORY;
        return q.kind==MediaEntry.Kind.EPISODE?service.episodes(q.source,q.parent,q.season,q.search,fav,hist,VodBrowseState.PAGE+1,q.offset):
            service.list(q.source,q.kind,"",q.category,q.search,fav,hist,VodBrowseState.PAGE+1,q.offset);
    }
    private void loadPage(boolean force,boolean fetchEmpty,String restore){
        VodBrowseState.Query q=state.query();
        showRows(Collections.emptyList(),false,null);
        if(q.source==null){status.setText(R.string.vod_no_source);return;}
        submit(()->{
            boolean failed=false,streaming=false,remoteMore=false;List<StoredMedia> items=read(q);
            boolean portal=service.connection(q.source).source.type==IptvSource.Type.VPORTAL;
            List<VPortalClient.Section> sections=Collections.emptyList();
            if(portal&&q.kind!=MediaEntry.Kind.EPISODE){
                // Explicit refresh at the unfiltered saved-library root must import both kinds.
                if(force&&q.category==null&&q.search.isEmpty()&&q.filter==VodBrowseState.Filter.ALL){
                    sectionSession=null;portalOffsets.clear();
                    try{service.refreshLibrary(q.source);}catch(SourceException|RuntimeException ex){failed=true;}
                    if(Thread.currentThread().isInterrupted())throw new InterruptedException();
                    items=read(q);
                }
                if(q.search.isEmpty()||q.filter!=VodBrowseState.Filter.ALL)try{sections=service.portalSections(q.source);}catch(SourceException ex){failed=true;}
                if(q.category!=null&&q.filter==VodBrowseState.Filter.ALL&&q.search.isEmpty()){
                    streaming=true;
                    try{
                        if(force||sectionSession==null||!sectionSession.matches(q.source,q.kind,q.category)){
                            sectionSession=service.openSection(q.source,q.kind,q.category);portalOffsets.clear();
                        }
                        VodService.Slice slice=sectionSession.page(q.offset,VodBrowseState.PAGE+1);items=slice.rows;remoteMore=slice.more;
                    }catch(SourceException|RuntimeException ex){failed=true;streaming=false;items=read(q);}
                    if(Thread.currentThread().isInterrupted())throw new InterruptedException();
                }
            }
            if(portal&&q.kind!=MediaEntry.Kind.EPISODE&&q.filter==VodBrowseState.Filter.ALL&&!q.search.isEmpty()){
                streaming=true;
                try{
                    String scope=VodService.searchScope(q.search);
                    if(force||sectionSession==null||!sectionSession.matches(q.source,q.kind,scope)){
                        sectionSession=service.openSearch(q.source,q.kind,q.search);portalOffsets.clear();
                    }
                    VodService.Slice slice=sectionSession.page(q.offset,VodBrowseState.PAGE+1);items=slice.rows;remoteMore=slice.more;
                }catch(SourceException|RuntimeException ex){failed=true;streaming=false;items=service.list(q.source,q.kind,"",null,q.search,false,false,VodBrowseState.PAGE+1,q.offset);}
                if(Thread.currentThread().isInterrupted())throw new InterruptedException();
            }
            if(portal&&q.kind==MediaEntry.Kind.EPISODE&&q.season==null&&q.filter==VodBrowseState.Filter.ALL&&q.search.isEmpty()){
                streaming=true;
                try{
                    if(force||sectionSession==null||!sectionSession.matches(q.source,q.kind,q.parent)){
                        sectionSession=service.openEpisodes(q.source,q.parent);portalOffsets.clear();
                    }
                    VodService.Slice slice=sectionSession.page(q.offset,VodBrowseState.PAGE+1);items=slice.rows;remoteMore=slice.more;
                }catch(SourceException|RuntimeException ex){failed=true;streaming=false;items=read(q);}
                if(Thread.currentThread().isInterrupted())throw new InterruptedException();
            }
            if(!portal&&(force||(fetchEmpty&&items.isEmpty()&&q.offset==0&&q.category==null&&q.season==null&&q.search.isEmpty()&&q.filter==VodBrowseState.Filter.ALL))){
                try{if(q.kind==MediaEntry.Kind.EPISODE)service.refreshEpisodes(q.source,q.parent);else service.refresh(q.source,q.kind);}
                catch(SourceException|RuntimeException ex){failed=true;}
                if(Thread.currentThread().isInterrupted())throw new InterruptedException();
                items=read(q);
            }
            return new Page(items,q.kind==MediaEntry.Kind.EPISODE?Collections.emptyList():service.categories(q.source,q.kind),
                q.kind==MediaEntry.Kind.EPISODE?service.seasons(q.source,q.parent):Collections.emptyList(),failed,portal,sections,streaming,remoteMore);
        },result->{
            failedPage=result.failed;categories=result.categories;seasons=result.seasons;portal=result.portal;portalSections=result.sections;streaming=result.streaming;
            // A failed read is not proof that the requested page no longer exists.
            // Keep its offset and bookmark so Retry can restore the same card.
            if(!result.failed&&result.rows.isEmpty()&&q.offset>0&&!result.remoteMore){state.page(q.offset-VodBrowseState.PAGE);loadPage(false,false,null);return;}
            boolean hasMore=result.remoteMore||result.rows.size()>VodBrowseState.PAGE;
            if(!result.failed&&result.rows.isEmpty())state.focus(null);
            showRows(result.rows.subList(0,Math.min(result.rows.size(),VodBrowseState.PAGE)),hasMore,restore);
            status.setText(result.failed?R.string.vod_cached_error:portal&&q.kind!=MediaEntry.Kind.EPISODE&&q.category==null&&rows.isEmpty()?R.string.vod_choose_section:streaming&&result.remoteMore?R.string.vod_partial:portal&&q.kind==MediaEntry.Kind.EPISODE&&!streaming?R.string.vod_cached_episodes:rows.isEmpty()?R.string.vod_empty:R.string.vod_ready);
            if(portal&&q.kind!=MediaEntry.Kind.EPISODE&&!q.search.isEmpty()&&q.filter==VodBrowseState.Filter.ALL&&!result.failed)status.setText(result.remoteMore?R.string.vod_search_partial:R.string.vod_search_done);
            if(!rows.isEmpty())grid.requestFocus();else recoverFocus();
        });
    }
    private void showRows(List<StoredMedia> entries,boolean hasMore,String restore){
        rendering=true;visible.clear();rows=new ArrayList<>(entries);more=hasMore;urls=new ArrayList<>();
        for(StoredMedia row:rows)urls.add(row.entry.poster);
        grid.setAdapter(new BaseAdapter(){
            public int getCount(){return rows.size();}
            public Object getItem(int i){return rows.get(i);}
            public long getItemId(int i){return i;}
            public View getView(int i,View recycled,ViewGroup parent){
                Tile tile=recycled instanceof Tile?(Tile)recycled:new Tile();tile.bind(rows.get(i));return tile;
            }
        });
        int index=0;
        if(restore!=null)for(int i=0;i<rows.size();i++)if(restore.equals(rows.get(i).entry.id)){index=i;break;}
        if(!rows.isEmpty())grid.setSelection(index);
        select(rows.isEmpty()?null:rows.get(index));rendering=false;updateControls();
        grid.post(()->{if(started)updateVisible(grid.getFirstVisiblePosition(),grid.getChildCount());});
    }
    private final class Tile extends LinearLayout {
        final ImageView image;final TextView name;String url;
        Tile(){
            super(VodActivity.this);setOrientation(VERTICAL);setBackgroundColor(color(R.color.card));setPadding(dp(4),dp(4),dp(4),dp(4));
            image=new ImageView(VodActivity.this);image.setScaleType(ImageView.ScaleType.FIT_CENTER);addView(image,new LayoutParams(-1,dp(100)));
            name=text(14,R.color.text_primary);name.setGravity(Gravity.CENTER);name.setMaxLines(2);name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            addView(name,new LayoutParams(-1,dp(48)));
        }
        void bind(StoredMedia row){url=row.entry.poster;name.setText((row.favorite?"★ ":"")+row.entry.name);image.setImageBitmap(images?visible.get(url):null);}
    }
    private void updateVisible(int first,int count){if(started&&images)visible.update(urls,first,count);else visible.clear();updatePosters();}
    private void updatePosters(){
        for(int i=0;i<grid.getChildCount();i++){View v=grid.getChildAt(i);if(v instanceof Tile){Tile t=(Tile)v;t.image.setImageBitmap(images?visible.get(t.url):null);}}
    }
    private void select(StoredMedia row){
        selected=row;description.scrollTo(0,0);
        if(row!=null)state.focus(row);
        title.setText(row==null?"":row.entry.name);
        meta.setText(row==null?"":row.entry.kind==MediaEntry.Kind.EPISODE?getString(R.string.vod_episode,row.entry.season,row.entry.episode):row.completed?getString(R.string.vod_completed):row.durationMs>0?getString(R.string.vod_progress,Math.min(100,(int)(100.0*row.positionMs/row.durationMs))):"");
        plot.setText(row==null?"":details(row.entry));
        if(row!=null&&started&&images)detailArtwork.show(row.entry.poster);else detailArtwork.clear();
        updateControls();
    }
    private String details(MediaEntry entry){
        StringBuilder text=new StringBuilder();
        String[] keys={"year","duration","agelimit","country","genre","rating","director","actors"};
        int[] labels={R.string.vod_year,R.string.vod_duration,R.string.vod_age,R.string.vod_country,R.string.vod_genre,R.string.vod_rating,R.string.vod_director,R.string.vod_cast};
        for(int i=0;i<keys.length;i++){String value=entry.metadata.get(keys[i]);if(value!=null&&!value.isEmpty())text.append(getString(labels[i])).append(": ").append(value).append("\n");}
        StringBuilder formats=new StringBuilder();for(String key:new String[]{"fhd","4k","hdr"}){String v=entry.metadata.get(key);if("1".equals(v)||"true".equalsIgnoreCase(v)){if(formats.length()>0)formats.append(" · ");formats.append(key.toUpperCase(Locale.ROOT));}}
        if(formats.length()>0)text.append(getString(R.string.vod_formats)).append(": ").append(formats).append("\n");
        if(text.length()>0)text.append("\n");return text.append(entry.plot.isEmpty()?getString(R.string.guide_no_description):entry.plot).toString();
    }
    private void openSelected(){
        if(!started||isFinishing()||busy||selected==null)return;
        if(selected.entry.kind!=MediaEntry.Kind.SERIES){
            // Deactivate before dispatching the Intent, not only when Android calls onStop.
            android.content.Intent intent=VodPlayerActivity.intent(this,selected);
            stopCatalogue();startActivity(intent);return;
        }
        state.enter(selected);loadPage(false,true,null);
    }
    private void editParental(){if(!started||busy||selected==null)return;StoredMedia row=selected;AppServices services=AppServices.get(this);if(parentalUi!=null)parentalUi.close();parentalUi=new ParentalPolicyUi(this,services.parental,services.parentalAccess,()->{});String label=row.entry.kind==MediaEntry.Kind.EPISODE?getString(R.string.pc_series_rule)+" "+state.seriesTitle():row.entry.name;parentalUi.target(ParentalPolicy.Target.media(row.sourceId,row.entry.kind,row.entry.seriesId,row.entry.id),label);}
    private void showInfo(){
        if(!started||busy||selected==null)return;
        showDialog(new AlertDialog.Builder(this).setTitle(selected.entry.name).setMessage(plot.getText())
            .setPositiveButton(android.R.string.ok,null));
    }
    private void toggleFavorite(){
        if(busy||selected==null)return;
        StoredMedia row=selected;submit(()->{service.setFavorite(row.sourceId,row.entry.kind,row.entry.seriesId,row.entry.id,!row.favorite);return Boolean.TRUE;},
            ignored->loadPage(false,false,row.entry.id));
    }
    private void updateControls(){
        if(heading==null||open==null)return;
        VodBrowseState.Query q=state.query();boolean active=q.source!=null&&!busy&&registryReady;
        heading.setText(q.kind==MediaEntry.Kind.EPISODE?state.seriesTitle():getString(q.kind==MediaEntry.Kind.SERIES?R.string.vod_series:R.string.vod_movies));
        movies.setTextColor(color(q.kind==MediaEntry.Kind.MOVIE?R.color.accent:R.color.text_primary));
        series.setTextColor(color(q.kind!=MediaEntry.Kind.MOVIE?R.color.accent:R.color.text_primary));
        source.setText(R.string.settings_playlists);for(StoredSource s:sources)if(s.id.equals(q.source)){source.setText(s.name.isEmpty()?getString(R.string.settings_playlists):s.name);break;}
        String label=getString(q.kind==MediaEntry.Kind.EPISODE?R.string.vod_all_seasons:R.string.vod_all_categories);
        if(q.season!=null)label=getString(R.string.vod_season,q.season);
        else if(q.category!=null)for(ProviderCategory c:categories)if(c.id.equals(q.category)){label=c.name;break;}
        if(portal&&q.kind!=MediaEntry.Kind.EPISODE){if(q.category==null)label=getString(R.string.vod_saved_sections);else for(VPortalClient.Section section:portalSections)if(section.id.equals(q.category)){label=section.name;break;}}
        category.setText(label);filter.setText(filterNames()[q.filter.ordinal()]);search.setText(q.search.isEmpty()?getString(R.string.channels_search):q.search);
        category.setEnabled(active);filter.setEnabled(active);search.setEnabled(active);refresh.setEnabled(active);source.setEnabled(!busy&&registryReady&&!sources.isEmpty());
        retry.setVisibility(failedPage?View.VISIBLE:View.GONE);retry.setEnabled(!busy);grid.setEnabled(active&&!rows.isEmpty());
        movies.setEnabled(!busy&&registryReady);series.setEnabled(!busy&&registryReady);
        previous.setEnabled(active&&q.offset>0);next.setEnabled(active&&more);page.setText(getString(R.string.vod_page,q.offset/VodBrowseState.PAGE+1));
        open.setText(selected!=null&&selected.entry.kind==MediaEntry.Kind.SERIES?R.string.vod_episodes:R.string.vod_play);
        open.setEnabled(active&&selected!=null);
        favorite.setText(selected!=null&&selected.favorite?R.string.channels_remove_favorite:R.string.channels_add_favorite);
        favorite.setEnabled(active&&selected!=null);info.setEnabled(active&&selected!=null);parentalButton.setEnabled(active&&selected!=null);
    }
}
