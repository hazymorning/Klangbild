package io.github.hazymorning.klangbild.domain

/**
 * A few sentences about what plays, made fit for the screen: about a song's artist
 * ([ArtistBio]), a podcast episode or a book. They are in paragraphs, as plain text, and no
 * paragraph is empty.
 */
data class About(val paragraphs: List<List<String>>) {
    init {
        require(paragraphs.isNotEmpty() && paragraphs.all { it.isNotEmpty() }) { "It needs a sentence" }
    }
}

/** What is known about the track with the key [key]: a few sentences ([about]), or null for none. */
data class KnownAbout(val key: String, val about: About?)

/**
 * How long each page of a text about what plays stands beside the cover: long enough to read it
 * at leisure, a moment to find it and then [MS_PER_CHAR] for each of its characters, from
 * [MIN_MS] to [MAX_MS].
 */
object AboutPacing {
    const val START_MS = 3_000L
    const val MS_PER_CHAR = 65L
    const val MIN_MS = 10_000L
    const val MAX_MS = 40_000L

    /** How long a page of [chars] characters stands (ms). */
    fun durationMs(chars: Int): Long = (START_MS + chars * MS_PER_CHAR).coerceIn(MIN_MS, MAX_MS)

    /**
     * The page that shows once the text has stood [stoodMs], of pages [chars] long: each after
     * the other for its [durationMs], then the first for another [restMs] before they come again.
     */
    fun pageAt(stoodMs: Long, chars: IntArray, restMs: Long = 0): Int {
        if (chars.size <= 1) return 0
        var t = stoodMs % (chars.sumOf { durationMs(it) } + restMs)
        for (i in chars.indices) {
            t -= durationMs(chars[i])
            if (t < 0) return i
        }
        return 0
    }
}
