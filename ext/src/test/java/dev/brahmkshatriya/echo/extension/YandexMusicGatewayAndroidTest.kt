package dev.brahmkshatriya.echo.extension

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class YandexMusicGatewayAndroidTest {
    @Test
    fun fetchesTrackTitleById() {
        val arguments = InstrumentationRegistry.getArguments()
        val token = arguments.getString("yandexMusicToken").orEmpty().trim()
        val trackId = arguments.getString("yandexMusicTrackId").orEmpty().trim()
        assumeTrue("Pass yandexMusicToken and yandexMusicTrackId at runtime", token.isNotEmpty() && trackId.isNotEmpty())

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val gateway: YandexMusicGateway = ChaquopyYandexMusicGateway(context)
        val title = try {
            runBlocking { gateway.trackTitle(token, trackId) }
        } catch (e: Exception) {
            // Don't forward remote exception messages, which may include request details.
            throw AssertionError("Yandex Music request failed (${e.javaClass.simpleName})")
        }
        assertTrue("Expected a non-blank title for the supplied track ID", !title.isNullOrBlank())
    }
}
