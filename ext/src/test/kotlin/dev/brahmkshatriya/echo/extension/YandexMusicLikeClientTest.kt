package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.common.models.User
import dev.brahmkshatriya.echo.extension.api.YandexMusicApi
import dev.brahmkshatriya.echo.extension.clients.YandexMusicLikeClient
import dev.brahmkshatriya.echo.extension.session.YandexMusicSession
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YandexMusicLikeClientTest {
    @Test fun likesAndChecksClipUsingClipSpecificRoutes() = runBlocking {
        var liked = false
        val paths = mutableListOf<String>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            paths += request.url.encodedPath
            assertEquals("POST", request.method)
            val result = when (request.url.encodedPath) {
                "/collection/sync" -> {
                    val rows = if (liked) """[{"clipId":"42"}]""" else "[]"
                    """{"values":{"likedClips":{"values":{"liked":$rows}}}}"""
                }
                "/users/1/likes/clips/actions/add", "/users/1/likes/clips/actions/remove" -> {
                    assertEquals(null, request.url.query)
                    val body = requireNotNull(request.body)
                    assertEquals("application/json", body.contentType().toString().substringBefore(';'))
                    val buffer = okio.Buffer()
                    body.writeTo(buffer)
                    assertEquals("""{"clips":[{"clipId":"42"}]}""", buffer.readUtf8())
                    liked = request.url.encodedPath.endsWith("/add")
                    null
                }
                else -> error("Unexpected route")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(if (result == null) 204 else 200).message("OK")
                .body((result?.let { """{"result":$it}""" } ?: "").toResponseBody()).build()
        }.build()
        val session = YandexMusicSession().apply {
            user = User("1", "Test", extras = mapOf(YandexMusicSession.TOKEN to "test"))
        }
        val client = YandexMusicLikeClient(YandexMusicApi(http), session)
        val clip = Track(id = "clip:42", title = "Video", isLikeable = true)
        assertTrue(!client.isItemLiked(clip))
        client.likeItem(clip, true)
        assertTrue(client.isItemLiked(clip))
        client.likeItem(clip, false)
        assertTrue(!client.isItemLiked(clip))
        assertEquals(listOf("/collection/sync", "/users/1/likes/clips/actions/add", "/collection/sync", "/users/1/likes/clips/actions/remove", "/collection/sync"), paths)
    }
    @Test(timeout = 10000)
    fun reusesTrackIndexUntilExpiryAndNeverAcrossAccounts() = runBlocking {
        var now = 0L
        val requests = mutableListOf<String>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request.url.encodedPath
            val rows = if (request.url.encodedPath == "/users/1/likes/tracks") """[{"id":"42:7"}]""" else "[]"
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"result":{"tracks":$rows}}""".toResponseBody()).build()
        }.build()
        val session = YandexMusicSession().apply {
            user = User("1", "First", extras = mapOf(YandexMusicSession.TOKEN to "fixture-a"))
        }
        val client = YandexMusicLikeClient(YandexMusicApi(http), session) { now }
        val track = Track(id = "42", title = "Track", isLikeable = true)
        assertTrue(client.isItemLiked(track))
        now = 4_999_999_999L
        assertTrue(client.isItemLiked(track))
        assertEquals(1, requests.size)
        now++
        assertTrue(client.isItemLiked(track))
        assertEquals(2, requests.size)
        session.user = User("2", "Second", extras = mapOf(YandexMusicSession.TOKEN to "fixture-b"))
        assertTrue(!client.isItemLiked(track))
        assertEquals(listOf("/users/1/likes/tracks", "/users/1/likes/tracks", "/users/2/likes/tracks"), requests)
    }
}
