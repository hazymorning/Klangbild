package io.github.hazymorning.klangbild.data.ma

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.hasSize
import assertk.assertions.isEqualTo
import assertk.assertions.isNotNull
import assertk.assertions.isNull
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
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test

/**
 * What Music Assistant can tell about the songs, episodes and books on stage and up next,
 * against a stand-in Music Assistant: what is asked, how often, and what is kept.
 */
class MaAboutTest {
    private val asked = CopyOnWriteArrayList<String>()

    /** What Music Assistant keeps about an artist or a book (by its key); by default nothing. */
    private val texts = ConcurrentHashMap<String, String>()

    /** The artists, episodes and books whose call fails (by their keys). */
    private val failing = ConcurrentHashMap.newKeySet<String>()

    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = Json.parseToJsonElement(request.body!!.utf8()).jsonObject
                assertThat(body["command"]!!.jsonPrimitive.content).isEqualTo("music/item")
                val args = body["args"]!!.jsonObject
                val key = listOf("provider_instance_id_or_domain", "media_type", "item_id").joinToString("/") { args[it]!!.jsonPrimitive.content }
                asked += key
                if (key in failing) return MockResponse.Builder().code(500).body("{}").build()
                val description = texts[key]?.let { JsonPrimitive(it).toString() } ?: "null"
                return MockResponse.Builder().body("""{"item_id":"${key.substringAfterLast('/')}","metadata":{"description":$description}}""").build()
            }
        }
        start()
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val base = server.url("/").toString().trimEnd('/')
    private var clock = 1_000_000L
    private val changes = AtomicInteger()
    private val about = MaAbout(MaClient(httpClient(OkHttp.create()), base, "ma-token"), scope, now = { clock }) { changes.incrementAndGet() }

    @AfterTest
    fun stop() {
        scope.cancel()
        server.close()
    }

    /** A queue item's song by the artist [artist] of [provider], as Music Assistant gives it. */
    private fun song(n: Int, artist: String, provider: String = "library"): QueueItem {
        val item = Json.parseToJsonElement(
            """{"media_type":"track","name":"Lied $n","uri":"library://track/$n","artists":[{"item_id":"$artist","provider":"$provider","name":"Artist $artist"}]}""",
        ).jsonObject
        return QueueItem("library://track/$n", MediaKind.MUSIC, item)
    }

    /** A queue item's book, with its [description] as far as Music Assistant put it there. */
    private fun book(n: Int, description: String? = null): QueueItem {
        val text = description?.let { JsonPrimitive(it).toString() } ?: "null"
        val item = Json.parseToJsonElement(
            """{"media_type":"audiobook","name":"Buch $n","uri":"library://audiobook/$n","item_id":"$n","provider":"library","metadata":{"description":$text}}""",
        ).jsonObject
        return QueueItem("library://audiobook/$n", MediaKind.AUDIOBOOK, item)
    }

    private suspend fun until(what: () -> Boolean) = withTimeout(5_000) { while (!what()) delay(10) }

    @Test
    fun `the artist of the song that plays is asked about first, and each artist once`() = runBlocking<Unit> {
        texts["library/artist/7"] = "Lumen Drive is a German synthwave duo. It was formed in 2016."
        texts["spotify/artist/x"] = "Theo Lind is a Swedish pianist."
        // The album's next song is by the same artist: asked once.
        about.want(listOf(song(1, "7"), song(2, "7")))
        until { about.known(song(1, "7")) != null }
        assertThat(about.known(song(1, "7"))!!.about!!.paragraphs.single()).containsExactly("Lumen Drive is a German synthwave duo.", "It was formed in 2016.")
        about.want(listOf(song(2, "7"), song(3, "x", provider = "spotify")))
        until { about.known(song(3, "x", provider = "spotify")) != null }
        assertThat(asked).containsExactly("library/artist/7", "spotify/artist/x")
        assertThat(changes.get()).isEqualTo(2)
    }

    @Test
    fun `a song without an artist asks nothing`() = runBlocking<Unit> {
        val item = Json.parseToJsonElement("""{"media_type":"track","name":"Lied","uri":"library://track/9"}""").jsonObject
        val song = QueueItem("library://track/9", MediaKind.MUSIC, item)
        about.want(listOf(song))
        delay(100)
        assertThat(asked).hasSize(0)
        assertThat(about.known(song)).isNull()
    }

    @Test
    fun `an artist without a text is asked again a while later, a few times, as Music Assistant may still look`() = runBlocking<Unit> {
        about.want(listOf(song(1, "7")))
        until { about.known(song(1, "7")) != null }
        assertThat(about.known(song(1, "7"))!!.about).isNull()
        // Too soon: not again.
        about.want(listOf(song(1, "7")))
        delay(100)
        assertThat(asked).hasSize(1)
        // Later Music Assistant has found it.
        texts["library/artist/7"] = "Lumen Drive is a German synthwave duo."
        clock += MaAbout.AGAIN_MS
        about.want(listOf(song(1, "7")))
        until { about.known(song(1, "7"))?.about != null }
        assertThat(asked).hasSize(2)
        // Once known, never again.
        clock += 10 * MaAbout.AGAIN_MS
        about.want(listOf(song(1, "7")))
        delay(100)
        assertThat(asked).hasSize(2)
    }

    @Test
    fun `an artist Music Assistant knows nothing about is asked no more than a few times`() = runBlocking<Unit> {
        repeat(MaAbout.ASKS + 2) {
            about.want(listOf(song(1, "7")))
            // Its answer kept, not only its call made.
            until { about.known(song(1, "7"))?.asks == minOf(it + 1, MaAbout.ASKS) }
            clock += MaAbout.AGAIN_MS
        }
        delay(100)
        assertThat(asked).hasSize(MaAbout.ASKS)
    }

    @Test
    fun `a failed call is made again much later, and what was known meanwhile stays`() = runBlocking<Unit> {
        failing += "library/artist/7"
        about.want(listOf(song(1, "7")))
        until { about.known(song(1, "7")) != null }
        assertThat(about.known(song(1, "7"))!!.about).isNull()
        clock += MaAbout.AGAIN_MS
        about.want(listOf(song(1, "7")))
        delay(100)
        assertThat(asked).hasSize(1)
        failing.clear()
        texts["library/artist/7"] = "Lumen Drive is a German synthwave duo."
        clock += MaAbout.RETRY_MS
        about.want(listOf(song(1, "7")))
        until { about.known(song(1, "7"))?.about != null }
        assertThat(about.known(song(1, "7"))!!.about).isNotNull()
    }

    @Test
    fun `an episode or a book that brings its description needs no call`() = runBlocking<Unit> {
        val book = book(1, "<p>Als Ida das Haus erbt, findet sie eine Tür, die auf keinem Plan steht.</p>")
        // Nothing but a link: there is nothing to show, and nothing more to ask for.
        val bare = book(2, "https://example.org")
        about.want(listOf(book, bare))
        assertThat(about.known(book)!!.about!!.paragraphs.single()).containsExactly("Als Ida das Haus erbt, findet sie eine Tür, die auf keinem Plan steht.")
        assertThat(about.known(bare)!!.about).isNull()
        delay(100)
        assertThat(asked).hasSize(0)
    }

    @Test
    fun `a book started from a list comes without its description, and Music Assistant is asked once`() = runBlocking<Unit> {
        texts["library/audiobook/1"] = "Als Ida das Haus erbt, findet sie eine Tür, die auf keinem Plan steht."
        about.want(listOf(book(1), book(2)))
        until { about.known(book(2)) != null }
        assertThat(about.known(book(1))!!.about).isNotNull()
        assertThat(about.known(book(2))!!.about).isNull()
        // Unlike for an artist, Music Assistant doesn't look for a text it lacks.
        clock += MaAbout.AGAIN_MS
        about.want(listOf(book(1), book(2)))
        delay(100)
        assertThat(asked).containsExactly("library/audiobook/1", "library/audiobook/2")
    }
}
