package app.lunatv.player.data;
import java.util.*;
import org.json.*;
import app.lunatv.player.model.MediaEntry;
/** Immutable, source-scoped playback policy. Never identifies content by a temporary stream URL. */
public final class ParentalPolicy {
    public enum Mode { ALL, SELECTED }
    public enum Kind { SOURCE, CHANNEL, MOVIE, SERIES }
    public static final class Target {
        public final String source,id;public final Kind kind;public final int minimumAge;
        private Target(String source,Kind kind,String id){this(source,kind,id,-1);}
        private Target(String source,Kind kind,String id,int age){if(source==null||source.isEmpty()||source.length()>256||kind==null||id==null||id.isEmpty()||id.length()>1024)throw new IllegalArgumentException();this.source=source;this.kind=kind;this.id=id;minimumAge=age>=0&&age<=21?age:-1;}
        private static Target make(String source,Kind kind,String id){try{return new Target(source,kind,id);}catch(IllegalArgumentException invalid){return null;}}
        public static Target source(String source){return make(source,Kind.SOURCE,"*");}
        public static Target channel(String source,String key){return make(source,Kind.CHANNEL,key);}
        public static Target media(String source,MediaEntry.Kind kind,String parent,String id){if(kind==null)return null;return make(source,kind==MediaEntry.Kind.MOVIE?Kind.MOVIE:Kind.SERIES,kind==MediaEntry.Kind.EPISODE?parent:id);}
        public Target age(int minimumAge){return new Target(source,kind,id,minimumAge);}
        public boolean equals(Object other){if(!(other instanceof Target))return false;Target t=(Target)other;return source.equals(t.source)&&kind==t.kind&&id.equals(t.id);}
        public int hashCode(){return Objects.hash(source,kind,id);}
    }
    public final Mode mode;public final Map<Target,String> rules;public final int maxAge;public final boolean blockUnknownAge;
    public ParentalPolicy(){this(Mode.ALL,Collections.emptyMap(),-1,true);}
    private ParentalPolicy(Mode mode,Map<Target,String> rules,int maxAge,boolean blockUnknownAge){this.maxAge=maxAge;this.blockUnknownAge=blockUnknownAge;this.mode=Objects.requireNonNull(mode);this.rules=Collections.unmodifiableMap(new LinkedHashMap<>(rules));}
    public boolean protects(Target target){return mode==Mode.ALL||target==null||rules.containsKey(target)||rules.containsKey(Target.source(target.source))||ageProtects(target);}
    private boolean ageProtects(Target target){return maxAge>=0&&(target.kind==Kind.MOVIE||target.kind==Kind.SERIES)&&(target.minimumAge<0?blockUnknownAge:target.minimumAge>maxAge);}
    public ParentalPolicy ageLimit(int maximum){if(maximum!=-1&&maximum!=0&&maximum!=6&&maximum!=12&&maximum!=16&&maximum!=18)throw new IllegalArgumentException();return new ParentalPolicy(mode,rules,maximum,blockUnknownAge);}
    public ParentalPolicy unknownAge(boolean block){return new ParentalPolicy(mode,rules,maxAge,block);}
    public ParentalPolicy mode(Mode mode){return new ParentalPolicy(mode,rules,maxAge,blockUnknownAge);}
    public ParentalPolicy rule(Target target,String label,boolean blocked){Objects.requireNonNull(target);Map<Target,String> next=new LinkedHashMap<>(rules);if(blocked){if(label==null||label.length()>512)throw new IllegalArgumentException();next.put(target,label);if(next.size()>1000)throw new IllegalArgumentException();}else next.remove(target);return new ParentalPolicy(mode,next,maxAge,blockUnknownAge);}
    JSONObject json()throws JSONException{JSONArray rows=new JSONArray();for(Map.Entry<Target,String> row:rules.entrySet()){Target t=row.getKey();rows.put(new JSONObject().put("source",t.source).put("kind",t.kind.name()).put("id",t.id).put("label",row.getValue()));}return new JSONObject().put("version",1).put("mode",mode.name()).put("rules",rows).put("maxAge",maxAge).put("blockUnknownAge",blockUnknownAge);}
    static ParentalPolicy parse(JSONObject value)throws JSONException{if(value==null)return new ParentalPolicy();if(value.getInt("version")!=1)throw new IllegalArgumentException();ParentalPolicy policy=new ParentalPolicy().mode(Mode.valueOf(value.getString("mode")));if(value.has("maxAge")||value.has("blockUnknownAge")){Object limit=value.get("maxAge"),unknown=value.get("blockUnknownAge");if(!(limit instanceof Integer)||!(unknown instanceof Boolean))throw new IllegalArgumentException();policy=policy.ageLimit((Integer)limit).unknownAge((Boolean)unknown);}JSONArray rows=value.getJSONArray("rules");if(rows.length()>1000)throw new IllegalArgumentException();for(int i=0;i<rows.length();i++){JSONObject row=rows.getJSONObject(i);Target target=new Target(row.getString("source"),Kind.valueOf(row.getString("kind")),row.getString("id"));if(target.kind==Kind.SOURCE&&!target.id.equals("*"))throw new IllegalArgumentException();if(policy.rules.containsKey(target))throw new IllegalArgumentException();policy=policy.rule(target,row.getString("label"),true);}return policy;}
}
