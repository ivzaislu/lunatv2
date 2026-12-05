package app.lunatv.player.data;
import android.net.Uri;
/** Local identity/revision token; never an HTTP endpoint or stream credential. */
public final class ChannelLogoRef {
    private static final java.util.regex.Pattern REV=java.util.regex.Pattern.compile("01[0-9A-F]{24}");
    public final String source,key,revision;
    private ChannelLogoRef(String source,String key,String revision){this.source=source;this.key=key;this.revision=revision;}
    public static String create(String source,String key,String revision){if(revision==null||!REV.matcher(revision).matches())return "";return new Uri.Builder().scheme("lunatv-logo").authority("channel").appendPath(source).appendPath(key).appendPath(revision).build().toString();}
    public static ChannelLogoRef parse(String value){if(value==null||value.length()>8192)return null;try{Uri uri=Uri.parse(value);java.util.List<String> parts=uri.getPathSegments();if(!"lunatv-logo".equals(uri.getScheme())||!"channel".equals(uri.getAuthority())||uri.getQuery()!=null||uri.getFragment()!=null||parts.size()!=3||parts.get(0).isEmpty()||parts.get(1).isEmpty()||!REV.matcher(parts.get(2)).matches())return null;return new ChannelLogoRef(parts.get(0),parts.get(1),parts.get(2));}catch(RuntimeException invalid){return null;}}
    static String revision(byte[] blob){if(blob==null||blob.length<29||blob[0]!=1)return "";char[] out=new char[26];String hex="0123456789ABCDEF";for(int i=0;i<13;i++){out[i*2]=hex.charAt((blob[i]>>4)&15);out[i*2+1]=hex.charAt(blob[i]&15);}return new String(out);}
}
