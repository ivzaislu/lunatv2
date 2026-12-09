package app.lunatv.player.ui.vod

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import app.lunatv.core.VodItem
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
internal fun VodSelectionInfo(item: VodItem, modifier: Modifier = Modifier) {
    val enrichment = item.enrichment
    val provider = item.providerMetadata
    val genres = enrichment?.genres?.takeIf { it.isNotEmpty() } ?: provider.genres
    val cast = enrichment?.cast?.takeIf { it.isNotEmpty() } ?: provider.cast
    val directors = enrichment?.directors?.takeIf { it.isNotEmpty() } ?: provider.directors
    val facts = listOfNotNull(
        item.rating?.takeIf { it.isFinite() && it in 0.0..10.0 }?.let { "★ " + formatVodRating(it) },
        item.year?.toString(),
        (enrichment?.runtimeMinutes ?: provider.runtimeMinutes)?.takeIf { it > 0 }?.let {
            stringResource(R.string.ui_runtime, it)
        },
        genres.takeIf { it.isNotEmpty() }?.joinToString(", ")
    )
    Column(modifier.clipToBounds().padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(item.title, color = C.Text, fontSize = 27.sp, lineHeight = 31.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (facts.isNotEmpty()) Text(facts.joinToString(" · "), color = C.Accent,
            fontSize = 15.sp, lineHeight = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (cast.isNotEmpty()) VodCreditLine(R.string.vod_preview_cast, cast.take(6).joinToString(", "))
        if (directors.isNotEmpty()) VodCreditLine(R.string.vod_preview_director, directors.joinToString(", "))
        item.overview?.takeIf { it.isNotBlank() }?.let {
            Text(it, color = C.Text, fontSize = 14.sp, lineHeight = 18.sp,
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
    Text(line, color = C.Text, fontSize = 14.sp, lineHeight = 17.sp,
        maxLines = 1, overflow = TextOverflow.Ellipsis)
}
