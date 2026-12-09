package app.lunatv.player.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import app.lunatv.core.*
import app.lunatv.player.AppGraph
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.net.Inet4Address
import java.security.SecureRandom
import java.util.Locale

/** Desired state is persisted; listener and PIN belong to the app process,
 * not a screen. Rebind only on a changed private interface or failed listener. */
internal class LanServerController(
    context: Context,
    private val graph: AppGraph,
    private val scope: CoroutineScope
) {
    private val app = context.applicationContext
    enum class Status { OFF, STARTING, LISTENING, NO_NETWORK, FAILED }
    data class State(val status: Status = Status.OFF, val url: String? = null, val pin: String? = null) {
        override fun toString() = "LanServerState($status)"
    }
    private val mutableState = MutableStateFlow(State())
    val state = mutableState.asStateFlow()
    private val mutableSaving = MutableStateFlow(false)
    val saving = mutableSaving.asStateFlow()
    private val mutableSaveFailed = MutableStateFlow(false)
    val saveFailed = mutableSaveFailed.asStateFlow()

    init {
        scope.launch {
            graph.settings.lanServerEnabled.collectLatest { enabled ->
                if (!enabled) mutableState.value = State()
                else listen()
            }
        }
    }

    fun setEnabled(enabled: Boolean) {
        if (!mutableSaving.compareAndSet(false, true)) return
        scope.launch {
            try {
                graph.settings.setLanServerEnabled(enabled)
                mutableSaveFailed.value = false
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { mutableSaveFailed.value = true }
            finally { mutableSaving.value = false }
        }
    }

    private suspend fun listen() {
        var server: LanImportServer? = null
        var session: Job? = null
        var current: Pair<Inet4Address, Int>? = null
        fun stop() {
            session?.cancel()
            server?.close()
            server = null
            session = null
            current = null
        }
        mutableState.value = State(Status.STARTING)
        try {
            while (currentCoroutineContext().isActive) {
                try {
                    val binding = localAddress(app)
                    if (binding == null) {
                        stop()
                        mutableState.value = State(Status.NO_NETWORK)
                    } else if (current != binding || server?.isListening != true) {
                        stop()
                        mutableState.value = State(Status.STARTING)
                        val pin = String.format(Locale.ROOT, "%04d", SecureRandom().nextInt(10_000))
                        val job = SupervisorJob(currentCoroutineContext()[Job])
                        session = job
                        val importer = graph.catalog(CoroutineScope(job + Dispatchers.IO))
                        val backend = LanSettingsBackend(app, graph, CoroutineScope(job + Dispatchers.IO), importer)
                        val instance = LanImportServer(binding.first, binding.second, accessPin = pin, panel = backend) { request ->
                            runBlocking(job + Dispatchers.IO) {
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
                        instance.start()
                        current = binding
                        mutableState.value = State(Status.LISTENING, instance.url, pin)
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) {
                    stop()
                    mutableState.value = State(Status.FAILED)
                }
                // A tiny interface check only while enabled; no network request.
                delay(5000L)
            }
        } finally {
            stop()
            mutableState.value = State()
        }
    }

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
}
