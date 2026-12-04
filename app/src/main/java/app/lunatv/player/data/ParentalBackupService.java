package app.lunatv.player.data;

import android.database.sqlite.SQLiteDatabase;
import app.lunatv.player.model.SourceConfiguration;
import app.lunatv.player.model.StoredSource;
import org.json.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.charset.CharacterCodingException;
import java.security.SecureRandom;
import java.util.*;

/** Portable policy only, never PIN/verifier/cooldown/grant or the device-bound encrypted record.
 * Import is a conservative union and requires a separately configured destination PIN.
 */
public final class ParentalBackupService {
    private static final String SCOPE="parental-rules-v1";
    private final ChannelDb owner;private final ParentalService parental;private final BackupFile files;
    public ParentalBackupService(ChannelDb owner,ParentalService parental){this(owner,parental,new BackupFile());}
    ParentalBackupService(ChannelDb owner,ParentalService parental,BackupFile files){this.owner=owner;this.parental=parental;this.files=files;}
    public static final class Preview {
        public final int rules,maxAge;public final boolean all,blockUnknown;
        private final ParentalBackupService owner;private final ParentalPolicy policy;
        private final String salt;private final Map<String,String> connections;
        private Preview(ParentalBackupService owner,ParentalPolicy policy,String salt,Map<String,String> connections){
            this.owner=owner;this.policy=policy;this.salt=salt;this.connections=Collections.unmodifiableMap(new LinkedHashMap<>(connections));
            rules=policy.rules.size();maxAge=policy.maxAge;all=policy.mode==ParentalPolicy.Mode.ALL;blockUnknown=policy.blockUnknownAge;
        }
    }
    private static void checkInterrupted(){if(Thread.currentThread().isInterrupted())throw new IllegalArgumentException("Cancelled");}
    private static String salt(){
        byte[] bytes=new byte[16];new SecureRandom().nextBytes(bytes);StringBuilder out=new StringBuilder(32);
        for(byte b:bytes)out.append(Character.forDigit((b>>>4)&15,16)).append(Character.forDigit(b&15,16));
        return out.toString();
    }
    private static Set<String> sources(ParentalPolicy policy){
        Set<String> ids=new LinkedHashSet<>();for(ParentalPolicy.Target target:policy.rules.keySet())ids.add(target.source);return ids;
    }
    private Map<String,String> fingerprints(String salt,Set<String> wanted){
        if(wanted.size()>SourceBackupService.MAX_SOURCES)throw new IllegalArgumentException();
        Map<String,String> result=new LinkedHashMap<>();if(wanted.isEmpty())return result;
        SQLiteDatabase db=owner.getReadableDatabase();db.beginTransaction();
        try{
            for(StoredSource source:owner.sources()){
                checkInterrupted();if(!wanted.contains(source.id))continue;
                SourceConfiguration config=owner.configuration(source.id);if(config==null)throw new IllegalArgumentException("Missing source");
                result.put(source.id,PreferenceBackupService.fingerprint(salt,config));
            }
            if(!result.keySet().equals(wanted))throw new IllegalArgumentException("Missing source");
            db.setTransactionSuccessful();return result;
        }finally{db.endTransaction();}
    }
    /** Caller must have confirmed the current management PIN before export. */
    public byte[] export(char[] password){
        ParentalPolicy policy=parental.backupPolicy();String salt=salt();byte[] payload=null;
        try{
            Map<String,String> connections=fingerprints(salt,sources(policy));checkInterrupted();
            payload=new JSONObject().put("version",1).put("scope",SCOPE).put("salt",salt)
                .put("connections",new JSONObject(connections)).put("policy",policy.json()).toString().getBytes(StandardCharsets.UTF_8);
            decode(payload);return files.seal(payload,password);
        }catch(JSONException invalid){throw new IllegalArgumentException();}
        finally{if(payload!=null)Arrays.fill(payload,(byte)0);}
    }
    private static String string(Object v,int max){
        if(!(v instanceof String)||((String)v).length()>max||((String)v).indexOf('\0')>=0)throw new IllegalArgumentException();
        return (String)v;
    }
    private Preview decode(byte[] payload){
        if(payload==null||payload.length>BackupFile.MAX_PAYLOAD)throw new IllegalArgumentException();
        try{
            JSONTokener reader=new JSONTokener(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(payload)).toString());Object raw=reader.nextValue();
            if(!(raw instanceof JSONObject)||reader.nextClean()!=0)throw new IllegalArgumentException();
            JSONObject root=(JSONObject)raw;if(root.length()!=5||!Integer.valueOf(1).equals(root.get("version"))||!SCOPE.equals(root.get("scope")))throw new IllegalArgumentException();
            String salt=string(root.get("salt"),32);if(!salt.matches("[0-9a-f]{32}"))throw new IllegalArgumentException();
            JSONObject policy=root.getJSONObject("policy");
            if(policy.length()!=5||!Integer.valueOf(1).equals(policy.get("version"))||!(policy.get("mode") instanceof String))throw new IllegalArgumentException();
            JSONArray rows=policy.getJSONArray("rules");if(rows.length()>1000)throw new IllegalArgumentException();
            for(int i=0;i<rows.length();i++){
                checkInterrupted();JSONObject row=rows.getJSONObject(i);if(row.length()!=4)throw new IllegalArgumentException();
                String source=string(row.get("source"),256),key=string(row.get("id"),1024);
                if(!source.matches("[A-Za-z0-9._:-]{1,256}")||key.trim().isEmpty())throw new IllegalArgumentException();
                string(row.get("kind"),16);string(row.get("label"),512);
            }
            ParentalPolicy parsed=ParentalPolicy.parse(policy);
            JSONObject rawConnections=root.getJSONObject("connections");if(rawConnections.length()>SourceBackupService.MAX_SOURCES)throw new IllegalArgumentException();
            Map<String,String> connections=new LinkedHashMap<>();Iterator<String> keys=rawConnections.keys();
            while(keys.hasNext()){String k=keys.next(),v=string(rawConnections.get(k),64);if(!k.matches("[A-Za-z0-9._:-]{1,256}")||!v.matches("[0-9a-f]{64}"))throw new IllegalArgumentException();connections.put(k,v);}
            if(!connections.keySet().equals(sources(parsed)))throw new IllegalArgumentException();
            return new Preview(this,parsed,salt,connections);
        }catch(JSONException|CharacterCodingException invalid){throw new IllegalArgumentException();}
    }
    public Preview inspect(byte[] file,char[] password){
        byte[] payload=files.open(file,password);try{return decode(payload);}finally{Arrays.fill(payload,(byte)0);}
    }
    /** Called by ParentalService.updatePolicy only after the actual destination PIN is verified.
     * Import never relaxes existing protection. Missing/mismatched sources abort the entire merge.
     */
    public ParentalPolicy merge(Preview preview,ParentalPolicy current){
        if(preview==null||preview.owner!=this||current==null)throw new IllegalArgumentException();
        checkInterrupted();
        if(!preview.connections.equals(fingerprints(preview.salt,preview.connections.keySet())))throw new IllegalArgumentException("Source mismatch");
        ParentalPolicy incoming=preview.policy;
        ParentalPolicy next=current.mode(current.mode==ParentalPolicy.Mode.ALL||incoming.mode==ParentalPolicy.Mode.ALL?ParentalPolicy.Mode.ALL:ParentalPolicy.Mode.SELECTED);
        for(Map.Entry<ParentalPolicy.Target,String> row:incoming.rules.entrySet()){
            checkInterrupted();if(!next.rules.containsKey(row.getKey()))next=next.rule(row.getKey(),row.getValue(),true);
        }
        int a=current.maxAge,b=incoming.maxAge;
        int maximum=a<0?b:b<0?a:Math.min(a,b);
        boolean unknown=maximum<0?current.blockUnknownAge:(a>=0&&current.blockUnknownAge)||(b>=0&&incoming.blockUnknownAge);
        return next.ageLimit(maximum).unknownAge(unknown);
    }
}
