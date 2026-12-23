package io.github.hazymorning.klangbild.domain

import io.github.hazymorning.klangbild.art.SyntheticCover

/**
 * Invented releases for the picture tests. They cover the hard cases: classical
 * work titles, many performers, Japanese and Arabic script, emoji, radio without a cover, a
 * missing album, almost black and almost white covers. Covers are painted by
 * [io.github.hazymorning.klangbild.art.SyntheticCovers]; no real artwork lives in the repo.
 */
object Catalog {
    /** Artwork URLs with this prefix name a [SyntheticCover], which the tests' artwork loader paints. */
    const val SCHEME = "test://cover/"

    /** The artwork URL that names [c]. */
    fun cover(c: SyntheticCover): String = SCHEME + c.name

    /** The test cover [url] names, or null for a URL that names none. */
    fun coverOf(url: String?): SyntheticCover? = SyntheticCover.entries.firstOrNull { cover(it) == url }

    /** An audiobook with chapters (named and numbered), read at its own pace or faster. */
    val book = TrackInfo(
        title = "Der Process",
        artists = listOf("Franz Kafka"),
        durationMs = 9_000_000L,
        artworkUrl = cover(SyntheticCover.MIST),
        kind = MediaKind.AUDIOBOOK,
        chapters = Chapters.of(
            listOf(
                Chapters.Raw(1, "Verhaftung", 0.0, null),
                Chapters.Raw(2, "Gespräch mit Frau Grubach – dann Fräulein Bürstner", 1_830.0, null),
                Chapters.Raw(3, "003", 3_710.0, null),
                Chapters.Raw(4, "004", 5_400.0, null),
            ),
            9_000_000L,
        ),
    )

    /** A podcast episode without chapters, and the next one. */
    val episode = TrackInfo(
        title = "Folge 112: Wie Wolken entstehen und warum sie nicht herunterfallen",
        artists = listOf("Zeit für Wissen"),
        durationMs = 2_875_000L,
        artworkUrl = cover(SyntheticCover.SALT_WATER),
        kind = MediaKind.PODCAST,
    )
    val nextEpisode = TrackInfo("Folge 113: Der Mond", listOf("Zeit für Wissen"), kind = MediaKind.PODCAST)

    /** An episode in English, for the English stills. */
    val skyEpisode = TrackInfo(
        title = "Why clouds stay up",
        artists = listOf("Small Questions"),
        durationMs = 2_412_000L,
        artworkUrl = cover(SyntheticCover.SALT_WATER),
        kind = MediaKind.PODCAST,
    )

    /** What [episode]'s publisher says about it, as podcasts do: a few sentences, then times and links. */
    const val EPISODE_NOTES = "<p>Eine Wolke wiegt so viel wie hundert Elefanten, und trotzdem fällt sie uns nicht auf den Kopf. " +
        "Die Meteorologin Ida Holm erzählt, woraus Wolken bestehen, warum manche weiß und andere grau sind und weshalb es aus den meisten nie regnet.</p>" +
        "<p>Außerdem gibt es ein Experiment für die Küche: Mit einem Marmeladenglas, heißem Wasser und ein paar Eiswürfeln entsteht eine Wolke zum Anfassen.</p>" +
        "<p>00:00 Begrüßung<br>02:10 Woraus Wolken bestehen<br>31:45 Das Experiment</p>" +
        "<p>Mehr dazu: <a href=\"https://example.org/112\">example.org/112</a></p>"

    /** The same for [skyEpisode]. */
    const val SKY_NOTES = "<p>A cloud weighs as much as a hundred elephants, and still it doesn't fall on our heads. " +
        "Meteorologist Ida Holm explains what clouds are made of, why some are white and others gray, and why most of them never bring rain.</p>" +
        "<p>Find us at <a href=\"https://example.org\">example.org</a></p>"

    /** What [book]'s publisher says about it. */
    const val BOOK_BLURB = "Josef K. wird am Morgen seines dreißigsten Geburtstags verhaftet, und niemand sagt ihm, warum. Er darf weiter zur Arbeit gehen, " +
        "doch ein Gericht, das auf Dachböden tagt, lässt ihn nicht mehr los. Je mehr er über seinen Prozess erfahren will, desto tiefer gerät er hinein."

