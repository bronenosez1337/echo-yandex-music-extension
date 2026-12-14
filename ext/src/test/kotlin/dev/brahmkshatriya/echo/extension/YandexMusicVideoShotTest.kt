package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.extension.playback.YandexMusicVideoShot

import dev.brahmkshatriya.echo.common.models.Streamable
import dev.brahmkshatriya.echo.extension.mapping.toSearchTrack
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test

class YandexMusicVideoShotTest {
    @Test fun trackMetadataBecomesBackgroundWithoutAuthHeaders() {
        val track = requireNotNull(buildJsonObject {
            put("id", "42")
            put("title", "Track")
            put("backgroundVideoUri", "//video.example/shot")
        }.toSearchTrack(false))
        val stream = requireNotNull(YandexMusicVideoShot.background(track.id, track.extras[YandexMusicVideoShot.EXTRA]))
        assertEquals(Streamable.MediaType.Background, stream.type)
        val media = YandexMusicVideoShot.resolve(stream)
        assertEquals("https://video.example/shot", media.request.url)
        assertTrue(media.request.headers.isEmpty())
    }

    @Test fun missingOrUnsafeUrlDoesNotCreateBackground() {
        listOf(null, "", "http://video.example/shot", "https://user:pass@video.example/shot").forEach {
            assertNull(YandexMusicVideoShot.background("42", it))
        }
    }
}
