package app.lunatv.player.playback;
import java.util.*;
import java.util.regex.*;
/** Ranking of provider variant labels, not a decoder or network bandwidth guarantee. */
public enum VodQuality {
    AUTO, LOWEST, HIGHEST;
    private static int height(String label){
        String s=label.toLowerCase(Locale.ROOT).replace(" ","");
        if(s.equals("4k")||s.equals("uhd"))return 2160;
        if(s.equals("fullhd")||s.equals("fhd"))return 1080;
        if(s.equals("hd"))return 720;if(s.equals("sd"))return 480;
        Matcher m=Pattern.compile("(?:^|[^0-9])(240|360|480|576|720|1080|1440|2160|4320)p?(?:$|[^0-9])").matcher(s);
        return m.find()?Integer.parseInt(m.group(1)):-1;
    }
    public String choose(Collection<String> labels){
        List<String> sorted=new ArrayList<>(labels);Collections.sort(sorted);if(sorted.isEmpty())return null;
        if(this==AUTO)return sorted.get(0);
        String best=null;int rank=this==HIGHEST?-1:Integer.MAX_VALUE;
        for(String label:sorted){int h=height(label);if(h>=0&&(best==null||(this==HIGHEST?h>rank:h<rank))){rank=h;best=label;}}
        return best==null?sorted.get(0):best;
    }
}
