package app.lunatv.player.data;

import app.lunatv.player.model.Channel;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class M3uParser {
    private static final Pattern ATTRIBUTE = Pattern.compile("([\\w-]+)\\s*=\\s*\"([^\"]*)\"");
    private M3uParser() {}
    public static List<Channel> parse(Reader source) throws IOException {
        BufferedReader reader = new BufferedReader(source);
        List<Channel> result = new ArrayList<>();
        String name = "", group = "", id = "", logo = "", raw;
        boolean pending = false;
        while ((raw = reader.readLine()) != null) {
            String line = raw.trim();
            if (line.startsWith("\uFEFF")) line = line.substring(1);
            if (line.startsWith("#EXTINF:")) {
                int comma = separator(line);
                name = comma >= 0 ? line.substring(comma + 1).trim() : "";
                String attrs = comma >= 0 ? line.substring(0, comma) : line;
                group = attribute(attrs, "group-title");
                id = attribute(attrs, "tvg-id");
                logo = attribute(attrs, "tvg-logo");
                if (name.isEmpty()) name = attribute(attrs, "tvg-name");
                pending = true;
            } else if (line.startsWith("#EXTGRP:") && pending) {
                group = line.substring(8).trim();
            } else if (!line.isEmpty() && !line.startsWith("#") && pending) {
                if (line.startsWith("http://") || line.startsWith("https://")) {
                    result.add(new Channel(name.isEmpty() ? "Unnamed channel" : name, line, group, id, logo));
                }
                pending = false; name = group = id = logo = "";
            }
        }
        return result;
    }
    private static int separator(String line) {
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') quoted = !quoted;
            else if (c == ',' && !quoted) return i;
        }
        return -1;
    }
    private static String attribute(String text, String key) {
        Matcher matcher = ATTRIBUTE.matcher(text);
        while (matcher.find()) if (key.equalsIgnoreCase(matcher.group(1))) return matcher.group(2);
        return "";
    }
}
