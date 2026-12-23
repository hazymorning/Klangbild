package io.github.hazymorning.klangbild.domain

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.each
import assertk.assertions.isBetween
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isLessThanOrEqualTo
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import assertk.assertions.startsWith
import kotlin.random.Random
import kotlin.test.Test

/** Transcripts as publishers cut them, set into lines to read along with. */
class TranscriptTest {
    /** [text] spoken from [from] to [to] (seconds), by [speaker] where the transcript names them. */
    private fun cue(from: Double, to: Double?, text: String, speaker: String? = null) =
        Cue((from * 1_000).toLong(), to?.let { (it * 1_000).toLong() }, text, speaker)

    private fun lyrics(vararg cues: Cue) = Transcript.of(cues.toList())!!

    private fun lines(vararg cues: Cue) = lyrics(*cues).lines.map { it.text }

    @Test
    fun `a transcript nobody speaks in is none`() {
        assertThat(Transcript.of(emptyList())).isNull()
        assertThat(Transcript.of(listOf(cue(0.0, 3.0, "[Musik]"), cue(3.0, 5.0, "♪ ♪"), cue(5.0, 6.0, "..."), cue(6.0, 7.0, "")))).isNull()
    }

    @Test
    fun `a transcript without real times is none`() {
        val sentences = List(20) { "Das ist Satz Nummer $it von vielen." }
        assertThat(Transcript.of(sentences.map { cue(0.0, null, it) })).isNull()
        assertThat(Transcript.of(sentences.mapIndexed { i, s -> cue(i * 3.0, null, s) })).isNotNull()
    }

    @Test
    fun `notes and the speaker's label are left out`() {
        assertThat(
            lines(
                cue(0.0, 4.0, "[Musik] Hallo und herzlich willkommen."),
                cue(4.0, 8.0, "♪ Ein Lied ♪ und weiter (das ist wichtig) geht es."),
                cue(8.0, 11.0, "Schön, dass ihr da seid [unverständlich] heute."),
            ),
        ).containsExactly("Hallo und herzlich willkommen.", "Ein Lied und weiter (das ist wichtig) geht es.", "Schön, dass ihr da seid heute.")
        assertThat(
            lines(
                cue(0.0, 3.0, "Speaker 1: Hallo Anna, wie geht es dir heute?"),
                cue(3.0, 6.0, "[SPEAKER_00]: Sehr gut, danke, und wie geht es dir?"),
                // A colon alone names no speaker.
                cue(6.0, 9.0, "Zitat: Das ist kein Sprecher, sondern ein Zitat."),
            ),
        ).containsExactly("Hallo Anna, wie geht es dir heute?", "Sehr gut, danke, und wie geht es dir?", "Zitat: Das ist kein Sprecher, sondern ein Zitat.")
    }

    @Test
    fun `pieces cut anywhere are put together to whole sentences`() {
        assertThat(
            lines(
                cue(0.0, 1.0, "Und dann"), cue(1.0, 2.0, "sind wir"), cue(2.0, 3.2, "nach Hause"),
                cue(3.2, 4.5, "gegangen, weil es"), cue(4.5, 6.0, "schon spät war."),
            ),
        ).containsExactly("Und dann sind wir nach Hause gegangen, weil es schon spät war.")
    }

    @Test
    fun `a paragraph is cut after its sentences, and a long sentence where one pauses`() {
        val lyrics = lyrics(
            cue(10.0, 20.0, "Das kostet z. B. 25, 000 Euro bzw. etwas mehr, sagte Dr. Müller am 3. Oktober 2024 in der Sendung Nr. 3 von St. Pauli."),
            cue(20.0, 26.0, "Der XXIII. Dezember ist d.h. der Tag vor dem 24. Dezember. No. That is Mr. Smith, e.g. from the U.S. Army."),
        )
        // The full stop of an abbreviation, a date or a king ends no sentence.
        assertThat(lyrics.lines.map { it.text }).containsExactly(
            "Das kostet z. B. 25, 000 Euro bzw. etwas mehr, sagte Dr. Müller",
            "am 3. Oktober 2024 in der Sendung Nr. 3 von St. Pauli.",
            "Der XXIII. Dezember ist d.h. der Tag vor dem 24. Dezember.",
            "No. That is Mr. Smith, e.g. from the U.S. Army.",
        )
        // A line inside a piece begins as far into it as its words stand in the text.
        val (first, second, third) = lyrics.lines.map { it.startMs }
        assertThat(first).isEqualTo(10_000L)
        assertThat(second).isBetween(14_000L, 16_500L)
        assertThat(third).isEqualTo(20_000L)
    }

