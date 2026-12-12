package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.common.models.Streamable
import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.extension.mapping.toSearchClip
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class YandexMusicClipTest {
    @Test fun streamShapeShowsNestedOptionsWithoutValuesOrUnknownKeys() {
        val response = Json.parseToJsonElement("""
            {"content":{"streams":[{"options":[{"url":"https://video.example/full.mpd",
            "quality":1080,"private-key":"secret-value"}]},{"options":[]}]}}
        """).jsonObject
        assertEquals(
            "array(2)[object(1){options:array(1)[object(3){quality:number,url:string,otherFields:1}]}," +
                "object(1){options:array(0)[]}]",
            YandexMusicClipPlayback.streamShape(response),
        )
    }
    @Test fun diagnosticsOnlyShowsCountsAndAllowlistedFormats() {
        val response = Json.parseToJsonElement("""
            {"content":{"streams":[{"url":"https://video.example/full.mpd?signature=example",
            "stream_type":"DASH"},{"options":[]},{"url":"https://video.example/opaque","type":"unrecognized-value"}],
            "content_url":"https://video.example/main.m3u8"}}
        """).jsonObject
        assertEquals(
            "json=true content=true streams=3 streamUrls=2 contentUrl=true " +
                "urlFormats=dash,hls,unknown declaredFormats=dash,unknown",
            YandexMusicClipPlayback.diagnostics(response),
        )
        assertEquals(
            "json=false content=false streams=0 streamUrls=0 contentUrl=false urlFormats=none declaredFormats=none",
            YandexMusicClipPlayback.diagnostics(null),
        )
    }
    @Test fun buildsNativePlayerRequestWithoutCookies() {
        val request = YandexMusicClipPlayback.playerRequest("12345", "test-token")
        assertEquals("GET", request.method)
        assertEquals("frontend.vh.yandex.ru", request.url.host)
        assertEquals("/player/12345.json", request.url.encodedPath)
        assertEquals("ya-music", request.url.queryParameter("service"))
        assertEquals("ya-music", request.url.queryParameter("from"))
        assertNotNull(request.url.queryParameter("vpuid"))
        assertEquals("OAuth test-token", request.header("Authorization"))
        assertEquals(
            "ru.yandex.music/2026.12.1 #176gpr (Linux;Android 17) AndroidXMedia3/1.6.1",
            request.header("User-Agent"),
        )
        assertNull(request.header("Cookie"))
    }
    @Test fun mapsVideoMetadataWithoutStoringPreview() {
        val clip = requireNotNull(Json.parseToJsonElement("""
            {"clipId":42,"title":"Music video","duration":185,
             "thumbnail":"video.example/cover","previewUrl":"https://video.example/preview",
             "artists":[{"id":7,"name":"Artist"}]}
        """).jsonObject.toSearchClip())
        assertEquals("clip:42", clip.id)
        assertEquals(Track.Type.Video, clip.type)
        assertEquals(185_000L, clip.duration)
        assertEquals("Artist", clip.artists.single().name)
        assertEquals(Track.Playable.Yes, clip.isPlayable)
        assertTrue(clip.extras.isEmpty())
    }

    @Test fun readsPlayerSourcesWithoutAuthorization() {
        val json = Json.parseToJsonElement("""
            {"player":{"content":{"streams":[{"url":"https://video.example/full.m3u8"},
             {"url":"https://video.example/full.mpd"},{"url":"http://video.example/no.mp4"}],
             "content_url":"https://video.example/full.m3u8"}}}
        """).jsonObject
        val items = YandexMusicClipPlayback.sources(json)
        assertEquals(listOf(Streamable.SourceType.HLS, Streamable.SourceType.DASH), items.map { it.type })
        assertTrue(items.all { it.isVideo && it.request.headers.isEmpty() })
        assertTrue(YandexMusicClipPlayback.sources(Json.parseToJsonElement("""
            {"content":{"previewUrl":"https://video.example/preview.mp4"}}
        """).jsonObject).isEmpty())
    }

    @Test fun skipsRowsWithoutClipIdentity() {
        assertNull(Json.parseToJsonElement("""{"id":42,"title":"Audio track"}""").jsonObject.toSearchClip())
    }
}
