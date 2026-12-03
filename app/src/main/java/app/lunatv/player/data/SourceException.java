package app.lunatv.player.data;

import java.io.IOException;

/** Safe for display/logging: no URL, headers, response body or provider credentials. */
public final class SourceException extends IOException {
    public enum Kind { INVALID_SOURCE, HTTP, NETWORK, REDIRECT, TOO_LARGE, INVALID_PLAYLIST, EMPTY_PLAYLIST, AUTHENTICATION, INVALID_RESPONSE, UNSUPPORTED_FORMAT, INCOMPLETE_CATALOGUE, CANCELLED, LOCAL_STORAGE }
    public final Kind kind;
    public final int status;
    public SourceException(Kind kind){this(kind,0);}
    public SourceException(Kind kind,int status){
        super(kind.name()+(status>0?" (HTTP "+status+")":""));this.kind=kind;this.status=status;
    }
}
