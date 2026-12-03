package app.lunatv.player.playback;

import java.util.LinkedHashMap;
import java.util.Map;

/** Bounded, per-stream learning for AUTO mode. No I/O and no credentials logged. */
public final class AdaptiveBufferPolicy {
    private static final int CAPACITY=128;
    private static final int ESCALATE_AFTER=2;
    private final Map<String,Integer> incidents=new LinkedHashMap<String,Integer>(16,0.75f,true){
        @Override protected boolean removeEldestEntry(Map.Entry<String,Integer> eldest){
            return size()>CAPACITY;
        }
    };
    public BufferProfile profile(String stream){
        Integer count=incidents.get(stream);
        return count!=null&&count>=ESCALATE_AFTER?BufferProfile.STABLE:BufferProfile.BALANCED;
    }
    public void incident(String stream){
        if(stream==null||stream.isEmpty())return;
        Integer count=incidents.get(stream);
        incidents.put(stream,Math.min(ESCALATE_AFTER,count==null?1:count+1));
    }
}
