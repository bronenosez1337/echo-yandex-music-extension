package dev.brahmkshatriya.echo.extension.mapping

import dev.brahmkshatriya.echo.common.models.Lyrics

private val timestampTag = Regex("""\[(\d{1,6}):([0-5]\d)(?:[.:](\d{1,3}))?]""")
private val offsetTag = Regex("""\[offset:([+-]?\d{1,9})]""", RegexOption.IGNORE_CASE)

internal fun parseSyncedLyrics(source: String, duration: Long?): Lyrics.Timed? {
    val lines = source.removePrefix("\uFEFF").lineSequence().map(String::trim).toList()
    val offset = lines.firstNotNullOfOrNull { offsetTag.matchEntire(it)?.groupValues?.get(1)?.toLong() } ?: 0L
    val entries = lines.flatMap { line ->
        val tags = timestampTag.findAll(line).takeWhileConsecutive().toList()
        if (tags.isEmpty()) return@flatMap emptyList()
        val text = line.substring(tags.last().range.last + 1).trim()
        tags.map { tag ->
            val (_, minutes, seconds, fraction) = tag.groupValues
            val millis = minutes.toLong() * 60_000 + seconds.toLong() * 1_000 + fraction.padEnd(3, '0').toLong()
            (millis + offset).coerceAtLeast(0L) to text
        }
    }.groupBy({ it.first }, { it.second }).toSortedMap().entries.toList()
    val items = entries.mapIndexedNotNull { index, (start, linesAtTime) ->
        val text = linesAtTime.filter(String::isNotBlank).joinToString("\n")
        if (text.isBlank()) return@mapIndexedNotNull null
        val end = entries.getOrNull(index + 1)?.key ?: duration?.takeIf { it > start } ?: (start + 5_000)
        Lyrics.Item(text, start, end)
    }
    return items.takeIf { it.isNotEmpty() }?.let { Lyrics.Timed(it) }
}

private fun Sequence<MatchResult>.takeWhileConsecutive(): Sequence<MatchResult> = sequence {
    var nextIndex = 0
    for (tag in this@takeWhileConsecutive) {
        if (tag.range.first != nextIndex) break
        yield(tag)
        nextIndex = tag.range.last + 1
    }
}
