package io.github.hazymorning.klangbild.domain

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isNull
import kotlin.test.Test

/** What an episode or a book is about, from show notes and blurbs the way publishers write them. */
class DescriptionTest {
    private fun paragraphs(text: String) = Description.of(text)!!.paragraphs.map { it.joinToString(" ") }

    private val house = "Mara Lindt zieht in das alte Haus am Hafen und findet hinter der Tapete einen Brief."
    private val letter = "Er ist an ihre Schwester gerichtet, die seit zwanzig Jahren als vermisst gilt, und nennt einen Ort, den niemand kennt."
    private val search = "Mit Theo Lind, der am Hafen jedes Schiff kennt, macht Mara sich auf die Suche und stößt auf ein altes Versprechen."

    @Test
    fun `without a word about the episode there is no description`() {
        assertThat(Description.of(null)).isNull()
        assertThat(Description.of("<p></p>\n ")).isNull()
        assertThat(Description.of("Ripped by nobody")).isNull()
        assertThat(Description.of("https://example.com/folge-12")).isNull()
        assertThat(Description.of("Host: Mara Lindt\nProducer: Theo Lind\nMusic: Lumen Drive")).isNull()
        assertThat(Description.of("(00:00) Begrüßung\n(02:10) Der Hafen im Winter\n(14:30) Post von euch")).isNull()
        assertThat(Description.of("Theo Lind ist zu Gast. Mehr auf example.com.")).isNull()
    }

    @Test
    fun `the text ends where links, credits and lists begin`() {
        val ends = listOf(
            "Mehr zur Folge: <a href=\"https://example.com\">example.com</a>",
            "Kapitel",
            "• Quellen",
            "🎧 Hört auch die Folge davor, denn sie erzählt, wie am Hafen alles begann.",
            "Redaktion: Theo Lind und alle vom Hafen, denen wir für ihre Geduld danken.",
            "Unser Buch zur Reihe ist da. Ihr bekommt es auf example.com.",
        )
        for (end in ends) assertThat(paragraphs("<p>$letter</p><p>$end</p><p>$letter</p>"), end).containsExactly(letter)
    }

    @Test
    fun `headings, warnings and ads before the text go`() {
        val starts = listOf(
            "SHOWNOTES",
            "Folge 12: Der Brief",
            "Triggerwarnung: In dieser Folge geht es um Gewalt.",
            "Diese Folge wird von einer Bank präsentiert. Mit dem Code HAFEN bekommt ihr zehn Euro geschenkt.",
        )
        for (start in starts) assertThat(paragraphs("$start\n\n$letter"), start).containsExactly(letter)
    }

    @Test
    fun `a paragraph loses the sentences that lead away from it`() {
        val sentences = listOf(
            "Schreibt uns an post@example.com oder folgt @hafenpodcast.",
            "Unter 0800 123 456 78 erreicht ihr uns.",
            "Abonniert unseren Newsletter.",
            "Gelesen von Theo Lind.",
        )
        for (s in sentences) for (more in listOf("", "\n\nLinks")) {
            assertThat(paragraphs("$house $s Bis bald.$more"), s).containsExactly(house)
            assertThat(paragraphs("$s $house$more"), s).containsExactly(house)
        }
    }

    @Test
    fun `an offer takes the rest of its paragraph along`() {
        val offers = listOf(
            "Mit dem Code HAFEN bekommt ihr zehn Euro geschenkt.",
            "Alles über unsere Werbepartner steht auf der Website.",
            "Eine Barauszahlung ist nicht möglich.",
            "Die Karten gibt es <a href=\"https://example.com\">hier</a>.",
        )
        for (offer in offers) {
            assertThat(paragraphs("<p>$offer $house</p><p>$letter</p>"), offer).containsExactly(letter)
            assertThat(paragraphs("<p>$letter $offer $house</p>"), offer).containsExactly(letter)
        }
    }

    @Test
    fun `a text in a single line ends before what leads up to a link or a credit`() {
        val ends = listOf(
            "Learn more about your ad choices. Visit example.com/adchoices",
            "Habt ihr Fragen, Wünsche oder eine eigene Geschichte vom Hafen, die ihr erzählen wollt? Schreibt an post@example.com.",
            "Den ganzen Brief findet ihr hier. Bis bald.",
            "Host: Mara Lindt Redaktion: Theo Lind.",
        )
        for (end in ends) assertThat(paragraphs("🌊 $house $letter $end"), end).containsExactly("$house $letter")
        assertThat(paragraphs("Author(s): Mara Lindt Narrator(s): Theo Lind $house $letter")).containsExactly(letter)
    }

    @Test
    fun `dates, figures and the word here are no addresses`() {
        val story = "Am 3. Mai 2026 um 9:30 Uhr begann alles genau hier. Dr. Lind war dabei, z. B. als 1.200 Gäste kamen."
        assertThat(paragraphs("$story\n\nLinks")).containsExactly(story)
    }

