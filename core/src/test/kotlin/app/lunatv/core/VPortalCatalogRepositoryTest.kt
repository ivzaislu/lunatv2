package app.lunatv.core

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class VPortalCatalogRepositoryTest {
    private fun MockWebServer.reply(json: String) = enqueue(MockResponse().setBody(json))
    private fun repository(server: MockWebServer): VPortalCatalogRepository {
        val api = VPortalApi(Connection(server.url("/").toString(), portalKey = "secret"))
        return VPortalCatalogRepository("source", "revision", { api })
    }

    @Test fun mixedSearchKeepsMovieSeriesAndUnresolvedContainerWithoutExtraCalls() = runBlocking {
        MockWebServer().use { server ->
            val repo = repository(server)
            server.reply("""{"type":"category","items":[
                {"type":"stream","title":"Фильм","request":{"cmd":"flick","fid":1}},
                {"type":"multistream","title":"Шоу. Сезон 1.","request":{"cmd":"flick","fid":2}},
                {"type":"multistream","title":"Шоу. Сезон 2.","request":{"cmd":"flick","fid":3}},
                {"type":"multistream","title":"Контейнер","request":{"cmd":"flick","fid":4}}]}""")
            val page = repo.queryPage(MediaKind.MOVIE, null, VodQuery(text = "Test"), null)
            assertEquals(listOf(MediaKind.MOVIE, MediaKind.SERIES, MediaKind.MOVIE), page.items.map { it.key.kind })
            assertEquals(listOf(false, false, true), page.items.map { it.needsKindResolution })
            assertEquals(1, server.requestCount)
            val container = page.items.last()
            assertEquals(container, repo.details(container))
            assertEquals(1, server.requestCount)
            server.reply("""{"type":"multistream","items":[{"type":"stream","title":"Серия 1","request":{"cmd":"flick","fid":41}}]}""")
            val resolved = repo.openCatalogItem(container)
            assertEquals(MediaKind.SERIES, resolved.key.kind)
            assertFalse(resolved.needsKindResolution)
            assertEquals(container.key, resolved.catalogAlias)
            val cursor = PageCursor("next")
            val feed = VodFeed(items = listOf(resolved), next = cursor, started = true)
            assertEquals(listOf(resolved), feed.append(cursor, VodPage(listOf(container))).items)
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun differentlyNamedSingleStreamOpensAsMovieAndResolvesFresh() = runBlocking {
        MockWebServer().use { server ->
            val repo = repository(server)
            server.reply("""{"type":"category","items":[{"type":"multistream","title":"Фильм","request":{"cmd":"flick","fid":10}}]}""")
            val listed = repo.queryPage(MediaKind.MOVIE, null, VodQuery(text = "Фильм"), null).items.single()
            assertTrue(listed.needsKindResolution)
            assertEquals(1, server.requestCount)
            server.reply("""{"type":"multistream","count":1,"items":[{"type":"stream","title":"HD 1080p","url":"https://stream.test/old"}]}""")
            val opened = repo.openCatalogItem(listed)
            assertEquals(listed.key, opened.key)
            assertEquals(MediaKind.MOVIE, opened.key.kind)
            assertFalse(opened.needsKindResolution)
            assertEquals(2, server.requestCount)
            server.reply("""{"type":"multistream","items":[{"type":"stream","title":"Другой релиз","url":"https://stream.test/fresh"}]}""")
            assertEquals("https://stream.test/fresh", repo.resolve(opened).url)
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun originalCategoriesRemainAvailableAndMovieContainerKeepsExactKey() = runBlocking {
        MockWebServer().use { server ->
            val repo = repository(server)
            server.reply("""{"type":"videoportal","items":[
                {"type":"category","title":"фильмы","request":{"cmd":"flicks","fid":1}},
                {"type":"category","title":"сериалы","request":{"cmd":"flicks","fid":2}}]}""")
            val categories = repo.categories(MediaKind.MOVIE)
            assertEquals(listOf("фильмы", "сериалы"), categories.map { it.title })
            server.reply("""{"type":"category","items":[{"type":"multistream","title":"Фильм","request":{"cmd":"flick","fid":10}}]}""")
            val row = repo.page(MediaKind.MOVIE, categories.last().id, null).items.single()
            assertTrue(row.needsKindResolution)
            server.reply("""{"type":"multistream","items":[{"type":"stream","title":"Фильм","request":{"cmd":"flick","fid":11}}]}""")
            val opened = repo.openCatalogItem(row)
            assertEquals(row.key, opened.key)
            assertFalse(opened.needsKindResolution)
            assertEquals(3, server.requestCount)
        }
    }
}
