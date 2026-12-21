package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.common.models.Feed
import dev.brahmkshatriya.echo.common.models.ImageHolder.NetworkRequestImageHolder
import dev.brahmkshatriya.echo.common.models.Playlist
import dev.brahmkshatriya.echo.common.models.Shelf
import dev.brahmkshatriya.echo.common.models.User
import dev.brahmkshatriya.echo.extension.api.YandexMusicApi
import dev.brahmkshatriya.echo.extension.clients.YandexMusicLibraryClient
import dev.brahmkshatriya.echo.extension.clients.YandexMusicPlaylistClient
import dev.brahmkshatriya.echo.extension.session.YandexMusicSession
import kotlinx.coroutines.runBlocking
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YandexMusicLibraryTest {
    @Test(timeout = 10000)
    fun loadsAllTracksInBatchesAndPreservesLibraryOrder() = runBlocking {
        var likedIds = (1..120).toList()
        val requests = mutableListOf<String>()
        var coverStatus = 200
        var coverResult = """{"kind":3,"cover":{"type":"pic","uri":"music-avatars.music.yandex.net/get-music-user-playlist/fixture/cover/%%"}}"""
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            requests += path
            val result = when (path) {
                "/users/1/likes/tracks" -> likedIds.joinToString(",", "{\"library\":{\"tracks\":[", "]}}") {
                    """{"id":"$it","albumId":"9"}"""
                }
                "/users/1/playlists/list" -> """[{"kind":12,"title":"Existing playlist"}]"""
                "/users/1/playlists/3" -> {
                    assertEquals("GET", request.method)
                    assertEquals("false", request.url.queryParameter("rich-tracks"))
                    coverResult
                }
                "/tracks" -> {
                    val body = request.body as FormBody
                    assertEquals("track-ids", body.name(0))
                    val ids = body.value(0).split(',')
                    assertEquals(true, ids.size <= 50)
                    ids.reversed().joinToString(",", "[", "]") {
                        val id = it.substringBefore(':')
                        """{"id":"$id","title":"Track $id"}"""
                    }
                }
                else -> error("Unexpected request")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(if (request.url.encodedPath == "/users/1/playlists/3") coverStatus else 200).message("Test")
                .body("""{"result":$result}""".toResponseBody()).build()
        }.build()
        val session = YandexMusicSession().apply {
            user = User("1", "Test", extras = mapOf(YandexMusicSession.TOKEN to "test"))
        }
        val api = YandexMusicApi(http)
        val client = YandexMusicLibraryClient(api, session, Feed.Buttons.EMPTY)
        val feed = client
            .loadLibraryFeed().getPagedData(null)
        val expected = (1..120).map(Int::toString)
        assertEquals(expected, feed.buttons?.customTrackList?.map { it.id })
        assertEquals(expected.map { "Track $it" }, feed.buttons?.customTrackList?.map { it.title })
        val page = feed.pagedData.loadPage(null)
        assertEquals(120, page.data.size)
        assertNull(page.continuation)
        assertEquals(listOf("/users/1/likes/tracks", "/tracks", "/tracks", "/tracks"), requests)
        requests.clear()
        val reopened = client.loadLibraryFeed().getPagedData(null)
        assertEquals(expected, reopened.buttons?.customTrackList?.map { it.id })
        assertEquals(listOf("/users/1/likes/tracks"), requests)

        requests.clear()
        likedIds = listOf(121, 3, 3, 1)
        val refreshed = client.loadLibraryFeed().getPagedData(null)
        assertEquals(likedIds.map(Int::toString), refreshed.buttons?.customTrackList?.map { it.id })
        assertEquals(listOf("/users/1/likes/tracks", "/tracks"), requests)
        assertEquals(4, refreshed.pagedData.loadPage(null).data.size)

        requests.clear()
        val library = client.loadLibraryFeed()
        val myPlaylists = library.tabs.single { it.id == "PLAYLISTS" }
        val playlists = library.getPagedData(myPlaylists).pagedData.loadPage(null).data
            .map { (it as Shelf.Item).media as Playlist }
        assertEquals(listOf("1:liked-tracks", "1:12"), playlists.map { it.id })
        val playlistClient = YandexMusicPlaylistClient(
            api, session, Feed.Buttons.EMPTY, { error("Unexpected home request") }, client::loadLikedTracks,
        )
        val cover = playlists.first().cover as NetworkRequestImageHolder
        assertEquals("https://music-avatars.music.yandex.net/get-music-user-playlist/fixture/cover/400x400", cover.request.url)
        assertEquals(true, cover.request.headers.isNullOrEmpty())
        val liked = playlistClient.loadPlaylist(playlists.first())
        assertEquals(cover, liked.cover)
        assertEquals(false, liked.isEditable)
        assertEquals(false, liked.isSaveable)
        assertEquals(false, liked.isShareable)
        likedIds = listOf(2, 121, 1)
        val fromPlaylist = playlistClient.loadTracks(liked).getPagedData(null).pagedData.loadAll()
        assertEquals(listOf("2", "121", "1"), fromPlaylist.map { it.id })
        assertEquals(listOf("/users/1/playlists/list", "/users/1/playlists/3", "/users/1/likes/tracks"), requests)

        for ((status, result) in listOf(200 to "{}", 200 to "not json", 503 to "{}")) {
            coverStatus = status
            coverResult = result
            val withoutCover = library.getPagedData(myPlaylists).pagedData.loadPage(null).data
                .map { (it as Shelf.Item).media as Playlist }
            assertEquals(playlists.map { it.id }, withoutCover.map { it.id })
            assertNull(withoutCover.first().cover)
        }
        likedIds = listOf(121, 3, 3, 1)

        requests.clear()
        session.user = User("1", "Test", extras = mapOf(YandexMusicSession.TOKEN to "changed"))
        client.loadLibraryFeed().getPagedData(null)
        assertEquals(listOf("/users/1/likes/tracks", "/tracks"), requests)
    }

    @Test(timeout = 10000)
    fun hydratesLikedClipsInBatchesAndPreservesOrder() = runBlocking {
        val batches = mutableListOf<List<String>>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val result = when (request.url.encodedPath) {
                "/collection/sync" -> {
                    val rows = (1..53).map {
                        if (it == 2) """{"clipId":"2","title":"Embedded"}""" else """{"clipId":"$it"}"""
                    } + """{"clipId":"3"}"""
                    """{"values":{"likedClips":{"values":{"liked":[${rows.joinToString(",")}]}}}}"""
                }
                "/clips" -> {
                    val ids = requireNotNull(request.url.queryParameter("clipIds")).split(',')
                    batches += ids
                    ids.reversed().joinToString(",", "[", "]") { """{"clipId":"$it","title":"Clip $it"}""" }
                }
                else -> error("Unexpected request")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"result":$result}""".toResponseBody()).build()
        }.build()
        val session = YandexMusicSession().apply {
            user = User("1", "Test", extras = mapOf(YandexMusicSession.TOKEN to "test"))
        }
        val api = YandexMusicApi(http)
        val client = YandexMusicLibraryClient(api, session, Feed.Buttons.EMPTY)
        val page = client.loadLibraryFeed().getPagedData(dev.brahmkshatriya.echo.common.models.Tab("CLIPS", "Clips"))
            .pagedData.loadPage(null)
        assertEquals((1..53).map { "clip:$it" }, page.data.map {
            ((it as dev.brahmkshatriya.echo.common.models.Shelf.Item).media as dev.brahmkshatriya.echo.common.models.Track).id
        })
        assertEquals((1..53).filterNot { it == 2 }.map(Int::toString).chunked(50), batches)
    }
}
