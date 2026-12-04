package app.lunatv.player.data;
import java.util.regex.*;
/** Explicit numbers win; recognizable RU/DE/EN titles are a fallback, unknown seasons remain 0. */
public final class VodEpisodeMetadata {
    private VodEpisodeMetadata(){}
    private static int match(String text,String pattern,int fallback){
        Matcher m=Pattern.compile(pattern,Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE).matcher(text==null?"":text);
        if(!m.find())return fallback;
        try{return Integer.parseInt(m.group(1));}catch(NumberFormatException ex){return fallback;}
    }
    public static int season(int explicit,String title,int inherited){
        if(explicit>=0)return explicit;
        int found=match(title,"(?:\\b(?:season|staffel|сезон|s))\\s*0*(\\d+)",-1);
        return found>=0?found:match(title,"(?:\\b)(\\d+)\\s*(?:сезон|staffel|season)\\b",inherited);
    }
    public static int episode(int explicit,String title,int fallback){return explicit>0?explicit:match(title,"(?:\\b(?:episode|folge|серия)|(?<![a-z])e)\\s*0*(\\d+)",fallback);}
}
