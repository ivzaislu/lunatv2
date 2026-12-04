package app.lunatv.player.data;
import java.util.*;
import org.json.*;
import app.lunatv.player.model.MediaEntry;
/** Immutable, source-scoped playback policy. Never identifies content by a temporary stream URL. */
public final class ParentalPolicy {
    public enum Mode { ALL, SELECTED }
    public enum Kind { SOURCE, CHANNEL, MOVIE, SERIES }
    public static final class Target {
        public final String source,id;public final Kind kind;
        private Target(String source,Kind kind,String id){if(source==null||source.isEmpty()||source.length()>256||kind==null||id==null||id.isEmpty()||id.length()>1024)throw new IllegalArgumentException();this.source=source;this.kind=kind;this.id=id;}
        private static Target make(String source,Kind kind,String id){try{return new Target(source,kind,id);}catch(IllegalArgumentException invalid){return null;}}
        public static Target source(String source){return make(source,Kind.SOURCE,"*");}
        public static Target channel(String source,String key){return make(source,Kind.CHANNEL,key);}
        public static Target media(String source,MediaEntry.Kind kind,String parent,String id){if(kind==null)return null;return make(source,kind==MediaEntry.Kind.MOVIE?Kind.MOVIE:Kind.SERIES,kind==MediaEntry.Kind.EPISODE?parent:id);}
        public boolean equals(Object other){if(!(other instanceof Target))return false;Target t=(Target)other;return source.equals(t.source)&&kind==t.kind&&id.equals(t.id);}
        public int hashCode(){return Objects.hash(source,kind,id);}
    }
    public final Mode mode;public final Map<Target,String> rules;
    public ParentalPolicy(){this(Mode.ALL,Collections.emptyMap());}
    private ParentalPolicy(Mode mode,Map<Target,String> rules){this.mode=Objects.requireNonNull(mode);this.rules=Collections.unmodifiableMap(new LinkedHashMap<>(rules));}
    public boolean protects(Target target){return mode==Mode.ALL||target==null||rules.containsKey(target)||rules.containsKey(Target.source(target.source));}
    public ParentalPolicy mode(Mode mode){return new ParentalPolicy(mode,rules);}
    public ParentalPolicy rule(Target target,String label,boolean blocked){Objects.requireNonNull(target);Map<Target,String> next=new LinkedHashMap<>(rules);if(blocked){if(label==null||label.length()>512)throw new IllegalArgumentException();next.put(target,label);if(next.size()>1000)throw new IllegalArgumentException();}else next.remove(target);return new ParentalPolicy(mode,next);}
    JSONObject json()throws JSONException{JSONArray rows=new JSONArray();for(Map.Entry<Target,String> row:rules.entrySet()){Target t=row.getKey();rows.put(new JSONObject().put("source",t.source).put("kind",t.kind.name()).put("id",t.id).put("label",row.getValue()));}return new JSONObject().put("version",1).put("mode",mode.name()).put("rules",rows);}
    static ParentalPolicy parse(JSONObject value)throws JSONException{if(value==null)return new ParentalPolicy();if(value.getInt("version")!=1)throw new IllegalArgumentException();ParentalPolicy policy=new ParentalPolicy().mode(Mode.valueOf(value.getString("mode")));JSONArray rows=value.getJSONArray("rules");if(rows.length()>1000)throw new IllegalArgumentException();for(int i=0;i<rows.length();i++){JSONObject row=rows.getJSONObject(i);Target target=new Target(row.getString("source"),Kind.valueOf(row.getString("kind")),row.getString("id"));if(target.kind==Kind.SOURCE&&!target.id.equals("*"))throw new IllegalArgumentException();if(policy.rules.containsKey(target))throw new IllegalArgumentException();policy=policy.rule(target,row.getString("label"),true);}return policy;}
}
