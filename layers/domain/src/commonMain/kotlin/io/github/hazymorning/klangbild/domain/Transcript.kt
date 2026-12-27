package io.github.hazymorning.klangbild.domain

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * A piece of a podcast episode's transcript as its publisher timed it: [text], spoken from
 * [startMs] in the episode on, until [endMs] and by [speaker] where the transcript tells.
 */
class Cue(val startMs: Long, val endMs: Long?, val text: String, val speaker: String? = null)

/**
 * Sets a podcast episode's transcript into lines to read along with, shown like a song's lyrics.
 * Publishers cut transcripts as it suits them, from three words to a paragraph, so the lines are
 * set anew from the words: each takes at most [ROWS] rows, stands long enough to be read, and
 * ends with a sentence or else where a new thought begins. Of all the ways to set them it takes
 * the one whose lines cost least together ([lineEnds]). Another speaker begins a line, or at
 * least a row.
 */
object Transcript {
    /** The lines of [cues], or null when they hold no words or their times aren't real. */
    fun of(cues: List<Cue>): Lyrics? {
        val words = words(cues)
        if (words.isEmpty()) return null
        val lines = ArrayList<LyricLine>()
        val rests = ArrayList<Long>()
        var first = 0
        for (end in lineEnds(words)) {
            val text = StringBuilder(words[first].text)
            for (i in first + 1 until end) {
                val w = words[i]
                if (w.voice) text.append('\n') else if (w.spaced) text.append(' ')
                text.append(w.text)
            }
            lines += LyricLine(words[first].start.roundToLong(), text.toString())
            if (end == words.size || rests(words[end - 1], words[end])) rests += words[end - 1].end.roundToLong()
            first = end
        }
        return Lyrics(lines, rests)
    }

    /** A word with the marks beside it, and whether a space stands before it (Chinese and Japanese have none). */
    private class Word(var text: String, var spaced: Boolean, val speaker: String?) {
        /** How many letters wide it is: one of Chinese, Japanese or Korean is as wide as two. */
        var size = text.length + text.count { it.isWide() }
            private set

        /** When it is spoken (ms). */
        var start = 0.0
        var end = 0.0

        /** Whether another speaker begins with it. */
        var voice = false

        /** What ends with it, and what a line that ends with it costs. */
        var ends = Ending.NOTHING
        var cut = 0

        /** Has a mark that stands on its own, like a dash, stay with the word. */
        fun add(mark: String) {
            text += if (mark.first().isDense()) mark else "\u00A0" + if (mark in DASHES) "–" else mark
            size += 1 + mark.length
        }
    }

    private enum class Ending { NOTHING, CLAUSE, SENTENCE }

    /** What is said in one go, from [start] until [end] where that is known (ms). */
    private class Speech(val start: Double, val end: Double?, val words: List<Word>)

    /** The words of [cues] in the order they are spoken, with their times and what a line's end costs there. None if the times aren't real. */
    private fun words(cues: List<Cue>): List<Word> {
        val speeches = speeches(cues)
        val words = speeches.flatMap { it.words }
        val english = words.count { it.text == "and" } > words.count { it.text == "und" }
        for ((word, next) in words.zipWithNext()) word.ends = ending(word.text, next.text, english)
        var spoken = Double.NEGATIVE_INFINITY
        for ((i, speech) in speeches.withIndex()) {
            // One that begins before the words so far can have been spoken waits for them.
            val start = max(speech.start, spoken)
            if (start - speech.start > LATE_MS) return emptyList()
            spoken = start + letters(speech.words) * FASTEST_MS
            time(speech.words, start, speech.end?.takeIf { it > start }, speeches.getOrNull(i + 1)?.start ?: Double.MAX_VALUE)
        }
        // Speech recognition often writes no full stops at all.
        val punctuated = words.count { it.ends == Ending.SENTENCE } * 100 >= words.size
        for ((word, next) in words.zipWithNext()) {
            // Another speaker in the middle of a sentence is a mistake of the recognition: the sentence goes on.
            val paused = next.start - word.end >= BREATH_MS && !next.text.trimStart { it in Prose.OPENERS }.startsWithLowercase()
            next.voice = next.speaker != word.speaker && (word.ends == Ending.SENTENCE || !punctuated || paused)
            word.cut = if (next.voice) 0 else cost(word, next)
            // Speech recognition also writes spaces between Chinese and Japanese letters. Without punctuation they are the pauses.
            if (punctuated && word.text.last().isDense() && next.text.first().isDense()) next.spaced = false
        }
        scraps(words)
        return words
    }

