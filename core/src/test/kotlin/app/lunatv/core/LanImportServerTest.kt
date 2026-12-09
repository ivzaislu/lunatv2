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
        val pin = "12345678"
        LanImportServer(loopback, 8, 0, accessPin = pin) { received.add(it); LanImportResult.SAVED }.use { server ->
            server.start()
            val page = send(server, "GET / HTTP/1.1\r\nHost: ${URI(server.url).authority}\r\n\r\n")
            assertTrue(page.contains("name=\"pin\""))
            assertFalse(page.contains(pin))
            val form = "url=${encode("https://example.com/guide.xml")}"
            assertTrue(post(server, "/epg", form).startsWith("HTTP/1.1 403"))
            assertTrue(post(server, "/epg", "$form&pin=00000000").startsWith("HTTP/1.1 403"))
            assertTrue(received.isEmpty())
            assertTrue(post(server, "/epg", "$form&pin=$pin").startsWith("HTTP/1.1 200"))
            assertTrue(post(server, "/playlist", "name=TV&$form&pin=$pin").startsWith("HTTP/1.1 200"))
            assertEquals(2, received.size)
            repeat(3) { assertTrue(post(server, "/epg", "$form&pin=00000000").startsWith("HTTP/1.1 403")) }
            assertTrue(post(server, "/epg", "$form&pin=$pin").startsWith("HTTP/1.1 429"))
            assertEquals(2, received.size)
        }
    }

}
