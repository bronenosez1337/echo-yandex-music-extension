package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.extension.mapping.toSearchAlbum
import dev.brahmkshatriya.echo.extension.mapping.toSearchTrack
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class YandexMusicReleaseMetadataTest {
    @Test fun mapsReleaseMetadataAndTrackIsrc() {
        val album = checkNotNull(Json.parseToJsonElement("""{"id":1,"title":"Album","releaseDate":"2024-04-19T00:00:00+03:00","year":2023,"labels":["One",{"name":"Two"},"One"],"shortDescription":"Notes"}""").jsonObject.toSearchAlbum())
        val date = checkNotNull(album.releaseDate)
        assertEquals(2024, date.year)
        assertEquals(4, date.month)
        assertEquals(19, date.day)
        assertEquals("One, Two", album.label)
        assertEquals("Notes", album.description)
        val track = Json.parseToJsonElement("""{"id":2,"title":"Track","isrc":"USABC2400001"}""").jsonObject.toSearchTrack(false, album)
        assertEquals("USABC2400001", track?.isrc)
        assertEquals(album, track?.album)
    }

    @Test fun usesYearOnlyWhenDateIsNotAvailable() {
        val album = Json.parseToJsonElement("""{"id":1,"title":"Album","releaseDate":"2020-02-30","year":2021,"originalReleaseYear":1999}""").jsonObject.toSearchAlbum()
        val date = checkNotNull(album?.releaseDate)
        assertEquals(2021, date.year)
        assertNull(date.month)
        assertNull(date.day)
    }
}
