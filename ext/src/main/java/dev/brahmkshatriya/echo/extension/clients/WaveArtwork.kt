package dev.brahmkshatriya.echo.extension.clients

import dev.brahmkshatriya.echo.common.models.ImageHolder.Companion.toResourceUriImageHolder

/** Small offline icons rendered by Echo's image loader in both APK and extension-file installs. */
internal object WaveArtwork {
    val play = icon("""
    <defs>
        <linearGradient id="wave-color" x1="10" y1="34" x2="58" y2="34" gradientUnits="userSpaceOnUse">
            <stop offset="0" stop-color="#FF3D71"/>
            <stop offset=".5" stop-color="#FF7A35"/>
            <stop offset="1" stop-color="#FFD43B"/>
        </linearGradient>

        <filter id="wave-glow" x="-100%" y="-100%" width="300%" height="300%">
            <feGaussianBlur stdDeviation="3.2"/>
        </filter>
    </defs>

    <g transform="translate(-2 -2)">
        <!-- Слой свечения -->
        <g fill="none" stroke="url(#wave-color)" stroke-linecap="round" stroke-linejoin="round" filter="url(#wave-glow)" opacity=".9">
            <path d="M10 34 C15 34, 17 18, 23 18 C29 18, 31 50, 38 50 C45 50, 47 24, 52 24 C55 24, 56 34, 58 34" stroke-width="3.2"/>
            <path d="M10 34 C15 34, 17 24, 23 24 C29 24, 31 44, 38 44 C45 44, 47 28, 52 28 C55 28, 56 34, 58 34" stroke-width="2.2" opacity=".65"/>
            <path d="M10 34 C15 34, 17 29, 23 29 C29 29, 31 39, 38 39 C45 39, 47 31, 52 31 C55 31, 56 34, 58 34" stroke-width="1.5" opacity=".35"/>
        </g>

        <!-- Чёткие линии поверх свечения -->
        <g fill="none" stroke="url(#wave-color)" stroke-linecap="round" stroke-linejoin="round">
            <path d="M10 34 C15 34, 17 18, 23 18 C29 18, 31 50, 38 50 C45 50, 47 24, 52 24 C55 24, 56 34, 58 34" stroke-width="2.4"/>
            <path d="M10 34 C15 34, 17 24, 23 24 C29 24, 31 44, 38 44 C45 44, 47 28, 52 28 C55 28, 56 34, 58 34" stroke-width="1.6" opacity=".65"/>
            <path d="M10 34 C15 34, 17 29, 23 29 C29 29, 31 39, 38 39 C45 39, 47 31, 52 31 C55 31, 56 34, 58 34" stroke-width="1.1" opacity=".35"/>
        </g>
    </g>
""")


    private val settingsBackground = """
          <defs><linearGradient id="bg" x2="100%" y2="100%">
            <stop stop-color="#050402"/><stop offset="1" stop-color="#000000"/>
          </linearGradient></defs>
          <rect width="64" height="64" rx="9" fill="url(#bg)"/>
    """.trimIndent()

    val settings = icon("""
    <defs>
        <linearGradient id="settings-color" x1="14" y1="18" x2="50" y2="46" gradientUnits="userSpaceOnUse">
            <stop offset="0" stop-color="#00E5FF"/>
            <stop offset=".5" stop-color="#7C4DFF"/>
            <stop offset="1" stop-color="#E040FB"/>
        </linearGradient>

        <filter id="settings-glow" x="-100%" y="-100%" width="300%" height="300%">
            <feGaussianBlur stdDeviation="3.2"/>
        </filter>
    </defs>

    <!-- Слой неонового свечения -->
    <g fill="none" stroke="url(#settings-color)" stroke-linecap="round" filter="url(#settings-glow)" opacity=".95">
        <path d="M16 21 H48 M16 32 H48 M16 43 H48" stroke-width="4" opacity=".65"/>
        <path d="M25 18 V24 M39 29 V35 M29 40 V46" stroke-width="8.5"/>
    </g>

    <!-- Чёткие слайдеры поверх свечения -->
    <g fill="none" stroke-linecap="round">
        <!-- Горизонтальные направляющие -->
        <path d="M16 21 H48 M16 32 H48 M16 43 H48" stroke="url(#settings-color)" stroke-width="2.6" opacity=".8"/>
        <!-- Неоновая обводка ползунков -->
        <path d="M25 18 V24 M39 29 V35 M29 40 V46" stroke="url(#settings-color)" stroke-width="7"/>
        <!-- Яркое светлое ядро ползунков для максимальной чёткости -->
        <path d="M25 18 V24 M39 29 V35 M29 40 V46" stroke="#FFFFFF" stroke-width="3.6" opacity=".95"/>
    </g>
""", background = settingsBackground)

    private fun icon(drawing: String, background: String = """<rect width="64" height="64" fill="#000000"/>""") = """
        <svg xmlns="http://www.w3.org/2000/svg" width="64" height="64" viewBox="0 0 64 64">
          $background
          $drawing
        </svg>
    """.trimIndent().let { svg ->
        "data:image/svg+xml;base64,${java.util.Base64.getEncoder().encodeToString(svg.toByteArray(Charsets.UTF_8))}".toResourceUriImageHolder()
    }
}
