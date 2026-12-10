package app.lunatv.player.ui.components

import androidx.compose.ui.Modifier
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

class ArtworkBackdropTest {
    @Test fun liveLogoDoesNotAddAnyBackgroundModifier() {
        assertSame(Modifier, Modifier.artworkBackdrop(showBackdrop = false, fadeMillis = 0))
        assertSame(Modifier, Modifier.artworkBackdrop(showBackdrop = false, fadeMillis = 180))
    }

    @Test fun nonFadingArtworkKeepsItsBackdropAndFadingArtworkRemainsTransparent() {
        assertNotSame(Modifier, Modifier.artworkBackdrop(showBackdrop = true, fadeMillis = 0))
        assertSame(Modifier, Modifier.artworkBackdrop(showBackdrop = true, fadeMillis = 180))
    }
}
