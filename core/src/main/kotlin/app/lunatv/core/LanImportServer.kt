package app.lunatv.core

import java.io.BufferedInputStream
import java.io.Closeable
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.Locale
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** No remote reads, deletes or arbitrary settings operations. Never log request data. */
sealed class LanImportRequest {
    class Playlist(val name: String, val url: String) : LanImportRequest()
    class Guide(val url: String) : LanImportRequest()
    final override fun toString() = "LanImportRequest(redacted)"
}
enum class LanImportResult { SAVED, IMPORTED, SAVED_IMPORT_FAILED, FAILED }

object LanImportPolicy {
    const val PORT = 9118
    fun pairingUrl(url: String, pin: String): String {
        require(pin.matches(Regex("[0-9]{4}")))
        return url.trimEnd('/') + "/#pin=" + pin
    }
    fun privateIpv4(address: InetAddress): Boolean {
        if (address !is Inet4Address) return false
        val b = address.address.map { it.toInt() and 255 }
        return b[0] == 10 || b[0] == 172 && b[1] in 16..31 || b[0] == 192 && b[1] == 168
    }
    fun sameSubnet(local: Inet4Address, peer: InetAddress, prefix: Int): Boolean {
        if (peer !is Inet4Address || prefix !in 1..32) return false
        for (i in 0 until prefix) {
            val mask = 1 shl (7 - i % 8)
            if ((local.address[i / 8].toInt() and mask) != (peer.address[i / 8].toInt() and mask)) return false
        }
        return true
    }
}

/** Small single-client HTTP/1.1 endpoint, explicitly bound to a private IPv4 interface.
 * One request per connection. No CORS, file access, reflection, or remote shutdown.
 * Caller owns lifecycle; close interrupts active request and releases the port.
 */
