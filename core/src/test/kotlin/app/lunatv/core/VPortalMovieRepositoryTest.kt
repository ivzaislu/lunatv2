package app.lunatv.core

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class VPortalMovieRepositoryTest {
    private fun MockWebServer.reply(json: String) = enqueue(MockResponse().setBody(json))
    private fun repository(server: MockWebServer, revision: String = "r", hint: String? = null): VPortalMovieRepository {
        val api = VPortalApi(Connection(server.url("/").toString(), portalKey = "secret"))
        return VPortalMovieRepository("source", revision, { api }, titleHint = hint)
    }
    @Test fun categoriesAndPagesLoadOnlyRequestedRoutesAndResolveFresh() = runBlocking {
        MockWebServer().use { server ->
            val repo = repository(server)
            server.reply("""{"type":"videoportal","items":[{"type":"category","title":"Films","request":{"cmd":"films"}},{"type":"category","title":"Other","request":{"cmd":"other"}}]}""")
            val category = repo.categories(MediaKind.MOVIE).first()
            assertEquals(1, server.requestCount)
            server.reply("""{"type":"category","count":2,"items":[{"type":"stream","title":"Film","fid":"a","request":{"cmd":"play","fid":"a"}},{"type":"next","request":{"offset":1}}]}""")
            val first = repo.page(MediaKind.MOVIE, category.id, null)
            assertEquals(2, server.requestCount)
            assertNotNull(first.next)
            assertEquals("Film", repo.details(first.items.single()).title)
            assertEquals(2, server.requestCount)
            server.reply("""{"type":"category","count":2,"items":[{"type":"stream","title":"Second","fid":"b","url":"https://stream.test/expired"}]}""")
            val second = repo.page(MediaKind.MOVIE, category.id, first.next)
            assertNull(second.next)
            assertFalse(second.items.single().providerRoute!!.contains("expired"))
            server.reply("""{"type":"stream","url":"https://stream.test/fresh"}""")
            assertEquals("https://stream.test/fresh", repo.resolve(first.items.single()).url)
            assertEquals(4, server.requestCount)
        }
    }

    @Test fun allSkipsSeriesAndSearchRestoresExactKeyWithoutFullScan() = runBlocking {
        MockWebServer().use { server ->
            val repo = repository(server)
            server.reply("""{"type":"videoportal","items":[{"type":"category","title":"Shows","request":{"cmd":"shows"}},{"type":"category","title":"Films","request":{"cmd":"films"}}]}""")
            server.reply("""{"type":"category","count":1,"items":[{"type":"multistream","title":"Show","request":{"cmd":"show"}}]}""")
            server.reply("""{"type":"category","count":1,"items":[{"type":"stream","title":"Film","request":{"cmd":"play","fid":"1"}}]}""")
            val item = repo.page(MediaKind.MOVIE, null, null).items.single()
            assertEquals(3, server.requestCount)
            val restored = repository(server, hint = "Film")
            server.reply("""{"type":"category","count":1,"items":[{"type":"stream","title":"Film","request":{"fid":"1","cmd":"play"}}]}""")
            assertEquals(item.key, restored.details(item.key).key)
            assertEquals(4, server.requestCount)
        }
    }

    @Test fun continuationCannotChangeSearchOrCrossRevision() = runBlocking {
        MockWebServer().use { server ->
            val repo = repository(server)
            server.reply("""{"type":"category","count":2,"items":[{"type":"stream","title":"Film","request":{"cmd":"play","fid":"1"}},{"type":"next","request":{"offset":1}}]}""")
            val query = VodQuery(text = "Film")
            val first = repo.queryPage(MediaKind.MOVIE, null, query, null)
            try {
                repository(server, "new").queryPage(MediaKind.MOVIE, null, query, first.next)
                fail("Cross-revision cursor")
            } catch (e: ProviderException) { assertEquals(ProviderFailure.INCOMPLETE, e.reason) }
            assertEquals(1, server.requestCount)
            server.reply("""{"type":"category","count":3,"items":[{"type":"stream","title":"Film2","request":{"cmd":"play","fid":"2"}},{"type":"next","request":{"offset":2,"query":"Other"}}]}""")
            try {
                repo.queryPage(MediaKind.MOVIE, null, query, first.next)
                fail("Changed search")
            } catch (e: ProviderException) { assertEquals(ProviderFailure.INCOMPLETE, e.reason) }
            assertEquals(2, server.requestCount)
        }
    }
}
