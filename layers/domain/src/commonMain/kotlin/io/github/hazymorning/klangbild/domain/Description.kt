package io.github.hazymorning.klangbild.domain

/**
 * Reads what Music Assistant keeps about a podcast episode or a book. Show notes and blurbs start
 * with what it is about, and links, ads, credits and chapters follow. So the first paragraphs are
 * taken, up to the first line that is there for something else.
 */
object Description {
    /** Characters below which a text says no more than the title, and a sentence before a link only leads up to it. */
    private const val MIN = 60

    /** Characters below which a line without a full stop is a heading, and a paragraph gets no page of its own. */
    private const val SHORT = 100

    /** Characters a text may have, about five pages. */
    private const val MAX = 1200

    /** Characters that are read, since the file next to an audiobook can hold the whole book. */
    private const val READ = 20_000

    /** Characters from which a line without a full stop may be one of a text that was wrapped by hand. */
    private const val WRAPPED = 50

    /** [text] as it can be shown, or null when it doesn't say what the episode or the book is about. */
    fun of(text: String?): About? {
        val lines = lines(text.orEmpty().take(READ)).filterNot { WARNING.containsMatchIn(it) }
        val paragraphs = if (lines.size == 1) listOf(opening(lines[0])) else paragraphs(lines)
        return if (says(paragraphs)) fit(paragraphs) else null
    }

    /** The paragraphs [lines] start with, up to the first line that is there for something else. */
    private fun paragraphs(lines: List<String>): List<List<String>> {
        val out = ArrayList<List<String>>()
        for ((i, line) in lines.withIndex()) {
            val later = says(out)
            val paragraph = prose(line, later, last = i == lines.lastIndex)
            when {
                paragraph.isNotEmpty() -> out.add(paragraph)
                later -> break
                // Headings and ads may come first, and a short line before one of them belongs to it.
                else -> out.clear()
            }
        }
        return out
    }

    /** Whether one of [paragraphs] is long enough to say something. */
    private fun says(paragraphs: List<List<String>>): Boolean = paragraphs.any { size(it) >= MIN }

    /** The lines of [text], each with what goes on in the next: the rest of its sentence, or the list its colon announces. */
    private fun lines(text: String): List<String> {
        // Without its address a link named "here" points nowhere, so it becomes one.
        val named = LINK.replace(text) { if (HERE.containsMatchIn(it.groupValues[1])) "www." else it.value }
        val all = BREAK.split(Prose.plain(named)).map { TIMES.replace(it.trim(), "").trim() }
        val wrapped = all.zipWithNext().any { (a, b) -> a.isNotEmpty() && b.isNotEmpty() && b[0].isLowerCase() && !Prose.ended(a) }
        val out = ArrayList<String>()
        var above = ""
        var list = false
        for (line in all) {
            val words = unlisted(line)
            if (words.isNotEmpty()) {
                val last = out.lastOrNull().orEmpty()
                list = Prose.ended(words) && (list || last.endsWith(':') && !LABEL.containsMatchIn(last))
                val goesOn = list || !Prose.ended(last) && (words[0].isLowerCase() || wrapped && words == line && above.length >= WRAPPED)
                if (last.isNotEmpty() && goesOn) out[out.lastIndex] = "$last $words" else out.add(line)
            }
            above = line
        }
        return out
    }

    /**
     * The sentences of [line] about the episode or the book, none if it is there for something
     * else. The first paragraph loses only the sentences that lead away, a [later] one with such
     * a sentence is left out altogether. The [last] line may have been cut off.
     */
    private fun prose(line: String, later: Boolean, last: Boolean): List<String> {
        if (unlisted(line) != line) return emptyList()
        val all = Prose.sentences(tidy(line))
        return when {
            all.none { leadsAway(it) } -> if (later && all.size == 1 && LABEL.containsMatchIn(line)) emptyList() else finished(all, last)
            later -> emptyList()
            else -> finished(started(all).takeWhile { !leadsAway(it) }, last).takeIf { size(it) >= MIN }.orEmpty()
        }
    }

    /**
     * The sentences of a text that came in a single [line], up to the first that is there for
     * something else. A question or a short sentence right before that one only leads up to it,
     * except before a credit.
     */
    private fun opening(line: String): List<String> {
        val all = started(Prose.sentences(tidy(unlisted(line))))
        val kept = all.withIndex().takeWhile { (i, it) -> !leadsAway(it) && (i == 0 || !aside(it)) }.map { it.value }
        val next = all.getOrNull(kept.size) ?: return finished(kept, cut = true)
        val leadsUp = kept.size > 1 && !CREDIT.containsMatchIn(next) && (kept.last().length < MIN || kept.last().endsWith('?'))
        return if (leadsUp) kept.dropLast(1) else kept
    }

    /** Whether [sentence] points to a link its source took out or starts with a label, the way credits do. */
    private fun aside(sentence: String): Boolean =
        POINTER.containsMatchIn(sentence) || LABEL.containsMatchIn(sentence) && !running(sentence)

    /** [sentences] without the first ones that lead away, unless one is an offer, since what follows belongs to it. */
    private fun started(sentences: List<String>): List<String> = sentences.dropWhile { leadsAway(it) && !OFFER.containsMatchIn(it) }

