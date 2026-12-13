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
            val result = when (request.url.encodedPath) {
                "/users/1/likes/clips" -> if (liked) """{"clips":[{"clipId":42}]}""" else """{"clips":[]}"""
                "/users/1/likes/clips/42/remove" -> { liked = false; "true" }
                else -> error("Unexpected route")
            }
            if (request.url.encodedPath == "/users/1/likes/clips" && request.method == "POST") {
                assertEquals("42", request.url.queryParameter("clip-id"))
                liked = true
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"result":$result}""".toResponseBody()).build()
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
        assertEquals(listOf("/users/1/likes/clips", "/users/1/likes/clips", "/users/1/likes/clips", "/users/1/likes/clips", "/users/1/likes/clips/42/remove", "/users/1/likes/clips"), paths)
    }
}
