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
    private fun post(server: LanImportServer, path: String, body: String, origin: String = server.url,
                     host: String = URI(server.url).authority, extra: String = ""): String =
        send(server, "POST $path HTTP/1.1\r\nHost: $host\r\nOrigin: $origin\r\n" +
            "Content-Type: application/x-www-form-urlencoded\r\nContent-Length: ${body.toByteArray().size}\r\n$extra\r\n$body")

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
            assertTrue(received.isEmpty())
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
        val port = URI(server.url).port
        server.close()
        LanImportServer(loopback, 8, port) { LanImportResult.SAVED }.use { it.start() }
        assertEquals(9118, LanImportPolicy.PORT)
    }
}