    /** What [cues] say, in order and without what nobody says: notes like "[Music]" and the speaker's label. */
    private fun speeches(cues: List<Cue>): List<Speech> {
        var speaker: String? = null
        return cues.sortedBy { it.startMs }.mapNotNull { cue ->
            val text = DOTS.replace(NOTE.replace(cue.text, " "), "…").trim()
            val label = LABEL.matchAt(text, 0)?.value
            speaker = cue.speaker ?: label ?: speaker
            val words = split(text.removePrefix(label.orEmpty()), speaker)
            if (words.isEmpty()) null else Speech(cue.startMs.toDouble(), cue.endMs?.toDouble(), words)
        }
    }

    /** The words of [text]. What has no spaces, like Chinese and Japanese, is cut after its marks, or else once it fills a line. */
    private fun split(text: String, speaker: String?): List<Word> {
        val out = ArrayList<Word>()
        for (token in text.split(' ')) {
            // A cue of Chinese or Japanese may begin with the mark after the last one's words.
            if (token.any { it.isLetterOrDigit() || it in SYMBOLS } || out.isEmpty() && token.any { it.isDense() }) {
                val whole = token.length <= ROW * ROWS && token.none { it.isWide() }
                val pieces = if (whole) listOf(token) else PIECE.findAll(token).map { it.value }.toList()
                pieces.forEachIndexed { i, piece -> out += Word(piece, spaced = i == 0, speaker) }
            } else if (token.isNotEmpty()) {
                out.lastOrNull()?.add(token)
            }
        }
        return out
    }

    /** Whether this is a letter or mark of Chinese or Japanese. */
    private fun Char.isDense(): Boolean = this in '\u2E80'..'\u9FFF' || this in '\uF900'..'\uFAFF' || this in '\uFF00'..'\uFF60'

    /** Whether this is as wide as two letters, which one of Korean is too. */
    private fun Char.isWide(): Boolean = isDense() || this in '\uAC00'..'\uD7AF'

    /** How many letters [words] take with their spaces. */
    private fun letters(words: List<Word>): Int = words.sumOf { it.size + 1 }

    /**
     * Shares the time from [start] to [end], or to [next] when something else is said, among
     * [words] by their length. Where that is far longer than the text takes, music is in it: the
     * first sentence is spoken where it starts, and the rest where it ends.
     */
    private fun time(words: List<Word>, start: Double, end: Double?, next: Double) {
        val letters = letters(words)
        val until = max(min(end ?: next, next), start + letters * FASTEST_MS)
        var rate = (until - start) / letters
        var early = letters
        if (until - start > MUSIC_MS + letters * SLOWEST_MS) {
            rate = USUAL_MS
            val sentence = words.indexOfFirst { it.ends == Ending.SENTENCE }
            if (end != null && sentence >= 0) early = letters(words.subList(0, sentence + 1))
        }
        var at = 0
        for (w in words) {
            w.start = if (at < early) start + at * rate else until - (letters - at) * rate
            w.end = w.start + w.size * rate
            at += w.size + 1
        }
    }

    /** What ends with [text], which [next] follows. */
    private fun ending(text: String, next: String, english: Boolean): Ending {
        val word = text.trimEnd { it in Prose.CLOSERS }
        val bare = word.trim { it in MARKS }
        return when (word.lastOrNull()) {
            null -> Ending.NOTHING
            '.' -> if (shortened(bare, next, english)) Ending.NOTHING else Ending.SENTENCE
            '…' -> if (next.trimStart { it in Prose.OPENERS }.startsWithLowercase()) Ending.CLAUSE else Ending.SENTENCE
            in Prose.ENDS -> Ending.SENTENCE
            // "25, 000" and "3: 2" go on.
            in COMMAS -> if (bare.lastOrNull()?.isDigit() == true && next.first().isDigit()) Ending.NOTHING else Ending.CLAUSE
            else -> Ending.NOTHING
        }
    }

    /** Whether the full stop after [word] only shortens it or makes a date's or a king's number of it, so that the sentence goes on with [next]. */
    private fun shortened(word: String, next: String, english: Boolean): Boolean = when {
        // "am 3. Oktober", but "ruft die 112." and "He was 16."
        word.all { it.isDigit() } -> !english && word.length <= 2
        word.lowercase() in OFTEN_LAST -> next.first().isDigit()
        else -> Prose.shortened(word) || word.all { it in "IVXL" }
    }

