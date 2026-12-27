package io.github.hazymorning.klangbild.domain

/**
 * One line of a track's words, sung or spoken from [startMs] in the track's own time. Lines that
 * start together (two voices, a line and its echo) are one line, each on a row of its own in [text].
 */
data class LyricLine(val startMs: Long, val text: String)

/**
 * A track's words with their times, a song's synced lyrics ([Lrc]) or an episode's transcript
 * ([Transcript]): its lines in the order they are sung or spoken, and the moments nobody sings or
 * speaks for a while ([breaks]). Lyrics without times are none here: nothing could follow the
 * track with them. Compared by identity: a track's lyrics are read once and then passed on as
 * they are.
 */
class Lyrics(val lines: List<LyricLine>, val breaks: List<Long> = emptyList()) {
    init {
        require(lines.isNotEmpty()) { "Lyrics need a line" }
    }

    /**
     * How long the last line is sung when no rest ends it: as long as a line usually takes in
     * these lyrics (the middle of the times between two lines), within [LAST_LINE_MIN_MS] and
     * [LAST_LINE_MAX_MS].
     */
    private val lastLineMs = lines.zipWithNext { a, b -> b.startMs - a.startMs }.sorted()
        .let { if (it.isEmpty()) LAST_LINE_MAX_MS else it[it.size / 2] }
        .coerceIn(LAST_LINE_MIN_MS, LAST_LINE_MAX_MS)

    /**
     * Where the lyrics are at [positionMs]: the line sung last is in the middle, highlighted
     * while it is sung. Before the first line the first one waits there without the highlight,
     * and so does the last line sung before a break, and the last line of all once it is sung.
     */
    fun placeAt(positionMs: Long): LyricPlace {
        val i = lines.lastUpTo(positionMs) { it.startMs }
        if (i < 0) return LyricPlace(0, lit = false)
        val start = lines[i].startMs
        val over = i == lines.lastIndex && positionMs - start >= lastLineMs
        val rest = breaks.getOrNull(breaks.lastUpTo(positionMs) { it })
        return LyricPlace(i, lit = !over && (rest == null || rest <= start))
    }

    /** The index of the last of these at or before [ms], in the order of their times ([at]); -1 before the first. */
    private fun <T> List<T>.lastUpTo(ms: Long, at: (T) -> Long): Int = binarySearch { if (at(it) <= ms) -1 else 1 }.inv() - 1

    /**
     * Whether these can be the lyrics of a recording [durationMs] long. Lyrics timed for a longer
     * one, such as the album version of a radio edit that plays, have lines after its end.
     * A length known only to the second, or taken from another copy of the same recording, is
     * allowed [FIT_SLACK_MS].
     */
    fun fit(durationMs: Long): Boolean = lines.last().startMs <= durationMs + FIT_SLACK_MS

    companion object {
        /** Music Assistant takes two copies of a recording for one when their lengths are this close. */
        private const val FIT_SLACK_MS = 8_000L

        /** The last line is sung at least this long, even in a fast song. */
        private const val LAST_LINE_MIN_MS = 3_000L

        /** And at most this long, so that a long outro after it is quiet. */
        private const val LAST_LINE_MAX_MS = 8_000L
    }
}

/** The line in the middle of the lyrics ([index]), and whether it is being sung and so highlighted ([lit]). */
data class LyricPlace(val index: Int, val lit: Boolean)

/**
 * What is known of the words of the track with the key [key]: a song's synced lyrics or a podcast
 * episode's transcript ([Transcript]), or null for none. For an episode, Music Assistant may be
 * [tooOld] to have any.
 */
data class KnownLyrics(val key: String, val lyrics: Lyrics?, val tooOld: Boolean = false)

/**
 * Where the lyrics are as the track plays, a little early ([leadMs]) so that each line arrives
 * with the voice. It follows the position the progress bar shows, but a small step back (a
 * correction of the reported position, glided over by the bar) never moves it back: only a real
 * jump back does, more than [BACK_SLACK_MS] behind what it had reached.
 */
class LyricsCursor(private val lyrics: Lyrics, private val leadMs: Long = LEAD_MS) {
    /** The furthest moment seen since the place last changed (ms, lead included). */
    private var reached = Long.MIN_VALUE

    var place: LyricPlace = lyrics.placeAt(0)
        private set

    /** The place at [positionMs]; without a position, the place stays. */
    fun at(positionMs: Long?): LyricPlace {
        val p = (positionMs ?: return place) + leadMs
        if (p >= reached || p < reached - BACK_SLACK_MS) {
            place = lyrics.placeAt(p)
            reached = p
        }
        return place
    }

    companion object {
        /** A line moves into the middle this much before it is sung, so it lands as the voice comes in. */
        const val LEAD_MS = 300L

        /** A step back smaller than this is a correction of the position, not a jump. */
        private const val BACK_SLACK_MS = 1_500L
    }
}

/**
 * Reads LRC, the common format of synced lyrics: lines starting with one or more times
 * (`[01:23.45]`), as Music Assistant 2.10 and later gives them, tidied. It reads the raw form of
 * earlier versions too: tags (`[ar:…]`, `[offset:+250]`), several times on one line (a chorus),
 * times inside a line (`<01:23.45>`, a word's own), times with a colon before the fraction,
 * lines in any order. Lyrics without times, or with one time for all, are not synced: none.
 */
object Lrc {
    /** One time: minutes, seconds and an optional fraction after a point or a colon. */
    private val stamp = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")

