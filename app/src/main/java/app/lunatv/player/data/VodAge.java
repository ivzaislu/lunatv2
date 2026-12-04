package app.lunatv.player.data;
import java.util.*;
import java.util.regex.*;
import org.json.JSONObject;
import app.lunatv.player.model.MediaEntry;
/** Explicit provider ages only. Review scores, genres and titles are never classifiers. */
public final class VodAge {
    private static final String NORMALIZED="parental_min_age";
    private static final String[] KEYS={"agelimit","age_limit","min_age","age_rating"};
    private static final int MISSING=-1,INVALID=-2;
    private static final Pattern AGE=Pattern.compile("(?i)^(?:(?:fsk|ab)\\s*)?([0-9]{1,2})\\s*\\+?$");
    private VodAge(){}
    private static int parse(String value){if(value==null||value.trim().isEmpty())return MISSING;if(value.length()>64)return INVALID;Matcher match=AGE.matcher(value.trim());if(!match.matches())return INVALID;int age=Integer.parseInt(match.group(1));return age<=21?age:INVALID;}
    private static int combine(int a,int b){return a==INVALID||b==INVALID?INVALID:Math.max(a,b);}
    private static int read(Map<String,String> metadata){if(metadata==null)return MISSING;int age=MISSING;if(metadata.containsKey(NORMALIZED)){try{String value=metadata.get(NORMALIZED);if(value==null||!value.matches("-?[0-9]{1,2}"))return INVALID;age=Integer.parseInt(value);if(age<INVALID||age>21)return INVALID;}catch(NumberFormatException invalid){return INVALID;}}for(String key:KEYS)age=combine(age,parse(metadata.get(key)));return age;}
    public static int minimum(MediaEntry entry,MediaEntry series){int age=combine(entry==null?MISSING:read(entry.metadata),series==null?MISSING:read(series.metadata));return age<0?-1:age;}
    static Map<String,String> fields(JSONObject row){Map<String,String> out=new LinkedHashMap<>();if(row!=null)for(String key:KEYS){Object value=row.opt(key);if(value==null||value==JSONObject.NULL)continue;String text=value.toString();out.put(key,text.length()>64?"?":text);}return out;}
    static Map<String,String> metadata(JSONObject row){return inherit(Collections.emptyMap(),fields(row));}
    /** Preserves the strictest container/season age and invalid classification across overrides. */
    static Map<String,String> inherit(Map<String,String> parent,Map<String,String> child){Map<String,String> out=new LinkedHashMap<>(child);out.put(NORMALIZED,Integer.toString(combine(read(parent),read(child))));return out;}
}
