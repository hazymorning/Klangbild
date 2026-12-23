package io.github.hazymorning.klangbild.domain

/** Reads the texts Music Assistant keeps, from many sources and often in HTML: as plain text, in whole sentences. */
internal object Prose {
    /**
     * [text] as plain text. Entities like `&amp;` become their characters first, so text that
     * was escaped twice loses its tags too. In HTML a line break in the source is a space, a
     * paragraph or `<br>` starts a new line, footnote marks and scripts go with what they
     * hold, and every other tag goes. A line separator starts a new line, too, tabs and hard
     * spaces become plain ones, and characters without a width go.
     */
    fun plain(text: String): String {
        var s = ENTITY.replace(text) { m -> character(m.groupValues[1]) ?: m.value }
        if (TAG.containsMatchIn(s)) {
            s = s.replace('\r', ' ').replace('\n', ' ')
            s = COMMENT.replace(s, "")
            s = HIDDEN.replace(s, "")
            s = BREAK.replace(s, "\n")
            s = TAG.replace(s, "")
        }
        return s.filterNot { it in INVISIBLE }.replace('\u2028', '\n').replace('\u00a0', ' ').replace('\t', ' ')
    }

    /** [text] with its spaces closed up behind what was taken out. */
    fun closed(text: String): String {
        var s = SPACES.replace(text, " ")
        s = SPACE_BEFORE.replace(s, "$1")
        s = SPACE_AFTER_OPENING.replace(s, "$1")
        return s.trim()
    }

    /** The character an entity stands for, by its name or number, or null for one that isn't known. */
    private fun character(entity: String): String? {
        val code = when {
            entity.startsWith("#x") || entity.startsWith("#X") -> entity.substring(2).toIntOrNull(16)
            entity.startsWith("#") -> entity.substring(1).toIntOrNull()
            else -> return ENTITIES[entity]
        } ?: return null
        return when (code) {
            9, 10, 13, in 0x20..0xD7FF, in 0xE000..0xFFFF -> code.toChar().toString()
            in 0x10000..0x10FFFF -> charArrayOf(
                ((code - 0x10000) shr 10 or 0xD800).toChar(),
                ((code - 0x10000) and 0x3FF or 0xDC00).toChar(),
            ).concatToString()
            else -> null
        }
    }

    /**
     * [paragraph] in sentences. A sentence ends at a full stop, a question or exclamation mark
     * (with the quotes and brackets that close after it) followed by a space, which Chinese and
     * Japanese don't have, and the capital, figure or quote another starts with. A full stop
     * after an abbreviation, an initial or a number of up to three figures (a German date or
     * century: "1. Juli", "20. Jahrhundert") ends none.
     */
    fun sentences(paragraph: String): List<String> {
        val out = ArrayList<String>()
        var start = 0
        var i = 0
        val p = paragraph
        while (i < p.length) {
            val c = p[i]
            if (c in ENDS) {
                var j = i + 1
                while (j < p.length && p[j] in CLOSERS) j++
                if (j < p.length && (p[j] == ' ' || c in "。！？")) {
                    var k = j
                    while (k < p.length && p[k] == ' ') k++
                    if (k < p.length && opens(p[k]) && !(c == '.' && shortened(p, start, i))) {
                        out += p.substring(start, j).trim()
                        start = k
                        i = k
                        continue
                    }
                }
            }
            i++
        }
        if (start < p.length) out += p.substring(start).trim()
        return out.filter { it.isNotEmpty() }
    }

    /** Whether [c] can begin a sentence. Many scripts have no capitals, so any letter that isn't a small one can. */
    fun opens(c: Char): Boolean = c.isLetter() && !c.isLowerCase() || c.isDigit() || c in OPENERS

    /** Whether [text] ends the way a sentence does. */
    fun ended(text: String): Boolean = text.trimEnd { it in CLOSERS }.lastOrNull()?.let { it in ENDS } == true

    /** Whether the full stop at [dot] ends a word that is shortened (from [start], the sentence's). */
    private fun shortened(p: String, start: Int, dot: Int): Boolean {
        var b = dot
        while (b > start && (p[b - 1].isLetterOrDigit() || p[b - 1] == '.')) b--
        return shortened(p.substring(b, dot))
    }

