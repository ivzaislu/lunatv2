package app.lunatv.player.data;
import android.content.SharedPreferences;
import android.util.Base64;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import org.json.*;
/** Local playback PIN, not device administration. Blocking credential methods belong on a worker. */
public final class ParentalService {
    public enum Status { OK, WRONG, WAIT, INVALID, UNAVAILABLE }
    public static final class Check {
        public final Status status;public final long waitMs;private final ParentalService issuer;private final long epoch;private final boolean grantable;private final Object owner;private final java.util.concurrent.atomic.AtomicBoolean spent=new java.util.concurrent.atomic.AtomicBoolean();
        private Check(ParentalService issuer,Status status,long wait,long epoch,boolean grantable,Object owner){this.owner=owner;this.issuer=issuer;this.status=status;waitMs=wait;this.epoch=epoch;this.grantable=grantable;}
    }
    interface Hasher {byte[] hash(char[] pin,byte[] salt);}
    private static final String RECORD="record",SCOPE="LunaTV:parental:pin:v1";private static final long COOLDOWN=60000;
    private final SharedPreferences store;private final SecretCipher cipher;private final Hasher hasher;private final LongSupplier clock;private final Runnable keyGuard;
    private final Map<Object,Boolean> retired=new WeakHashMap<>();
    private final AtomicLong epoch=new AtomicLong();private final Map<Object,Long> grants=new ConcurrentHashMap<>();private final List<Runnable> listeners=new CopyOnWriteArrayList<>();
    private volatile ParentalPolicy policy=new ParentalPolicy();private JSONObject record;private volatile boolean loaded;private volatile boolean broken;private volatile long blockedUntil;
    ParentalService(SharedPreferences store,SecretCipher cipher,Runnable keyGuard){this(store,cipher,(pin,salt)->PinHash.derive(pin,salt,PinHash.ROUNDS),android.os.SystemClock::elapsedRealtime,keyGuard);}
    ParentalService(SharedPreferences store,SecretCipher cipher,Hasher hasher,LongSupplier clock){this(store,cipher,hasher,clock,()->{});}
    ParentalService(SharedPreferences store,SecretCipher cipher,Hasher hasher,LongSupplier clock,Runnable keyGuard){this.store=store;this.cipher=cipher;this.hasher=hasher;this.clock=clock;this.keyGuard=keyGuard;}
    public ParentalPolicy policy(){return policy;}
    synchronized ParentalPolicy backupPolicy(){load();if(broken||record==null)throw new IllegalArgumentException("PIN required");return policy;}
    public boolean ready(){return broken||!required()||loaded;}
    public synchronized void initialize(){try{load();}catch(RuntimeException unavailable){/* load already revokes access. */}}
    public boolean protects(ParentalPolicy.Target target){return required()&&(broken||!loaded||policy.protects(target));}
    public boolean allowed(Object owner,ParentalPolicy.Target target){return !protects(target)||allowed(owner);}
    public synchronized Check updatePolicy(char[] pin,java.util.function.UnaryOperator<ParentalPolicy> change){
        if(!required())return result(Status.INVALID,0,false,epoch.get());Check check=verify(pin);if(check.status!=Status.OK)return check;
        try{if(check.epoch!=epoch.get()||Thread.currentThread().isInterrupted())throw new IllegalArgumentException();ParentalPolicy next=Objects.requireNonNull(change.apply(policy));if(check.epoch!=epoch.get()||Thread.currentThread().isInterrupted())throw new IllegalArgumentException();record.put("policy",next.json());persist();policy=next;lock();return result(Status.OK,0,false,epoch.get());}
        catch(IllegalArgumentException invalid){return result(Status.INVALID,0,false,epoch.get());}
        catch(RuntimeException|JSONException unavailable){broken=true;lock();return result(Status.UNAVAILABLE,0,false,epoch.get());}
    }
    public boolean required(){return broken||store.contains(RECORD);}
    public boolean allowed(Object owner){return !required()||owner!=null&&!broken&&clock.getAsLong()>=blockedUntil&&Objects.equals(grants.get(owner),epoch.get());}
    public boolean grant(Object owner,Check proof){synchronized(retired){if(owner==null||retired.containsKey(owner)||proof==null||proof.issuer!=this||proof.owner!=owner||!proof.grantable||proof.status!=Status.OK||proof.epoch!=epoch.get()||broken||clock.getAsLong()<blockedUntil||!proof.spent.compareAndSet(false,true))return false;grants.put(owner,proof.epoch);if(proof.epoch!=epoch.get()){grants.remove(owner);return false;}return true;}}
    public boolean consumeAuthorization(Object owner,Check proof){synchronized(retired){return owner!=null&&!retired.containsKey(owner)&&proof!=null&&proof.issuer==this&&proof.owner==owner&&proof.status==Status.OK&&proof.epoch==epoch.get()&&!broken&&clock.getAsLong()>=blockedUntil&&proof.spent.compareAndSet(false,true)&&proof.epoch==epoch.get();}}
    public void leave(Object owner){if(owner!=null)synchronized(retired){retired.put(owner,true);grants.remove(owner);}}
    public void listen(Runnable listener){listeners.add(listener);}public void unlisten(Runnable listener){listeners.remove(listener);}
    public void lock(){epoch.incrementAndGet();grants.clear();for(Runnable listener:listeners)try{listener.run();}catch(RuntimeException retired){}}
    private Check result(Status status,long wait,boolean grantable,long generation){return new Check(this,status,wait,generation,grantable,null);}
    private static boolean valid(char[] pin){if(pin==null||pin.length<4||pin.length>8)return false;for(char c:pin)if(c<'0'||c>'9')return false;return true;}
    private void load(){if(loaded)return;try{if(store.contains(RECORD)){record=new JSONObject(cipher.open(SCOPE,Base64.decode(store.getString(RECORD,""),Base64.NO_WRAP)));if(record.getInt("version")!=1||record.getInt("rounds")!=PinHash.ROUNDS||Base64.decode(record.getString("salt"),Base64.NO_WRAP).length!=16||Base64.decode(record.getString("hash"),Base64.NO_WRAP).length!=32)throw new SecretStorageException();policy=ParentalPolicy.parse(record.has("policy")?record.getJSONObject("policy"):null);if(record.optBoolean("blocked"))blockedUntil=clock.getAsLong()+COOLDOWN;}loaded=true;}catch(RuntimeException|JSONException unavailable){broken=true;lock();throw new SecretStorageException();}}
    private void persist(){try{keyGuard.run();String value=Base64.encodeToString(cipher.seal(SCOPE,record.toString()),Base64.NO_WRAP);if(!store.edit().putString(RECORD,value).commit())throw new SecretStorageException();}catch(RuntimeException unavailable){broken=true;lock();throw new SecretStorageException();}}
    public synchronized Check verify(char[] pin){return verify(pin,null);}
    public synchronized Check verify(char[] pin,Object owner){
        long generation=epoch.get();if(!valid(pin))return result(Status.INVALID,0,false,generation);
        try{load();if(broken)return result(Status.UNAVAILABLE,0,false,generation);if(record==null)return result(Status.OK,0,false,generation);long now=clock.getAsLong();if(now<blockedUntil)return result(Status.WAIT,blockedUntil-now,false,generation);
            if(record.optBoolean("blocked")){record.put("blocked",false);record.put("failures",0);persist();blockedUntil=0;}
            byte[] calculated=hasher.hash(pin,Base64.decode(record.getString("salt"),Base64.NO_WRAP));boolean same;try{if(Thread.currentThread().isInterrupted())throw new CancellationException();same=MessageDigest.isEqual(calculated,Base64.decode(record.getString("hash"),Base64.NO_WRAP));}finally{Arrays.fill(calculated,(byte)0);}
            if(same){record.put("failures",0);persist();return new Check(this,Status.OK,0,generation,owner!=null,owner);}int failures=record.optInt("failures")+1;record.put("failures",failures);if(failures>=5){record.put("blocked",true);blockedUntil=clock.getAsLong()+COOLDOWN;lock();}persist();return result(failures>=5?Status.WAIT:Status.WRONG,failures>=5?COOLDOWN:0,false,generation);
        }catch(CancellationException cancelled){return result(Status.UNAVAILABLE,0,false,generation);}
        catch(RuntimeException|JSONException unavailable){broken=true;lock();return result(Status.UNAVAILABLE,0,false,generation);}
    }
    public synchronized Check setPin(char[] oldPin,char[] pin,char[] confirmation){
        if(!valid(pin)||!Arrays.equals(pin,confirmation))return result(Status.INVALID,0,false,epoch.get());
        try{if(required()){Check old=verify(oldPin);if(old.status!=Status.OK)return old;}else load();if(broken)return result(Status.UNAVAILABLE,0,false,epoch.get());
            byte[] salt=new byte[16];new SecureRandom().nextBytes(salt);byte[] hash=hasher.hash(pin,salt);try{record=new JSONObject().put("version",1).put("rounds",PinHash.ROUNDS).put("salt",Base64.encodeToString(salt,Base64.NO_WRAP)).put("hash",Base64.encodeToString(hash,Base64.NO_WRAP)).put("failures",0).put("blocked",false).put("policy",policy.json());persist();}finally{Arrays.fill(hash,(byte)0);Arrays.fill(salt,(byte)0);}loaded=true;blockedUntil=0;lock();return result(Status.OK,0,false,epoch.get());
        }catch(RuntimeException|JSONException unavailable){return result(Status.UNAVAILABLE,0,false,epoch.get());}
    }
    public synchronized Check remove(char[] pin){try{if(!required())return result(Status.OK,0,false,epoch.get());Check check=verify(pin);if(check.status!=Status.OK)return check;if(!store.edit().remove(RECORD).commit())throw new SecretStorageException();record=null;policy=new ParentalPolicy();loaded=true;blockedUntil=0;lock();return result(Status.OK,0,false,epoch.get());}catch(RuntimeException unavailable){broken=true;lock();return result(Status.UNAVAILABLE,0,false,epoch.get());}}
}
