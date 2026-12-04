package app.lunatv.player.data;
import app.lunatv.player.model.*;
import java.nio.*;
import java.nio.charset.*;
import java.util.*;
import org.json.*;
import okhttp3.HttpUrl;
/** Blocking source-only backup facade. Callers must authorize export/restore through parental management. */
public final class SourceBackupService {
    public static final int MAX_SOURCES=100;
    private final ChannelDb db;private final BackupFile files;
    public static final class Preview {
        public final int total,conflicts;private final SourceBackupService owner;private final List<SourceConfiguration> sources;
        private Preview(SourceBackupService owner,List<SourceConfiguration> sources,int conflicts){this.owner=owner;this.sources=Collections.unmodifiableList(new ArrayList<>(sources));total=sources.size();this.conflicts=conflicts;}
    }
    public SourceBackupService(ChannelDb db){this(db,new BackupFile());}
    SourceBackupService(ChannelDb db,BackupFile files){this.db=db;this.files=files;}
    public byte[] export(char[] password){byte[] payload=encode(db.backupConfigurations());try{return files.seal(payload,password);}finally{Arrays.fill(payload,(byte)0);}}
    public Preview inspect(byte[] file,char[] password){byte[] payload=files.open(file,password);try{List<SourceConfiguration> sources=decode(payload);return new Preview(this,sources,db.backupConflicts(sources));}finally{Arrays.fill(payload,(byte)0);}}
    public int[] restore(Preview preview){if(preview==null||preview.owner!=this)throw new IllegalArgumentException();return db.restoreMissingSources(preview.sources);}
    private static void interrupted(){if(Thread.currentThread().isInterrupted())throw new java.util.concurrent.CancellationException();}
    private static String text(JSONObject value,String key,int max)throws JSONException{Object v=value.get(key);if(!(v instanceof String)||((String)v).length()>max)throw new IllegalArgumentException();return (String)v;}
    static byte[] encode(List<SourceConfiguration> sources){try{if(sources.size()>MAX_SOURCES)throw new IllegalArgumentException();JSONArray rows=new JSONArray();for(SourceConfiguration c:sources){interrupted();rows.put(new JSONObject().put("id",c.source.id).put("type",c.source.type.name()).put("name",c.source.name).put("endpoint",c.source.endpoint).put("headers",new JSONObject(c.source.requestHeaders)).put("username",c.username).put("password",c.password).put("mac",c.registeredMac).put("format",c.outputFormat).put("mode",c.catalogueMode));}byte[] payload=new JSONObject().put("version",1).put("scope","sources-v1").put("sources",rows).toString().getBytes(StandardCharsets.UTF_8);if(payload.length>BackupFile.MAX_PAYLOAD)throw new IllegalArgumentException();try{decode(payload);return payload;}catch(RuntimeException invalid){Arrays.fill(payload,(byte)0);throw invalid;}}catch(JSONException invalid){throw new IllegalArgumentException();}}
    static List<SourceConfiguration> decode(byte[] payload){
        if(payload==null||payload.length>BackupFile.MAX_PAYLOAD)throw new IllegalArgumentException();
        try{String json=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(payload)).toString();JSONTokener reader=new JSONTokener(json);Object value=reader.nextValue();if(!(value instanceof JSONObject)||reader.nextClean()!=0)throw new IllegalArgumentException();JSONObject root=(JSONObject)value;if(root.length()!=3||!Integer.valueOf(1).equals(root.get("version"))||!"sources-v1".equals(text(root,"scope",32)))throw new IllegalArgumentException();JSONArray rows=root.getJSONArray("sources");if(rows.length()>MAX_SOURCES)throw new IllegalArgumentException();Set<String> ids=new HashSet<>();List<SourceConfiguration> result=new ArrayList<>();
            for(int i=0;i<rows.length();i++){interrupted();JSONObject row=rows.getJSONObject(i);if(row.length()!=10)throw new IllegalArgumentException();String id=text(row,"id",256),name=text(row,"name",1024),endpoint=text(row,"endpoint",8192);if(!id.matches("[A-Za-z0-9._:-]{1,256}")||!ids.add(id)||HttpUrl.parse(endpoint)==null)throw new IllegalArgumentException();IptvSource.Type type=IptvSource.Type.valueOf(text(row,"type",16));JSONObject raw=row.getJSONObject("headers");if(raw.length()>64)throw new IllegalArgumentException();Map<String,String> headers=new LinkedHashMap<>();Iterator<String> keys=raw.keys();while(keys.hasNext()){String key=keys.next(),header=text(raw,key,8192);if(!key.matches("[!#$%&'*+.^_`|~0-9A-Za-z-]{1,128}")||header.indexOf('\r')>=0||header.indexOf('\n')>=0||header.indexOf('\0')>=0)throw new IllegalArgumentException();headers.put(key,header);}String format=text(row,"format",16),mode=text(row,"mode",16);XtreamClient.Format.valueOf(format);StalkerClient.CatalogueMode.valueOf(mode);result.add(new SourceConfiguration(new IptvSource(id,type,name,endpoint,headers),text(row,"username",8192),text(row,"password",8192),text(row,"mac",128),format,mode));}
            return Collections.unmodifiableList(result);
        }catch(JSONException|CharacterCodingException invalid){throw new IllegalArgumentException();}
    }
}
