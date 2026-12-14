package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.extension.api.YandexMusicApi
import dev.brahmkshatriya.echo.extension.api.YandexMusicOAuth
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okio.Buffer
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class YandexMusicApiContractTest {
    @Test fun loadsOnlyLikedClipsFromCollectionSync() = runBlocking {
        for (liked in listOf("[]", """[{"clipId":"42"}]""")) {
            val body = """{"result":{"values":{"likedClips":{"info":{"revision":3},"values":{"liked":$liked,"disliked":[{"clipId":"17"}]}}}}}"""
            val api = api(body) { request ->
                assertEquals("POST", request.method)
                assertEquals("/collection/sync", request.url.encodedPath)
                assertNull(request.url.query)
                assertEquals("OAuth fixture", request.header("Authorization"))
                val buffer = Buffer()
                requireNotNull(request.body).writeTo(buffer)
                assertEquals("""{"likedClips":{"allValuesRequired":true}}""", buffer.readUtf8())
            }
            assertEquals(liked, api.likedClips("fixture").toString())
        }
    }

    @Test fun rejectsMissingListAndSanitizesInvalidJson() = runBlocking {
        for (body in listOf(
            """{"result":{"values":{}}}""",
            """{"result":{"values":{"likedClips":{"values":{}}}}}""",
            """{"result":{"values":{"likedClips":{"error":{"message":"private fixture"},"values":{"liked":[]}}}}}""",
            "<html>private fixture</html>",
        )) {
            val error = runCatching { api(body).likedClips("fixture") }.exceptionOrNull()
            assertTrue(error is IllegalStateException)
            assertFalse(error?.message.orEmpty().contains("private fixture"))
        }
    }

    @Test fun keepsOAuthParameters() {
        val url = YandexMusicOAuth.implicitAuthorizationUrl("fixture-state").toHttpUrl()
        assertEquals("oauth.yandex.ru", url.host)
        assertEquals("token", url.queryParameter("response_type"))
        assertEquals("https://music.yandex.ru/", url.queryParameter("redirect_uri"))
        assertEquals("fixture-state", url.queryParameter("state"))
    }

    private fun api(body: String, checkRequest: (Request) -> Unit = {}) = YandexMusicApi(
        OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            checkRequest(request)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build(),
    )
}