package app.lunatv.player.data;
import org.json.JSONObject;
final class JsonFields {
    private JsonFields(){}
    static String str(JSONObject obj,String key) {
        if(obj==null||obj.isNull(key)) return "";
        Object v=obj.opt(key);
        return v instanceof String||v instanceof Number||v instanceof Boolean?String.valueOf(v):"";
    }
    static String first(String... values) { for(String s:values) if(s!=null&&!s.isEmpty()) return s;return ""; }
    static int integer(JSONObject o,String k,int fallback) {
        try{return Integer.parseInt(str(o,k));}catch(NumberFormatException e){return fallback;}
    }
    static boolean flag(JSONObject o,String k) {
        String s=str(o,k);return s.equals("1")||s.equalsIgnoreCase("true");
    }
}