    /** A minute of [episode]'s transcript as publishers cut them, every few seconds and in the middle of sentences: two people talk. */
    val episodeCues = listOf(
        Cue(1_141_000, 1_143_900, "Jetzt mal ganz naiv gefragt: Wie schwer", "Lena"),
        Cue(1_143_900, 1_145_800, "ist so eine Wolke eigentlich?", "Lena"),
        Cue(1_146_300, 1_149_100, "Eine kleine Schönwetterwolke wiegt", "Ida Holm"),
        Cue(1_149_100, 1_152_000, "ungefähr fünfhundert Tonnen. Das ist so", "Ida Holm"),
        Cue(1_152_000, 1_154_100, "viel wie hundert Elefanten.", "Ida Holm"),
        Cue(1_154_600, 1_157_700, "Und warum fällt die dann nicht einfach runter?", "Lena"),
        Cue(1_158_200, 1_161_000, "Sie fällt ja, nur sehr langsam. Die", "Ida Holm"),
        Cue(1_161_000, 1_163_800, "Tröpfchen sind so winzig, dass sie in", "Ida Holm"),
        Cue(1_163_800, 1_167_000, "einer Sekunde nur einen Zentimeter sinken. Und", "Ida Holm"),
        Cue(1_167_000, 1_169_700, "von unten kommt warme Luft, die sie", "Ida Holm"),
        Cue(1_169_700, 1_171_600, "immer wieder nach oben trägt.", "Ida Holm"),
        Cue(1_172_100, 1_175_300, "Also schwebt sie gar nicht, sie wird gehalten.", "Lena"),
        Cue(1_175_800, 1_178_600, "Genau. Und sobald die Luft nicht mehr", "Ida Holm"),
        Cue(1_178_600, 1_181_000, "aufsteigt, löst sich die Wolke auf.", "Ida Holm"),
        Cue(1_181_500, 1_184_600, "Das heißt, jede Wolke, die ich sehe, zeigt mir", "Lena"),
        Cue(1_184_600, 1_186_900, "eigentlich, wo gerade Luft aufsteigt?", "Lena"),
        Cue(1_187_400, 1_190_300, "Richtig. Segelflieger suchen sich genau", "Ida Holm"),
        Cue(1_190_300, 1_191_700, "diese Wolken aus.", "Ida Holm"),
    )

    /** The same in [skyEpisode]. */
    val skyCues = listOf(
        Cue(1_141_000, 1_143_700, "Let me ask the simple question: how much", "Lena"),
        Cue(1_143_700, 1_145_400, "does a cloud actually weigh?", "Lena"),
        Cue(1_145_900, 1_148_600, "A small one on a sunny day weighs about", "Ida Holm"),
        Cue(1_148_600, 1_151_500, "five hundred tons. That's as much as a", "Ida Holm"),
        Cue(1_151_500, 1_152_900, "hundred elephants.", "Ida Holm"),
        Cue(1_153_400, 1_156_200, "So why doesn't it just come down?", "Lena"),
        Cue(1_156_700, 1_159_500, "It does, only very slowly. The droplets", "Ida Holm"),
        Cue(1_159_500, 1_162_600, "are so small that they sink about half an inch", "Ida Holm"),
        Cue(1_162_600, 1_165_300, "in a second. And warm air from below", "Ida Holm"),
        Cue(1_165_300, 1_167_600, "keeps lifting them back up.", "Ida Holm"),
        Cue(1_168_100, 1_171_000, "So it isn't floating, it's being held.", "Lena"),
        Cue(1_171_500, 1_174_200, "Exactly. And once the air stops rising,", "Ida Holm"),
        Cue(1_174_200, 1_175_900, "the cloud disappears.", "Ida Holm"),
        Cue(1_176_400, 1_179_600, "Which means every cloud I see shows me where", "Lena"),
        Cue(1_179_600, 1_181_200, "air is rising right now?", "Lena"),
        Cue(1_181_700, 1_184_300, "Right. Glider pilots look for exactly", "Ida Holm"),
        Cue(1_184_300, 1_185_400, "those clouds.", "Ida Holm"),
    )