    /**
     * [paragraphs] in at most [MAX] characters, without what was already said and a short goodbye.
     * Each starts a page, so a short one shares its neighbor's.
     */
    private fun fit(paragraphs: List<List<String>>): About? {
        val said = HashSet<String>()
        var left = MAX
        // A word on its own may be an abbreviation that two sentences start with.
        val kept = paragraphs
            .map { p -> p.filter { ' ' !in it || said.add(it) }.takeWhile { left -= it.length + 1; left >= 0 } }
            .filter { it.isNotEmpty() }
        val longest = kept.maxOfOrNull { size(it) } ?: return null
        val out = ArrayList<List<String>>()
        for (p in kept.dropLastWhile { size(it) < SHORT && size(it) * 4 < longest }) {
            if (out.isNotEmpty() && minOf(size(out.last()), size(p)) < SHORT) out[out.lastIndex] = out.last() + p else out.add(p)
        }
        return About(out)
    }

    /** [line] without the bullet, the dash or the emoji it starts with. */
    private fun unlisted(line: String): String = line.dropWhile { !it.isLetter() && !Prose.opens(it) }

    /** [line] without emoji, the stars of footnotes and what only marks its end, and with the space Music Assistant loses where a tag parted two sentences. */
    private fun tidy(line: String): String {
        val text = line.filterNot { it.isSurrogate() || Emoji.isEmoji(it.code) }
        return Prose.closed(GLUED.replace(MARKS.replace(text, ""), "$1 $2"))
    }

    /** [sentences] without a last one that has no full stop, unless it is long and can't have been [cut] off. */
    private fun finished(sentences: List<String>, cut: Boolean): List<String> {
        val last = sentences.lastOrNull() ?: return sentences
        val whole = Prose.ended(last) || !cut && last.length >= SHORT && !last.endsWith(':') && running(last)
        return if (whole) sentences else sentences.dropLast(1)
    }

    /** Whether more than a third of the words in [text] are small, so it is no heading and no list of names. */
    private fun running(text: String): Boolean {
        val words = text.split(' ').filter { it.isNotEmpty() && it[0].isLetter() }
        return words.count { it[0].isLowerCase() } * 3 > words.size
    }

    private fun size(paragraph: List<String>): Int = paragraph.sumOf { it.length + 1 } - 1

    private fun leadsAway(sentence: String): Boolean =
        listOf(OFFER, ADDRESS, ELSEWHERE, CREDIT).any { it.containsMatchIn(sentence) }

    /** What parts two lines, or two parts of one. */
    private val BREAK = Regex("""\r\n|[\r\n]| [•|] """)

    /** Where a chapter starts, before its title or in the text. */
    private val TIMES = Regex(""" ?\(([0-9]{1,2}:){1,2}[0-9]{2}[^()]*\)( [-–—])?|^([0-9]{1,2}:){1,2}[0-9]{2} [-–—]""")

    /** Up to four words and a colon, like "Host:". */
    private val LABEL = Regex("""^([^\s:]+ ){0,3}[^\s:]+:( |$)""")

    /** What a warning about the content starts with, or a note. */
    private val WARNING = Regex("""^[^.:!?]{0,20}(warnung|warnungen|warning|hinweis|note|disclaimer)( (for|für) |: )""", RegexOption.IGNORE_CASE)

    /** A star that isn't inside a word, as in "Hörer*innen", and the "+++" or "---" a line may end with. */
    private val MARKS = Regex("""\*+(?!\w)| [-+]{3,} *$""")

    /** The end of a sentence and the start of the next without a space. */
    private val GLUED = Regex("""([a-zäöüß]{2}[.!?…]["”“»«’]?)([„"“»]?[A-ZÄÖÜ][a-zäöüß])""")

    /** A link and its name. */
    private val LINK = Regex("""<a\b[^>]*>([\s\S]{0,300}?)</a\s*>""", RegexOption.IGNORE_CASE)

    private val HERE = Regex("""\b(hier|here)\b""", RegexOption.IGNORE_CASE)

    /** What is left of a link named "here" without its tags. */
    private val POINTER = Regex("""\b(hier|here) ?[.:!]""", RegexOption.IGNORE_CASE)

    /** A link or something for sale. */
    private val OFFER = Regex(
        """https?:|www\.|\.[a-z]{2,}/|\b(werbepartner|werbemöglichkeit|gesponsert|barauszahlung|((mit dem|use|promo) code|sponsored by)\b)""",
        RegexOption.IGNORE_CASE,
    )

    /** An address, a handle or a phone number. */
    private val ADDRESS = Regex("""@\w|[A-Za-z][0-9]*\.[a-z]{2,}(?![A-Za-z])|([0-9][ ()/-]{0,2}){9}[0-9]""")

    /** What a sentence says that sends the listener somewhere. */
    private val ELSEWHERE = Regex(
        """\b(abonnier|(ad-free|subscribe|apple podcasts|bei audible|pdf|präsentiert von|wird unterstützt von|""" +
            """brought to you by|(my|our|unser\w*)( [^ ]+){0,3} (newsletter|youtube))\b)""",
        RegexOption.IGNORE_CASE,
    )

    /** What a sentence says that names who made this or reads it. */
    private val CREDIT = Regex(
        """\b(librivox|(un)?gekürzte lesung|(is|was) (produced|hosted|edited) by)\b|\(s\):|""" +
            """^(hosted|produced|narrated|written|read|gelesen|gesprochen|verfasst|produziert)\b.{0,20} (by|von) """,
        RegexOption.IGNORE_CASE,
    )
}
