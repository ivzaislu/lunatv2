package app.lunatv.player.data;
import java.io.IOException;
/** Stable UI error codes, without provider responses, URLs or credentials. */
public final class DvrException extends IOException {
    public enum Kind { INVALID_SCHEDULE, DISABLED, SOURCE_UNAVAILABLE, SOURCE_CHANGED, CONFLICT, LIMIT }
    public final Kind kind;
    public DvrException(Kind kind){super(kind.name());this.kind=kind;}
}