    /**
     * Invented lyrics for the stills, as Music Assistant gives them (LRC). "Neonlicht über der
     * A40" has a break after its first verse (an empty line) and a long line that takes two rows.
     */
    val neonLyrics = """
        [00:14.20]Die Stadt schläft unter Glas
        [00:18.60]und ich fahre ohne Ziel
        [00:23.10]Die Ampeln zählen leise mit
        [00:27.40]wie oft ich an dich denk
        [00:31.90]
        [00:41.80]Neonlicht über der A40
        [00:46.30]malt deinen Namen auf den Asphalt
        [00:50.90]Ich halte an, wo keiner hält
        [00:55.20]und warte, bis es hell wird
        [01:00.10]Das Radio spielt nur noch Rauschen
        [01:04.60]und irgendwo in diesem Rauschen bist du
        [01:10.00]Neonlicht über der A40
        [01:14.50]so hell, so weit, so spät
        [01:19.20]Ich zähl die Lichter bis zur Ausfahrt
        [01:23.80]und fang von vorne an
        [01:28.30]Wir waren schneller als die Nacht
        [01:32.90]Jetzt bin ich langsamer als der Regen
        [01:37.40]Die Scheibenwischer schlagen Takt
        [01:41.90]zu einem Lied, das keiner kennt
        [01:46.50]
        [02:05.00]Neonlicht über der A40
        [02:09.50]malt deinen Namen auf den Asphalt
        [02:14.10]Ich halte an, wo keiner hält
        [02:18.60]und warte, bis es hell wird
        [02:23.00]
    """.trimIndent()

    /** Lyrics for "Salzwasser", for a change from one track's lyrics to another's. */
    val saltLyrics = """
        [00:02.00]Das Meer nimmt alles mit
        [00:06.50]was wir am Ufer liegen ließen
        [00:11.00]Salzwasser auf der Haut
        [00:15.50]und keiner, der uns sucht
        [00:20.00]Wir treiben, bis es dunkel wird
    """.trimIndent()

    /** English lyrics for the English stills (an invented track to the same cover). */
    val nightLyrics = """
        [00:12.00]The city sleeps beneath the glass
        [00:16.40]and I drive without a plan
        [00:20.90]The traffic lights are counting quietly
        [00:25.30]how often I still think of you
        [00:29.80]
        [00:40.00]Neon light across the highway
        [00:44.50]paints your name onto the road
        [00:49.00]I stop where no one ever stops
        [00:53.40]and wait until the morning comes
        [00:58.00]The radio plays only static
        [01:02.50]and somewhere in that static there is you
        [01:07.00]Neon light across the highway
        [01:11.40]so bright, so wide, so late
        [01:16.00]I count the lights until the exit
        [01:20.50]and then I start again
        [01:25.00]We were faster than the night
        [01:29.40]Now I am slower than the rain
        [01:34.00]
    """.trimIndent()

    /** Japanese lyrics, for the smaller size of their script. */
    val nightJapaneseLyrics = """
        [00:10.00]夜の街を走る
        [00:14.00]光が消えるまで
        [00:18.00]君の声が聞こえる
        [00:22.00]遠い空の向こうから
        [00:26.00]夜の街を走る
    """.trimIndent()

    /** Arabic lyrics, right to left. */
    val arabicLyrics = """
        [00:10.00]الليل طويل
        [00:14.00]وأنا أنتظر حتى الصباح
        [00:18.00]القمر فوق المدينة
        [00:22.00]والشوارع نائمة
    """.trimIndent()

    /** Long lines: a smaller size, so that each still takes no more than its rows. */
    val longLyrics = """
        [00:10.00]Wir haben die ganze Nacht auf dem Dach gesessen und den Zügen nachgesehen
        [00:16.00]bis die letzte Bahn vorbei war und die Stadt ganz leise wurde
        [00:22.00]Du hast gesagt, dass alles irgendwann vorbeigeht, und ich habe dir geglaubt
        [00:28.00]Und dann kam der Morgen
    """.trimIndent()