    @Test
    fun `a full stop after a small number ends a sentence in English`() {
        assertThat(lines(cue(0.0, 2.0, "He was tall and only 16.", "1"), cue(2.1, 4.0, "Were they friends?", "2")))
            .containsExactly("He was tall and only 16.", "Were they friends?")
        assertThat(lines(cue(0.0, 2.0, "Das war am 3.", "1"), cue(2.1, 4.0, "Oktober in Berlin. Schön.", "2")))
            .containsExactly("Das war am 3. Oktober in Berlin. Schön.")
    }

    @Test
    fun `another speaker begins a row of their own, but none in the middle of a sentence`() {
        assertThat(
            lines(
                // The recognition gave half of the first sentence to somebody else.
                cue(0.0, 2.0, "Ich habe das", "1"), cue(2.1, 5.0, "tatsächlich auch verpasst.", "2"),
                cue(5.1, 5.6, "Ja.", "1"), cue(5.7, 6.2, "Genau.", "2"),
                cue(6.3, 9.0, "Dann reden wir jetzt über etwas anderes.", "1"),
            ),
        ).containsExactly("Ich habe das tatsächlich auch verpasst.\nJa.", "Genau.\nDann reden wir jetzt über etwas anderes.")
    }

    @Test
    fun `pieces out of order, over each other or without an end keep their times`() {
        val out = lyrics(cue(10.0, 13.0, "Das ist der dritte Satz, der hier steht."), cue(0.0, 4.0, "Das ist der erste Satz, und er ist lang."), cue(4.0, 8.0, "Und das ist der zweite Satz von dreien."))
        assertThat(out.lines.map { it.startMs }).containsExactly(0L, 4_000L, 10_000L)
        val over = lyrics(
            cue(0.0, 6.0, "Ich rede hier sehr lange weiter, weil es mir wichtig ist.", "1"),
            cue(4.0, 7.0, "Moment, lass mich auch mal!", "2"),
        )
        assertThat(over.lines.map { it.startMs to it.text }).containsExactly(
            0L to "Ich rede hier sehr lange weiter, weil es mir wichtig ist.",
            4_000L to "Moment, lass mich auch mal!",
        )
        val open = lyrics(cue(0.0, null, "Das ist der erste Satz ohne Ende."), cue(3.0, null, "Und der zweite kommt gleich danach."))
        assertThat(open.lines.map { it.startMs }).containsExactly(0L, 3_000L)
    }

    @Test
    fun `a piece with more words than its time allows holds up the next one only briefly`() {
        val lyrics = lyrics(
            cue(0.0, 2.2, "Da war der erste Knall, und dann"),
            cue(2.2, 2.5, "kam gleich noch einer. Viertel vor sechs?"),
            cue(2.5, 13.0, "Ja, ungefähr um diese Zeit."),
            cue(14.0, 16.0, "Ich habe auf die Uhr gesehen."),
        )
        assertThat(lyrics.lines.first { "ungefähr" in it.text }.startMs).isBetween(2_000L, 3_500L)
        assertThat(lyrics.lines.last()).isEqualTo(LyricLine(14_000L, "Ich habe auf die Uhr gesehen."))
    }

    @Test
    fun `where nobody speaks for a while the lines rest, also when a piece has the music in it`() {
        val pause = lyrics(cue(0.0, 3.0, "Das war der erste Teil der Folge."), cue(12.0, 15.0, "Und jetzt kommt der zweite."))
        assertThat(pause.placeAt(1_000)).isEqualTo(LyricPlace(0, lit = true))
        assertThat(pause.placeAt(6_000)).isEqualTo(LyricPlace(0, lit = false))
        assertThat(pause.placeAt(12_500)).isEqualTo(LyricPlace(1, lit = true))
        // The first sentence is spoken where the piece starts, the rest where it ends.
        val music = lyrics(cue(0.0, 40.0, "Das war der erste Teil. Nach der Werbung geht es weiter mit"), cue(40.0, 43.0, "dem zweiten Teil unserer Geschichte."))
        assertThat(music.lines.first()).isEqualTo(LyricLine(0L, "Das war der erste Teil."))
        assertThat(music.lines[1].text).startsWith("Nach der Werbung")
        assertThat(music.lines[1].startMs).isBetween(35_000L, 39_000L)
        assertThat(music.placeAt(20_000).lit).isFalse()
    }

