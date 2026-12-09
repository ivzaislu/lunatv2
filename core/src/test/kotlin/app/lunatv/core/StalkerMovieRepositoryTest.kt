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
    @Test fun verifiedQueryUsesServerParametersAndRejectsCrossQueryCursorAndUnsortedNextPage() = runBlocking {
        MockWebServer().use { server ->
            server.auth()
            server.reply("""{"js":{"total_items":2,"max_page_items":1,"data":[{"id":"z","name":"Zulu film","cmd":"z"}]}}""")
            server.reply("""{"js":{"total_items":2,"max_page_items":1,"data":[{"id":"a","name":"Alpha film","cmd":"a"}]}}""")
            api(server).use { client ->
                val repository = StalkerMovieRepository("source", "rev", { client },
                    supportsSearch = true, verifiedTitleOrder = true)
                val query = VodQuery("film", VodOrder.TITLE_ASC)
                val first = repository.queryPage(MediaKind.MOVIE, "7", query, null)
                assertEquals("z", first.items.single().key.mediaId)
                try {
                    repository.queryPage(MediaKind.MOVIE, "7", query.copy(text = "other"), first.next)
                    fail("cross-query cursor accepted")
                } catch (_: IllegalArgumentException) { }
                val error = try {
                    repository.queryPage(MediaKind.MOVIE, "7", query, first.next)
                    error("Expected unordered page rejection")
                } catch (e: ProviderException) { e }
                assertEquals(ProviderFailure.UNSUPPORTED, error.reason)
                repeat(2) { server.takeRequest() }
                repeat(2) {
                    val url = server.takeRequest().requestUrl!!
                    assertEquals("film", url.queryParameter("search"))
                    assertEquals("name", url.queryParameter("sortby"))
                    assertEquals("7", url.queryParameter("category"))
                    assertEquals((it + 1).toString(), url.queryParameter("p"))
                }
            }
        }
    }

    @Test fun ignoredSearchIsNotSilentlyFilteredAndUnverifiedQueryDoesNotUseNetwork() = runBlocking {
        MockWebServer().use { server ->
            server.auth()
            server.reply("""{"js":{"total_items":1,"max_page_items":1,"data":[{"id":"a","name":"Unrelated","cmd":"a"}]}}""")
            api(server).use { client ->
                val query = VodQuery("wanted")
                val default = StalkerMovieRepository("source", "rev", { client })
                val enabled = StalkerMovieRepository("source", "rev", { client }, supportsSearch = true)
                for (repository in listOf(default, enabled)) {
                    val error = try {
                        repository.queryPage(MediaKind.MOVIE, null, query, null)
                        error("Expected unsupported search")
                    } catch (e: ProviderException) { e }
                    assertEquals(ProviderFailure.UNSUPPORTED, error.reason)
                    if (repository === default) assertEquals(0, server.requestCount)
                }
                assertEquals(3, server.requestCount)
            }
        }
    }

    @Test fun summaryReadsOnlyCategoriesAndFirstRawPage() = runBlocking {
        MockWebServer().use { server ->
            server.auth()
            server.reply("""{"js":[{"id":"7","title":"Drama"}]}""")
            server.reply("""{"js":{"total_items":100,"max_page_items":2,"data":[{"id":"movie","name":"Movie","cmd":"opaque"},{"id":"series","is_series":1,"series":[1,2]}]}}""")
            api(server).use { client ->
                val repository = StalkerMovieRepository("source", "rev", { client })
                val summary = repository.categorySummary(MediaKind.MOVIE)
                assertEquals(listOf(VodCategory("7", "Drama")), summary.categories)
                assertEquals(100L, summary.endpointCounts["vod"])
                assertEquals(4, server.requestCount)
                repeat(2) { server.takeRequest() }
                assertEquals("get_categories", server.takeRequest().requestUrl!!.queryParameter("action"))
                val request = server.takeRequest().requestUrl!!
                assertEquals("1", request.queryParameter("p"))
                assertEquals("get_ordered_list", request.queryParameter("action"))
            }
        }
    }

    @Test fun summaryKeepsUnknownCountInsteadOfScanningOrInventingZero() = runBlocking {
        MockWebServer().use { server ->
            server.auth()
            server.reply("""{"js":[{"id":"7","title":"Drama"}]}""")
            server.reply("""{"js":{"total_items":99,"max_page_items":10,"data":[]}}""")
            api(server).use { client ->
                val summary = StalkerMovieRepository("source", "rev", { client }).categorySummary(MediaKind.MOVIE)
                assertTrue(summary.endpointCounts.containsKey("vod"))
                assertNull(summary.endpointCounts["vod"])
                assertEquals(4, server.requestCount)
            }
        }
    }

}
