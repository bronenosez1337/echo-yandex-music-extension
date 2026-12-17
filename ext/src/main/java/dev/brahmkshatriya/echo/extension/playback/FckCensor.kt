package dev.brahmkshatriya.echo.extension.playback

import dev.brahmkshatriya.echo.common.helpers.ContinuationCallback.Companion.await
import dev.brahmkshatriya.echo.common.models.Streamable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

internal class FckCensor(
    client: OkHttpClient = OkHttpClient(),
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    @Volatile var enabled: () -> Boolean = { false }
    @Volatile var downloadEnabled: () -> Boolean = { false }
    private val audio = client.newBuilder().followRedirects(false).followSslRedirects(false).build()
    private val index = audio.newBuilder().callTimeout(2, TimeUnit.SECONDS).build()
    private val lock = Mutex()
    private var tracks = emptyMap<String, HttpUrl>()
    private var etag: String? = null
    private var refreshAt: Long? = null

    suspend fun url(trackId: String): HttpUrl? = catalogUrl(trackId) { enabled() }

    suspend fun downloadMedia(trackId: String, sourceId: String): Streamable.Media? {
        val url = catalogUrl(trackId) { downloadEnabled() } ?: return null
        if (!downloadEnabled() || !hasAudio(url) || !downloadEnabled()) return null
        return media(url, PREFIX + sourceId)
    }

    private suspend fun catalogUrl(trackId: String, enabled: () -> Boolean): HttpUrl? {
        if (!enabled()) return null
        return lock.withLock {
            if (!enabled()) return@withLock null
            if (refreshAt?.let { now() >= it } != false) {
                val success = try {
                    refresh()
                } catch (_: IOException) {
                    false
                } catch (_: SerializationException) {
                    false
                }
                refreshAt = now() + if (success) 3_600_000 else 0
            }
            if (enabled()) tracks[trackId.substringBefore(':')] else null
        }
    }

    private suspend fun refresh(): Boolean = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(INDEX_URL).apply {
            etag?.let { header("If-None-Match", it) }
        }.build()
        index.newCall(request).await().use { response ->
            if (response.code == 304) return@use etag != null
            if (!response.isSuccessful) return@use false
            val body = response.body.byteStream()
            val bytes = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = body.read(buffer)
                if (count < 0) break
                if (bytes.size() + count > MAX_INDEX_BYTES) return@use false
                bytes.write(buffer, 0, count)
            }
            val entries = (Json.parseToJsonElement(bytes.toString("UTF-8")) as? JsonObject)
                ?.get("tracks") as? JsonObject ?: return@use false
            tracks = buildMap {
                entries.forEach { (id, value) ->
                    val url = (value as? JsonPrimitive)?.takeIf { it.isString }
                        ?.content?.toHttpUrlOrNull()
                    if (url != null && id.isNotEmpty() && id.all { it in '0'..'9' } && valid(url, id)) {
                        put(id, url)
                    }
                }
            }
            etag = response.header("ETag")
            true
        }
    }

    // Probe without downloading the file. Some servers ignore Range or omit Content-Length.
    suspend fun hasAudio(url: HttpUrl): Boolean = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url)
            .header("Range", "bytes=0-0").header("Accept-Encoding", "identity").build()
        try {
            index.newCall(request).await().use { response ->
                response.isSuccessful && response.body.byteStream().read() >= 0
            }
        } catch (_: IOException) {
            false
        }
    }

    // Keep playback streaming and enforce the same no-redirect policy on range requests.
    fun media(url: HttpUrl, id: String): Streamable.Media {
        val provider = Streamable.InputProvider { position, _ ->
            val request = Request.Builder().url(url).header("Accept-Encoding", "identity").apply {
                if (position > 0) header("Range", "bytes=$position-")
            }.build()
            val response = try {
                audio.newCall(request).await()
            } catch (_: IOException) {
                throw IOException("FckCensor audio request failed")
            }
            if (!response.isSuccessful || (position > 0 && response.code != 206) ||
                (response.code == 206 && response.header("Content-Range")?.startsWith("bytes $position-") != true)
            ) {
                response.close()
                throw IOException("FckCensor audio request failed (HTTP ${response.code})")
            }
            response.body.byteStream() to response.body.contentLength()
        }
        return Streamable.Media.Server(listOf(Streamable.Source.Raw(provider, id)), false)
    }

    private fun valid(url: HttpUrl, id: String): Boolean =
        url.scheme == "https" && url.host == "raw.githubusercontent.com" && url.port == 443 &&
            url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.fragment == null &&
            (url.encodedPath == "/$REPO/main/tracks/$id" || url.encodedPath == "/$REPO/refs/heads/main/tracks/$id")

    companion object {
        const val KEY = "fck_censor_enabled"
        const val DOWNLOAD_KEY = "fck_censor_download_enabled"
        const val PREFIX = "fckcensor:"
        private const val REPO = "Hazzz895/FckCensorData"
        private const val INDEX_URL = "https://raw.githubusercontent.com/$REPO/main/list.json"
        private const val MAX_INDEX_BYTES = 4L * 1024 * 1024
    }
}
