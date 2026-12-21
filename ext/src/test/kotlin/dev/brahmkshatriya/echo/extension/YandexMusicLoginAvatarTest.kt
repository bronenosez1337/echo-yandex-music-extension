package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.common.models.ImageHolder.NetworkRequestImageHolder
import dev.brahmkshatriya.echo.extension.api.YandexMusicApi
import dev.brahmkshatriya.echo.extension.clients.YandexMusicLoginClient
import dev.brahmkshatriya.echo.extension.session.YandexMusicSession
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException

class YandexMusicLoginAvatarTest {
    @Test fun profilePhotoIsExposedWithoutSendingCredentialsToCdn() = runBlocking {
        val user = login(200, """{"default_avatar_id":"123/456-example","is_avatar_empty":false}""")
        val cover = user.cover as NetworkRequestImageHolder
        assertEquals("https://avatars.yandex.net/get-yapic/123/456-example/islands-200", cover.request.url)
        assertNull(cover.request.headers?.keys?.firstOrNull { it.equals("Authorization", ignoreCase = true) })
    }

    @Test fun unavailablePhotoDoesNotPreventLogin() = runBlocking {
        for ((status, body) in listOf(
            200 to "{}",
            200 to """{"default_avatar_id":"123-example","is_avatar_empty":true}""",
            200 to """{"default_avatar_id":"https://example.invalid"}""",
            200 to """{"default_avatar_id":"123/.."}""",
            200 to "not json",
            401 to "{}",
            403 to "{}",
            503 to "{}",
            null to "",
        )) {
            assertNull(login(status, body).cover)
        }
    }

    private suspend fun login(status: Int?, profile: String): dev.brahmkshatriya.echo.common.models.User {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val (code, body) = when (request.url.host) {
                "api.music.yandex.net" -> {
                    assertEquals("/account/status", request.url.encodedPath)
                    200 to """{"result":{"account":{"uid":1,"displayName":"Test"}}}"""
                }
                "login.yandex.ru" -> {
                    assertEquals("/info", request.url.encodedPath)
                    assertEquals("format=json", request.url.encodedQuery)
                    assertEquals("OAuth test-token", request.header("Authorization"))
                    (status ?: throw IOException("offline")) to profile
                }
                else -> error("Unexpected request")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("Test")
                .body(body.toResponseBody()).build()
        }.build()
        val client = YandexMusicLoginClient(YandexMusicApi(http), YandexMusicSession())
        val user = client.onLogin("oauth", mapOf(YandexMusicSession.TOKEN to "test-token")).single()
        assertEquals("Test", user.name)
        return user
    }
}
