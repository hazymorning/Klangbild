package io.github.hazymorning.klangbild.domain

/**
 * Reads what Music Assistant keeps about an artist: its Wikipedia provider writes the opening of
 * the artist's article in Music Assistant's language, and other sources write HTML. The
 * pronunciation an article opens with goes.
 */
object ArtistBio {
    /** [text] as it can be shown, or null when nothing of it is left to show. */
    fun of(text: String?): About? {
        if (text.isNullOrBlank()) return null
        val paragraphs = Prose.plain(text).replace('\r', '\n').split('\n')
            .map { clean(it) }
            .filter { it.isNotEmpty() }
            .map { Prose.sentences(it) }
            .filter { it.isNotEmpty() }
        return if (paragraphs.isEmpty()) null else About(paragraphs)
    }

    /**
     * [paragraph] without what is only there to be pronounced: a group in parentheses that
     * holds a phonetic transcription or names its pronunciation, and any group in square
     * brackets (in plain text, only transcriptions use them). Spaces close up behind them.
     */
    private fun clean(paragraph: String): String {
        var s = paragraph
        // Inner groups first: a group that held one that is spoken is looked at again.
        repeat(3) { s = PARENTHESES.replace(s) { m -> if (spoken(m.value)) "" else m.value } }
        return Prose.closed(BRACKETS.replace(s, ""))
    }

    /** Whether [group] says how a name is spoken rather than what it means. */
    private fun spoken(group: String): Boolean =
        group.any { it in PHONETIC } || '[' in group || SPOKEN_WORDS.containsMatchIn(group)

    private val PARENTHESES = Regex("""\s*\([^()]*\)""")
    private val BRACKETS = Regex("""\s*\[[^\[\]]*]""")

    /** Words that name a pronunciation, in the article's own words. */
    private val SPOKEN_WORDS = Regex("""(?i)\b(pronounced|pronunciation|listen|aussprache|anhören)\b""")

    /** Letters of the phonetic alphabet that ordinary words in Latin script don't use, and the symbol for a recording. */
    private const val PHONETIC = "ˈˌːˑəɛɪʊʃʒŋɔʁɐʏɑɒʌɜɝɚɡɹɾʔʎɲɣɸʂʐɕʑɨʉɯɤɘɵɞʕʋɻɭɳɖʈɟʝɫʍɥⓘ"
}
