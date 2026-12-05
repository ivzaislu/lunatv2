package app.lunatv.player.data;
import org.junit.Test;
import static org.junit.Assert.*;
public class StalkerCataloguePolicyTest {
    @Test public void onlyCatalogueCompatibilityFailuresPermitCategoryFallback(){
        for(SourceException.Kind kind:SourceException.Kind.values()){
            boolean expected=kind==SourceException.Kind.EMPTY_PLAYLIST||kind==SourceException.Kind.INVALID_RESPONSE||
                kind==SourceException.Kind.INCOMPLETE_CATALOGUE||kind==SourceException.Kind.UNSUPPORTED_FORMAT;
            assertEquals(kind.name(),expected,StalkerCataloguePolicy.categoryFallback(new SourceException(kind)));
        }
        for(int code:new int[]{400,404,405,422,501})assertTrue(StalkerCataloguePolicy.categoryFallback(new SourceException(SourceException.Kind.HTTP,code)));
        for(int code:new int[]{401,403,408,429,500,502,503,504})assertFalse(StalkerCataloguePolicy.categoryFallback(new SourceException(SourceException.Kind.HTTP,code)));
    }
}
