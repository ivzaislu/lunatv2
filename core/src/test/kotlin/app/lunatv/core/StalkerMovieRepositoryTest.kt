package app.lunatv.core

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class StalkerMovieRepositoryTest {
    private fun MockWebServer.reply(body: String) { enqueue(MockResponse().setBody(body)) }
    private fun MockWebServer.auth() {
        reply("""{"js":{"token":"portal-token"}}""")
        reply("""{"js":{"id":"registered","auth":1}}""")
    }
    private fun api(server: MockWebServer) = StalkerApi(
        Connection(server.url("/portal.php").toString(), mac = "00:1A:79:11:22:33"))

    @Test fun legacyPagesAreSkippedAndMovieKeysResolveWithoutAnotherCatalogRequest() = runBlocking {
        MockWebServer().use { server ->
            server.auth()
            server.reply("""{"js":{"total_items":3,"max_page_items":1,"data":[{"id":"s","name":"Show","is_series":1}]}}""")
            server.reply("""{"js":{"total_items":3,"max_page_items":1,"data":[{"id":"a","name":"A","cmd":"opaque-a"}]}}""")
            server.reply("""{"js":{"total_items":3,"max_page_items":1,"data":[{"id":"b","name":"B","cmd":"opaque-b"}]}}""")
            server.reply("""{"js":{"cmd":"https://media.test/a.mp4?token=first"}}""")
            server.reply("""{"js":"https://media.test/a.mp4?token=second"}""")
            api(server).use { client ->
                val repository = StalkerMovieRepository("source", "rev", { client })
                val first = repository.page(MediaKind.MOVIE, "7", null)
                val key = first.items.single().key
                assertEquals(VodKey("source", MediaKind.MOVIE, "a"), key)
                assertNull(first.total)
                assertNotNull(first.next)
                val other = StalkerMovieRepository("other", "rev", { client })
                try {
                    other.page(MediaKind.MOVIE, "7", first.next)
                    fail("foreign cursor accepted")
                } catch (_: IllegalArgumentException) { }
                val second = repository.page(MediaKind.MOVIE, "7", first.next)
                assertEquals("b", second.items.single().key.mediaId)
                assertNull(second.next)
                assertEquals("A", repository.details(key).title)
                assertFalse(repository.supportsSearch)
                assertTrue(repository.supportsTmdb(key))
                assertNotEquals(repository.resolve(key).url, repository.resolve(key).url)
                assertEquals(7, server.requestCount)
            }
        }
    }
    @Test fun coldHistoryUsesExactIdEvenIfPortalIgnoresLookup() = runBlocking {
        MockWebServer().use { server ->
            server.auth()
            server.reply("""{"js":[{"id":"wrong","name":"Same title","cmd":"wrong"}]}""")
            server.reply("""{"js":{"total_items":1,"max_page_items":1,"data":[{"id":"right","name":"Same title","cmd":"right"}]}}""")
            server.reply("""{"js":{"cmd":"https://media.test/right.mp4"}}""")
            api(server).use { client ->
                val repository = StalkerMovieRepository("source", "rev", { client }, titleHint = "Same title")
                val key = VodKey("source", MediaKind.MOVIE, "right")
                assertEquals(key, repository.details(key).key)
                assertEquals("https://media.test/right.mp4", repository.resolve(key).url)
                repeat(2) { server.takeRequest() }
                assertEquals("right", server.takeRequest().requestUrl!!.queryParameter("movie_id"))
                assertEquals("Same title", server.takeRequest().requestUrl!!.queryParameter("search"))
                assertEquals("right", server.takeRequest().requestUrl!!.queryParameter("cmd"))
            }
        }
    }
    @Test fun repeatingLegacyOnlyPageFailsInsteadOfPublishingEmptySuccess() = runBlocking {
        MockWebServer().use { server ->
            server.auth()
            repeat(2) { server.reply("""{"js":[{"id":"s","name":"Show","is_series":1}]}""") }
            api(server).use { client ->
                val repository = StalkerMovieRepository("source", "rev", { client })
                val error = try { repository.page(MediaKind.MOVIE, null, null); error("Expected failure") }
                    catch (e: ProviderException) { e }
                assertEquals(ProviderFailure.INCOMPLETE, error.reason)
                assertEquals(4, server.requestCount)
            }
        }
    }
}