    /** Whether a full stop after [word] only shortens it, so that the sentence goes on. */
    fun shortened(word: String): Boolean = when {
        word.isEmpty() -> false
        // "z.B.", "U.S.", "Ph.D.", but not "100.000." or "example.com.".
        '.' in word -> !word.last().isDigit() && word.split('.').all { it.length <= 2 }
        word.all { it.isDigit() } -> word.length <= 3
        // An initial: "J. S. Bach".
        word.length == 1 && word[0].isLetter() -> true
        else -> word.lowercase() in ABBREVIATIONS
    }

    private val ENTITY = Regex("""&(#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}|[a-zA-Z][a-zA-Z0-9]{1,7});""")
    private val TAG = Regex("""</?[a-zA-Z][a-zA-Z0-9]*\b[^>]*>""")
    private val COMMENT = Regex("""<!--[\s\S]*?-->""")
    private val HIDDEN = Regex("""<(script|style|sup)\b[^>]*>[\s\S]*?</\1\s*>""", RegexOption.IGNORE_CASE)
    private val BREAK = Regex("""<\s*(br|/?p|/?div|/?li|/?h[1-6]|/?blockquote)\b[^>]*>""", RegexOption.IGNORE_CASE)

    /** The named entities such a text uses: first the characters from U+00A0 to U+00FF in their order. */
    private val ENTITIES = (
        "nbsp iexcl cent pound curren yen brvbar sect uml copy ordf laquo not shy reg macr deg plusmn sup2 sup3 acute " +
            "micro para middot cedil sup1 ordm raquo frac14 frac12 frac34 iquest Agrave Aacute Acirc Atilde Auml Aring " +
            "AElig Ccedil Egrave Eacute Ecirc Euml Igrave Iacute Icirc Iuml ETH Ntilde Ograve Oacute Ocirc Otilde Ouml " +
            "times Oslash Ugrave Uacute Ucirc Uuml Yacute THORN szlig agrave aacute acirc atilde auml aring aelig " +
            "ccedil egrave eacute ecirc euml igrave iacute icirc iuml eth ntilde ograve oacute ocirc otilde ouml divide " +
            "oslash ugrave uacute ucirc uuml yacute thorn yuml"
        ).split(' ').withIndex().associate { (i, name) -> name to ('\u00a0' + i).toString() } + mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'",
        "ndash" to "\u2013", "mdash" to "\u2014", "hellip" to "\u2026", "bull" to "\u2022", "minus" to "\u2212",
        "lsquo" to "\u2018", "rsquo" to "\u2019", "sbquo" to "\u201a", "ldquo" to "\u201c", "rdquo" to "\u201d", "bdquo" to "\u201e",
        "euro" to "\u20ac", "trade" to "\u2122", "Scaron" to "\u0160", "scaron" to "\u0161", "OElig" to "\u0152", "oelig" to "\u0153",
        "Yuml" to "\u0178",
    )

    /** Characters without a width: the soft hyphen, and three more that say where a word may break or must not. */
    private const val INVISIBLE = "\u00ad\u200b\u2060\ufeff"

    private val SPACES = Regex(""" {2,}""")
    private val SPACE_BEFORE = Regex(""" ([,.;:!?)\]])""")
    private val SPACE_AFTER_OPENING = Regex("""([(\[]) """)

    /** The marks a sentence ends with, also in Chinese and Japanese, Hindi and Arabic. */
    const val ENDS = ".!?…。！？।؟"

    /** What may close after a sentence's last mark. */
    const val CLOSERS = "\"'“”‘’»«)]」』）"

    /** What may open a sentence besides a capital or a figure. */
    const val OPENERS = "\"'„“‚‘«»([¿¡「『（"

    /** Abbreviations that end with a full stop inside a sentence, in English and German, lowercase. */
    private val ABBREVIATIONS = setOf(
        "mr", "mrs", "ms", "dr", "prof", "fr", "rev", "gen", "col", "capt", "lt", "sgt", "gov", "rep", "sen", "st",
        "jr", "sr", "vs", "etc", "no", "nos", "vol", "feat", "ft", "approx", "inc", "ltd", "co", "corp", "mt",
        "jan", "feb", "mar", "apr", "jun", "jul", "aug", "sep", "sept", "oct", "nov", "dec",
        "bzw", "ca", "nr", "mio", "mrd", "evtl", "ggf", "inkl", "usw", "vgl", "sog", "insb", "dt", "engl", "frz",
        "geb", "gest", "jh", "jhd", "hl", "bspw", "bzgl", "ehem", "eigtl", "abk",
    )
}
