package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.extension.api.YandexMusicHttpFailure
import dev.brahmkshatriya.echo.extension.api.YandexMusicTransport
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class YandexMusicTransportTest {
    @Test fun acceptsAnEmptySuccessfulResponse() = runBlocking {
        val transport = transport(204, "")
        transport.requireSuccess(request(transport), "fixture operation")
    }

    @Test fun reportsHttpStatusWithoutReadingErrorPayload() = runBlocking {
        val transport = transport(403, "private fixture payload")
        val failure = runCatching {
            transport.result(request(transport), "fixture operation")
        }.exceptionOrNull() as YandexMusicHttpFailure
        assertEquals(403, failure.status)
        assertFalse(failure.message.orEmpty().contains("private fixture"))
    }

    private fun request(transport: YandexMusicTransport) =
        Request.Builder().url(transport.endpoint("fixture").build()).build()

    private fun transport(status: Int, body: String) = YandexMusicTransport(
        OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(status).message("fixture").body(body.toResponseBody()).build()
        }.build(),
    )
}