    @Test
    fun `without a full stop anywhere a line ends where the voice pauses or a new clause begins`() {
        assertThat(
            lines(
                cue(0.0, 6.0, "und dann haben wir gesagt wir fahren jetzt einfach los weil das wetter so schön war"),
                cue(6.6, 12.0, "aber dann kam der regen und wir standen da ohne schirm und ohne jacke"),
            ),
        ).containsExactly(
            "und dann haben wir gesagt wir fahren jetzt einfach los", "weil das wetter so schön war",
            "aber dann kam der regen und wir standen da ohne schirm und ohne jacke",
        )
    }

    @Test
    fun `Chinese and Japanese, which have no spaces, still break after a sentence or a clause`() {
        assertThat(lines(cue(0.0, 8.0, "吾輩は猫である。名前はまだ無い。どこで生れたかとんと見当がつかぬ。"), cue(8.0, 20.0, "何でも薄暗いじめじめした所でニャーニャー泣いていた事だけは記憶している。")))
            .containsExactly("吾輩は猫である。名前はまだ無い。どこで生れたかとんと見当がつかぬ。", "何でも薄暗いじめじめした所でニャーニャー泣いていた事だけは記憶している。")
        assertThat(lines(cue(0.0, 9.0, "大家好，欢迎收听今天的节目。我们今天要聊的是人工智能对我们日常生活的影响，还有它会怎么改变我们的工作方式。")))
            .containsExactly("大家好，欢迎收听今天的节目。", "我们今天要聊的是人工智能对我们日常生活的影响，", "还有它会怎么改变我们的工作方式。")
    }

    @Test
    fun `spaces between Chinese and Japanese letters go, unless they are the only pauses`() {
        // The way speech recognition writes them, with marks that stand on their own or begin a cue.
        assertThat(lines(cue(0.0, 3.0, "こ ん に ち は 。2026 年 の"), cue(3.0, 6.0, "番 組 で す 。 は い"), cue(6.0, 8.0, "、 始 め ま す 。")))
            .containsExactly("こんにちは。2026 年の番組です。はい、始めます。")
        assertThat(lines(cue(0.0, 6.0, "有時候我睡不著 所以我起來看書 一直看到天亮"))).containsExactly("有時候我睡不著 所以我起來看書 一直看到天亮")
        assertThat(lines(cue(0.0, 6.0, "안녕하세요. 오늘의 이야기를 시작합니다."))).containsExactly("안녕하세요. 오늘의 이야기를 시작합니다.")
    }

    @Test
    fun `dots and dashes read as they are typeset`() {
        assertThat(lines(cue(0.0, 5.0, "Ich weiß nicht... vielleicht.... ja.. doch…"), cue(5.0, 8.0, "...und dann – na ja - egal -- ist es vorbei.")))
            .containsExactly("Ich weiß nicht… vielleicht… ja… doch…", "…und dann\u00A0– na ja\u00A0– egal\u00A0– ist es vorbei.")
    }

    @Test
    fun `no word is lost or moved, and no line is too long or begins before the one above it`() {
        val words = listOf("ja", "und", "Mira", "Haus,", "gegangen.", "vielleicht", "3.", "Oktober", "Donaudampfschifffahrt", "weil", "–", "so?", "z.", "B.", "a".repeat(90), "a".repeat(72) + ".", "ございます", "。2026", "，")
        repeat(200) { seed ->
            val random = Random(seed)
            var at = 0.0
            val cues = List(random.nextInt(1, 40)) {
                at += random.nextDouble(-0.5, 6.0).coerceAtLeast(0.0)
                val said = List(random.nextInt(1, 14)) { words.random(random) }.joinToString(" ")
                cue(at, if (random.nextInt(4) == 0) null else at + random.nextDouble(0.0, 9.0), said, listOf("1", "2", null).random(random))
            }
            val lyrics = Transcript.of(cues) ?: return@repeat
            fun letters(s: String) = s.filterNot { it.isWhitespace() || it == '–' }
            assertThat(letters(lyrics.lines.joinToString("") { it.text }), "words of $seed").isEqualTo(letters(cues.joinToString("") { it.text }))
            assertThat(lyrics.lines.zipWithNext { a, b -> a.startMs - b.startMs }, "times of $seed").each { it.isLessThanOrEqualTo(0L) }
            // Three rows of 24 letters, and the two spaces the rows end at.
            assertThat(lyrics.lines.map { it.text.length }, "rows of $seed").each { it.isLessThanOrEqualTo(3 * 24 + 2) }
        }
    }
}
