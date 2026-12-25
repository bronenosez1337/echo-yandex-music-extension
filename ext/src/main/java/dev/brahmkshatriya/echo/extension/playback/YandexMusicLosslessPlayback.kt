package dev.brahmkshatriya.echo.extension.playback

import dev.brahmkshatriya.echo.extension.api.EXTENSION_DIAGNOSTICS_ENABLED
import dev.brahmkshatriya.echo.common.helpers.ContinuationCallback.Companion.await
import dev.brahmkshatriya.echo.common.models.Streamable
import dev.brahmkshatriya.echo.extension.api.YandexMusicHttpFailure
import dev.brahmkshatriya.echo.extension.api.YandexMusicPlaybackApi
import dev.brahmkshatriya.echo.extension.api.YandexMusicRequests
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

internal class YandexMusicLosslessPlayback(
    http: OkHttpClient,
    private val api: YandexMusicPlaybackApi,
) {

    private val http = http.newBuilder().followRedirects(true).followSslRedirects(true).build()

    fun createMedia(file: LosslessFile, streamId: String, token: String): Streamable.Media {
        val provider = Streamable.InputProvider { position, _ -> openAudioStream(file, token, position) }
        return Streamable.Media.Server(listOf(Streamable.Source.Raw(provider, streamId)), false)
    }

    suspend fun getDownloadInfo(token: String, trackId: String, userUid: String? = null): LosslessFile? {
        return try {
            api.fileInfo(token, trackId, userUid)?.let(::parseDownloadInfo)
        } catch (failure: YandexMusicHttpFailure) {
            unavailable("HTTP ${failure.status}")
        } catch (_: IOException) {
            unavailable("network error")
        } catch (_: kotlinx.serialization.SerializationException) {
            unavailable("invalid JSON")
        }
    }

    internal data class LosslessFile(
        val quality: String?,
        val codec: String,
        val urls: List<HttpUrl>,
        val key: ByteArray?,
        val bitrate: Int?,
    ) {
        val url: HttpUrl get() = urls.first()
    }

    internal fun parseDownloadInfo(body: String): LosslessFile? {
        val payload = Json.parseToJsonElement(body) as? JsonObject
        val result = payload?.get("result") as? JsonObject
        val info = (payload?.get("download_info") as? JsonObject)
            ?: (payload?.get("downloadInfo") as? JsonObject)
            ?: (result?.get("download_info") as? JsonObject)
            ?: (result?.get("downloadInfo") as? JsonObject)
            ?: return unavailable("missing download info")
        val codec = info.text("codec")?.trim()?.lowercase()
            ?: return unavailable("API did not return a FLAC codec")
        if (codec !in setOf("flac", "flac-mp4")) return unavailable("API did not return a FLAC codec")
        val urls = (info["urls"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.toHttpUrlOrNull() }
        if (urls.isEmpty()) return unavailable("no lossless download urls")
        val key = info.text("key")?.trim()?.takeIf { it.isNotEmpty() }?.let {
            if (it.length !in setOf(32, 48, 64)) return unavailable("invalid encryption key length")
            try { it.hexToByteArray() } catch (_: IllegalArgumentException) { return unavailable("invalid encryption key format") }
        }
        return LosslessFile(
            quality = info.text("quality"),
            codec = codec,
            urls = urls,
            key = key,
            bitrate = info.text("bitrate")?.toIntOrNull(),
        )
    }

    private fun unavailable(reason: String): Nothing? {
        if (EXTENSION_DIAGNOSTICS_ENABLED) java.util.logging.Logger.getLogger("YandexMusicPlayback").info("FLAC unavailable: $reason")
        return null
    }

    private suspend fun openAudioStream(file: LosslessFile, token: String, position: Long): Pair<InputStream, Long> {
        require(position >= 0)
        val start = if (file.key == null) position else position - position % 16
        var lastError: IOException? = null
        for (url in file.urls) {
            val request = YandexMusicRequests.authenticatedRequest(token, url)
                .header("Accept-Encoding", "identity")
                .apply { if (start > 0) header("Range", "bytes=$start-") }
                .build()
            val response = try {
                http.newCall(request).await()
            } catch (e: IOException) {
                lastError = e
                continue
            }
            try {
                if (!response.isSuccessful || (start > 0 && response.code != 206) ||
                    (response.code == 206 && response.header("Content-Range")?.startsWith("bytes $start-") != true)
                ) throw IOException("FLAC stream request failed (HTTP ${response.code})")
                val offset = (position - start).toInt()
                val body = response.body.byteStream()
                val input = if (file.key == null) body else CipherInputStream(body, losslessCipher(file.key, start))
                repeat(offset) { if (input.read() < 0) throw IOException("FLAC seek beyond end of stream") }
                val size = response.body.contentLength()
                return input to if (size < 0) -1 else size - offset
            } catch (e: IOException) {
                response.close()
                lastError = e
            }
        }
        throw lastError ?: IOException("No lossless download urls available")
    }

    internal fun losslessCipher(key: ByteArray, alignedPosition: Long): Cipher {
        val iv = ByteBuffer.allocate(16).putLong(8, alignedPosition / 16).array()
        return Cipher.getInstance("AES/CTR/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        }
    }

    private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
}