    /** What a line that ends between [word] and [next] costs: the more, the closer the two belong together. */
    private fun cost(word: Word, next: Word): Int {
        val last = word.text.trim { it in MARKS }
        val first = next.text.trim { it in MARKS }
        // "it" of "it's".
        val said = last.lowercase().substringBefore('\'').substringBefore('’')
        val then = first.lowercase()
        val joins = said in JOINTS || said in PERHAPS_JOINTS
        return when {
            word.ends == Ending.SENTENCE -> 0
            word.ends == Ending.CLAUSE -> CLAUSE
            // A mark on its own stays with the word before it.
            first.isEmpty() -> HELD
            // Also after a word of [HOLD], as in "und hält sie an / und droht".
            then in JOINTS && !joins -> JOINT
            joins || said in HOLD || word.text.trimEnd { it in Prose.CLOSERS }.endsWith('.') -> HELD
            then in PERHAPS_JOINTS -> JOINT
            else -> WORD + noun(last, first) + if (last.length <= 3) SHORT else 0
        }
    }

    /**
     * A line ends well after a noun or a name, less well before one or a number, and worst between
     * two. A short word with a capital is probably only the first of a sentence.
     */
    private fun noun(last: String, first: String): Int = when {
        first.first().isDigit() || first.startsWithUppercase() && first.length !in 2..3 -> if (last.startsWithUppercase()) 2 else 1
        last.startsWithUppercase() && last.length > 3 -> -1
        else -> 0
    }

    private fun String.startsWithLowercase(): Boolean = firstOrNull()?.isLowerCase() == true
    private fun String.startsWithUppercase(): Boolean = firstOrNull()?.isUpperCase() == true

    /** Has a line's end cost more where it leaves only a scrap of a sentence on one side. */
    private fun scraps(words: List<Word>) {
        var first = 0
        for (i in words.indices) {
            if (words[i].cut > 0) continue
            val sentence = words.subList(first, i + 1)
            val letters = letters(sentence)
            var at = 0
            for (word in sentence.dropLast(1)) {
                at += word.size + 1
                if (min(at, letters - at) < NEAR) word.cut += SCRAP
            }
            first = i + 1
        }
    }

    /** Whether nobody speaks for a while between [word] and [next]. */
    private fun rests(word: Word, next: Word): Boolean = next.start - word.end >= REST_MS

    /** Where the lines end (the index after each one's last word) on the way through all [words] that costs least. */
    private fun lineEnds(words: List<Word>): List<Int> {
        // For the words up to each one: the least they cost, and where their last line begins then.
        val least = DoubleArray(words.size + 1) { if (it == 0) 0.0 else Double.MAX_VALUE }
        val begins = IntArray(words.size + 1)
        for (begin in words.indices) {
            val rows = Rows()
            var cost = least[begin]
            // Whether the line has begun no sentence but its first.
            var whole = true
            for (i in begin until words.size) {
                val word = words[i]
                val before = if (i > begin) words[i - 1] else null
                rows.add(word, before)
                if (before != null) {
                    if (rows.count > ROWS || rests(before, word)) break
                    if (before.cut == 0) whole = false
                    if (word.voice) cost += VOICE
                }
                val next = words.getOrNull(i + 1)?.takeUnless { rests(word, it) }
                val total = if (next == null) cost else cost + word.cut + (if (whole || word.cut == 0) 0 else TORN) + haste(next.start - words[begin].start)
                if (total < least[i + 1]) {
                    least[i + 1] = total
                    begins[i + 1] = begin
                }
            }
        }
        return generateSequence(words.size) { end -> begins[end].takeIf { it > 0 } }.toList().asReversed()
    }

    /** What it costs that a line lasts only [ms]. */
    private fun haste(ms: Double): Double = max(0.0, 1 - ms / GOOD_MS).let { HASTE * it * it }

    /** Counts a line's rows as the screen will set them: [ROW] letters each, a short word on the same row as the next one (`glueShortWords`). */
    private class Rows {
        private var full = 0

        /** The letters in the last row, and those of the words after them that stay together. */
        private var used = 0
        private var together = 0
        private var held = false

        val count: Int get() = full + rows(used + together)

        fun add(word: Word, before: Word?) {
            held = !held && before != null && word.spaced && !word.voice && before.text.length <= 3 &&
                before.text.all { it.isLetter() } && word.text.first().isLetterOrDigit()
            if (held) {
                together += 1 + word.size
            } else {
                val end = used + together
                if (before == null || word.voice) {
                    full += rows(end)
                    used = 0
                } else {
                    full += (end - 1) / ROW
                    used = (end - 1) % ROW + 1 + if (word.spaced) 1 else 0
                }
                together = word.size
            }
            if (word.spaced && used > 0 && used + together > ROW) {
                full++
                used = 0
            }
        }

        private fun rows(letters: Int): Int = (letters + ROW - 1) / ROW
    }

