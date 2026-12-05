package app.lunatv.player.data;

/** Try category paging for rejected/incomplete catalogue shapes, not auth or network failure. */
final class StalkerCataloguePolicy {
    private StalkerCataloguePolicy(){}
    static boolean categoryFallback(SourceException failure){
        switch(failure.kind){
            case EMPTY_PLAYLIST:case INVALID_RESPONSE:case INCOMPLETE_CATALOGUE:case UNSUPPORTED_FORMAT:return true;
            case HTTP:return failure.status==400||failure.status==404||failure.status==405||failure.status==422||failure.status==501;
            default:return false;
        }
    }
}
