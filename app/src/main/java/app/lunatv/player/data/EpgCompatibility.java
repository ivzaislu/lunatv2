package app.lunatv.player.data;

import java.util.regex.Pattern;

/** EPG compatibility rules: no credentials forwarded and no DTD/entity processing. */
final class EpgCompatibility {
    private static final String QUOTED="(?:\"[^\"\\[\\]<>\\r\\n]*\"|'[^'\\[\\]<>\\r\\n]*')";
    private static final Pattern XMLTV_DECLARATION=Pattern.compile(
        "\\s*tv(?:\\s+SYSTEM\\s+"+QUOTED+"|\\s+PUBLIC\\s+"+QUOTED+"\\s+"+QUOTED+")?\\s*");
    private EpgCompatibility(){}
    static boolean harmlessDoctype(String declaration){
        return declaration!=null&&XMLTV_DECLARATION.matcher(declaration).matches();
    }
    static boolean redirectAllowed(String fromScheme,String fromHost,int fromPort,boolean originalHasQuery,boolean currentHasQuery,
                                   String toScheme,String toHost,int toPort,boolean targetHasUserInfo){
        if(targetHasUserInfo)return false;
        if(fromScheme.equals(toScheme)&&fromHost.equals(toHost)&&fromPort==toPort)return true;
        if(fromScheme.equals("https")&&!toScheme.equals("https"))return false;
        if(fromScheme.equals("http")&&toScheme.equals("https")&&fromHost.equals(toHost)&&fromPort==80&&toPort==443)return true;
        // A public feed may use an HTTPS CDN. Never copy the original URL's query or other credentials.
        // Query-bearing sources cannot switch origin except the same-host HTTP -> HTTPS upgrade.
        return !originalHasQuery&&!currentHasQuery&&toScheme.equals("https")&&toPort==443;
    }
}