    @Test
    fun `lines wrapped by hand are one paragraph`() {
        // The second line starts with a noun, which German writes with a capital.
        assertThat(paragraphs("Mara Lindt zieht in das alte Haus am Hafen und findet hinter der\r\nTapete einen Brief. Er ist an ihre Schwester gerichtet, die seit\r\nzwanzig Jahren als vermisst gilt."))
            .containsExactly("$house Er ist an ihre Schwester gerichtet, die seit zwanzig Jahren als vermisst gilt.")
    }

    @Test
    fun `a colon keeps the questions it announces`() {
        assertThat(paragraphs("<p>In dieser Folge klären Mara und Theo, was alle am Hafen wissen wollen:</p><ul><li>Wer schrieb den Brief?</li><li>Wo ist die Schwester?</li></ul><p>Links</p>"))
            .containsExactly("In dieser Folge klären Mara und Theo, was alle am Hafen wissen wollen: Wer schrieb den Brief? Wo ist die Schwester?")
    }

    @Test
    fun `a last sentence its source cut off goes`() {
        val cut = letter.removeSuffix(" kennt.")
        assertThat(paragraphs("$house $cut")).containsExactly(house)
        assertThat(paragraphs("$letter\n\n$cut")).containsExactly(letter)
        // A paragraph before the last one only lacks its full stop.
        val open = letter.removeSuffix(".")
        assertThat(paragraphs("$open\n\n$letter")).containsExactly(open, letter)
    }

    @Test
    fun `a short paragraph shares a page with its neighbor, and a goodbye goes`() {
        assertThat(paragraphs("$house\n\n$letter")).containsExactly("$house $letter")
        assertThat(paragraphs("$letter\n\n$search\n\nViel Spaß!")).containsExactly(letter, search)
    }

    @Test
    fun `a sentence is said once`() {
        assertThat(paragraphs("$house\n\n$house $letter")).containsExactly("$house $letter")
    }

    @Test
    fun `a long text ends with a whole sentence after 1200 characters at most`() {
        val all = List(5) { p -> List(3) { "Der ${p + 1}. Brief und seine ${it + 1}. Seite: $letter" } }
        assertThat(paragraphs(all.joinToString("\n\n") { it.joinToString(" ") }))
            .containsExactly(all[0].joinToString(" "), all[1].joinToString(" "), all[2][0])
    }

    @Test
    fun `emoji, times and footnote stars go`() {
        assertThat(paragraphs("Mara Lindt zieht an den Hafen 🌊 und findet einen Brief (02:10), den eine Freund*in ihrer Schwester* vor zwanzig Jahren schrieb."))
            .containsExactly("Mara Lindt zieht an den Hafen und findet einen Brief, den eine Freund*in ihrer Schwester vor zwanzig Jahren schrieb.")
    }

    @Test
    fun `the marks that part a paragraph from the next go`() {
        for (marks in listOf("+++", "-----", "***")) assertThat(paragraphs("$letter $marks\n\nLinks"), marks).containsExactly(letter)
    }

    @Test
    fun `letters a podcast's host writes as entities are letters again`() {
        assertThat(paragraphs("<p>Hunderte gef&auml;lschte Rechnungen und unrechtm&auml;&szlig;ige &Uuml;berweisungen f&uuml;hren Mara an den Hafen&hellip;</p>"))
            .containsExactly("Hunderte gefälschte Rechnungen und unrechtmäßige Überweisungen führen Mara an den Hafen…")
    }

    @Test
    fun `characters without a width go, and a line separator parts two lines`() {
        assertThat(paragraphs("<p>\u2060${house.replace("Tapete", "Ta\u00adpe\u00adte")}\u200b $letter\u2060</p><p>Links</p>")).containsExactly("$house $letter")
        assertThat(paragraphs("<p>$letter\u2028$search</p>")).containsExactly(letter, search)
    }

    @Test
    fun `scripts without capitals have sentences, too`() {
        val korean = "마라는 항구의 오래된 집으로 이사하고 벽지 뒤에서 편지 한 통을 발견합니다. 편지는 이십 년 동안 실종된 언니에게 쓴 것입니다."
        assertThat(paragraphs("<p>$korean 더 보기: example.com</p><p>Links</p>")).containsExactly(korean)
        // Japanese has no space between them.
        val japanese = listOf("マラは港の古い家に引っ越し、壁紙の裏から一通の手紙を見つける。", "それは二十年前に姿を消した姉に宛てたもので、誰も知らない場所の名が書かれていた。")
        assertThat(paragraphs("<p>${japanese.joinToString("")}詳しくは example.com</p><p>Links</p>")).containsExactly(japanese.joinToString(" "))
    }

    @Test
    fun `a blurb gets back the space between two sentences and goes without its edition`() {
        // Music Assistant takes the tags out of some blurbs without leaving a space.
        assertThat(paragraphs("${house}Theo Lind hilft ihr, die Schwester zu finden.Ungekürzte Lesung mit Theo Lind."))
            .containsExactly("$house Theo Lind hilft ihr, die Schwester zu finden.")
    }
}
