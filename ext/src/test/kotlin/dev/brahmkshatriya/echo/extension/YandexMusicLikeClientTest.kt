package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.common.models.User
import dev.brahmkshatriya.echo.extension.api.YandexMusicApi
import dev.brahmkshatriya.echo.extension.clients.YandexMusicLikeClient
import dev.brahmkshatriya.echo.extension.clients.YandexMusicSession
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
}
