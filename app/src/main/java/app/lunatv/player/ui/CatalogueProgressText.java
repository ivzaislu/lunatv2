package app.lunatv.player.ui;

import android.content.Context;
import app.lunatv.player.R;
import app.lunatv.player.data.CatalogueProgress;

public final class CatalogueProgressText {
    private CatalogueProgressText(){}
    public static String format(Context context,CatalogueProgress.Update update){
        if(update.stage==CatalogueProgress.Stage.SAVING)return context.getString(R.string.catalogue_saving,update.received);
        int stage;
        switch(update.stage){
            case LIVE:stage=R.string.catalogue_live;break;
            case MOVIE:stage=R.string.catalogue_movies;break;
            case SERIES:stage=R.string.catalogue_series;break;
            default:stage=R.string.catalogue_library;break;
        }
        String label=context.getString(stage);
        return update.total<0?context.getString(R.string.catalogue_received,label,update.received):
            context.getString(R.string.catalogue_received_total,label,update.received,update.total);
    }
}
