package app.lunatv.player.data;

import app.lunatv.player.model.Channel;
import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.regex.*;
import okhttp3.HttpUrl;

/** Provider archive only. All programme times are epoch milliseconds already corrected by the EPG layer. */
public final class CatchupPolicy {
    private static final long DAY=86400000L;
    private static final Pattern TOKEN=Pattern.compile("\\$?\\{([^{}]+)\\}");
    public enum Availability { AVAILABLE, NO_ARCHIVE, UNSUPPORTED_MODE, INVALID_RANGE, FUTURE, IN_PROGRESS, EXPIRED, INVALID_TEMPLATE }
    public static final class Result {
        public final Availability availability;
        public final Channel stream;
        public final long durationMs;
        Result(Availability availability,Channel stream,long durationMs){this.availability=availability;this.stream=stream;this.durationMs=durationMs;}
        @Override public String toString(){return "Catchup("+availability+")";}
    }
    private CatchupPolicy(){}
    public static Availability availability(Channel channel,long start,long end,long now){
        Availability state=window(channel,start,end,now);if(state!=Availability.AVAILABLE)return state;
        String mode=channel.catchup.toLowerCase(Locale.ROOT);
        return mode.equals("default")||mode.equals("append")||mode.equals("shift")?state:Availability.UNSUPPORTED_MODE;
    }
    public static Availability window(Channel channel,long start,long end,long now){
        if(start<0||end<=start||now<=0)return Availability.INVALID_RANGE;
        if(channel==null||channel.catchupDays<=0||channel.catchup==null||channel.catchup.trim().isEmpty())return Availability.NO_ARCHIVE;
        if(start>=now)return Availability.FUTURE;
        if(end>now)return Availability.IN_PROGRESS;
        if(start<Math.max(0,now-channel.catchupDays*DAY))return Availability.EXPIRED;
        return Availability.AVAILABLE;
    }
    public static Result build(Channel channel,long start,long end,long now){
        Availability state=availability(channel,start,end,now);if(state!=Availability.AVAILABLE)return new Result(state,null,0);
        try{
            long correction=0;String raw=channel.attributes.getOrDefault("catchup-correction","");
            if(!raw.isEmpty()){
                BigDecimal hours=new BigDecimal(raw);if(hours.compareTo(BigDecimal.valueOf(-12))<0||hours.compareTo(BigDecimal.valueOf(14))>0)throw new IllegalArgumentException();
                correction=hours.multiply(BigDecimal.valueOf(3600000)).longValueExact();
            }
            long from=Math.addExact(start,correction),until=Math.addExact(end,correction);
            if(from<0||until>now||from<Math.max(0,now-channel.catchupDays*DAY))throw new IllegalArgumentException();
            HttpUrl live=HttpUrl.parse(channel.url);
            if(live==null||!live.username().isEmpty()||!live.password().isEmpty())throw new IllegalArgumentException();
            String mode=channel.catchup.toLowerCase(Locale.ROOT),value;
            if(mode.equals("shift"))value=live.newBuilder().setQueryParameter("utc",Long.toString(from/1000)).setQueryParameter("lutc",Long.toString(now/1000)).build().toString();
            else {
                String template=channel.catchupSource;
                if(template==null||template.isEmpty()||!(template.contains("{utc}")||template.contains("${start}")||template.contains("{Y}")))throw new IllegalArgumentException();
                value=render(template,from,until,now);
                if(value.contains("{")||value.contains("}"))throw new IllegalArgumentException();
                for(int i=0;i<value.length();i++)if(Character.isISOControl(value.charAt(i)))throw new IllegalArgumentException();
                if(mode.equals("append")){
                    if(!value.startsWith("?")&&!value.startsWith("&"))throw new IllegalArgumentException();
                    String separator=live.query()==null?"?":"&";value=live.toString()+separator+value.substring(1);
                }else {
                    HttpUrl resolved=live.resolve(value);if(resolved==null)throw new IllegalArgumentException();value=resolved.toString();
                }
            }
            if(value.contains("{")||value.contains("}"))throw new IllegalArgumentException();
            HttpUrl archive=HttpUrl.parse(value);
            if(archive==null||!archive.username().isEmpty()||!archive.password().isEmpty()||archive.fragment()!=null||value.equals(live.toString())||live.isHttps()&&!archive.isHttps())throw new IllegalArgumentException();
            boolean same=live.scheme().equals(archive.scheme())&&live.host().equals(archive.host())&&live.port()==archive.port();
            Channel stream=new Channel(channel.name,archive.toString(),channel.group,channel.tvgId,channel.logo,channel.providerId,channel.number,"","",0,same?channel.headers:Collections.emptyMap(),Collections.emptyMap());
            return new Result(Availability.AVAILABLE,stream,end-start);
        }catch(IllegalArgumentException|ArithmeticException ex){return new Result(Availability.INVALID_TEMPLATE,null,0);}
    }
    private static String render(String template,long start,long end,long now){
        Matcher matcher=TOKEN.matcher(template);StringBuffer out=new StringBuffer();long duration=(end-start+999)/1000;
        while(matcher.find()){
            String token=matcher.group(1),value;
            switch(token){
                case "utc":case "start":value=Long.toString(start/1000);break;
                case "utcend":case "end":value=Long.toString(end/1000);break;
                case "lutc":case "now":case "timestamp":value=Long.toString(now/1000);break;
                case "duration":value=Long.toString(duration);break;
                case "Y":case "m":case "d":case "H":case "M":case "S":
                    String pattern=token.equals("Y")?"yyyy":token.equals("m")?"MM":token.equals("d")?"dd":token.equals("H")?"HH":token.equals("M")?"mm":"ss";
                    SimpleDateFormat format=new SimpleDateFormat(pattern,Locale.ROOT);format.setTimeZone(TimeZone.getTimeZone("UTC"));value=format.format(new Date(start));break;
                default:
                    String[] parts=token.split(":",-1);
                    if(parts.length!=2||!(parts[0].equals("duration")||parts[0].equals("offset"))||!parts[1].matches("[1-9][0-9]{0,8}"))throw new IllegalArgumentException();
                    long divisor=Long.parseLong(parts[1]);value=Long.toString((parts[0].equals("duration")?duration:(now-start)/1000)/divisor);
            }
            matcher.appendReplacement(out,Matcher.quoteReplacement(value));
        }
        matcher.appendTail(out);return out.toString();
    }
}
