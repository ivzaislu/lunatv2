package app.lunatv.player.playback;

import java.io.*;
import java.util.regex.Pattern;

/** Startup-only cleanup inside the dedicated application cache, before any session is opened. */
public final class TimeshiftStorage {
    private static final Pattern SESSION=Pattern.compile("session-[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    private static final Pattern SEGMENT=Pattern.compile("[0-9]+\\.(part|seg)");
    private TimeshiftStorage(){}
    public static void clearAbandoned(File root)throws IOException{
        File base=root.getCanonicalFile();if(!base.exists())return;
        File[] folders=base.listFiles();if(folders==null||folders.length>2048)throw new IOException("Cannot inspect time-shift cache");
        int count=0;
        for(File folder:folders){
            if(!SESSION.matcher(folder.getName()).matches())continue;
            File canonical=folder.getCanonicalFile();
            if(!base.equals(canonical.getParentFile())||!canonical.equals(folder.getAbsoluteFile())||!folder.isDirectory())throw new IOException("Invalid time-shift cache entry");
            File[] files=folder.listFiles();if(files==null)throw new IOException("Cannot inspect time-shift session");
            for(File file:files){
                if(++count>100000)throw new IOException("Too many time-shift cache entries");
                if(!SEGMENT.matcher(file.getName()).matches())continue;
                if(!file.getCanonicalFile().equals(file.getAbsoluteFile())||!file.isFile())throw new IOException("Invalid time-shift segment entry");
                if(!file.delete())throw new IOException("Cannot remove abandoned time-shift segment");
            }
            File[] remaining=folder.listFiles();if(remaining==null)throw new IOException("Cannot inspect time-shift session");
            if(remaining.length==0&&!folder.delete())throw new IOException("Cannot remove abandoned time-shift session");
        }
    }
}
