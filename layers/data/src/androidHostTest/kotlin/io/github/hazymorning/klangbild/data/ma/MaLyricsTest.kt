package io.github.hazymorning.klangbild.data.ma

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.hasSize
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isGreaterThanOrEqualTo
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import assertk.assertions.isTrue
import io.github.hazymorning.klangbild.data.httpClient
import io.github.hazymorning.klangbild.domain.MediaKind
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test

/**
 * The words of the songs and episodes on stage and up next, against a stand-in Music Assistant:
 * what is asked, in which order, how often, and what is kept or dropped.
 */
class MaLyricsTest {
    private val asked = CopyOnWriteArrayList<String>()

    /** How Music Assistant answers for a song (by its URI) or an episode (by its ID); by default it knows no words. */
    private val answers = ConcurrentHashMap<String, () -> MockResponse>()

    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = Json.parseToJsonElement(request.body!!.utf8()).jsonObject
                val args = body["args"]!!.jsonObject
                val of = when (val command = body["command"]!!.jsonPrimitive.content) {
                    "metadata/get_track_lyrics" -> args["track"]!!.jsonObject["uri"]!!.jsonPrimitive.content
                    "music/podcasts/podcast_episode_transcript" -> {
                        assertThat(args["provider_instance_id_or_domain"]!!.jsonPrimitive.content).isEqualTo("feeds--1")
                        args["item_id"]!!.jsonPrimitive.content
                    }
                    else -> error(command)
                }
                asked += of
                return answers[of]?.invoke() ?: MockResponse.Builder().body("[null,null]").build()
            }
        }
        start()
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val base = server.url("/").toString().trimEnd('/')
    private var clock = 1_000_000L
    private val changes = AtomicInteger()
    private val lyrics = lyrics(MaClient(httpClient(OkHttp.create()), base, "ma-token", now = { clock }))

    private fun lyrics(client: MaClient) = MaLyrics(client, scope, now = { clock }) { changes.incrementAndGet() }

    @AfterTest
    fun stop() {
        scope.cancel()
        server.close()
    }

    private val lrc = "[00:05.00]Erste Zeile\n[00:09.00]Zweite Zeile"

    /** A queue item's song, as Music Assistant gives it: its URI, and the words it brings, if any. */
    private fun song(n: Int, lyrics: String? = null, lrc: String? = null): QueueItem {
        val item = Json.parseToJsonElement(
            """{"media_type":"track","name":"Lied $n","uri":"library://track/$n","provider":"library","item_id":"$n",
                "metadata":{"lyrics":${quoted(lyrics)},"lrc_lyrics":${quoted(lrc)}}}""",
        ).jsonObject
        return QueueItem("library://track/$n", MediaKind.MUSIC, item)
    }

    /** A queue item's episode: [metadata] tells whether it has a transcript, as far as Music Assistant can say. */
    private fun episode(n: Int, metadata: String = """{"has_transcript":true}"""): QueueItem {
        val item = Json.parseToJsonElement(
            """{"media_type":"podcast_episode","name":"Folge $n","item_id":"e$n","provider":"feeds--1","metadata":$metadata}""",
        ).jsonObject
        return QueueItem("feeds--1://podcast_episode/e$n", MediaKind.PODCAST, item)
    }

    /** Music Assistant's answer for a transcript: its text, and the same with the times it is spoken. */
    private fun transcript(text: String) =
        MockResponse.Builder().body("""["$text",[{"start":1.5,"end":4.0,"text":"$text","speaker":"Mira"}]]""").build()

    /** Music Assistant's answer: the plain words and the synced ones. */
    private fun answer(lyrics: String?, lrc: String?) = MockResponse.Builder().body("[${quoted(lyrics)},${quoted(lrc)}]").build()

    private fun quoted(s: String?) = s?.let { JsonPrimitive(it).toString() } ?: "null"

    private suspend fun until(what: () -> Boolean) = withTimeout(5_000) { while (!what()) delay(10) }

    @Test
    fun `a song that brings its words needs no call`() = runBlocking {
        lyrics.want(listOf(song(1, lrc = lrc), song(2, lyrics = "Nur Worte\nohne Zeiten")))
        assertThat(lyrics.known("library://track/1")!!.lyrics!!.lines).hasSize(2)
        // Plain words are no synced words.
        assertThat(lyrics.known("library://track/2")!!.lyrics).isNull()
        delay(100)
        assertThat(asked).isEmpty()
    }

    @Test
    fun `the song that plays is asked about first, then the one up next, one at a time`() = runBlocking {
        val hold = CountDownLatch(1)
        answers["library://track/1"] = { hold.await(5, TimeUnit.SECONDS); answer(null, lrc) }
        answers["library://track/2"] = { answer(lrc, null) }
        lyrics.want(listOf(song(1), song(2)))
        until { asked.size == 1 }
        delay(100)
        assertThat(asked).containsExactlyInAnyOrder("library://track/1")
        hold.countDown()
        until { lyrics.known("library://track/2") != null }
        assertThat(asked).containsExactly("library://track/1", "library://track/2")
        assertThat(lyrics.known("library://track/1")!!.lyrics!!.lines.map { it.text }).containsExactly("Erste Zeile", "Zweite Zeile")
        // Earlier versions may send the synced words in the plain field.
        assertThat(lyrics.known("library://track/2")!!.lyrics).isNotNull()
        // Kept by the song's URI: asked once.
        lyrics.want(listOf(song(2), song(1)))
        delay(100)
        assertThat(asked).hasSize(2)
    }

    @Test
    fun `a call for a song that neither plays nor comes next is canceled, and its answer dropped`() = runBlocking {
        val hold = CountDownLatch(1)
        answers["library://track/1"] = { hold.await(5, TimeUnit.SECONDS); answer(null, lrc) }
        answers["library://track/3"] = { answer(null, lrc) }
        lyrics.want(listOf(song(1), song(2)))
        until { asked.size == 1 }
        // Skipped to something else: its song is asked about at once.
        lyrics.want(listOf(song(3), song(4)))
        until { lyrics.known("library://track/3") != null }
        hold.countDown()
        until { asked.size >= 3 }
        delay(100)
        assertThat(asked.take(3)).containsExactly("library://track/1", "library://track/3", "library://track/4")
        assertThat(lyrics.known("library://track/1")).isNull()
    }

    @Test
    fun `an answer may take longer than any other call`() = runBlocking {
        // Longer than any other command may take, and than the client waits for the next bytes.
        val http = httpClient(OkHttp.create { config { readTimeout(200, TimeUnit.MILLISECONDS) } })
        val patient = lyrics(MaClient(http, base, "ma-token", callTimeoutMs = 200, lyricsTimeoutMs = 3_000))
        answers["library://track/1"] = { MockResponse.Builder().headersDelay(600, TimeUnit.MILLISECONDS).body("[null,${quoted(lrc)}]").build() }
        patient.want(listOf(song(1)))
        until { patient.known("library://track/1") != null }
        assertThat(patient.known("library://track/1")!!.lyrics).isNotNull()
        assertThat(changes.get()).isGreaterThanOrEqualTo(1)
    }

    @Test
    fun `a version without the call is asked once, and songs without words of their own have none`() = runBlocking {
        answers["library://track/1"] = { MockResponse.Builder().code(400).body("Invalid Command: metadata/get_track_lyrics").build() }
        lyrics.want(listOf(song(1), song(2)))
        until { lyrics.known("library://track/2") != null }
        assertThat(lyrics.known("library://track/1")!!.lyrics).isNull()
        assertThat(lyrics.known("library://track/2")!!.lyrics).isNull()
        lyrics.want(listOf(song(3, lrc = lrc), song(4)))
        delay(100)
        assertThat(asked).containsExactlyInAnyOrder("library://track/1")
        assertThat(lyrics.known("library://track/3")!!.lyrics).isNotNull()
        assertThat(lyrics.known("library://track/4")!!.lyrics).isNull()
    }

    @Test
    fun `a failed call counts as none, and is made again only after a while`() = runBlocking {
        answers["library://track/1"] = { MockResponse.Builder().code(500).build() }
        lyrics.want(listOf(song(1)))
        until { lyrics.known("library://track/1") != null }
        assertThat(lyrics.known("library://track/1")!!.lyrics).isNull()
        lyrics.want(listOf(song(1)))
        delay(100)
        assertThat(asked).hasSize(1)
        clock += MaLyrics.RETRY_MS
        answers["library://track/1"] = { answer(null, lrc) }
        lyrics.want(listOf(song(1)))
        until { lyrics.known("library://track/1")?.lyrics != null }
        assertThat(asked).hasSize(2)
    }

    @Test
    fun `an episode's transcript is asked for unless the episode says it has none`() = runBlocking<Unit> {
        answers["e1"] = { transcript("Guten Abend zusammen.") }
        val book = QueueItem("library://audiobook/1", MediaKind.AUDIOBOOK, JsonObject(emptyMap()))
        lyrics.want(listOf(episode(1), episode(2, """{"has_transcript":false}"""), book))
        assertThat(lyrics.known("feeds--1://podcast_episode/e2")!!.lyrics).isNull()
        assertThat(lyrics.known(book.uri)!!.lyrics).isNull()
        until { lyrics.known("feeds--1://podcast_episode/e1") != null }
        val line = lyrics.known("feeds--1://podcast_episode/e1")!!.lyrics!!.lines.first()
        assertThat(line.text).isEqualTo("Guten Abend zusammen.")
        assertThat(line.startMs).isEqualTo(1_500L)
        // A provider that can't tell leaves it open, so it's asked, and there may be none.
        lyrics.want(listOf(episode(3, """{"has_transcript":null}""")))
        until { lyrics.known("feeds--1://podcast_episode/e3") != null }
        assertThat(lyrics.known("feeds--1://podcast_episode/e3")!!.lyrics).isNull()
        assertThat(lyrics.known("feeds--1://podcast_episode/e3")!!.tooOld).isFalse()
        assertThat(asked).containsExactly("e1", "e3")
    }

    @Test
    fun `a transcript Music Assistant could not get is asked for again after a while`() = runBlocking<Unit> {
        // The episode has one, but its host didn't answer: "[null,null]".
        lyrics.want(listOf(episode(1)))
        until { lyrics.known("feeds--1://podcast_episode/e1") != null }
        assertThat(lyrics.known("feeds--1://podcast_episode/e1")!!.lyrics).isNull()
        answers["e1"] = { transcript("Guten Abend zusammen.") }
        clock += MaLyrics.RETRY_MS
        lyrics.want(listOf(episode(1)))
        until { lyrics.known("feeds--1://podcast_episode/e1")?.lyrics != null }
        // One without times stays without them.
        answers["e2"] = { MockResponse.Builder().body("""["Guten Abend zusammen.",null]""").build() }
        lyrics.want(listOf(episode(2)))
        until { lyrics.known("feeds--1://podcast_episode/e2") != null }
        clock += MaLyrics.RETRY_MS
        lyrics.want(listOf(episode(2)))
        delay(100)
        assertThat(asked).containsExactly("e1", "e1", "e2")
    }

    @Test
    fun `a transcript is kept only while its episode plays or comes next`() = runBlocking<Unit> {
        answers["e1"] = { transcript("Guten Abend zusammen.") }
        lyrics.want(listOf(song(1, lrc = lrc), episode(1)))
        until { lyrics.known("feeds--1://podcast_episode/e1") != null }
        lyrics.want(listOf(episode(1), song(2, lrc = lrc)))
        assertThat(lyrics.known("feeds--1://podcast_episode/e1")).isNotNull()
        lyrics.want(listOf(song(2, lrc = lrc), song(3, lrc = lrc)))
        assertThat(lyrics.known("feeds--1://podcast_episode/e1")).isNull()
        // A song's words are short and stay.
        assertThat(lyrics.known("library://track/1")).isNotNull()
    }

    @Test
    fun `a version without transcripts says so until it is updated`() = runBlocking {
        val uri = "feeds--1://podcast_episode/e1"
        answers["e1"] = { MockResponse.Builder().code(400).body("Invalid Command: music/podcasts/podcast_episode_transcript").build() }
        lyrics.want(listOf(episode(1)))
        until { lyrics.known(uri) != null }
        assertThat(lyrics.known(uri)!!.tooOld).isTrue()
        // The same episode still plays when Music Assistant is back.
        answers["e1"] = { transcript("Guten Morgen.") }
        clock += MaClient.UNKNOWN_MS
        lyrics.want(listOf(episode(1)))
        until { lyrics.known(uri)?.lyrics != null }
        assertThat(lyrics.known(uri)!!.tooOld).isFalse()
    }
}
