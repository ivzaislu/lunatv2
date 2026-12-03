package app.lunatv.player.model;

import java.util.Objects;

/** Persist only as an authenticated encrypted record. Never include secret fields in toString. */
public final class SourceConfiguration {
    public final IptvSource source;
    public final String username,password,registeredMac,outputFormat,catalogueMode;
    public SourceConfiguration(IptvSource source,String username,String password,String registeredMac,String outputFormat,String catalogueMode){
        this.source=Objects.requireNonNull(source);
        this.username=Objects.requireNonNull(username);this.password=Objects.requireNonNull(password);
        this.registeredMac=Objects.requireNonNull(registeredMac);this.outputFormat=Objects.requireNonNull(outputFormat);
        this.catalogueMode=Objects.requireNonNull(catalogueMode);
    }
    public static SourceConfiguration defaults(IptvSource source){
        return new SourceConfiguration(source,"","","","AUTO","PAGED");
    }
    @Override public String toString(){return "SourceConfiguration("+source.type+")";}
}