    /** For the queue's list, in English: a track of an album, the album's next tracks, then the next album. */
    val desert = TrackInfo("Desert Song", listOf("Amal Haddad"), "Cairo Nights", 2016, 289_000, artworkUrl = cover(SyntheticCover.TERRACOTTA), queueItemId = "3")
    val cairoNights = listOf(
        TrackInfo("Old Town Rain", listOf("Amal Haddad"), "Cairo Nights", 2016, 252_000, artworkUrl = cover(SyntheticCover.TERRACOTTA), queueItemId = "4"),
        TrackInfo("Saffron", listOf("Amal Haddad"), "Cairo Nights", 2016, 238_000, artworkUrl = cover(SyntheticCover.TERRACOTTA), queueItemId = "5"),
        TrackInfo("Night Ferry", listOf("Amal Haddad"), "Cairo Nights", 2016, 303_000, artworkUrl = cover(SyntheticCover.TERRACOTTA), queueItemId = "6"),
    )
    val northernHours = listOf(
        TrackInfo("Polar Night", listOf("Ida Holm"), "Northern Hours", 2021, 312_000, artworkUrl = cover(SyntheticCover.NOCTURNE), queueItemId = "7"),
        TrackInfo("Snowfield", listOf("Ida Holm"), "Northern Hours", 2021, 280_000, artworkUrl = cover(SyntheticCover.NOCTURNE), queueItemId = "8"),
        TrackInfo("Aurora Street", listOf("Ida Holm"), "Northern Hours", 2021, 231_000, artworkUrl = cover(SyntheticCover.NOCTURNE), queueItemId = "9"),
    )

    val tracks: List<TrackInfo> = listOf(
        TrackInfo(
            "Neonlicht über der A40", listOf("Lumen Drive"), "Nachtfahrt", 2024, 251_000,
            artworkUrl = cover(SyntheticCover.NIGHT_DRIVE),
        ),
        TrackInfo(
            "Suite bergamasque, L. 75: III. Clair de lune", listOf("Clara Wendt"),
            "Debussy: Préludes & Suite bergamasque", 2019, 302_000,
            artworkUrl = cover(SyntheticCover.MIST),
        ),
        TrackInfo(
            "Kreis, Quadrat, Linie", listOf("Ensemble Dessau"), "Formen im Raum", 1998, 312_000,
            artworkUrl = cover(SyntheticCover.BAUHAUS),
        ),
        TrackInfo(
            "夜に駆ける", listOf("月島ミナ"), "夜光", 2021, 261_000,
            artworkUrl = cover(SyntheticCover.NOCTURNE),
        ),
        TrackInfo(
            "Klaviersonate Nr. 11 A-Dur, KV 331: III. Alla Turca", listOf("Wolfgang Amadeus Mozart"),
            source = "Radio Morgenlicht",
        ),
        TrackInfo(
            "أنت عمري", listOf("فرقة النيل"), "ليالي القاهرة", 2016, 289_000,
            artworkUrl = cover(SyntheticCover.TERRACOTTA),
        ),
        TrackInfo(
            "Salzwasser (feat. Ida Holm) - Radio Edit", listOf("Nordlicht Kollektiv"), "Gezeiten", 2023, 214_000,
            artworkUrl = cover(SyntheticCover.SALT_WATER),
        ),
        TrackInfo(
            "Symphonie Nr. 9 d-Moll, op. 125: IV. Presto – Allegro assai – Allegro assai vivace (alla marcia) – Andante maestoso",
            listOf(
                "Kammerphilharmonie an der Spree", "Johanna Reiter", "Mira Lindqvist",
                "Tomasz Wierzbicki", "Anselm Krüger", "Chor der Stadtkirche",
            ),
            "Beethoven: Die Sinfonien", 2020, 1_451_000,
            artworkUrl = cover(SyntheticCover.CHAMBER_MUSIC),
        ),
        TrackInfo(
            "🌙 Mondlicht-Tape ✨", listOf("lofi stube"), "Nachtschicht", 2022, 167_000,
            artworkUrl = cover(SyntheticCover.PASTEL),
        ),
        TrackInfo(
            "Unter Moos", listOf("Waldhaus"), album = null, year = null, durationMs = 213_000,
            artworkUrl = cover(SyntheticCover.MOSS),
        ),
        TrackInfo(
            "Konfetti im Kopf", listOf("Die Bunten", "Kalle Sommer"), "Sommerfest", 2025, 185_000,
            artworkUrl = cover(SyntheticCover.CONFETTI),
        ),
        TrackInfo(
            "Weißes Rauschen", listOf("Hanna Stein"), "Leerraum", 2017, 400_000,
            artworkUrl = cover(SyntheticCover.WHITE_SPACE),
        ),
    )
}
