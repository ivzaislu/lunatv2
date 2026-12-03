package app.lunatv.player.model;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
public final class EpgChannel {
    public final String id,icon;
    public final List<String> displayNames;
    public EpgChannel(String id,String icon,List<String> names){
        this.id=id;this.icon=icon;this.displayNames=Collections.unmodifiableList(new ArrayList<>(names));
    }
}
