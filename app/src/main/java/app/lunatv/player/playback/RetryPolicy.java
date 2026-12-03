package app.lunatv.player.playback;

public final class RetryPolicy {
    private static final long[] DELAYS={1000,2000,4000,8000,15000};
    private RetryPolicy(){}
    /** -1 means automatic retries are exhausted. */
    public static long delayMs(int attempt) {
        return attempt>=0&&attempt<DELAYS.length?DELAYS[attempt]:-1;
    }
    public static boolean retryHttpStatus(int code) {
        return code==408||code==429||code>=500&&code<=599;
    }
}
