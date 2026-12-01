package dev.brahmkshatriya.echo.extension

fun interface YandexMusicGateway {
    /** Returns null if the API returns no track or no title. */
    suspend fun trackTitle(token: String, trackId: String): String?
}
