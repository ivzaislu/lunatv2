package app.lunatv.player.ui.settings

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.Text
import app.lunatv.core.*
import app.lunatv.player.LunaApplication
import app.lunatv.player.R
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaTypography as T
import app.lunatv.player.ui.theme.LunaDimensions as D
import java.net.Inet4Address
import kotlinx.coroutines.*

private fun localAddress(context: Context): Pair<Inet4Address, Int>? {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val networks = (listOfNotNull(cm.activeNetwork) + cm.allNetworks.toList()).distinct()
    for (network in networks) {
        val caps = cm.getNetworkCapabilities(network) ?: continue
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ||
            !(caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))) continue
        val links = cm.getLinkProperties(network) ?: continue
        for (link in links.linkAddresses) {
            val address = link.address as? Inet4Address ?: continue
            if (LanImportPolicy.privateIpv4(address) && link.prefixLength in 1..32)
                return address to link.prefixLength
        }
    }
    return null
}

@Composable
internal fun LanImportScreen() {
    val context = LocalContext.current
    val graph = (context.applicationContext as LunaApplication).graph
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var enabled by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<Int?>(null) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { withFrameNanos {}; runCatching { first.requestFocus() } }
    LaunchedEffect(enabled, lifecycle) {
        if (!enabled) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var server: LanImportServer? = null
            val session = SupervisorJob()
            val importScope = CoroutineScope(session + Dispatchers.IO)
            try {
                val binding = withContext(Dispatchers.IO) { localAddress(context) }
                if (binding == null) { error = R.string.lan_import_no_network; return@repeatOnLifecycle }
                val importer = graph.catalog(importScope)
                val instance = LanImportServer(binding.first, binding.second) { request ->
                    runBlocking(session + Dispatchers.IO) {
                        when (request) {
                            is LanImportRequest.Guide -> {
                                graph.settings.addGuideFeed(request.url)
                                LanImportResult.SAVED
                            }
                            is LanImportRequest.Playlist -> {
                                val source = graph.sources.add(request.name, SourceKind.M3U, Connection(request.url),
                                    live = true, movies = false, series = false)
                                try { importer.import(source.id); LanImportResult.IMPORTED }
                                catch (e: CancellationException) { throw e }
                                catch (_: Exception) { LanImportResult.SAVED_IMPORT_FAILED }
                            }
                        }
                    }
                }
                server = instance
                withContext(Dispatchers.IO) { instance.start() }
                url = instance.url
                awaitCancellation()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = R.string.lan_import_failed }
            finally {
                session.cancel()
                server?.close()
                url = null
                enabled = false
            }
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        SettingsHeading(stringResource(R.string.lan_import_title))
        Text(stringResource(R.string.lan_import_hint), color = C.Secondary, style = T.MenuValue)
        SettingRow(stringResource(if (enabled) R.string.lan_import_stop else R.string.lan_import_start), {
            error = null; enabled = !enabled
        }, Modifier.focusRequester(first))
        url?.let {
            Text(it, color = C.Accent, style = T.PanelTitle)
            Text(stringResource(R.string.lan_import_open), color = C.Text, style = T.MenuLabel)
        }
        if (enabled && url == null) Text(stringResource(R.string.ui_loading), color = C.Secondary, style = T.MenuValue)
        error?.let { Text(stringResource(it), color = C.Secondary, style = T.MenuValue) }
        Text(stringResource(R.string.lan_import_warning), color = C.Secondary, style = T.MenuValue)
    }
}
