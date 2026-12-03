package app.lunatv.player.model;
public final class Channel {
    public final String name, url, group, tvgId, logo;
    public Channel(String name, String url, String group, String tvgId, String logo) {
        this.name = name; this.url = url; this.group = group; this.tvgId = tvgId; this.logo = logo;
    }
}
