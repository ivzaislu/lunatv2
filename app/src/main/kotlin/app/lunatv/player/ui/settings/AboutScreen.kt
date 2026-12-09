package app.lunatv.player.ui.settings

import android.content.pm.ApplicationInfo
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.focusable
import app.lunatv.player.ui.theme.lunaFocusFrame
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import app.lunatv.player.R
import app.lunatv.player.playback.FfmpegAudioSupport
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaDimensions as D
import app.lunatv.player.ui.theme.LunaTypography as T

@Composable
internal fun AboutScreen() {
    val context = LocalContext.current
    @Suppress("DEPRECATION")
    val info = remember(context) { runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull() }
    @Suppress("DEPRECATION")
    val number = info?.let { if (Build.VERSION.SDK_INT >= 28) it.longVersionCode else it.versionCode.toLong() }
    val version = info?.versionName ?: "—"
    val debug = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    val ffmpeg = remember { runCatching { FfmpegAudioSupport.version() }.getOrNull() }
    val first = remember { FocusRequester() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        Column(Modifier.fillMaxWidth().padding(vertical = D.PanelGap), horizontalAlignment = Alignment.CenterHorizontally) {
            Image(painterResource(R.drawable.luna_icon), contentDescription = null, modifier = Modifier.size(56.dp))
            Text("LunaTV", color = C.Text, style = T.Brand)
            Text(version, color = C.Secondary, style = T.MenuValue)
            if (debug || version.contains("kotlin")) Text(stringResource(R.string.about_development), color = C.Secondary, style = T.MenuHint)
        }
        // Keep the first focusable action visible, and the same page host for notices.
        SettingsPageLink(stringResource(R.string.about_libraries), Modifier.focusRequester(first)) { input ->
            AboutLibraries(input)
        }
        SettingsPageLink(stringResource(R.string.about_thanks)) { input ->
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(D.PanelGap)) {
                Image(painterResource(R.drawable.tmdb_attribution), contentDescription = "TMDB",
                    modifier = Modifier.width(84.dp).aspectRatio(190.24f / 81.52f), contentScale = ContentScale.Fit)
                Column(Modifier.fillMaxWidth().focusRequester(input).lunaFocusFrame().focusable()
                    .padding(D.PanelPadding)) {
                    Text(stringResource(R.string.tmdb_attribution_notice), color = C.Text, style = T.MenuLabel)
                    Text("https://www.themoviedb.org", color = C.Secondary, style = T.MenuValue)
                }
            }
            LaunchedEffect(Unit) { withFrameNanos {}; runCatching { input.requestFocus() } }
        }
        DiagnosticMetric(stringResource(R.string.about_version), version)
        DiagnosticMetric(stringResource(R.string.about_build), number?.toString() ?: "—")
        DiagnosticMetric("Media3", androidx.media3.common.MediaLibraryInfo.VERSION)
        DiagnosticMetric("FFmpeg", ffmpeg ?: stringResource(R.string.decoder_unavailable))
    }
    LaunchedEffect(Unit) { withFrameNanos {}; runCatching { first.requestFocus() } }
}

@Composable
private fun AboutLibraries(first: FocusRequester) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        Text(stringResource(R.string.about_license_note), color = C.Secondary, style = T.MenuValue)
        SettingsPageLink("AndroidX / Media3 · Apache-2.0", Modifier.focusRequester(first)) { input ->
            LicenseReference("Apache License 2.0", "https://www.apache.org/licenses/LICENSE-2.0", input)
        }
        SettingsPageLink("FFmpeg · LGPL") { input ->
            LicenseReference(stringResource(R.string.about_ffmpeg_license), "https://ffmpeg.org/legal.html", input)
        }
        SettingsPageLink("Kotlin / kotlinx.coroutines · Apache-2.0") { input ->
            LicenseReference("Apache License 2.0", "https://www.apache.org/licenses/LICENSE-2.0", input)
        }
        SettingsPageLink("OkHttp / ZXing · Apache-2.0") { input ->
            LicenseReference("Apache License 2.0", "https://www.apache.org/licenses/LICENSE-2.0", input)
        }
    }
    LaunchedEffect(Unit) { withFrameNanos {}; runCatching { first.requestFocus() } }
}

@Composable
private fun LicenseReference(label: String, url: String, first: FocusRequester) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        Column(Modifier.fillMaxWidth().focusRequester(first).lunaFocusFrame().focusable()
            .padding(D.PanelPadding)) {
            Text(label, color = C.Text, style = T.MenuLabel)
            Text(url, color = C.Secondary, style = T.MenuValue)
        }
    }
    LaunchedEffect(Unit) { withFrameNanos {}; runCatching { first.requestFocus() } }
}
