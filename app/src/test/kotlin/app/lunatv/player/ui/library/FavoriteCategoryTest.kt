package app.lunatv.player.ui.library

import app.lunatv.core.MediaKind
import app.lunatv.core.SourceKind
import org.junit.Assert.*
import org.junit.Test

class FavoriteCategoryTest {
    @Test fun portalVodIsExclusiveAndStandardKindsRemainSeparate() {
        for (kind in listOf(MediaKind.MOVIE, MediaKind.SERIES, MediaKind.EPISODE))
            assertEquals(FavoriteCategory.VPORTAL, favoriteCategory(kind, SourceKind.VPORTAL))
        for (source in listOf(SourceKind.XTREAM, SourceKind.STALKER)) {
            assertEquals(FavoriteCategory.MOVIES, favoriteCategory(MediaKind.MOVIE, source))
            assertEquals(FavoriteCategory.SERIES, favoriteCategory(MediaKind.SERIES, source))
            assertEquals(FavoriteCategory.SERIES, favoriteCategory(MediaKind.EPISODE, source))
        }
        assertEquals(FavoriteCategory.TV, favoriteCategory(MediaKind.LIVE, SourceKind.M3U))
        assertEquals(listOf(FavoriteCategory.TV, FavoriteCategory.ARCHIVE, FavoriteCategory.MOVIES,
            FavoriteCategory.SERIES, FavoriteCategory.VPORTAL), FavoriteCategory.entries.toList())
    }
}
