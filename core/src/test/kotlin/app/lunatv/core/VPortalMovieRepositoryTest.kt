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

    @Test fun savedScopedDirectMovieUsesCategoryAndNeverTitleOnlyMatch() = runBlocking {
        MockWebServer().use { server ->
            val api = VPortalApi(Connection(server.url("/").toString(), portalKey = "secret"))
            val repo = repository(server)
            val root = """{"type":"videoportal","items":[{"type":"category","title":"Films","request":{"cmd":"films"}}]}"""
            server.reply(root)
            val category = repo.categories(MediaKind.MOVIE).single()
            server.reply("""{"type":"category","items":[{"type":"stream","title":"Film","url":"https://stream.test/expired"}]}""")
            val item = repo.page(MediaKind.MOVIE, category.id, null).items.single()
            val saved = LibraryItem.vod(item)
            val reopened = VPortalMovieRepository("source", "r", { api }, titleHint = saved.lookupTitle,
                categoryHint = saved.lookupCategoryId)
            server.reply("""{"type":"category","items":[{"type":"stream","title":"Film","url":"https://stream.test/other"}]}""")
            server.reply(root)
            server.reply("""{"type":"category","items":[{"type":"stream","title":"Film","url":"https://stream.test/refreshed"}]}""")
            assertEquals(item.key, reopened.details(item.key).key)
            assertEquals(5, server.requestCount)
        }
    }

    @Test fun providerMetadataKeepsTypedIdsAndDoesNotUseCategoryYearForTmdb() = runBlocking {
        MockWebServer().use { server ->
            val repo = repository(server)
            server.reply("""{"type":"category","count":1,"year":2024,"tmdb_id":999,"items":[{"type":"stream","title":"Film","tmdb_id":123,"imdb_id":"tt1234567","director":"Director","actors":"One, Two","request":{"cmd":"play","fid":"1"}}]}""")
            val item = repo.queryPage(MediaKind.MOVIE, null, VodQuery(text = "Film"), null).items.single()
            assertNull(item.year)
            assertEquals(ExternalMediaIds(MetadataKind.MOVIE, 123, "tt1234567"), item.providerMetadata.externalIds)
            assertEquals(listOf("Director"), item.providerMetadata.directors)
            assertEquals(listOf("One", "Two"), item.providerMetadata.cast)
        }
    }

    @Test fun movieContainerIsListedAndResolvedWithoutLoadingOtherCards() = runBlocking {
        MockWebServer().use { server ->
            val repo = repository(server)
            server.reply("""{"type":"videoportal","items":[{"type":"category","title":"фильмы","request":{"cmd":"flicks","fid":1}}]}""")
            server.reply("""{"type":"category","count":2,"items":[{"type":"multistream","title":"Короткий фильм","request":{"cmd":"flick","fid":10}},{"type":"stream","title":"Другой фильм","request":{"cmd":"flick","fid":11}}]}""")
            val items = repo.page(MediaKind.MOVIE, null, null).items
            assertEquals(2, items.size)
            assertEquals(2, server.requestCount)
            server.reply("""{"type":"multistream","title":"Короткий фильм","items":[{"type":"stream","title":"Короткий фильм","url":"https://stream.test/fresh","request":{"cmd":"flick","fid":12}}]}""")
            assertEquals("https://stream.test/fresh", repo.resolve(items.first()).url)
            assertEquals(3, server.requestCount)
            server.reply("""{"type":"multistream","title":"Короткий фильм","items":[{"type":"stream","title":"Серия 1","url":"https://stream.test/wrong"}]}""")
            try { repo.resolve(items.first()); fail("Must not play an arbitrary episode") }
            catch (e: ProviderException) { assertEquals(ProviderFailure.UNSUPPORTED, e.reason) }
        }
    }

    @Test fun explicitSearchChecksAmbiguousFlickContainer() = runBlocking {
        MockWebServer().use { server ->
            val repo = repository(server)
            server.reply("""{"type":"category","count":1,"items":[{"type":"multistream","title":"Короткий фильм","request":{"cmd":"flick","fid":10}}]}""")
            server.reply("""{"type":"multistream","items":[{"type":"stream","title":"Короткий фильм","url":"https://stream.test/fresh"}]}""")
            assertEquals("Короткий фильм", repo.queryPage(MediaKind.MOVIE, null, VodQuery(text = "Короткий фильм"), null).items.single().title)
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun shortSearchWithoutCountAcceptsResultsAndEmptyPage() = runBlocking {
        MockWebServer().use { server ->
            val repo = repository(server)
            server.reply("""{"type":"category","items":[{"type":"stream","title":"Film","request":{"cmd":"flick","fid":1}}]}""")
            val result = repo.queryPage(MediaKind.MOVIE, null, VodQuery(text = "Film"), null)
            assertEquals("Film", result.items.single().title)
            assertNull(result.next)
            assertNull(result.total)
            server.reply("""{"type":"category","items":[]}""")
            val empty = repo.queryPage(MediaKind.MOVIE, null, VodQuery(text = "Missing"), null)
            assertTrue(empty.items.isEmpty())
            assertNull(empty.next)
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun fullSearchWithoutContinuationOrCountRemainsIncomplete() = runBlocking {
        MockWebServer().use { server ->
            val repo = repository(server)
            val rows = (1..50).joinToString(",") {
                """{"type":"stream","title":"Film $it","request":{"cmd":"flick","fid":$it}}"""
            }
            server.reply("""{"type":"category","items":[$rows]}""")
            try {
                repo.queryPage(MediaKind.MOVIE, null, VodQuery(text = "Film"), null)
                fail("A full page without pagination evidence is not known complete")
            } catch (e: ProviderException) { assertEquals(ProviderFailure.INCOMPLETE, e.reason) }
            assertEquals(1, server.requestCount)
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
