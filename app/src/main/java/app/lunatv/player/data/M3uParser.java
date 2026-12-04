package app.lunatv.player.data;

import app.lunatv.player.model.Channel;
import app.lunatv.player.model.Playlist;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class M3uParser {
    private static final Pattern ATTRIBUTE = Pattern.compile("([\\w-]+)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s,]+))");
    private M3uParser() {}
    public static final class InvalidPlaylistException extends IOException {
        InvalidPlaylistException(String message){super(message);}
    }

    public static List<Channel> parse(Reader source) throws IOException {
        return parsePlaylist(source,null).channels;
    }
    public static Playlist parsePlaylist(Reader source, String baseUrl) throws IOException {
        BufferedReader reader = new BufferedReader(source);
        List<Channel> channels = new ArrayList<>();
        Map<String,String> global = new LinkedHashMap<>();
        Map<String,String> attrs = new LinkedHashMap<>(), headers = new LinkedHashMap<>();
        String name="", raw;
        boolean pending=false, hls=false;
        while ((raw=reader.readLine())!=null) {
            String line=raw.trim();
            if (line.startsWith("\uFEFF")) line=line.substring(1).trim();
            String upper=line.toUpperCase(Locale.ROOT);
            if (upper.startsWith("#EXTM3U")) {
                global.putAll(attributes(line.substring(7)));
            } else if (upper.startsWith("#EXT-X-")) {
                hls=true;
            } else if (upper.startsWith("#EXTINF:")) {
                String value=line.substring(8);
                int comma=separator(value);
                attrs=attributes(comma<0?value:value.substring(0,comma));
                name=comma<0?"":value.substring(comma+1).trim();
                headers=new LinkedHashMap<>();
                pending=true;
            } else if (upper.startsWith("#EXTGRP:") && pending) {
                attrs.put("group-title",line.substring(8).trim());
            } else if (upper.startsWith("#EXTVLCOPT:") && pending) {
                String option=line.substring(11);
                int eq=option.indexOf('=');
                if (eq>0) {
                    String k=option.substring(0,eq).trim().toLowerCase(Locale.ROOT);
                    String v=option.substring(eq+1).trim();
                    if (k.equals("http-user-agent")) headers.put("User-Agent",v);
                    if (k.equals("http-referrer")||k.equals("http-referer")) headers.put("Referer",v);
                    if (k.equals("http-origin")) headers.put("Origin",v);
                }
            } else if (!line.isEmpty() && !line.startsWith("#") && pending) {
                String url=resolve(baseUrl,line);
                if (!url.isEmpty()) {
                    String title=name.isEmpty()?get(attrs,"tvg-name"):name;
                    if(!attrs.containsKey("catchup-correction")&&global.containsKey("catchup-correction"))attrs.put("catchup-correction",global.get("catchup-correction"));
                    String catchup=first(get(attrs,"catchup"),get(global,"catchup"));
                    String catchupSource=first(get(attrs,"catchup-source"),get(global,"catchup-source"));
                    int days=positive(first(get(attrs,"catchup-days"),get(attrs,"timeshift"),get(global,"catchup-days"),get(global,"timeshift")));
                    String agent=first(get(attrs,"user-agent"),get(global,"user-agent"));
                    if (!agent.isEmpty()&&!headers.containsKey("User-Agent")) headers.put("User-Agent",agent);
                    channels.add(new Channel(title.isEmpty()?"Unnamed channel":title,url,
                        get(attrs,"group-title"),get(attrs,"tvg-id"),get(attrs,"tvg-logo"),
                        get(attrs,"channel-id"),first(get(attrs,"tvg-chno"),get(attrs,"channel-number")),
                        catchup,catchupSource,days,headers,attrs));
                }
                pending=false;
            }
        }
        // HLS media/master playlists describe one stream, not a channel lineup.
        if (hls) throw new InvalidPlaylistException("HLS manifest is not an IPTV channel playlist");
        LinkedHashSet<String> epg=new LinkedHashSet<>();
        for (String key:new String[]{"url-tvg","x-tvg-url","tvg-url"}) {
            for (String part:get(global,key).split(",")) {
                String url=resolve(baseUrl,part.trim());
                if (!url.isEmpty()) epg.add(url);
            }
        }
        return new Playlist(channels,new ArrayList<>(epg),global);
    }
    static String resolve(String base,String value) {
        if (value==null||value.trim().isEmpty()) return "";
        try {
            URI uri=URI.create(value.trim());
            if (!uri.isAbsolute()&&base!=null) uri=URI.create(base).resolve(uri);
            String scheme=uri.getScheme();
            return scheme!=null&&(scheme.equalsIgnoreCase("http")||scheme.equalsIgnoreCase("https"))&&uri.getHost()!=null?uri.toString():"";
        } catch(IllegalArgumentException ex) { return ""; }
    }
    private static int separator(String line) {
        char quote=0;
        for(int i=0;i<line.length();i++) {
            char c=line.charAt(i);
            if (quote!=0) { if(c==quote) quote=0; }
            else if(c=='"'||c=='\'') quote=c;
            else if(c==',') return i;
        }
        return -1;
    }
    private static Map<String,String> attributes(String value) {
        Map<String,String> out=new LinkedHashMap<>();
        Matcher m=ATTRIBUTE.matcher(value);
        while(m.find()) out.put(m.group(1).toLowerCase(Locale.ROOT),first(m.group(2),m.group(3),m.group(4)));
        return out;
    }
    private static String get(Map<String,String> map,String key) { String v=map.get(key); return v==null?"":v; }
    private static String first(String... values) {
        for(String v:values) if(v!=null&&!v.isEmpty()) return v; return "";
    }
    private static int positive(String s) { try{return Math.max(0,Integer.parseInt(s));}catch(NumberFormatException e){return 0;} }
}
