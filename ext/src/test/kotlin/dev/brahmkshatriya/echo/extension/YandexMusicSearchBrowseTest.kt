package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.common.models.Feed
import dev.brahmkshatriya.echo.common.models.Shelf
import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.common.models.User
import dev.brahmkshatriya.echo.extension.api.YandexMusicApi
import dev.brahmkshatriya.echo.extension.clients.YandexMusicSearchClient
import dev.brahmkshatriya.echo.extension.clients.YandexMusicArtistClient
import dev.brahmkshatriya.echo.extension.session.YandexMusicSession
import dev.brahmkshatriya.echo.extension.i18n.MenuLocalization
import dev.brahmkshatriya.echo.extension.ui.ShelfLayout
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class YandexMusicSearchBrowseTest {
    @Test fun shelfLayoutAppliesToBrowseCategoriesWithoutRemovingTheirLinks() = runBlocking {
        val api = YandexMusicApi(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = if (request.url.encodedPath == "/genres") {
                """{"result":[{"id":"rock","title":"Rock"}]}"""
            } else """{"result":{}}"""
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody()).build()
        }.build())
        val session = YandexMusicSession().apply {
            user = User("1", "Test", extras = mapOf(YandexMusicSession.TOKEN to "test"))
        }
        var layout = ShelfLayout.GRID
        val client = YandexMusicSearchClient(api, session, Feed.Buttons.EMPTY) { layout }
        suspend fun genres() = client.loadSearchFeed("").let { feed ->
            feed.getPagedData(feed.tabs.first()).pagedData.loadAll()
                .filterIsInstance<Shelf.Lists.Categories>().single { it.id == "browse-genres" }
        }

        val grid = genres()
        assertEquals(Shelf.Lists.Type.Grid, grid.type)
        layout = ShelfLayout.LINEAR
        val linear = genres()
        assertEquals(Shelf.Lists.Type.Linear, linear.type)
        assertEquals(grid.list.map { it.id }, linear.list.map { it.id })
        assertNotNull(linear.more)
        assertNotNull(linear.list.single().feed)
    }

    @Test fun artistFeedAddsPlayableClipsBelowAlbums() = runBlocking {
        val paths = mutableListOf<String>()
        val api = YandexMusicApi(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            paths.add(request.url.encodedPath)
            if (request.url.encodedPath.endsWith("artist-clips")) {
                assertEquals("DESKTOP_CLIENT", request.header("X-Yandex-Music-Client"))
                assertEquals(MenuLocalization.languageCode(), request.header("Accept-Language"))
            }
            val body = when {
                request.url.encodedPath.endsWith("brief-info") -> """{"result":{"artist":{"id":7,"name":"Artist","albums":[],"popularTracks":[]}}}"""
                request.url.encodedPath.endsWith("artist-clips") -> """{"items":[{"type":"clip","data":{"clip":{"id":42,"title":"Video","duration":12,"cover":{"uri":"https://example.com/cover"}},"artists":[{"id":7,"name":"Artist"}]}}],"pager":{"total":1}}"""
                else -> error("Unexpected route")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody()).build()
        }.build())
        val session = YandexMusicSession().apply {
            user = User("1", "Test", extras = mapOf(YandexMusicSession.TOKEN to "test"))
        }
        val artistClient = YandexMusicArtistClient(api, session, Feed.Buttons.EMPTY.copy(showPlayAndShuffle = true))
        val artist = artistClient.loadArtist(dev.brahmkshatriya.echo.common.models.Artist("7", "Artist"))
        val feed = artistClient.loadFeed(artist)
        val shelves = feed.getPagedData(null).pagedData.loadAll()
        val albumsIndex = shelves.indexOfFirst { it.id == "artist-discography" }
        val clipsIndex = shelves.indexOfFirst { it.id == "artist-clips" }
        assertTrue(albumsIndex >= 0)
        assertEquals(albumsIndex + 1, clipsIndex)
        val clipRow = shelves[clipsIndex] as Shelf.Lists.Items
        assertEquals(1, clipRow.list.size)
        val clip = clipRow.list.single() as Track
        val clipData = checkNotNull(clipRow.more).getPagedData(null)
        assertEquals(true, clipData.buttons?.showPlayAndShuffle)
        assertEquals("clip:42", (((clipData.pagedData.loadAll().single() as Shelf.Item).media) as Track).id)
        assertEquals("clip:42", clip.id)
        assertFalse(clip.extras.containsKey("yandexClipPlayerId"))
        assertEquals(listOf("/artists/7/brief-info", "/artists/7/brief-info", "/artists/7/blocks/artist-clips"), paths)
    }
    @Test fun blankSearchOffersPaginatedVideoRecommendations() = runBlocking {
        val pages = mutableListOf<String?>()
        val api = YandexMusicApi(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("GET", request.method)
            assertEquals("/clips/will/like", request.url.encodedPath)
            assertEquals("30", request.url.queryParameter("pageSize"))
            val page = request.url.queryParameter("page")
            pages.add(page)
            val id = if (page == "0") 42 else 43
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"result":{"clips":[{"clipId":$id,"title":"Example"}],"pager":{"total":31,"perPage":30}}}""".toResponseBody())
                .build()
        }.build())
        val session = YandexMusicSession().apply {
            user = User("1", "Test", extras = mapOf(YandexMusicSession.TOKEN to "test"))
        }
        val client = YandexMusicSearchClient(api, session, Feed.Buttons.EMPTY.copy(showPlayAndShuffle = true))
        val feed = client.loadSearchFeed("")
        assertEquals(listOf("explore", "podcasts", "clips"), feed.tabs.map { it.id })
        val data = feed.getPagedData(feed.tabs.last())
        assertEquals(true, data.buttons?.showPlayAndShuffle)
        assertTrue(pages.isEmpty())
        val first = data.pagedData.loadPage(null)
        val clip = (first.data.single() as Shelf.Item).media as Track
        assertEquals("clip:42", clip.id)
        assertEquals(Track.Type.Video, clip.type)
        assertEquals("1", first.continuation)
        val second = data.pagedData.loadPage(first.continuation)
        assertEquals("clip:43", ((second.data.single() as Shelf.Item).media as Track).id)
        assertNull(second.continuation)
        assertEquals(listOf("0", "1"), pages)
    }
}
