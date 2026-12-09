package app.lunatv.player.ui.vod

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import app.lunatv.core.VodItem
import app.lunatv.core.VodMetadata
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.ContentScale
import app.lunatv.player.ui.components.RemoteArtwork
import app.lunatv.core.MediaKind
import app.lunatv.player.R
import app.lunatv.player.ui.theme.LunaColors as C
import java.text.NumberFormat

internal fun formatVodRating(rating: Double): String = NumberFormat.getNumberInstance().apply {
    minimumFractionDigits = 1
    maximumFractionDigits = 1
}.format(rating)

/** Fixed-height, non-focusable overlay. The single backdrop belongs to the catalog,
 * not this information block. Missing metadata never moves the poster grid. */
@Composable
internal fun VodSelectionInfo(item: VodItem, modifier: Modifier = Modifier, seasonCount: Int? = null) {
    val enrichment = item.enrichment
    val provider = item.providerMetadata
    val genres = enrichment?.genres?.takeIf { it.isNotEmpty() } ?: provider.genres
    val cast = enrichment?.cast?.takeIf { it.isNotEmpty() } ?: provider.cast
    val directors = enrichment?.directors?.takeIf { it.isNotEmpty() } ?: provider.directors
    val facts = listOfNotNull(
        item.rating?.takeIf { it.isFinite() && it in 0.0..10.0 }?.let { "★ " + formatVodRating(it) },
        item.year?.toString(),
        seasonCount?.takeIf { item.key.kind == MediaKind.SERIES }?.let {
            pluralStringResource(R.plurals.vod_season_count, it, it)
        },
        (enrichment?.runtimeMinutes ?: provider.runtimeMinutes)?.takeIf { it > 0 }?.let {
            stringResource(R.string.ui_runtime, it)
        },
        genres.takeIf { it.isNotEmpty() }?.joinToString(", ")
    )
    Column(modifier.clipToBounds().padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(item.title, color = C.Text, fontSize = 27.sp, lineHeight = 33.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (facts.isNotEmpty()) Text(facts.joinToString(" · "), color = C.Accent,
            fontSize = 15.sp, lineHeight = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (cast.isNotEmpty()) VodCreditLine(R.string.vod_preview_cast, cast.take(6).joinToString(", "))
        if (directors.isNotEmpty()) VodCreditLine(R.string.vod_preview_director, directors.joinToString(", "))
        item.overview?.takeIf { it.isNotBlank() }?.let {
            Text(it, modifier = Modifier.padding(top = 4.dp), color = C.Text, fontSize = 14.sp, lineHeight = 20.sp,
                maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun VodCreditLine(labelRes: Int, names: String) {
    // Use the existing localized format, but color only the label, not the names.
    val label = stringResource(labelRes, "")
    val line = buildAnnotatedString {
        withStyle(SpanStyle(color = C.Accent)) { append(label) }
        withStyle(SpanStyle(color = C.Text)) { append(names) }
    }
    Text(line, color = C.Text, fontSize = 14.sp, lineHeight = 20.sp,
        maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** The season/episode information replaces only the fixed information block.
 * Playback identity and the common series backdrop remain unchanged. */
internal data class VodPartInfo(val label: String, val title: String?, val metadata: VodMetadata,
                                val seasonPoster: String? = null, val providerPoster: String? = null)

@Composable
internal fun VodPartSelectionInfo(series: VodItem, part: VodPartInfo, modifier: Modifier,
                                  artworkIdentity: Any) {
    val meta = part.metadata
    val facts = listOfNotNull(meta.rating?.takeIf { it.isFinite() && it > 0.0 && it <= 10.0 }
        ?.let { "★ " + formatVodRating(it) }, meta.year?.toString(),
        meta.runtimeMinutes?.takeIf { it > 0 }?.let { stringResource(R.string.ui_runtime, it) })
    Row(modifier.clipToBounds().padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(series.title, color = C.Text, fontSize = 27.sp, lineHeight = 33.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(part.label, part.title?.takeIf { it.isNotBlank() && it != part.label }).joinToString(" · "),
                color = C.Text, fontSize = 19.sp, lineHeight = 23.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (facts.isNotEmpty()) Text(facts.joinToString(" · "), color = C.Accent,
                fontSize = 15.sp, lineHeight = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (meta.cast.isNotEmpty()) VodCreditLine(R.string.vod_preview_cast, meta.cast.take(6).joinToString(", "))
            if (meta.directors.isNotEmpty()) VodCreditLine(R.string.vod_preview_director, meta.directors.joinToString(", "))
            meta.overview?.takeIf { it.isNotBlank() }?.let {
                Text(it, color = C.Text, fontSize = 14.sp, lineHeight = 20.sp, maxLines = 3,
                    overflow = TextOverflow.Ellipsis)
            }
        }
        if (part.seasonPoster != null || part.providerPoster != null) {
            RemoteArtwork("vod:${series.key.sourceId}", listOfNotNull(part.seasonPoster, part.providerPoster).distinct(),
                256, Modifier.width(76.dp).aspectRatio(2f / 3f).align(Alignment.Top), ContentScale.Fit,
                retainKey = Triple(series.key, part.label, artworkIdentity))
        }
    }
}