class LanImportServer(
    private val address: Inet4Address,
    private val prefix: Int,
    private val port: Int = LanImportPolicy.PORT,
    private val accessPin: String? = null,
    private val panel: LanSettingsPanel? = null,
    private val handle: (LanImportRequest) -> LanImportResult
) : Closeable {
    private val closed = AtomicBoolean()
    private val lock = Any()
    private var listener: ServerSocket? = null
    private var active: Socket? = null
    private var worker: Thread? = null
    private var writes = 0
    private var settingsWrites = 0
    private var writeWindow = System.nanoTime()
    private var failedPins = 0
    private var totalFailedPins = 0
    private var pinWindow = System.nanoTime()
    init {
        require(accessPin == null || accessPin.matches(Regex("[0-9]{4}")))
        require(panel == null || accessPin != null)
    }
    private val sessions = LanBrowserSession()
    private fun authenticated(headers: Map<String, String>, socket: Socket): LanBrowserSession.Session? =
        sessions.find(headers["cookie"], socket.inetAddress.hostAddress.orEmpty())
    // Invisible per-activation form token, not a pairing code or user authentication.
    private val formToken = ByteArray(24).also { SecureRandom().nextBytes(it) }
        .joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 255) }

    val url: String get() = synchronized(lock) {
        "http://${address.hostAddress}:${checkNotNull(listener).localPort}"
    }

    /** State of this listener, independent of other users of its former port. */
    val isListening: Boolean get() = synchronized(lock) {
        listener?.let { it.isBound && !it.isClosed } == true && worker?.isAlive == true
    }

    fun start() = synchronized(lock) {
        check(!closed.get() && listener == null)
        require(prefix in 1..32 && (LanImportPolicy.privateIpv4(address) || address.isLoopbackAddress))
        val socket = ServerSocket()
        try {
            socket.reuseAddress = true
            socket.bind(InetSocketAddress(address, port), 4)
            listener = socket
            val authority = "${address.hostAddress}:${socket.localPort}"
            worker = Thread({ serve(socket, authority) }, "LunaLanImport").apply { isDaemon = true; start() }
        } catch (e: Exception) { socket.close(); throw e }
    }

    private fun serve(server: ServerSocket, authority: String) {
        while (!closed.get()) {
            val peer = try { server.accept() } catch (_: IOException) { break }
            synchronized(lock) {
                if (closed.get()) { peer.close(); return }
                active = peer
            }
            try {
                peer.use {
                    if (!LanImportPolicy.sameSubnet(address, it.inetAddress, prefix) ||
                        !(LanImportPolicy.privateIpv4(it.inetAddress) || address.isLoopbackAddress && it.inetAddress.isLoopbackAddress)) return@use
                    it.soTimeout = 5000
                    try { request(it, authority) }
                    catch (e: Rejected) { respond(it, e.status, "<p>Request rejected (HTTP ${e.status}).</p><p>${e.detail}</p><p><a href='/'>Back to import form</a></p>") }
                    catch (_: IOException) { /* closed or slow client */ }
                    catch (_: Exception) { if (!closed.get()) respond(it, 500, "<p>Request failed.</p>") }
                }
            } catch (_: Exception) { /* do not log client inputs */ }
            finally { synchronized(lock) { if (active === peer) active = null } }
        }
    }

    private class Rejected(val status: Int = 400, val detail: String = "Invalid request or source URL.") : IOException()
    private fun requireHttp(ok: Boolean, status: Int = 400, detail: String = "Invalid request or source URL.") {
        if (!ok) throw Rejected(status, detail)
    }

    private fun request(socket: Socket, authority: String) {
        val input = BufferedInputStream(socket.getInputStream())
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        fun byte(): Int {
            if (closed.get() || System.nanoTime() > deadline) throw IOException("Request timeout")
            return input.read()
        }
        fun line(): String {
            val result = StringBuilder()
            while (true) {
                val n = byte()
                if (n < 0) throw IOException("Incomplete request")
                if (n == 13) { requireHttp(byte() == 10); return result.toString() }
                requireHttp((n in 32..126 || n == 9 || n in 128..255) && result.length < 4096)
                result.append(n.toChar())
            }
        }
        val request = line().split(' ')
        requireHttp(request.size == 3 && request[2] == "HTTP/1.1")
        val headers = linkedMapOf<String, String>()
        var headerBytes = 0
        while (true) {
            val row = line()
            if (row.isEmpty()) break
            headerBytes += row.length + 2
            requireHttp(headerBytes <= 16_384 && headers.size < 40, 431)
            val split = row.indexOf(':')
            requireHttp(split > 0)
            val key = row.substring(0, split).lowercase(Locale.ROOT)
            requireHttp(key.matches(Regex("[a-z0-9-]+")) && key !in headers)
            headers[key] = row.substring(split + 1).trim()
        }
        requireHttp(headers["host"] == authority, 403, "Open the IP address shown on your TV.")
        requireHttp("transfer-encoding" !in headers && "expect" !in headers)
        val target = request[1]
        val path = target.substringBefore('?')
        val browser = authenticated(headers, socket)
        requireHttp(!target.contains('?') || request[0] == "GET" && panel != null &&
            (path.startsWith("/panel/bindings/") || path.startsWith("/panel/mapping/")))
        if (panel != null && request[0] == "GET" && path.startsWith("/revision/")) {
            requireHttp(browser != null, 403)
            requireHttp(headers["content-length"] == null || headers["content-length"] == "0")
            val section = path.removePrefix("/revision/")
            requireHttp(LanSettingsPanel.validSection(section), 404)
            val value = panel.revision(section)
            respondText(socket, if (value == null) 204 else 200, value.orEmpty().take(64))
            return
        }
        if (panel != null && request[0] == "GET" && path.startsWith("/status/")) {
            requireHttp(browser != null, 403)
            requireHttp(headers["content-length"] == null || headers["content-length"] == "0")
            val section = path.removePrefix("/status/")
            requireHttp(LanSettingsPanel.validSection(section), 404)
            val value = panel.status(section)
            respondText(socket, if (value == null) 204 else 200, value.orEmpty().take(512))
            return
        }
        if (panel != null && request[0] == "GET" && (path == "/" || path.startsWith("/panel/"))) {
            requireHttp(headers["content-length"] == null || headers["content-length"] == "0")
            if (browser == null) {
                respond(socket, 200, loginPage())
            } else {
                val section = if (path == "/") "playlists" else path.removePrefix("/panel/")
                requireHttp(LanSettingsPanel.validSection(section), 404)
                val query = if ('?' in target) parseQuery(target.substringAfter('?')) else emptyMap()
                respond(socket, 200, panelPage(section, browser.csrf, query))
            }
            return
        }
        if (request[0] == "GET" && path in setOf("/", "/playlist", "/epg")) {
            if (panel != null && browser == null) {
                respond(socket, 200, loginPage()); return
            }
            requireHttp(headers["content-length"] == null || headers["content-length"] == "0")
            val pinField = if (accessPin == null || panel != null) "" else
                """<label>PIN shown on TV<input name="pin" type="password" inputmode="numeric" pattern="[0-9]{4}" required maxlength="4" autocomplete="off"></label>"""
            val legacyWarning = if (panel == null) "" else
                "<p><a href='/'>LunaTV settings</a></p><p>HTTP is not encrypted. Do not enter secret-bearing URLs on an untrusted network.</p>"
            respond(socket, 200, legacyWarning + PAGE.replace("FORM_TOKEN", browser?.csrf ?: formToken).replace("PIN_FIELD", pinField)); return
        }
        requireHttp(request[0] == "POST", 405)
        val panelRoute = panel != null && path.startsWith("/panel/")
        requireHttp(path in setOf("/playlist", "/epg") || panel != null && path in setOf("/pair", "/logout") || panelRoute, 404)
        // Referrer-Policy/no-referrer can cause real browser form submissions to send Origin: null.
        // On plain LAN HTTP fetch metadata may also be absent. Validate an automatically issued
        // form token below; still reject explicitly foreign origins and fetch sites.
        val origin = headers["origin"]
        requireHttp(origin == null || origin == "null" || origin == "http://$authority", 403,
            "Open the import page directly on the TV address.")
        requireHttp(headers["sec-fetch-site"] == null || headers["sec-fetch-site"] == "same-origin", 403,
            "Cross-site form submission is not allowed.")
        requireHttp(headers["content-type"]?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT) ==
            "application/x-www-form-urlencoded", 415)
        val count = headers["content-length"]?.toIntOrNull() ?: throw Rejected(411)
        requireHttp(count in 1..65_536, 413)
        val bytes = ByteArray(count)
        for (i in bytes.indices) { val n = byte(); if (n < 0) throw IOException("Incomplete body"); bytes[i] = n.toByte() }
        val fields = linkedMapOf<String, String>()
        try {
            for (part in String(bytes, Charsets.UTF_8).split('&')) {
                val idx = part.indexOf('=')
                requireHttp(idx > 0 && fields.size < (if (panel == null) 4 else 40))
                val key = URLDecoder.decode(part.substring(0, idx), "UTF-8")
                requireHttp(key !in fields)
                fields[key] = URLDecoder.decode(part.substring(idx + 1), "UTF-8")
            }
        } catch (_: IllegalArgumentException) { throw Rejected() }
        val csrf = fields.remove("form_token")
        if (panel != null && path == "/pair") {
            requireHttp(csrf == formToken && fields.keys == setOf("pin"), 403)
            verifyPin(fields.remove("pin"))
            val session = sessions.issue(socket.inetAddress.hostAddress.orEmpty())
            respond(socket, 303, "<p><a href='/'>Continue</a></p>", location = "/",
                cookie = "luna_session=${session.token}; Path=/; HttpOnly; SameSite=Strict; Max-Age=1800")
            return
        }
        requireHttp(panel == null || browser != null, 403, "Pair with the TV first.")
        requireHttp(csrf == (browser?.csrf ?: formToken), 403, "Refresh the page and submit again.")
        if (panel != null && path == "/logout") {
            requireHttp(fields.isEmpty())
            sessions.clear()
            respond(socket, 303, "<p>Signed out.</p>", location = "/",
                cookie = "luna_session=; Path=/; HttpOnly; SameSite=Strict; Max-Age=0")
            return
        }
        if (panelRoute) {
            val section = path.removePrefix("/panel/")
            requireHttp(LanSettingsPanel.validSection(section), 404)
            takeWrite(settings = true)
            val saved = try { checkNotNull(panel).update(section, fields.toMap()) }
                catch (_: IllegalArgumentException) { false }
            requireHttp(saved, 400, "Invalid or unavailable setting. Refresh and check the saved value.")
            val destination = when {
                section.startsWith("add/") -> "/panel/playlists"
                section.startsWith("connection/") -> "/panel/source/" + section.substringAfter('/')
                section.startsWith("feed/") && fields["field"] == "refresh" -> path
                section.startsWith("feed/") -> "/panel/guide/feeds"
                section.startsWith("mapping/") -> "/panel/bindings/" + section.split('/')[1]
                section.startsWith("channels/") -> path + "?" + listOf("q", "filter", "page").joinToString("&") { key ->
                    key + "=" + java.net.URLEncoder.encode(fields[key].orEmpty(), "UTF-8")
                }
                section.startsWith("source/") && fields["field"] == "delete" && fields["value"] == "confirm" -> "/panel/playlists"
                else -> path
            }
            respond(socket, 303, "<p>Saved.</p>", location = destination)
            return
        }
        if (accessPin != null && panel == null) {
            verifyPin(fields.remove("pin"))
        }
        val payload = try {
            val url = fields["url"]?.trim() ?: throw Rejected()
            require(url.length <= 8192 && PlaylistStreamPolicy.validUrl(url))
            if (request[1] == "/playlist") {
                require(fields.keys == setOf("name", "url"))
                LanImportRequest.Playlist(SourceInput.name(fields.getValue("name")), SourceInput.validate(SourceKind.M3U, Connection(url)).endpoint)
            } else {
                require(fields.keys == setOf("url"))
                LanImportRequest.Guide(GuideFeeds.validate(listOf(url)).single())
            }
        } catch (_: IllegalArgumentException) { throw Rejected() }
        takeWrite()
        val result = handle(payload)
        val (status, message) = when (result) {
            LanImportResult.SAVED -> 200 to "Source saved."
            LanImportResult.IMPORTED -> 200 to "Playlist saved and imported."
            LanImportResult.SAVED_IMPORT_FAILED -> 202 to "Playlist saved. Import failed; retry in LunaTV settings."
            LanImportResult.FAILED -> 500 to "Could not save source."
        }
        respond(socket, status, "<p>$message</p><p><a href='/'>Add another source</a></p>")
    }

    private fun verifyPin(supplied: String?) {
        val expected = checkNotNull(accessPin)
        val now = System.nanoTime()
        if (now - pinWindow >= TimeUnit.MINUTES.toNanos(1)) {
            pinWindow = now
            failedPins = 0
        }
        requireHttp(totalFailedPins < 20, 429, "Too many incorrect PIN attempts. Restart the local server on the TV.")
        requireHttp(failedPins < 5, 429, "Too many incorrect PIN attempts. Try again in a minute.")
        if (!java.security.MessageDigest.isEqual(expected.toByteArray(Charsets.UTF_8),
                supplied.orEmpty().toByteArray(Charsets.UTF_8))) {
            failedPins++
            totalFailedPins++
            throw Rejected(403, "Enter the PIN shown in LunaTV settings.")
        }
    }

    private fun takeWrite(settings: Boolean = false) {
        requireHttp(!closed.get(), 503)
        val now = System.nanoTime()
        if (now - writeWindow >= TimeUnit.HOURS.toNanos(1)) {
            writeWindow = now
            writes = 0
            settingsWrites = 0
        }
        if (settings) { requireHttp(settingsWrites < 256, 429); settingsWrites++ }
        else { requireHttp(writes < 64, 429); writes++ }
    }

    private fun loginPage(): String {
        val chrome = panel?.chrome() ?: LanPanelChrome()
        return """<div class="login"><h2>${LanSettingsPanel.escape(chrome.login)}</h2>
<p class="hint">${LanSettingsPanel.escape(chrome.warning)}</p>
<form id="pair" method="post" action="/pair"><input type="hidden" name="form_token" value="$formToken">
<label>${LanSettingsPanel.escape(chrome.pin)}<input name="pin" type="password" inputmode="numeric" pattern="[0-9]{4}" required maxlength="4" autocomplete="off"></label>
<button type="submit">${LanSettingsPanel.escape(chrome.login)}</button></form></div>"""
    }

    private fun parseQuery(raw: String): Map<String, String> {
        requireHttp(raw.length <= 2048)
        val query = linkedMapOf<String, String>()
        if (raw.isEmpty()) return query
        try {
            for (part in raw.split('&')) {
                requireHttp('=' in part)
                val key = URLDecoder.decode(part.substringBefore('='), "UTF-8")
                val value = URLDecoder.decode(part.substringAfter('='), "UTF-8")
                requireHttp(key in setOf("q", "filter", "page") && key !in query &&
                    value.length <= 512 && value.none(Char::isISOControl))
                query[key] = value
            }
        } catch (_: IllegalArgumentException) { throw Rejected() }
        return query
    }

    private fun respondText(socket: Socket, status: Int, text: String) {
        val body = text.toByteArray(Charsets.UTF_8)
        val reason = if (status == 204) "No Content" else "OK"
        socket.getOutputStream().apply {
            write(("HTTP/1.1 $status $reason\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: ${body.size}\r\n" +
                "Connection: close\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\n\r\n").toByteArray(Charsets.US_ASCII))
            write(body); flush()
        }
    }

    private fun panelPage(section: String, csrf: String, query: Map<String, String>): String {
        val backend = checkNotNull(panel)
        val chrome = backend.chrome()
        val revision = backend.revision(section)
        val content = try { backend.renderQuery(section, csrf, query) } catch (_: IllegalArgumentException) { throw Rejected(404) }
        val root = backend.rootSection(section)
        val nav = backend.sections.entries.joinToString("") { (id, name) ->
            require(LanSettingsPanel.validSection(id))
            "<a href='/panel/$id' class='${if (root == id) "active" else ""}'${if (root == id) " aria-current='page'" else ""}>${LanPanelStyle.icon(id)}<span>${LanSettingsPanel.escape(name)}</span></a>"
        }
        val parent = backend.parentSection(section)?.also { require(LanSettingsPanel.validSection(it)) }
        val back = parent?.let { "<a class='back-row' href='/panel/$it'>‹ ${LanSettingsPanel.escape(chrome.back)}</a>" }.orEmpty()
        val title = LanSettingsPanel.escape(backend.sections[root] ?: chrome.title)
        val refresh = LanSettingsPanel.escape(chrome.refresh)
        val sync = revision?.let { " data-revision='${LanSettingsPanel.escape(it)}' data-revision-url='/revision/$section' data-auto-refresh='${backend.autoRefresh(section)}'" }.orEmpty()
        return """<div class="shell"><aside class="sidebar"><details id="menu" open><summary>$title</summary><nav>$nav</nav></details>
<form method="post" action="/logout"><input type="hidden" name="form_token" value="$csrf"><button>${LanSettingsPanel.escape(chrome.disconnect)}</button></form></aside>
<main$sync data-expired="${LanSettingsPanel.escape(chrome.expired)}" data-unavailable="${LanSettingsPanel.escape(chrome.unavailable)}">$back
<p id="changed" class="notice" hidden>${LanSettingsPanel.escape(chrome.changed)} <a href="/panel/$section" id="changed-refresh">$refresh</a></p>$content
<div class="footer"><small>${LanSettingsPanel.escape(chrome.connected)} · ${LanSettingsPanel.escape(chrome.session)}</small><a href="/panel/$section" id="refresh">$refresh</a></div></main></div>"""
    }

    private fun respond(socket: Socket, status: Int, content: String, location: String? = null, cookie: String? = null) {
        // Only this fixed local script is allowed; PIN never enters a GET request.
        val nonce = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") {
            (it.toInt() and 255).toString(16).padStart(2, '0')
        }
        val script = if (panel != null && status == 200) """<script nonce="$nonce">
(function(){var m=/^#pin=([0-9]{4})$/.exec(location.hash);if(!m)return;
history.replaceState(null,"",location.pathname+location.search);
var f=document.getElementById("pair");if(f){f.elements.pin.value=m[1];f.submit();}})();
(function(){var el=document.querySelector("[data-status]");if(!el)return;
var errors=0;
async function tick(){if(document.hidden){setTimeout(tick,4000);return;}
try{var r=await fetch(el.dataset.status,{cache:"no-store",credentials:"same-origin"});
if(r.status===403){el.textContent=document.querySelector("main").dataset.expired;return;}
if(r.status===204)return;if(!r.ok)throw Error();var t=await r.text();errors=0;el.textContent=t.replace(/^RUNNING · /,"");
if(!t.startsWith("RUNNING")){el.removeAttribute("data-status");return;}}catch(e){el.textContent=document.querySelector("main").dataset.unavailable;if(++errors>=3)return;}
setTimeout(tick,2500);}setTimeout(tick,1000);})();
(function(){document.documentElement.classList.add("js");
var menu=document.getElementById("menu");if(menu&&matchMedia("(max-width:680px)").matches)menu.open=false;
["refresh","changed-refresh"].forEach(function(id){var a=document.getElementById(id);if(a)a.href=location.pathname+location.search;});
document.addEventListener("change",function(e){var f=e.target.closest("form[data-auto]");if(f&&e.target.tagName==="SELECT"){if(f.requestSubmit)f.requestSubmit();else f.submit();}});
document.addEventListener("submit",function(e){var f=e.target;if(f.classList.contains("setting")||f.classList.contains("toggle-form")){
try{sessionStorage.setItem("lunaScroll",JSON.stringify({path:location.pathname,y:scrollY}));}catch(e){}}});
try{var raw=sessionStorage.getItem("lunaScroll");sessionStorage.removeItem("lunaScroll");if(raw){var pos=JSON.parse(raw);if(pos.path===location.pathname)scrollTo(0,pos.y);}}catch(e){}
})();
(function(){var main=document.querySelector("main[data-revision]");if(!main)return;
var dirty=false,sending=false,errors=0;
document.addEventListener("input",function(e){if(e.target.closest("form"))dirty=true;});
document.addEventListener("change",function(e){if(e.target.closest("form"))dirty=true;});
document.addEventListener("submit",function(){sending=true;});
function notice(text){var n=document.getElementById("changed");if(text)n.textContent=text;n.hidden=false;}
async function check(){if(sending)return;if(document.hidden){setTimeout(check,10000);return;}
try{var r=await fetch(main.dataset.revisionUrl,{cache:"no-store",credentials:"same-origin"});
if(r.status===403){notice(main.dataset.expired);return;}
if(r.status===204)return;if(!r.ok)throw Error();var rev=await r.text();errors=0;
if(rev!==main.dataset.revision){var a=document.activeElement;
if(!dirty&&!sending&&document.querySelector("[data-status]")){setTimeout(check,10000);return;}
if(!dirty&&!sending&&main.dataset.autoRefresh==="true"&&!(a&&/^(INPUT|SELECT|TEXTAREA|BUTTON)$/.test(a.tagName))&&!document.querySelector("details.confirm[open]")&&!document.querySelector("[data-status]")){
try{sessionStorage.setItem("lunaScroll",JSON.stringify({path:location.pathname,y:scrollY}));}catch(e){}
location.reload();return;}notice();return;}
}catch(e){if(++errors>=3)return;}
setTimeout(check,10000);}setTimeout(check,10000);
})();
</script>""" else ""
        val chrome = panel?.chrome() ?: LanPanelChrome()
        val body = ("<!doctype html><html lang='${LanSettingsPanel.escape(chrome.language)}'><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>" +
            "<title>LunaTV · ${LanSettingsPanel.escape(chrome.title)}</title><style>${LanPanelStyle.CSS}</style>" +
            "<header class='brand'><h1>LUNA TV</h1><span>${LanSettingsPanel.escape(chrome.title)}</span></header>$content$script</html>").toByteArray(Charsets.UTF_8)
        val reason = when (status) { 303 -> "See Other"; 200 -> "OK"; 202 -> "Accepted"; 403 -> "Forbidden"; 404 -> "Not Found"; 405 -> "Method Not Allowed"; 411 -> "Length Required"; 413 -> "Content Too Large"; 415 -> "Unsupported Media Type"; 429 -> "Too Many Requests"; 431 -> "Request Header Fields Too Large"; 503 -> "Service Unavailable"; 500 -> "Internal Server Error"; else -> "Bad Request" }
        val out = socket.getOutputStream()
        out.write(("HTTP/1.1 $status $reason\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${body.size}\r\n" +
            "Connection: close\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nX-Frame-Options: DENY\r\n" +
            (location?.let { "Location: $it\r\n" } ?: "") +
            (cookie?.let { "Set-Cookie: $it\r\n" } ?: "") +
            "Referrer-Policy: same-origin\r\nContent-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; script-src 'nonce-$nonce'; connect-src 'self'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'\r\n\r\n").toByteArray(Charsets.US_ASCII))
        out.write(body); out.flush()
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        sessions.clear()
        synchronized(lock) {
            runCatching { listener?.close() }
            runCatching { active?.close() }
            worker?.interrupt()
        }
    }

    companion object {
        private const val PAGE = """<p>Add sources to your TV. No existing settings are exposed.</p>
<fieldset><legend>M3U playlist</legend><form method="post" action="/playlist" accept-charset="UTF-8"><input type="hidden" name="form_token" value="FORM_TOKEN">PIN_FIELD
<label>Name<input name="name" required maxlength="120" autocomplete="off"></label>
<label>M3U URL<input name="url" type="url" required maxlength="8192" autocomplete="off" placeholder="https://..."></label>
<button type="submit">Add and import playlist</button></form></fieldset>
<fieldset><legend>Shared EPG</legend><form method="post" action="/epg" accept-charset="UTF-8"><input type="hidden" name="form_token" value="FORM_TOKEN">PIN_FIELD
<label>XMLTV / XMLTV.GZ URL<input name="url" type="url" required maxlength="8192" autocomplete="off" placeholder="https://..."></label>
<button type="submit">Add EPG source</button></form></fieldset>
<p>The server stays available while enabled in LunaTV. Turn it off when no longer needed.</p>"""
    }
}
