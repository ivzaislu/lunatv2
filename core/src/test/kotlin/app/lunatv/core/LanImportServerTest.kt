package app.lunatv.core

import java.net.Inet4Address
import java.net.InetAddress
import java.net.Socket
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.*
import org.junit.Test

class LanImportServerTest {
    private val loopback = InetAddress.getByName("127.0.0.1") as Inet4Address
    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8")
    private fun send(server: LanImportServer, request: String): String {
        val uri = URI(server.url)
        return Socket(uri.host, uri.port).use { socket ->
            socket.soTimeout = 3000
            socket.getOutputStream().write(request.toByteArray(Charsets.UTF_8))
            socket.getOutputStream().flush()
            socket.shutdownOutput()
            socket.getInputStream().bufferedReader(Charsets.UTF_8).readText()
        }
    }
    private fun token(server: LanImportServer): String {
        val page = send(server, "GET / HTTP/1.1\r\nHost: ${URI(server.url).authority}\r\n\r\n")
        return Regex("""name="form_token" value="([a-f0-9]+)"""").find(page)!!.groupValues[1]
    }
    private fun post(server: LanImportServer, path: String, body: String, origin: String? = server.url,
                     host: String = URI(server.url).authority, extra: String = "", validToken: Boolean = true): String {
        val data = "form_token=" + (if (validToken) token(server) else "invalid") + "&" + body
        val originHeader = if (origin == null) "" else "Origin: $origin\r\n"
        return send(server, "POST $path HTTP/1.1\r\nHost: $host\r\n" + originHeader +
            "Content-Type: application/x-www-form-urlencoded\r\nContent-Length: ${data.toByteArray().size}\r\n$extra\r\n$data")
    }

    @Test fun servesFormsAndAcceptsOnlyValidatedSourceAdds() {
        val received = CopyOnWriteArrayList<LanImportRequest>()
        LanImportServer(loopback, 8, 0) { received.add(it); LanImportResult.SAVED }.use { server ->
            server.start()
            val page = send(server, "GET / HTTP/1.1\r\nHost: ${URI(server.url).authority}\r\n\r\n")
            assertTrue(page.startsWith("HTTP/1.1 200"))
            assertTrue(page.contains("action=\"/playlist\""))
            assertTrue(page.contains("action=\"/epg\""))
            assertTrue(page.contains("Cache-Control: no-store"))
            val secretUrl = "https://provider.example/list?token=secret"
            val response = post(server, "/playlist", "name=${encode("Каналы")}&url=${encode(secretUrl)}")
            assertTrue(response.startsWith("HTTP/1.1 200"))
            assertFalse(response.contains("secret"))
            val playlist = received.single() as LanImportRequest.Playlist
            assertEquals("Каналы", playlist.name)
            assertEquals(secretUrl, playlist.url)
            assertTrue(post(server, "/epg", "url=${encode("https://example.com/guide.xml.gz")}").startsWith("HTTP/1.1 200"))
            assertTrue(received.last() is LanImportRequest.Guide)
            assertFalse(received.toString().contains("secret"))
        }
    }

    @Test fun rejectsCrossOriginWrongHostUnsafeUrlsAndOtherOperations() {
        val received = CopyOnWriteArrayList<LanImportRequest>()
        LanImportServer(loopback, 8, 0) { received.add(it); LanImportResult.SAVED }.use { server ->
            server.start()
            val form = "url=${encode("https://example.com/guide.xml")}"
            assertTrue(post(server, "/epg", form, origin = "http://attacker.example").startsWith("HTTP/1.1 403"))
            assertTrue(post(server, "/epg", form, host = "attacker.example").startsWith("HTTP/1.1 403"))
            assertTrue(post(server, "/epg", form, extra = "Sec-Fetch-Site: cross-site\r\n").startsWith("HTTP/1.1 403"))
            assertTrue(post(server, "/epg", "url=${encode("file:///data/local/tmp/a")}").startsWith("HTTP/1.1 400"))
            assertTrue(post(server, "/epg", "$form&$form").startsWith("HTTP/1.1 400"))
            assertTrue(post(server, "/settings", form).startsWith("HTTP/1.1 404"))
            assertTrue(post(server, "/epg", form, extra = "Transfer-Encoding: chunked\r\n").startsWith("HTTP/1.1 400"))
            assertTrue(post(server, "/epg", form, origin = "null", validToken = false).startsWith("HTTP/1.1 403"))
            assertTrue(received.isEmpty())
        }
    }

    @Test fun acceptsBrowserNullOrMissingOriginWithFreshFormToken() {
        val received = CopyOnWriteArrayList<LanImportRequest>()
        LanImportServer(loopback, 8, 0) { received.add(it); LanImportResult.SAVED }.use { server ->
            server.start()
            val form = "url=${encode("https://example.com/guide.xml.gz?key=a&mode=b")}"
            val response = post(server, "/epg", form, origin = "null")
            assertTrue(response.startsWith("HTTP/1.1 200"))
            assertTrue(post(server, "/playlist", "name=TV&$form", origin = null,
                extra = "User-Agent: Mozilla/5.0\r\nAccept-Language: ru,en;q=0.9\r\n").startsWith("HTTP/1.1 200"))
            assertEquals(2, received.size)
            assertEquals("https://example.com/guide.xml.gz?key=a&mode=b", (received[0] as LanImportRequest.Guide).url)
        }
    }

    @Test fun privateNetworkPolicyAndPortReleasedOnClose() {
        fun ip(value: String) = InetAddress.getByName(value)
        assertTrue(LanImportPolicy.privateIpv4(ip("192.168.1.2")))
        assertTrue(LanImportPolicy.privateIpv4(ip("172.31.0.1")))
        assertFalse(LanImportPolicy.privateIpv4(ip("172.32.0.1")))
        assertFalse(LanImportPolicy.privateIpv4(ip("8.8.8.8")))
        assertTrue(LanImportPolicy.sameSubnet(ip("192.168.1.2") as Inet4Address, ip("192.168.1.44"), 24))
        assertFalse(LanImportPolicy.sameSubnet(ip("192.168.1.2") as Inet4Address, ip("192.168.2.44"), 24))
        val server = LanImportServer(loopback, 8, 0) { LanImportResult.SAVED }
        server.start()
        assertTrue(server.isListening)
        server.close()
        // Assert this actual ServerSocket closed, not whether an unrelated process
        // has already bound the released ephemeral port.
        assertFalse(server.isListening)
        assertThrows(IllegalStateException::class.java) { server.start() }
        LanImportServer(loopback, 8, 0) { LanImportResult.SAVED }.use {
            it.start()
            assertTrue(it.isListening)
        }
        assertEquals(9118, LanImportPolicy.PORT)
    }
    @Test fun persistentServerRequiresTvPinAndNeverExposesItInForms() {
        val received = CopyOnWriteArrayList<LanImportRequest>()
        val pin = "1234"
        LanImportServer(loopback, 8, 0, accessPin = pin) { received.add(it); LanImportResult.SAVED }.use { server ->
            server.start()
            val page = send(server, "GET / HTTP/1.1\r\nHost: ${URI(server.url).authority}\r\n\r\n")
            assertTrue(page.contains("name=\"pin\""))
            assertFalse(page.contains("value=\"$pin\""))
            val form = "url=${encode("https://example.com/guide.xml")}"
            assertTrue(post(server, "/epg", form).startsWith("HTTP/1.1 403"))
            assertTrue(post(server, "/epg", "$form&pin=0000").startsWith("HTTP/1.1 403"))
            assertTrue(received.isEmpty())
            assertTrue(post(server, "/epg", "$form&pin=$pin").startsWith("HTTP/1.1 200"))
            assertTrue(post(server, "/playlist", "name=TV&$form&pin=$pin").startsWith("HTTP/1.1 200"))
            assertEquals(2, received.size)
            repeat(3) { assertTrue(post(server, "/epg", "$form&pin=0000").startsWith("HTTP/1.1 403")) }
            assertTrue(post(server, "/epg", "$form&pin=$pin").startsWith("HTTP/1.1 429"))
            assertEquals(2, received.size)
        }
    }


    @Test fun panelRequiresPairingCookieAndSessionCsrfForEveryWrite() {
        val changes = CopyOnWriteArrayList<Map<String, String>>()
        val panel = object : LanSettingsPanel {
            override val sections = mapOf("playlists" to "Playlists", "playback" to "Playback")
            override fun render(section: String, csrf: String) =
                """<p>PRIVATE_PANEL_DATA</p><input name="form_token" value="$csrf">"""
            override fun revision(section: String): String? = if (section == "playback") "12" else null
            override fun autoRefresh(section: String): Boolean = section == "playback"
            override fun status(section: String): String? =
                if (section == "playlists") "RUNNING · 12" else null
            override fun renderQuery(section: String, csrf: String, query: Map<String, String>): String {
                if (section == "bindings/source") return LanSettingsPanel.escape(query["q"].orEmpty())
                return super.renderQuery(section, csrf, query)
            }
            override fun update(section: String, fields: Map<String, String>): Boolean {
                if (section != "playback" || fields != mapOf("field" to "buffer", "value" to "FAST")) return false
                changes.add(fields)
                return true
            }
        }
        LanImportServer(loopback, 8, 0, accessPin = "1234", panel = panel) { LanImportResult.SAVED }.use { server ->
            server.start()
            val host = URI(server.url).authority
            fun get(path: String, cookie: String = "") = send(server,
                "GET $path HTTP/1.1\r\nHost: $host\r\n$cookie\r\n")
            fun submit(path: String, body: String, cookie: String = "", origin: String = server.url) =
                send(server, "POST $path HTTP/1.1\r\nHost: $host\r\nOrigin: $origin\r\n" +
                    "Content-Type: application/x-www-form-urlencoded\r\nContent-Length: ${body.toByteArray().size}\r\n$cookie\r\n$body")
            val login = get("/")
            val publicToken = token(server)
            assertFalse(login.contains("PRIVATE_PANEL_DATA"))
            assertFalse(get("/panel/playback").contains("PRIVATE_PANEL_DATA"))
            assertFalse(get("/playlist").contains("action=\"/playlist\""))
            assertTrue(get("/status/playlists").startsWith("HTTP/1.1 403"))
            assertTrue(get("/revision/playback").startsWith("HTTP/1.1 403"))
            val change = "&field=buffer&value=FAST"
            assertTrue(submit("/panel/playback", "form_token=$publicToken$change").startsWith("HTTP/1.1 403"))
            assertEquals(server.url + "/#pin=1234", LanImportPolicy.pairingUrl(server.url, "1234"))
            assertEquals(server.url + "/#pin=0042", LanImportPolicy.pairingUrl(server.url, "0042"))
            assertThrows(IllegalArgumentException::class.java) { LanImportPolicy.pairingUrl(server.url, "12345678") }
            assertTrue(login.contains("history.replaceState"))
            assertTrue(login.contains("f.submit()"))
            assertFalse(login.contains("value=\"1234\""))
            val pair = submit("/pair", "form_token=$publicToken&pin=1234")
            assertTrue(pair.startsWith("HTTP/1.1 303"))
            assertTrue(pair.contains("HttpOnly; SameSite=Strict; Max-Age=1800"))
            val cookie = "Cookie: " + Regex("Set-Cookie: (luna_session=[a-f0-9]+)").find(pair)!!.groupValues[1] + "\r\n"
            val page = get("/panel/playback", cookie)
            assertTrue(page.contains("PRIVATE_PANEL_DATA"))
            assertTrue(page.contains("class=\"shell\""))
            assertTrue(page.contains("aria-current=\'page\'"))
            assertTrue(page.contains("data-revision=\'12\'"))
            assertTrue(get("/revision/playback", cookie).endsWith("12"))
            assertTrue(get("/revision/guide", cookie).startsWith("HTTP/1.1 204"))
            val progress = get("/status/playlists", cookie)
            assertTrue(progress.startsWith("HTTP/1.1 200"))
            assertTrue(progress.contains("Content-Type: text/plain; charset=utf-8"))
            assertTrue(progress.endsWith("RUNNING · 12"))
            assertTrue(get("/status/guide", cookie).startsWith("HTTP/1.1 204"))
            assertTrue(get("/panel/bindings/source?q=" + encode("<TV>"), cookie).contains("&lt;TV&gt;"))
            assertTrue(get("/panel/bindings/source?q=a&q=b", cookie).startsWith("HTTP/1.1 400"))
            assertTrue(get("/panel/bindings/source?token=secret", cookie).startsWith("HTTP/1.1 400"))
            assertTrue(get("/panel/playback?q=abc", cookie).startsWith("HTTP/1.1 400"))
            val csrf = Regex("""name="form_token" value="([a-f0-9]+)"""").find(page)!!.groupValues[1]
            assertNotEquals(publicToken, csrf)
            val importPage = get("/playlist", cookie)
            assertFalse(importPage.contains("name=\"pin\""))
            assertTrue(submit("/epg", "form_token=$csrf&url=${encode("https://example.test/guide.xml")}", cookie)
                .startsWith("HTTP/1.1 200"))
            assertTrue(submit("/playlist", "form_token=$csrf&name=TV&url=${encode("https://example.test/live.m3u")}", cookie)
                .startsWith("HTTP/1.1 200"))
            assertTrue(submit("/panel/playback", "form_token=$publicToken$change", cookie).startsWith("HTTP/1.1 403"))
            assertTrue(submit("/panel/playback", "form_token=$csrf$change", cookie, "http://foreign.test").startsWith("HTTP/1.1 403"))
            assertTrue(submit("/panel/playback", "form_token=$csrf&field=password&value=secret", cookie).startsWith("HTTP/1.1 400"))
            assertTrue(changes.isEmpty())
            assertTrue(submit("/panel/playback", "form_token=$csrf$change", cookie).startsWith("HTTP/1.1 303"))
            assertEquals(1, changes.size)
            assertTrue(submit("/logout", "form_token=$csrf", cookie).startsWith("HTTP/1.1 303"))
            assertFalse(get("/panel/playback", cookie).contains("PRIVATE_PANEL_DATA"))
            assertTrue(get("/status/playlists", cookie).startsWith("HTTP/1.1 403"))
            assertTrue(get("/revision/playback", cookie).startsWith("HTTP/1.1 403"))
            assertTrue(submit("/panel/playback", "form_token=$csrf$change", cookie).startsWith("HTTP/1.1 403"))
        }
    }

    @Test fun browserSessionExpiresAndNewPairingRevokesPreviousBrowser() {
        var clock = 0L
        val sessions = LanBrowserSession { clock }
        val first = sessions.issue("192.168.1.2")
        val cookie = "luna_session=${first.token}"
        assertNotNull(sessions.find(cookie, "192.168.1.2"))
        assertNull(sessions.find(cookie, "192.168.1.3"))
        val second = sessions.issue("192.168.1.2")
        assertNull(sessions.find(cookie, "192.168.1.2"))
        clock = java.util.concurrent.TimeUnit.MINUTES.toNanos(30)
        assertNull(sessions.find("luna_session=${second.token}", "192.168.1.2"))
        assertEquals("&lt;script&gt;&amp;&#39;&quot;", LanSettingsPanel.escape("<script>&'\""))
        assertFalse(LanSettingsPanel.validSection("../settings"))
        assertFalse(LanSettingsPanel.validSection("source/a?secret"))
    }

}
