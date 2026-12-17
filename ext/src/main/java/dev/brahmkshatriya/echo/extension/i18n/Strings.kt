package dev.brahmkshatriya.echo.extension.i18n

import java.util.Locale

internal enum class TextKey(val en: String, val ru: String) {
    TRACKS("Tracks", "Треки"),
    ARTISTS("Artists", "Артисты"),
    PERFORMERS("Artists", "Исполнители"),
    ALBUMS("Albums", "Альбомы"),
    PLAYLISTS("Playlists", "Плейлисты"),
    CLIPS("Clips", "Клипы"),
    LIKED_TRACKS("Liked tracks", "Любимые треки"),
    MY_PLAYLISTS("My playlists", "Мои плейлисты"),
    LIKED_CLIPS("Liked clips", "Любимые клипы"),
    LIKED_PLAYLISTS("Liked playlists", "Любимые плейлисты"),
    SIGN_IN("Sign in to Yandex Music", "Войдите в Яндекс Музыку"),
    NO_COLLECTIONS("No collections available", "Нет доступных подборок"),
    EXPLORE("Explore", "Обзор"),
    PODCASTS("Podcasts", "Подкасты"),
    NO_RECOMMENDED_CLIPS("No recommended clips", "Нет рекомендованных клипов"),
    NEW_RELEASES("New releases", "Новые релизы"),
    GENRE_RADIO("Radio by genre", "Радио по жанрам"),
    TAG_COLLECTIONS("Collections by tag", "Подборки по тегам"),
    RADIO_TITLE("Radio: %s", "Радио: %s"),
    SUBCATEGORIES("Subcategories", "Подкатегории"),
    NO_NEW_RELEASES("No new releases", "Нет новых релизов"),
    FOR_YOU("For you", "Для вас"),
    CHART("Chart", "Чарт"),
    SMART_PLAYLISTS("Smart playlists", "Умные плейлисты"),
    MY_WAVE("My Wave", "Моя волна"),
    PLAY_WITHOUT_FILTERS("Play without filters", "Играть без фильтров"),
    WAVE_SETTINGS("Wave settings", "Настройки волны"),
    WAVE_SETTINGS_SUMMARY("Activity, mood, language", "Занятие, настроение, язык"),
    ACTIVITY("Activity", "Занятие"),
    NO_ACTIVITY("No activity", "Без занятия"),
    MOOD("Mood", "Настроение"),
    ANY_MOOD("Any", "Любое"),
    LANGUAGE("Language", "Язык"),
    ANY_LANGUAGE("Any", "Любой"),
    DIVERSITY("Diversity", "Разнообразие"),
    DEFAULT("Default", "По умолчанию"),
    START_MY_WAVE("Start My Wave", "Запустить Мою волну"),
    RESET_SETTINGS("Reset settings", "Сбросить настройки"),
    RECOMMENDED_STATIONS("Recommended stations", "Рекомендованные станции"),
    STATIONS_LOAD_FAILED("Could not load stations", "Не удалось загрузить станции"),
    NO_RECOMMENDATIONS("No recommendations", "Нет рекомендаций"),
    NO_OPTIONS("No options available", "Нет доступных вариантов"),
    SELECTED("Selected", "Выбрано"),
    SELECTED_OPTION("✓ %s", "✓ %s"),
    ALL_TRACKS("All tracks", "Все треки"),
    POPULAR_TRACKS("Popular tracks", "Популярные треки"),
    FCK_CENSOR_SETTING("FckCensor alternative audio", "Альтернативное аудио FckCensor"),
    FCK_CENSOR_DESCRIPTION("Adds a separate GitHub audio source for tracks in the FckCensor catalog", "Добавляет отдельный аудиосервер GitHub для треков из каталога FckCensor"),
    VIDEO_SHOT("Video shot", "Видеошот"),
    OAUTH_FORM("Yandex Music OAuth token", "OAuth-токен Яндекс Музыки"),
    OAUTH_TOKEN("OAuth token", "OAuth-токен"),
    INVALID_OAUTH_TOKEN("Enter a valid OAuth token", "Введите корректный OAuth-токен"),
    YANDEX_VIDEO("Yandex Music Video", "Видео Яндекс Музыки"),
    FCK_CENSOR_DOWNLOAD_SETTING("Download via FckCensor", "Скачивать через FckCensor"),
    FCK_CENSOR_DOWNLOAD_DESCRIPTION("Prefer FckCensor for downloads when available; otherwise download from Yandex Music", "Скачивает через FckCensor, если источник доступен, иначе — из Яндекс Музыки"),
    FCK_CENSOR_SOURCE("FckCensor (GitHub)", "FckCensor (GitHub)"),
    MP3_QUALITY("MP3 %d kbps", "MP3 %d кбит/с"),
    FLAC_QUALITY("FLAC", "FLAC"),
}

internal object MenuLocalization {
    fun languageCode(locale: Locale = Locale.getDefault()): String =
        if (locale.language == "ru") "ru" else "en"

    fun text(key: TextKey, vararg args: Any, locale: Locale = Locale.getDefault()): String {
        val template = if (languageCode(locale) == "ru") key.ru else key.en
        return if (args.isEmpty()) template else String.format(Locale.ROOT, template, *args)
    }
}
