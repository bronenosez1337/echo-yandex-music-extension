package dev.brahmkshatriya.echo.extension.clients

import dev.brahmkshatriya.echo.common.models.ImageHolder.Companion.toResourceUriImageHolder
import okio.ByteString.Companion.encodeUtf8

/** Small offline icons rendered by Echo's image loader in both APK and extension-file installs. */
internal object WaveArtwork {
    val play = icon("#4218C9", "#F13788", """
        <path d="M-6 41 Q5 15 20 37 T47 35 T70 21 M-6 50 Q5 24 20 46 T47 44 T70 30"
              fill="none" stroke="#FFD0EB" stroke-opacity=".45" stroke-width="2"/>
        <circle cx="32" cy="32" r="17" fill="#281063"/>
        <path d="M28 23 L41 32 L28 41 Z" fill="#FFFFFF" stroke="#FFFFFF" stroke-width="2" stroke-linejoin="round"/>
    """)

    val settings = icon("#352685", "#9161E9", """
        <path d="M17 21 H47 M17 32 H47 M17 43 H47" stroke="#FFFFFF" stroke-width="3" stroke-linecap="round"/>
        <path d="M25 18 V24 M39 29 V35 M29 40 V46" stroke="#FFFFFF" stroke-width="7" stroke-linecap="round"/>
    """)

    private fun icon(start: String, end: String, drawing: String) = """
        <svg xmlns="http://www.w3.org/2000/svg" width="64" height="64" viewBox="0 0 64 64">
          <defs><linearGradient id="bg" x2="100%" y2="100%">
            <stop stop-color="$start"/><stop offset="1" stop-color="$end"/>
          </linearGradient></defs>
          <rect width="64" height="64" rx="9" fill="url(#bg)"/>
          $drawing
        </svg>
    """.trimIndent().encodeUtf8().base64().let { encoded ->
        "data:image/svg+xml;base64,$encoded".toResourceUriImageHolder()
    }
}