    /** The times at the start of a line, then its text. */
    private val timed = Regex("""^((?:\[\d{1,3}:\d{1,2}(?:[.:]\d{1,3})?]\s*)+)(.*)$""")

    /** A tag of the whole text (`[ar:Artist]`, `[offset:+250]`) or a comment (`[#…]`): a name never starts with a digit. */
    private val tag = Regex("""^\[(?:([A-Za-z][A-Za-z0-9_ ]*):([^\]]*)|#[^\]]*)]$""")

    /** A word's own time inside a line, as enhanced LRC gives them. */
    private val wordStamp = Regex("""<\d{1,3}:\d{1,2}(?:[.:]\d{1,3})?>""")

    private val spaces = Regex("""\s+""")

    /** A part's name in brackets ("[Chorus]", "[Instrumental]"): not sung. */
    private val label = Regex("""^\[[^\]]*]$""")

    /** The synced lyrics in [lrcLyrics], else in [lyrics] (earlier versions sometimes put them there); null for none. */
    fun of(lyrics: String?, lrcLyrics: String?): Lyrics? = parse(lrcLyrics) ?: parse(lyrics)

    /** The synced lyrics in [text], or null when it holds none. */
    fun parse(text: String?): Lyrics? {
        if (text.isNullOrBlank()) return null
        var offset = 0L
        var textLines = 0
        var timedLines = 0
        val entries = ArrayList<Pair<Long, String>>()
        for (raw in text.lineSequence().take(MAX_LINES)) {
            val line = raw.trim().trim('\uFEFF')
            if (line.isEmpty()) continue
            val t = tag.matchEntire(line)
            if (t != null) {
                if (t.groupValues[1].trim().equals("offset", ignoreCase = true)) {
                    t.groupValues[2].trim().removePrefix("+").toLongOrNull()?.let { offset = it }
                }
                continue
            }
            val m = timed.matchEntire(line)
            if (m == null) {
                // A line without a time can't follow the track.
                textLines++
                continue
            }
            // A time without text marks a rest.
            val lyric = clean(m.groupValues[2])
            if (lyric.isNotEmpty()) {
                textLines++
                timedLines++
            }
            stamp.findAll(m.groupValues[1]).forEach { entries += msOf(it) to lyric }
        }
        // Plain lyrics that mention a time here and there are not synced.
        if (timedLines < 2 || timedLines * 2 < textLines) return null
        // A positive offset brings the lines sooner (the LRC convention).
        val shifted = entries.map { (ms, lyric) -> (ms - offset).coerceAtLeast(0) to lyric }
        val sung = shifted.filter { it.second.isNotEmpty() }
        // One time for all, or for most: no real times.
        val commonest = sung.groupingBy { it.first }.eachCount().maxOf { it.value }
        if (commonest * 2 > sung.size) return null
        return build(shifted.sortedBy { it.first })
    }

    /**
     * The lines from [entries] in time order: those starting within [TOGETHER_MS] of each other
     * are one; symbols alone (a note, dots) and a label in brackets ("[Chorus]") count as rests.
     * A rest counts only after a line, and only when the singing pauses for at least
     * [MIN_BREAK_MS]; rests in a row are one.
     */
    private fun build(entries: List<Pair<Long, String>>): Lyrics? {
        class Group(val start: Long, val texts: MutableList<String>)
        val groups = ArrayList<Group>()
        for ((ms, lyric) in entries) {
            val last = groups.lastOrNull()
            if (last != null && ms - last.start <= TOGETHER_MS) {
                if (lyric.isNotEmpty() && lyric !in last.texts) last.texts += lyric
            } else {
                groups += Group(ms, if (lyric.isEmpty()) ArrayList() else arrayListOf(lyric))
            }
        }
        val lines = ArrayList<LyricLine>()
        val rests = ArrayList<Long>()
        for (g in groups) {
            val sung = g.texts.filter { t -> t.any { it.isLetterOrDigit() } && !label.matches(t) }
            if (sung.isEmpty()) {
                if (lines.isNotEmpty() && (rests.isEmpty() || rests.last() < lines.last().startMs)) rests += g.start
            } else {
                lines += LyricLine(g.start, sung.joinToString("\n"))
            }
        }
        if (lines.isEmpty()) return null
        // A rest is a break only if the next line is a while away (or there is none: the track's end).
        val breaks = rests.filter { rest ->
            val next = lines.firstOrNull { it.startMs > rest }?.startMs
            next == null || next - rest >= MIN_BREAK_MS
        }
        return Lyrics(lines, breaks)
    }

    /** A line's text: without the words' own times, spaces evened out, dashes and abbreviations set as on the stage. */
    private fun clean(text: String): String =
        TrackText.typeset(text.replace(wordStamp, "").replace(spaces, " ").trim().take(MAX_CHARS))

    private fun msOf(m: MatchResult): Long {
        val (minutes, seconds, fraction) = m.destructured
        val ms = when (fraction.length) {
            0 -> 0
            1 -> fraction.toInt() * 100
            2 -> fraction.toInt() * 10
            else -> fraction.toInt()
        }
        return minutes.toLong() * 60_000 + seconds.toLong() * 1_000 + ms
    }

    /** Lines starting this close together are sung together. */
    private const val TOGETHER_MS = 150L

    /** A rest shorter than this is a pause for breath, not a break: the line stays highlighted. */
    private const val MIN_BREAK_MS = 4_000L

    /** Lines read at most: more than any track has, so a huge text can't stall parsing. */
    private const val MAX_LINES = 2_000

    /** Characters kept per line: more than any real line. */
    private const val MAX_CHARS = 400
}
