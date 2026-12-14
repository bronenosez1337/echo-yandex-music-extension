package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.extension.playback.YandexMusicPlayback

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Test

class YandexMusicPlaybackTest {
    private val playback = YandexMusicPlayback(OkHttpClient())

    @Test
    fun resolvesOpaqueTs() {
        val url = playback.signedUrl(xml("abc"))
        assertEquals("abc", url.pathSegments[2])
        assertEquals(listOf("fake", "path"), url.pathSegments.drop(3))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsTsWithPathSeparator() {
        playback.signedUrl(xml("abc/def"))
    }

    @Test
    fun acceptsLosslessFlacAndRejectsInvalidAlternatives() {
        val body = """{"result":{"downloadInfo":{"quality":"lossless","codec":"flac",
            "transport":"raw","urls":["https://cdn.yandex.net/track.flac"]}}}"""
        assertEquals("https://cdn.yandex.net/track.flac", playback.parseLosslessFile(body)?.url.toString())
        assertEquals(null, playback.parseLosslessFile(body.replace("flac\"", "mp3\"")))
        assertEquals(null, playback.parseLosslessFile(body.replace("raw", "encraw")))
        assertEquals(null, playback.parseLosslessFile(body.replace("cdn.yandex.net", "example.com")))
    }

    @Test
    fun acceptsEncryptedFlacInM4aButNotAacInSameContainer() {
        val body = """{"result":{"downloadInfo":{"quality":"lossless","codec":"flac-mp4",
            "transport":"encraw","key":"00112233445566778899aabbccddeeff",
            "urls":["https://cdn.yandex.net/track.m4a"]}}}"""
        val file = requireNotNull(playback.parseLosslessFile(body))
        assertEquals("https://cdn.yandex.net/track.m4a", file.url.toString())
        assertEquals(16, file.key?.size)
        assertEquals(null, playback.parseLosslessFile(body.replace("flac-mp4", "aac-mp4")))
    }

    @Test
    fun decryptsCtrFromAlignedSeekPosition() {
        val key = ByteArray(16)
        val clear = ByteArray(64) { it.toByte() }
        val encrypted = playback.losslessCipher(key, 0).doFinal(clear)
        val decrypted = playback.losslessCipher(key, 32).doFinal(encrypted.copyOfRange(32, 64))
        org.junit.Assert.assertArrayEquals(clear.copyOfRange(32, 64), decrypted)
    }

    private fun xml(ts: String) = """
        <download-info><host>cdn.yandex.net</host><path>/fake/path</path><ts>$ts</ts><s>salt</s></download-info>
    """.trimIndent()
}
