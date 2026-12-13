package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.common.models.Feed
import dev.brahmkshatriya.echo.common.models.User
import dev.brahmkshatriya.echo.extension.api.YandexMusicApi
import dev.brahmkshatriya.echo.extension.clients.YandexMusicLibraryClient
import dev.brahmkshatriya.echo.extension.clients.YandexMusicSession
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
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            requests += path
            val result = when (path) {
                "/users/1/likes/tracks" -> likedIds.joinToString(",", "{\"library\":{\"tracks\":[", "]}}") {
                    """{"id":"$it","albumId":"9"}"""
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
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"result":$result}""".toResponseBody()).build()
        }.build()
        val session = YandexMusicSession().apply {
            user = User("1", "Test", extras = mapOf(YandexMusicSession.TOKEN to "test"))
        }
        val client = YandexMusicLibraryClient(YandexMusicApi(http), session, Feed.Buttons.EMPTY)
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
        session.user = User("1", "Test", extras = mapOf(YandexMusicSession.TOKEN to "changed"))
        client.loadLibraryFeed().getPagedData(null)
        assertEquals(listOf("/users/1/likes/tracks", "/tracks"), requests)
    }

}