    /** The letters a row holds and the rows a line takes at most, in the narrowest column at the size a long text is set in. */
    private const val ROW = 24
    private const val ROWS = 3

    /** A silence this long is a break, and one this long may part two speakers (ms). */
    private const val REST_MS = 4_000
    private const val BREATH_MS = 300

    /** How long a line stands at least where the words allow (ms). */
    private const val GOOD_MS = 2_500

    /** How long a letter takes when someone speaks as fast as possible, as usual, and very slowly (ms). */
    private const val FASTEST_MS = 25.0
    private const val USUAL_MS = 62.5
    private const val SLOWEST_MS = 167.0

    /** A piece that lasts this much longer than its text takes has music in it (ms). */
    private const val MUSIC_MS = 2_000

    /** Once the words so far take this much longer than their times allow, the times aren't real (ms). */
    private const val LATE_MS = 10_000

    // What a line costs. One that ends with a sentence costs nothing.
    /** It ends with a clause. */
    private const val CLAUSE = 1

    /** It ends before a conjunction. */
    private const val JOINT = 2

    /** It ends anywhere else. */
    private const val WORD = 4

    /** It ends after a short word, which often belongs to what follows. */
    private const val SHORT = 2

    /** It ends after a word that belongs to what follows, an abbreviation or a date's number. */
    private const val HELD = 8

    /** It ends a sentence and only begins another. */
    private const val TORN = 1

    /** It leaves fewer than [NEAR] letters of a sentence to the line before or after. */
    private const val SCRAP = 2
    private const val NEAR = 12

    /** It holds another speaker's words too. */
    private const val VOICE = 2

    /** It lasts no time at all; the closer it comes to [GOOD_MS], the less. */
    private const val HASTE = 12

    private const val COMMAS = ",;:、，；：–—"
    private const val MARKS = Prose.ENDS + COMMAS + Prose.OPENERS + Prose.CLOSERS
    private val DASHES = setOf("-", "--", "—")

    /** Symbols that are spoken. */
    private const val SYMBOLS = "$€£&+%"

    /** Conjunctions, in German and English, and words that often are one: "the day when", but "when it rains". */
    private val JOINTS = (
        "und oder aber sondern denn weil dass wenn obwohl bevor nachdem " +
            "and or but because although until"
        ).split(' ').toSet()
    private val PERHAPS_JOINTS = (
        "ob als wie wo warum während " +
            "which who when while where if since"
        ).split(' ').toSet()

    /** Other words that belong to what follows: articles, pronouns, prepositions and, in English, auxiliary verbs. */
    private val HOLD = (
        "der die das den dem des ein eine einen einem einer eines kein keine keinen keinem keiner " +
            "mein meine meinen meinem meiner dein deine deinen deinem deiner sein seine seinen seinem seiner " +
            "ihre ihren ihrem ihrer unser unsere unseren unserem unserer diese dieser dieses diesen diesem " +
            "jede jeder jedes jeden jedem welche welcher welches welchen in im ins am ans auf aus bei beim mit nach " +
            "von vom zu zum zur für über unter vor hinter neben zwischen durch gegen ohne um seit bis trotz wegen " +
            "sehr so nicht damit " +
            "the a an my your his her its our their these those every no some any i you he she we they it " +
            "of on at to from with by for about into onto through over under after before between without during " +
            "against like toward towards around than as that whose not is are was were be been am will would can " +
            "could should must has have had do does did"
        ).split(' ').toSet()

    /** Words that end a spoken sentence more often than they are shortened, unless a number follows: "No. 5", but "No. Not that I know." */
    private val OFTEN_LAST = setOf("no", "nos", "nr", "vol", "etc", "usw", "co", "inc", "ltd", "jr", "sr", "a.m", "p.m")

    /** What names the speaker at the start of a cue where the transcript has no field for it: "Speaker 1:", "[SPEAKER_00]:". */
    private val LABEL = Regex("""\[?(?:speaker|sprecher(?:in)?)[ _-]*(?:\d+|[a-z])?(?:]:?|:)""", RegexOption.IGNORE_CASE)

    /** Notes about what is heard. */
    private val NOTE = Regex("""\[(?!speaker|sprecher)[^\[\]]*]|[♪♫♬♩]""", RegexOption.IGNORE_CASE)
    private val DOTS = Regex("""\.\.[.…]*|…[.…]+""")

    /** What a text without spaces is cut into: wide letters up to a mark, or as many as fill a line. */
    private val PIECE = Regex("""[^。！？，、；：]{1,${ROW * ROWS / 2}}[。！？，、；：」』）”’]*|.""")
}
