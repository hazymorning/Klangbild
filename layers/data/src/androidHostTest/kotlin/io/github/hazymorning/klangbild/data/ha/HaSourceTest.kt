package io.github.hazymorning.klangbild.data.ha

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.containsExactly
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.doesNotContain
import assertk.assertions.doesNotContainKey
import assertk.assertions.endsWith
import assertk.assertions.hasSize
import assertk.assertions.isBetween
import assertk.assertions.isCloseTo
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isGreaterThanOrEqualTo
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import assertk.assertions.isTrue
import io.github.hazymorning.klangbild.data.httpClient
import io.github.hazymorning.klangbild.data.ma.MaClient
import io.github.hazymorning.klangbild.domain.EntityId
import io.github.hazymorning.klangbild.domain.MediaKind
import io.github.hazymorning.klangbild.domain.PlayerStatus
import io.github.hazymorning.klangbild.domain.Progress
import io.github.hazymorning.klangbild.domain.QueuePlace
import io.github.hazymorning.klangbild.domain.QuickAction
import io.github.hazymorning.klangbild.domain.SourceState
import io.github.hazymorning.klangbild.domain.SpeakerLink
import io.github.hazymorning.klangbild.domain.SpeakerStatus
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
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
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * The source against a stand-in Home Assistant (and Music Assistant): what it asks, and how
 * often. Quick skips, players without a queue, jumps, a book's chapters and speed.
 */
class HaSourceTest {
    private lateinit var ha: MockWebServer
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = httpClient(OkHttp.create())
    private val sockets = CopyOnWriteArrayList<WebSocket>()
    private val calls = CopyOnWriteArrayList<JsonObject>()
    private val maCommands = CopyOnWriteArrayList<String>()

    /** The player's attributes as Home Assistant first reports them, and how it answers `get_queue`. */
    private var player = """{"media_title":"Erstes Lied","media_artist":"A","app_id":"music_assistant","mass_player_type":"player"}"""
    private var queueAnswer: (() -> String)? = { """{"media_player.wz":{"queue_id":"q1","current_index":0,"current_item":{"name":"Erstes Lied","media_item":{"media_type":"track","name":"Erstes Lied"}},"next_item":null}}""" }
    private var subscription: String? = null
    private var changes = 0

    /** Home Assistant takes `get_queue` and never answers. */
    private var queueSilent = false

    /** The entity registry as listed for display. */
    private var registry = """[{"ei":"media_player.wz","pl":"music_assistant","di":"d1"}]"""

    /** How many reads of the registry Home Assistant answers with an error before it answers. */
    @Volatile private var registryErrors = 0

    /** This TV's own speaker in Home Assistant: its state and attributes, and the subscriptions that follow entities. */
    private var tvState = "idle"
    private var tv = """{"friendly_name":"Fernseher","supported_features":17413}"""
    private val triggers = CopyOnWriteArrayList<Pair<String, String>>()

    @BeforeTest
    fun setUp() {
        ha = MockWebServer()
        ha.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                return when {
                    path == "/api/websocket" -> MockResponse.Builder().webSocketUpgrade(FakeHa()).build()
                    path == "/api/states/media_player.wz" -> MockResponse.Builder().body(playerState(Json.parseToJsonElement(player).jsonObject)).build()
                    path == "/api/states/media_player.tv" -> MockResponse.Builder().body(tvJson()).build()
                    path == "/api/states/media_player.kitchen" -> MockResponse.Builder().body(
                        """{"entity_id":"media_player.kitchen","state":"playing","attributes":{"friendly_name":"Küche","media_title":"Küchenlied"},
                            "last_changed":"2026-10-10T18:00:00+00:00","last_updated":"2026-10-10T18:00:00+00:00","context":{"id":"k","parent_id":null,"user_id":null}}""",
                    ).build()
                    path == "/api/states/input_boolean.party" -> MockResponse.Builder().body(
                        """{"entity_id":"input_boolean.party","state":"on","attributes":{},"last_changed":"2026-10-10T18:00:00+00:00",
                            "last_updated":"2026-10-10T18:00:00+00:00","context":{"id":"y","parent_id":null,"user_id":null}}""",
                    ).build()
                    path == "/api/states/sensor.outside" -> MockResponse.Builder().body(
                        """{"entity_id":"sensor.outside","state":"12.345","attributes":{"unit_of_measurement":"°C"},"last_changed":"2026-10-10T18:00:00+00:00",
                            "last_updated":"2026-10-10T18:00:00+00:00","context":{"id":"z","parent_id":null,"user_id":null}}""",
                    ).build()
                    else -> MockResponse.Builder().code(404).body("""{"message":"Entity not found."}""").build()
                }
            }
        }
        ha.start()
    }

    @AfterTest
    fun tearDown() {
        scope.cancel()
        ha.close()
    }

    /** What Home Assistant says the player does. */
    private var playerStatus = "playing"

    /** When Home Assistant says the player's state changed (a moment in the past by default). */
    private var stamp: () -> String = { "2026-10-10T18:00:%02d+00:00".format(changes++ % 60) }

    @Synchronized
    private fun playerState(attributes: JsonObject): String {
        val time = stamp()
        return """{"entity_id":"media_player.wz","state":"$playerStatus","attributes":$attributes,
            "last_changed":"$time","last_updated":"$time","context":{"id":"x","parent_id":null,"user_id":null}}"""
    }

    private inner class FakeHa : WebSocketListener() {
        // As Home Assistant does, a close is answered.
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
        }

        override fun onOpen(webSocket: WebSocket, response: Response) {
            sockets += webSocket
            webSocket.send("""{"type":"auth_required","ha_version":"2026.10.0"}""")
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val msg = Json.parseToJsonElement(text).jsonObject
            val id = msg["id"]?.jsonPrimitive?.content
            fun ok(result: String = "null") = webSocket.send("""{"id":$id,"type":"result","success":true,"result":$result}""")
            when (msg["type"]?.jsonPrimitive?.content) {
                "auth" -> webSocket.send("""{"type":"auth_ok","ha_version":"2026.10.0"}""")
                "subscribe_trigger" -> {
                    if (subscription == null) subscription = id
                    triggers += id!! to msg["trigger"]!!.jsonObject["entity_id"].toString()
                    ok()
                }
                "config/entity_registry/get_entries" ->
                    ok("""{"media_player.wz":{"entity_id":"media_player.wz","unique_id":"mass_wz"},"media_player.tv":{"entity_id":"media_player.tv","unique_id":"up1a2b3c4d"}}""")
                "config/entity_registry/list_for_display" -> if (registryErrors > 0) {
                    registryErrors--
                    webSocket.send("""{"id":$id,"type":"result","success":false,"error":{"code":"unknown_error","message":"busy"}}""")
                } else {
                    ok("""{"entity_categories":{},"entities":$registry}""")
                }
                "get_config" -> ok("""{"unit_system":{"temperature":"°C"}}""")
                "unsubscribe_events" -> ok()
                "call_service" -> {
                    calls += msg
                    val target = (msg["target"] as? JsonObject)?.get("entity_id")?.jsonPrimitive?.content
                    // A long automation: Home Assistant answers once its actions are done.
                    if (target == "automation.slow") return
                    if (queueSilent && msg["service"]?.jsonPrimitive?.content == "get_queue") return
                    val answer = when {
                        target == "script.broken" -> null
                        msg["service"]?.jsonPrimitive?.content == "get_queue" -> queueAnswer?.invoke()
                        else -> "null"
                    }
                    if (answer == null) {
                        webSocket.send("""{"id":$id,"type":"result","success":false,"error":{"code":"home_assistant_error","message":"no queue"}}""")
                    } else {
                        ok("""{"context":{"id":"c"},"response":$answer}""")
                    }
                }
                "ping" -> webSocket.send("""{"id":$id,"type":"pong"}""")
            }
        }
    }

    /** Home Assistant reports a new title. */
    private fun play(title: String) = report("media_title" to title)

    /** Home Assistant reports the player with these attributes changed. */
    private fun report(vararg changes: Pair<String, String>) {
        val attributes = JsonObject(Json.parseToJsonElement(player).jsonObject + changes.map { (k, v) -> k to JsonPrimitive(v) })
        sockets.last().send(
            """{"id":$subscription,"type":"event","event":{"variables":{"trigger":{"platform":"state","entity_id":"media_player.wz",
                "from_state":null,"to_state":${playerState(attributes)}}},"context":null}}""",
        )
    }

    private fun queueCalls() = calls.count { it["service"]?.jsonPrimitive?.content == "get_queue" }

    private fun tvJson(): String {
        val time = "2026-10-10T18:01:%02d+00:00".format(changes++ % 60)
        return """{"entity_id":"media_player.tv","state":"$tvState","attributes":$tv,
            "last_changed":"$time","last_updated":"$time","context":{"id":"t","parent_id":null,"user_id":null}}"""
    }

    /** Home Assistant reports this TV's own speaker anew, on the subscription that follows it. */
    private fun reportTv(state: String, title: String?) {
        tvState = state
        tv = if (title == null) {
            """{"friendly_name":"Fernseher","supported_features":17413}"""
        } else {
            """{"friendly_name":"Fernseher","supported_features":17413,"media_title":"$title","media_artist":"B"}"""
        }
        val id = triggers.last { "media_player.tv" in it.second }.first
        sockets.last().send(
            """{"id":$id,"type":"event","event":{"variables":{"trigger":{"platform":"state","entity_id":"media_player.tv",
                "from_state":null,"to_state":${tvJson()}}},"context":null}}""",
        )
    }

    /** A stand-in Music Assistant that names the player around this TV's speaker (`Q2xpZW50SWQ`). */
    private fun speakerServer() = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val command = Json.parseToJsonElement(request.body!!.utf8()).jsonObject["command"]!!.jsonPrimitive.content
                maCommands += command
                return MockResponse.Builder().body(
                    when (command) {
                        "players/all" -> """[{"player_id":"up1a2b3c4d","output_protocols":[{"output_protocol_id":"Q2xpZW50SWQ"}]}]"""
                        "party/player" -> "null"
                        else -> "[]"
                    },
                ).build()
            }
        }
        start()
    }

    /** The queue's timings here: a short wait for a burst of changes to settle, the others as in the app. */
    private val fast = QueueTiming(burstMs = 20L)

    /** A wait long enough that even a busy machine shows a new song before the queue is read again. */
    private val calm = QueueTiming(burstMs = 1_000L)

    private fun source(
        ma: MaClient? = null,
        entity: String = "media_player.wz",
        speaker: kotlinx.coroutines.flow.StateFlow<SpeakerStatus>? = null,
        partyMs: Long = HaSource.PARTY_MS,
        queue: QueueTiming = fast,
    ) = HaSource(
        http,
        scope,
        HaAuth(http, ha.url("/").toString().trimEnd('/'), HaCredentials.LongLived("good")),
        entity,
        ma = ma,
        queueTiming = queue,
        partyMs = partyMs,
        actionAnswerMs = 200L,
        speaker = speaker,
        ownRetryMs = 50L,
        ownBackMs = 100L,
    )

    @Test
    fun `quick skips ask for the queue once, for where they end`() = runBlocking {
        val s = source(queue = fast.copy(burstMs = 150L))
        s.start()
        withTimeout(5_000) { s.state.first { it.player?.track?.title == "Erstes Lied" } }
        val before = queueCalls()
        for (i in 2..6) {
            play("Lied $i")
            delay(20)
        }
        withTimeout(5_000) { s.state.first { it.player?.track?.title == "Lied 6" } }
        delay(400)
        assertThat(queueCalls() - before).isEqualTo(1)
        s.stop()
    }

    @Test
    fun `a player that is not Music Assistant's is never asked for a queue`() = runBlocking {
        player = """{"media_title":"Erstes Lied","media_artist":"A"}"""
        val s = source(queue = fast.copy(refreshMs = 100L))
        s.start()
        withTimeout(5_000) { s.state.first { it.player != null } }
        delay(300)
        assertThat(queueCalls()).isEqualTo(0)
        s.stop()
    }

    @Test
    fun `a player without a queue is not asked again while the track stays`() = runBlocking {
        queueAnswer = null
        val s = source(queue = fast.copy(refreshMs = 100L))
        s.start()
        withTimeout(5_000) { s.state.first { it.player != null } }
        delay(300)
        assertThat(queueCalls()).isEqualTo(1)
        s.stop()
    }

    @Test
    fun `a jump goes to Home Assistant in seconds`() = runBlocking {
        val s = source()
        s.start()
        withTimeout(5_000) { s.state.first { it.player != null } }
        s.seek(61_700)
        withTimeout(5_000) { while (calls.none { it["service"]?.jsonPrimitive?.content == "media_seek" }) delay(20) }
        val seek = calls.first { it["service"]?.jsonPrimitive?.content == "media_seek" }
        assertThat(seek["service_data"].toString()).isEqualTo("""{"seek_position":61.7}""")
        assertThat(seek["target"].toString()).isEqualTo("""{"entity_id":"media_player.wz"}""")
        s.stop()
    }

    @Test
    fun `only what the player supports is sent`() = runBlocking {
        // Play, pause and next only (supported_features 1 + 32 + 16384): no seek, no shuffle, no volume.
        player = """{"media_title":"Erstes Lied","media_artist":"A","supported_features":16417}"""
        val s = source()
        s.start()
        withTimeout(5_000) { s.state.first { it.player != null } }
        s.seek(10_000)
        assertThat(s.shuffle(true)).isFalse()
        s.send(io.github.hazymorning.klangbild.data.RemoteCommand.VOLUME_UP)
        s.send(io.github.hazymorning.klangbild.data.RemoteCommand.PREVIOUS)
        s.send(io.github.hazymorning.klangbild.data.RemoteCommand.PLAY_PAUSE)
        s.send(io.github.hazymorning.klangbild.data.RemoteCommand.NEXT)
        withTimeout(5_000) { while (calls.size < 2) delay(20) }
        delay(200)
        assertThat(calls.map { it["service"]!!.jsonPrimitive.content }).containsExactly("media_play_pause", "media_next_track")
        s.stop()
    }

    /** A stand-in Music Assistant whose Party plugin answers `party/player` with [party], and `party/url` with a link while [guests] may join. */
    private fun partyServer(guests: () -> Boolean = { true }, party: () -> MockResponse) = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val command = Json.parseToJsonElement(request.body!!.utf8()).jsonObject["command"]!!.jsonPrimitive.content
                maCommands += command
                return when (command) {
                    "party/player" -> party()
                    "party/url" -> MockResponse.Builder().body(if (guests()) "\"http://192.168.1.5:8095/?join=Q4WZ8TNP\"" else "null").build()
                    else -> MockResponse.Builder().body("[]").build()
                }
            }
        }
        start()
    }

    private fun partyQuestions() = maCommands.count { it == "party/player" }

    @Test
    fun `a party is told while it plays to this speaker, not while it plays elsewhere`() = runBlocking {
        player = """{"media_title":"Erstes Lied","media_artist":"A","app_id":"music_assistant","mass_player_type":"player","active_queue":"q1"}"""
        var answer = "\"q2\""
        var guests = true
        val ma = partyServer({ guests }) { MockResponse.Builder().body(answer).build() }
        try {
            val s = source(ma = MaClient(http, ma.url("/").toString().trimEnd('/'), "ma-token"), partyMs = 100L)
            s.start()
            withTimeout(5_000) { s.state.first { it.player != null } }
            withTimeout(5_000) { while (partyQuestions() < 3) delay(20) }
            assertThat(s.state.value.party).isFalse()
            answer = "\"q1\""
            withTimeout(5_000) { s.state.first { it.party } }
            // Guest access off: the party is over, though Music Assistant 2.11 still names its queue.
            guests = false
            withTimeout(5_000) { s.state.first { !it.party } }
            guests = true
            withTimeout(5_000) { s.state.first { it.party } }
            answer = "null"
            withTimeout(5_000) { s.state.first { !it.party } }
            s.stop()
        } finally {
            ma.close()
        }
    }

    @Test
    fun `a party outlasts one failed question, not two in a row`() = runBlocking {
        player = """{"media_title":"Erstes Lied","media_artist":"A","app_id":"music_assistant","mass_player_type":"player","active_queue":"q1"}"""
        val failing = AtomicBoolean(false)
        val failures = AtomicInteger(0)
        val secondAsked = CountDownLatch(1)
        val answerIt = CountDownLatch(1)
        val ma = partyServer {
            if (!failing.get()) {
                MockResponse.Builder().body("\"q1\"").build()
            } else {
                if (failures.incrementAndGet() == 2) {
                    secondAsked.countDown()
                    answerIt.await(5, TimeUnit.SECONDS)
                }
                MockResponse.Builder().code(500).build()
            }
        }
        try {
            val s = source(ma = MaClient(http, ma.url("/").toString().trimEnd('/'), "ma-token"), partyMs = 100L)
            s.start()
            withTimeout(5_000) { s.state.first { it.party } }
            failing.set(true)
            // The second question is under way, so the first failure has been taken in.
            assertThat(withContext(Dispatchers.IO) { secondAsked.await(5, TimeUnit.SECONDS) }).isTrue()
            assertThat(s.state.value.party).isTrue()
            answerIt.countDown()
            withTimeout(5_000) { s.state.first { !it.party } }
            s.stop()
        } finally {
            answerIt.countDown()
            ma.close()
        }
    }

    @Test
    fun `a server without the party plugin is not asked again`() = runBlocking {
        val ma = partyServer { MockResponse.Builder().code(400).body("Invalid Command: party/player").build() }
        try {
            val s = source(ma = MaClient(http, ma.url("/").toString().trimEnd('/'), "ma-token"), partyMs = 50L)
            s.start()
            withTimeout(5_000) { while (partyQuestions() < 1) delay(20) }
            delay(150)
            assertThat(partyQuestions()).isEqualTo(1)
            assertThat(s.state.value.party).isFalse()
            s.stop()
        } finally {
            ma.close()
        }
    }

    @Test
    fun `a book comes with its chapters and speed from Music Assistant`() = runBlocking {
        player = """{"media_title":"Der Process","media_artist":"Franz Kafka","media_content_id":"library://audiobook/12",
            "media_album_name":"Josef K. wird verhaftet.\n\nEin Roman.","media_duration":32400,
            "app_id":"music_assistant","mass_player_type":"player","active_queue":"q1"}"""
        queueAnswer = {
            """{"media_player.wz":{"queue_id":"q1","current_index":0,
               "current_item":{"name":"Der Process","duration":32400,"media_item":{"media_type":"audiobook","name":"Der Process","version":""}},
               "next_item":null}}"""
        }
        val ma = MockWebServer()
        ma.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val command = Json.parseToJsonElement(request.body!!.utf8()).jsonObject["command"]!!.jsonPrimitive.content
                maCommands += command
                return when (command) {
                    "player_queues/items" -> MockResponse.Builder().body(
                        """[{"queue_id":"q1","queue_item_id":"a","name":"Der Process","duration":32400,"extra_attributes":{"playback_speed":1.25},
                            "media_item":{"media_type":"audiobook","name":"Der Process","version":"","authors":["Franz Kafka"],
                              "metadata":{"chapters":[{"position":1,"name":"Verhaftung","start":0.0,"end":1834.2},
                                                      {"position":2,"name":"Gespräch mit Frau Grubach","start":1834.2,"end":null}]}}}]""",
                    ).build()
                    else -> MockResponse.Builder().body("[]").build()
                }
            }
        }
        ma.start()
        try {
            val s = source(ma = MaClient(http, ma.url("/").toString().trimEnd('/'), "ma-token"))
            s.start()
            val state = withTimeout(5_000) { s.state.first { it.player?.track?.chapters?.isNotEmpty() == true } }
            val p = state.player!!
            val track = p.track!!
            assertThat(track.kind).isEqualTo(MediaKind.AUDIOBOOK)
            assertThat(track.album).isNull()
            assertThat(track.artists).containsExactlyInAnyOrder("Franz Kafka")
            assertThat(track.chapters.map { it.name }).containsExactly("Verhaftung", "Gespräch mit Frau Grubach")
            assertThat(p.speed).isCloseTo(1.25f, 1e-6f)
            assertThat(maCommands).contains("player_queues/items")
            s.stop()
        } finally {
            ma.close()
        }
    }

    @Test
    fun `a station keeps the song's picture from Home Assistant and names itself in the bar's place`() = runBlocking {
        player = """{"media_title":"Cold Little Heart","media_artist":"Michael Kiwanuka","media_content_id":"library://radio/7",
            "media_album_name":"Radio Paradise","entity_picture":"/api/media_player_proxy/media_player.wz?token=t&cache=song",
            "app_id":"music_assistant","mass_player_type":"player","active_queue":"q1"}"""
        queueAnswer = {
            """{"media_player.wz":{"queue_id":"q1","current_index":0,
               "current_item":{"name":"Radio Paradise","stream_title":"Michael Kiwanuka - Cold Little Heart",
                 "media_item":{"media_type":"radio","name":"Radio Paradise","image":"https://cdn.example/station.png"}},
               "next_item":{"name":"SWR2","media_item":{"media_type":"radio","name":"SWR2","image":"https://cdn.example/swr2.png"}}}}"""
        }
        val s = source()
        s.start()
        withTimeout(5_000) { s.state.first { it.queueKnown } }
        val t = s.state.value.player!!.track!!
        assertThat(t.kind).isEqualTo(MediaKind.RADIO)
        assertThat(t.source).isEqualTo("Radio Paradise")
        assertThat(t.album).isNull()
        // The song's picture as Home Assistant has it, never the station's logo instead.
        assertThat(t.artworkUrl).isNotNull().endsWith("cache=song")
        s.stop()
    }

    @Test
    fun `a station's song picture from Music Assistant's own queue goes first`() = runBlocking {
        player = """{"media_title":"Cold Little Heart","media_artist":"Michael Kiwanuka","media_content_id":"library://radio/7",
            "media_album_name":"Radio Paradise","entity_picture":"/api/media_player_proxy/media_player.wz?token=t&cache=station",
            "app_id":"music_assistant","mass_player_type":"player","active_queue":"q1"}"""
        queueAnswer = {
            """{"media_player.wz":{"queue_id":"q1","current_index":0,
               "current_item":{"name":"Radio Paradise","stream_title":"Michael Kiwanuka - Cold Little Heart",
                 "media_item":{"media_type":"radio","name":"Radio Paradise","image":"https://cdn.example/station.png"}},
               "next_item":null}}"""
        }
        val ma = MockWebServer()
        ma.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val command = Json.parseToJsonElement(request.body!!.utf8()).jsonObject["command"]!!.jsonPrimitive.content
                maCommands += command
                return when (command) {
                    "player_queues/items" -> MockResponse.Builder().body(
                        """[{"queue_id":"q1","queue_item_id":"a","name":"Radio Paradise",
                            "streamdetails":{"stream_title":"Michael Kiwanuka - Cold Little Heart",
                              "stream_metadata":{"title":"Cold Little Heart","artist":"Michael Kiwanuka","album":"Love & Hate",
                                "image_url":"https://img.example/love-and-hate.jpg"}},
                            "media_item":{"media_type":"radio","name":"Radio Paradise",
                              "image":{"path":"https://cdn.example/station.png","provider":"radiobrowser","remotely_accessible":true}}}]""",
                    ).build()
                    else -> MockResponse.Builder().body("[]").build()
                }
            }
        }
        ma.start()
        try {
            val s = source(ma = MaClient(http, ma.url("/").toString().trimEnd('/'), "ma-token"))
            s.start()
            val t = withTimeout(5_000) { s.state.first { it.player?.track?.artworkUrl?.contains("love-and-hate") == true } }.player!!.track!!
            assertThat(t.album).isEqualTo("Love & Hate")
            assertThat(t.source).isEqualTo("Radio Paradise")
            s.stop()
        } finally {
            ma.close()
        }
    }

    @Test
    fun `a station's song keeps its own picture while Home Assistant falls back to the station's`() = runBlocking {
        val stationPicture = "/api/media_player_proxy/media_player.wz?token=t&cache=station"
        player = """{"media_title":"Cold Little Heart","media_artist":"Michael Kiwanuka","media_content_id":"library://radio/7",
            "media_album_name":"Radio Paradise","entity_picture":"$stationPicture",
            "app_id":"music_assistant","mass_player_type":"player","active_queue":"q1"}"""
        queueAnswer = {
            """{"media_player.wz":{"queue_id":"q1","current_index":0,
               "current_item":{"name":"Radio Paradise","stream_title":"Michael Kiwanuka - Cold Little Heart",
                 "media_item":{"media_type":"radio","name":"Radio Paradise","image":"https://cdn.example/station.png"}},
               "next_item":null}}"""
        }
        val s = source()
        s.start()
        fun picture() = s.state.value.player!!.track!!.artworkUrl
        withTimeout(5_000) { s.state.first { it.queueKnown } }
        assertThat(picture()).isNotNull().endsWith("cache=station")
        // Music Assistant has found the song's picture.
        report("entity_picture" to "https://img.example/love-and-hate.jpg")
        withTimeout(5_000) { s.state.first { it.player?.track?.artworkUrl?.contains("love-and-hate") == true } }
        // For a while it shows the station's again (with a new token): the song's stays.
        report("entity_picture" to stationPicture.replace("token=t", "token=u"))
        delay(200)
        assertThat(picture()).isNotNull().contains("love-and-hate")
        // The next song starts with the station's picture.
        report("media_title" to "Spinning", "media_artist" to "Other", "entity_picture" to stationPicture)
        withTimeout(5_000) { s.state.first { it.player?.track?.title == "Spinning" } }
        assertThat(picture()).isNotNull().endsWith("cache=station")
        s.stop()
    }

    @Test
    fun `the quick settings' own buttons go to Home Assistant as their kind wants, a script with the speaker`() = runBlocking {
        val s = source()
        s.start()
        withTimeout(5_000) { s.state.first { it.player != null } }
        for (entity in listOf("script.ungroup_speakers", "scene.movie", "automation.night", "input_button.bell", "input_boolean.party")) {
            assertThat(s.run(QuickAction("x", entity))).isTrue()
        }
        val sent = calls.filter { it["domain"]?.jsonPrimitive?.content != "music_assistant" }
        assertThat(sent.map { it["domain"]!!.jsonPrimitive.content + "." + it["service"]!!.jsonPrimitive.content })
            .containsExactly("script.turn_on", "scene.turn_on", "automation.trigger", "input_button.press", "input_boolean.toggle")
        assertThat(sent[0]["target"].toString()).isEqualTo("""{"entity_id":"script.ungroup_speakers"}""")
        assertThat(sent[0]["service_data"].toString()).isEqualTo("""{"variables":{"player":"media_player.wz"}}""")
        assertThat(sent.drop(1).none { "service_data" in it }).isTrue()
        // A script's own variables go along; one that names the player itself wins.
        val vars = Json.parseToJsonElement("""{"mode":"party","player":"media_player.kitchen"}""").jsonObject
        assertThat(s.run(QuickAction("x", "script.mode", vars))).isTrue()
        assertThat(calls.last()["service_data"].toString()).isEqualTo("""{"variables":{"player":"media_player.kitchen","mode":"party"}}""")
        // Home Assistant says no: it failed. A long automation is still running: it was taken.
        assertThat(s.run(QuickAction("x", "script.broken"))).isFalse()
        assertThat(s.run(QuickAction("x", "automation.slow"))).isTrue()
        // What no button can work is never sent.
        assertThat(s.run(QuickAction("x", "lock.front_door"))).isFalse()
        assertThat(calls.none { it["domain"]?.jsonPrimitive?.content == "lock" }).isTrue()
        s.stop()
    }

    @Test
    fun `the buttons' entities are followed, and one Home Assistant does not know is missing`() = runBlocking {
        val s = source()
        s.start()
        withTimeout(5_000) { s.state.first { it.player != null } }
        s.followEntities(setOf("input_boolean.party", "script.gone"))
        val state = withTimeout(5_000) { s.state.first { it.entities["input_boolean.party"]?.state == "on" } }
        assertThat(state.entities).doesNotContainKey("script.gone")
        s.stop()
    }

    @Test
    fun `music in another room shows while nothing plays here, and the chosen speaker takes the screen back`() = runBlocking {
        playerStatus = "idle"
        val s = source()
        val seen = CopyOnWriteArrayList<SourceState>()
        val watch = scope.launch { s.state.collect { seen += it } }
        s.start()
        withTimeout(5_000) { s.state.first { it.player != null } }
        assertThat(s.state.value.speaker).isEqualTo("media_player.wz")
        s.followOthers(listOf("media_player.kitchen"))
        val elsewhere = withTimeout(5_000) { s.state.first { it.speaker == "media_player.kitchen" } }
        assertThat(elsewhere.elsewhere).isTrue()
        assertThat(elsewhere.player?.track?.title).isEqualTo("Küchenlied")
        // The remote controls what shows.
        s.send(io.github.hazymorning.klangbild.data.RemoteCommand.PLAY_PAUSE)
        withTimeout(5_000) { while (calls.none { it["service"]?.jsonPrimitive?.content == "media_play_pause" }) delay(20) }
        assertThat(calls.first { it["service"]?.jsonPrimitive?.content == "media_play_pause" }["target"].toString())
            .isEqualTo("""{"entity_id":"media_player.kitchen"}""")
        // Music here takes the screen back at once.
        playerStatus = "playing"
        play("Zweites Lied")
        val back = withTimeout(5_000) { s.state.first { it.speaker == "media_player.wz" } }
        assertThat(back.elsewhere).isFalse()
        assertThat(back.player?.track?.title).isEqualTo("Zweites Lied")
        assertThat(sockets).hasSize(1)
        // Every state marks another room's speaker as such, and only it, also while the song here waits for its queue.
        assertThat(seen.filter { it.elsewhere != (it.speaker == "media_player.kitchen") }).isEmpty()
        watch.cancel()
        s.stop()
    }

    @Test
    fun `a value comes with Home Assistant's decimals for it and its unit for temperatures`() = runBlocking {
        registry = """[{"ei":"media_player.wz","pl":"music_assistant","di":"d1"},{"ei":"sensor.outside","pl":"template","dp":1}]"""
        val s = source()
        s.start()
        withTimeout(5_000) { s.state.first { it.player != null } }
        s.followEntities(setOf("sensor.outside"))
        val state = withTimeout(5_000) { s.state.first { it.entities["sensor.outside"] != null && it.precision.isNotEmpty() && it.temperatureUnit != null } }
        assertThat(state.entities.getValue("sensor.outside").state).isEqualTo("12.345")
        assertThat(state.precision).isEqualTo(mapOf("sensor.outside" to 1))
        assertThat(state.temperatureUnit).isEqualTo("°C")
        s.stop()
    }

    @Test
    fun `the favorite goes through the speaker's own button`() = runBlocking {
        // Found by its translation key on the speaker's device, whatever its entity id.
        registry = """[{"ei":"media_player.wz","pl":"music_assistant","di":"d1"},
            {"ei":"button.wz_favorite_current_song","pl":"music_assistant","di":"d1","tk":"favorite_now_playing"},
            {"ei":"button.kueche_favorite_current_song","pl":"music_assistant","di":"d2","tk":"favorite_now_playing"}]"""
        val s = source()
        s.start()
        withTimeout(5_000) { s.state.first { it.favorites } }
        assertThat(s.favorite().isSuccess).isTrue()
        val press = calls.last { it["domain"]?.jsonPrimitive?.content == "button" }
        assertThat(press["service"]!!.jsonPrimitive.content).isEqualTo("press")
        assertThat(press["target"]!!.jsonObject["entity_id"]!!.jsonPrimitive.content).isEqualTo("button.wz_favorite_current_song")
        s.stop()
    }

    @Test
    fun `without a button and without Music Assistant there are no favorites`() = runBlocking {
        val s = source()
        s.start()
        withTimeout(5_000) { s.state.first { it.player != null } }
        delay(150)
        assertThat(s.state.value.favorites).isFalse()
        assertThat(s.favorite().isFailure).isTrue()
        s.stop()
    }

    /** Home Assistant's state of a Music Assistant player: its own picture is Music Assistant's small one. */
    private fun maPlayer(title: String, picture: String) =
        """{"media_title":"$title","media_artist":"A","media_album_name":"Platte","app_id":"music_assistant","mass_player_type":"player",
            "entity_picture":"/api/media_player_proxy/media_player.wz?token=t1&cache=$picture"}"""

    /** A queue item as Home Assistant's `get_queue` gives it: its id, the song's own picture and the album's year. */
    private fun item(title: String, picture: String) =
        """{"queue_item_id":"$picture","name":"$title","media_item":{"media_type":"track","name":"$title","artists":[{"name":"A"}],
            "image":"https://cdn.example/$picture.jpg","album":{"name":"Platte","year":2024}}}"""

    private fun queueOf(current: String, next: String?) =
        """{"media_player.wz":{"queue_id":"q1","current_index":0,"repeat_mode":"off","current_item":$current,"next_item":${next ?: "null"}}}"""

    @Test
    fun `where the song stands in its queue comes with Home Assistant's queue`() = runBlocking {
        player = maPlayer("Erstes Lied", "c1")
        queueAnswer = { """{"media_player.wz":{"queue_id":"q1","current_index":2,"items":45,"current_item":${item("Erstes Lied", "erstes")},"next_item":null}}""" }
        val s = source()
        s.start()
        val known = withTimeout(5_000) { s.state.first { it.queueKnown } }
        assertThat(known.place).isEqualTo(QueuePlace(3, 45))
        s.stop()
    }

    @Test
    fun `a Music Assistant song comes once, with its own picture and the album's year`() = runBlocking {
        player = maPlayer("Erstes Lied", "c1")
        queueAnswer = { queueOf(item("Erstes Lied", "erstes"), null) }
        val seen = CopyOnWriteArrayList<io.github.hazymorning.klangbild.domain.TrackInfo>()
        val s = source()
        val watch = scope.launch { s.state.collect { st -> st.player?.track?.let { seen += it } } }
        s.start()
        withTimeout(5_000) { s.state.first { it.player?.track?.year == 2024 } }
        delay(150)
        // Never first with Home Assistant's small picture or without the year.
        assertThat(seen.map { it.artworkUrl }.distinct()).containsExactlyInAnyOrder("https://cdn.example/erstes.jpg")
        assertThat(seen.map { it.year }.distinct()).containsExactlyInAnyOrder(2024)
        watch.cancel()
        s.stop()
    }

    @Test
    fun `the song the queue announced as next comes at once, complete`() = runBlocking {
        player = maPlayer("Erstes Lied", "c1")
        queueAnswer = { queueOf(item("Erstes Lied", "erstes"), item("Zweites Lied", "zweites")) }
        val s = source(queue = calm)
        s.start()
        withTimeout(5_000) { s.state.first { it.player?.track?.year == 2024 } }
        val before = queueCalls()
        queueAnswer = { queueOf(item("Zweites Lied", "zweites"), null) }
        report("media_title" to "Zweites Lied", "entity_picture" to "/api/media_player_proxy/media_player.wz?token=t1&cache=c2")
        val second = withTimeout(5_000) { s.state.first { it.player?.track?.title == "Zweites Lied" } }.player!!.track!!
        // Before its own read: what the queue announced is enough.
        assertThat(queueCalls()).isEqualTo(before)
        assertThat(second.artworkUrl).isEqualTo("https://cdn.example/zweites.jpg")
        assertThat(second.year).isEqualTo(2024)
        s.stop()
    }

    /** The address Music Assistant reports for itself, which this TV can't reach. */
    private val reported = "http://10.0.0.99:8095"

    /**
     * Home Assistant's state of a Music Assistant player it reaches at another address than the
     * one Music Assistant reports: the picture at Music Assistant's, its own proxy as `entity_picture_local`.
     */
    private fun maPlayerElsewhere(title: String, picture: String) =
        """{"media_title":"$title","media_artist":"A","media_album_name":"Platte","app_id":"music_assistant","mass_player_type":"player",
            "entity_picture":"$reported/imageproxy/$picture?size=512&fmt=jpg",
            "entity_picture_local":"/api/media_player_proxy/media_player.wz?token=t1&cache=$picture"}"""

    /** A song from files as Home Assistant's `get_queue` gives it: its picture at full size, at Music Assistant's address. */
    private fun fileItem(title: String, picture: String) =
        """{"name":"$title","media_item":{"media_type":"track","name":"$title","artists":[{"name":"A"}],
            "image":"$reported/imageproxy/$picture?size=0","album":{"name":"Platte"}}}"""

    /** The same song in Music Assistant's own queue (`player_queues/items`): its picture by the id of Music Assistant's proxy. */
    private fun maFileItem(title: String, picture: String) =
        """{"queue_id":"q1","queue_item_id":"$picture","name":"$title","duration":200,
            "media_item":{"media_type":"track","name":"$title","artists":[{"name":"A"}],"album":{"name":"Platte","year":2024}},
            "image":{"type":"thumb","path":"/music/$picture.jpg","provider":"filesystem--x","remotely_accessible":false,"proxy_id":"$picture"}}"""

    /** The same song from a streaming service in Music Assistant's own queue: its picture where the service has it, Music Assistant's proxy behind it. */
    private fun maServiceItem(title: String, picture: String) =
        """{"queue_id":"q1","queue_item_id":"$picture","name":"$title","duration":200,
            "media_item":{"media_type":"track","name":"$title","artists":[{"name":"A"}],"album":{"name":"Platte","year":2024}},
            "image":{"type":"thumb","path":"https://cdn.example/$picture.jpg","provider":"service","remotely_accessible":true,"proxy_id":"$picture"}}"""

    /** Music Assistant itself, answering `player_queues/items` with [items]. */
    private fun maItems(items: () -> List<String>) = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val command = Json.parseToJsonElement(request.body!!.utf8()).jsonObject["command"]!!.jsonPrimitive.content
                return MockResponse.Builder().body(if (command == "player_queues/items") items().joinToString(",", "[", "]") else "[]").build()
            }
        }
        start()
    }

    @Test
    fun `a song shows the picture Music Assistant's own queue has, Home Assistant's own behind it`() = runBlocking {
        player = maPlayerElsewhere("Erstes Lied", "c1")
        queueAnswer = { queueOf(fileItem("Erstes Lied", "c1"), fileItem("Zweites Lied", "c2")) }
        var items = listOf(maFileItem("Erstes Lied", "c1"), maFileItem("Zweites Lied", "c2"))
        val ma = maItems { items }
        try {
            val own = ma.url("/").toString().trimEnd('/')
            val proxy = ha.url("/").toString().trimEnd('/') + "/api/media_player_proxy/media_player.wz?token=t1&cache="
            val s = source(ma = MaClient(http, own, "ma-token"), queue = fast.copy(burstMs = 150L))
            s.start()
            val first = withTimeout(5_000) { s.state.first { it.player?.track?.year == 2024 } }
            // At the address Klangbild reaches Music Assistant by, as Cover Flow's cards and the list.
            assertThat(first.player!!.track!!.artworkUrl).isEqualTo("$own/imageproxy/c1?size=512")
            // Behind it Home Assistant's own proxy, which works as long as Home Assistant does.
            assertThat(first.player!!.track!!.artworkFallbackUrl).isEqualTo(proxy + "c1")
            // The next song's scene is made ahead with the picture it shows once it plays.
            assertThat(first.next!!.artworkUrl).isEqualTo("$own/imageproxy/c2?size=512")
            // The song announced as next shows it before its own read.
            items = listOf(maFileItem("Zweites Lied", "c2"))
            queueAnswer = { queueOf(fileItem("Zweites Lied", "c2"), null) }
            report(
                "media_title" to "Zweites Lied",
                "entity_picture" to "$reported/imageproxy/c2?size=512&fmt=jpg",
                "entity_picture_local" to "/api/media_player_proxy/media_player.wz?token=t1&cache=c2",
            )
            val second = withTimeout(5_000) { s.state.first { it.player?.track?.title == "Zweites Lied" } }.player!!.track!!
            assertThat(second.artworkUrl).isEqualTo("$own/imageproxy/c2?size=512")
            assertThat(second.artworkFallbackUrl).isEqualTo(proxy + "c2")
            s.stop()
        } finally {
            ma.close()
        }
    }

    @Test
    fun `a streaming service's picture keeps Music Assistant's proxy behind it`() = runBlocking {
        player = maPlayerElsewhere("Erstes Lied", "c1")
        queueAnswer = { queueOf(item("Erstes Lied", "c1"), null) }
        val ma = maItems { listOf(maServiceItem("Erstes Lied", "c1")) }
        try {
            val own = ma.url("/").toString().trimEnd('/')
            val s = source(ma = MaClient(http, own, "ma-token"))
            s.start()
            val track = withTimeout(5_000) { s.state.first { it.player?.track?.year == 2024 } }.player!!.track!!
            assertThat(track.artworkUrl).isEqualTo("https://cdn.example/c1.jpg")
            assertThat(track.artworkFallbackUrl).isEqualTo("$own/imageproxy/c1?size=512")
            s.stop()
        } finally {
            ma.close()
        }
    }

    @Test
    fun `with Home Assistant alone, its own proxy stays behind the queue's picture`() = runBlocking {
        player = maPlayerElsewhere("Erstes Lied", "c1")
        queueAnswer = { queueOf(fileItem("Erstes Lied", "c1"), null) }
        val s = source()
        s.start()
        val track = withTimeout(5_000) { s.state.first { it.queueKnown && it.player?.track != null } }.player!!.track!!
        assertThat(track.artworkUrl).isEqualTo("$reported/imageproxy/c1?size=0")
        assertThat(track.artworkFallbackUrl).isEqualTo(ha.url("/").toString().trimEnd('/') + "/api/media_player_proxy/media_player.wz?token=t1&cache=c1")
        s.stop()
    }

    @Test
    fun `a queue replaced as its first song starts names the new next song a moment later`() = runBlocking {
        player = maPlayer("Erstes Lied", "c1")
        queueAnswer = { queueOf(item("Erstes Lied", "erstes"), item("Zweites Lied", "zweites")) }
        val s = source(queue = fast.copy(settleMs = 300L))
        s.start()
        withTimeout(5_000) { s.state.first { it.next?.title == "Zweites Lied" } }
        // Music Assistant still names the old queue's next until the player reports.
        queueAnswer = { queueOf(item("Anderes Lied", "anderes"), item("Zweites Lied", "zweites")) }
        play("Anderes Lied")
        withTimeout(5_000) { s.state.first { it.player?.track?.title == "Anderes Lied" && it.queueKnown } }
        queueAnswer = { queueOf(item("Anderes Lied", "anderes"), item("Noch ein Lied", "noch")) }
        withTimeout(5_000) { s.state.first { it.next?.title == "Noch ein Lied" } }
        s.stop()
    }

    @Test
    fun `after a skip nothing is named as next until the queue says what follows the new song`() = runBlocking {
        player = maPlayer("Erstes Lied", "c1")
        queueAnswer = { queueOf(item("Erstes Lied", "erstes"), item("Zweites Lied", "zweites")) }
        val s = source(queue = fast.copy(settleMs = 100L, refreshMs = 100L))
        s.start()
        withTimeout(5_000) { s.state.first { it.next?.title == "Zweites Lied" } }
        // The song skipped to plays, and Music Assistant still names it as the next one until the player reports.
        queueAnswer = { queueOf(item("Zweites Lied", "zweites"), item("Zweites Lied", "zweites")) }
        play("Zweites Lied")
        val skipped = withTimeout(5_000) { s.state.first { it.player?.track?.title == "Zweites Lied" && it.queueKnown } }
        assertThat(skipped.next).isNull()
        queueAnswer = { queueOf(item("Zweites Lied", "zweites"), item("Drittes Lied", "drittes")) }
        val settled = withTimeout(5_000) { s.state.first { it.next != null } }
        assertThat(settled.next?.title).isEqualTo("Drittes Lied")
        s.stop()
    }

    /** A song of Music Assistant's own queue (`player_queues/items`, `player_queues/get`), its id after its title. */
    private fun maItem(title: String) =
        """{"queue_id":"q1","queue_item_id":"${title.lowercase().replace(' ', '-')}","name":"$title","duration":200,
            "media_item":{"media_type":"track","name":"$title","artists":[{"name":"A"}]}}"""

    /** Music Assistant's own queue as it stands now (`player_queues/get`): the first of [titles] plays, and it names [next] as the next one. */
    private fun maQueue(titles: List<String>, next: String? = titles.getOrNull(1)) =
        """{"queue_id":"q1","current_index":0,"items":${titles.size},"repeat_mode":"off","current_item":${maItem(titles[0])},
            "next_item":${next?.let(::maItem) ?: "null"}}"""

    @Test
    fun `a queue changed while the song plays names its new next song from Music Assistant itself`() = runBlocking {
        player = maPlayer("Erstes Lied", "c1")
        // Home Assistant tells what came next when the song started, and hears of no change after.
        queueAnswer = { queueOf(item("Erstes Lied", "erstes"), item("Zweites Lied", "zweites")) }
        var titles = listOf("Erstes Lied", "Zweites Lied")
        val ma = MockWebServer()
        ma.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val command = Json.parseToJsonElement(request.body!!.utf8()).jsonObject["command"]!!.jsonPrimitive.content
                maCommands += command
                return when (command) {
                    "player_queues/items" -> MockResponse.Builder().body(titles.joinToString(",", "[", "]") { maItem(it) }).build()
                    "player_queues/get" -> MockResponse.Builder().body(maQueue(titles)).build()
                    else -> MockResponse.Builder().body("[]").build()
                }
            }
        }
        ma.start()
        try {
            val s = source(ma = MaClient(http, ma.url("/").toString().trimEnd('/'), "ma-token"), queue = fast.copy(settleMs = 100L, maQueueMs = 100L))
            s.start()
            withTimeout(5_000) { s.state.first { it.next?.title == "Zweites Lied" } }
            withTimeout(5_000) { while ("player_queues/get" !in maCommands) delay(20) }
            delay(200)
            // The same song next: Home Assistant's description stays, the picture it brings when it starts.
            assertThat(s.state.value.next!!.artworkUrl).isEqualTo("https://cdn.example/zweites.jpg")
            // A song added to play next: Music Assistant says so, and the cards to come follow.
            titles = listOf("Erstes Lied", "Eingeschoben", "Zweites Lied")
            val changed = withTimeout(5_000) { s.state.first { it.next?.title == "Eingeschoben" } }
            assertThat(changed.coming.map { it.title }).containsExactly("Eingeschoben", "Zweites Lied")
            // The queue has grown, and the song's place in it says so.
            assertThat(changed.place).isEqualTo(QueuePlace(1, 3))
            // A song moved further down: the same song next and as many to come, yet the order follows.
            titles = listOf("Erstes Lied", "Eingeschoben", "Zweites Lied", "Drittes Lied")
            assertThat(withTimeout(5_000) { s.state.first { it.coming.size == 3 } }.place).isEqualTo(QueuePlace(1, 4))
            titles = listOf("Erstes Lied", "Eingeschoben", "Drittes Lied", "Zweites Lied")
            val moved = withTimeout(5_000) { s.state.first { it.coming.map { c -> c.title } == listOf("Eingeschoben", "Drittes Lied", "Zweites Lied") } }
            assertThat(moved.next?.title).isEqualTo("Eingeschoben")
            // Nothing left to come: nothing is next.
            titles = listOf("Erstes Lied")
            withTimeout(5_000) { s.state.first { it.queueKnown && it.next == null } }
            s.stop()
        } finally {
            ma.close()
        }
    }

    /** Music Assistant itself, answering with its queue of [titles] while [answering]; it names [next] as the next one. */
    private fun maServer(titles: () -> List<String>, answering: () -> Boolean = { true }, next: () -> String? = { titles().getOrNull(1) }) = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val command = Json.parseToJsonElement(request.body!!.utf8()).jsonObject["command"]!!.jsonPrimitive.content
                maCommands += command
                if (!answering()) return MockResponse.Builder().code(500).body("{}").build()
                return when (command) {
                    "player_queues/items" -> MockResponse.Builder().body(titles().joinToString(",", "[", "]") { maItem(it) }).build()
                    "player_queues/get" -> MockResponse.Builder().body(maQueue(titles(), next())).build()
                    else -> MockResponse.Builder().body("[]").build()
                }
            }
        }
        start()
    }

    @Test
    fun `after a skip Music Assistant's own queue names the next song at once`() = runBlocking {
        player = maPlayer("Erstes Lied", "c1")
        queueAnswer = { queueOf(item("Erstes Lied", "erstes"), item("Zweites Lied", "zweites")) }
        var titles = listOf("Erstes Lied", "Zweites Lied", "Drittes Lied")
        val ma = maServer({ titles }, next = { "Zweites Lied" })
        try {
            val s = source(ma = MaClient(http, ma.url("/").toString().trimEnd('/'), "ma-token"), queue = fast.copy(settleMs = 100L, maQueueMs = 100L))
            s.start()
            withTimeout(5_000) { s.state.first { it.next?.title == "Zweites Lied" } }
            // The song skipped to plays, and both still name it as the next one until the player reports.
            titles = listOf("Zweites Lied", "Drittes Lied")
            queueAnswer = { queueOf(item("Zweites Lied", "zweites"), item("Zweites Lied", "zweites")) }
            play("Zweites Lied")
            val skipped = withTimeout(5_000) { s.state.first { it.player?.track?.title == "Zweites Lied" && it.queueKnown } }
            assertThat(skipped.next?.title).isEqualTo("Drittes Lied")
            assertThat(skipped.coming.map { it.title }).containsExactly("Drittes Lied")
            // A player that takes long to report changes nothing, however often they are asked.
            maCommands.clear()
            withTimeout(5_000) { while (maCommands.count { it == "player_queues/get" } < 3) delay(20) }
            assertThat(s.state.value.next?.title).isEqualTo("Drittes Lied")
            s.stop()
        } finally {
            ma.close()
        }
    }

    @Test
    fun `what Music Assistant itself said comes next is forgotten when the song changes`() = runBlocking {
        player = maPlayer("Erstes Lied", "c1")
        queueAnswer = { queueOf(item("Erstes Lied", "erstes"), item("Zweites Lied", "zweites")) }
        var answering = true
        val ma = maServer({ listOf("Erstes Lied", "Eingeschoben", "Zweites Lied") }, { answering })
        try {
            val s = source(ma = MaClient(http, ma.url("/").toString().trimEnd('/'), "ma-token"), queue = fast.copy(settleMs = 100L, maQueueMs = 100L))
            s.start()
            withTimeout(5_000) { s.state.first { it.next?.title == "Eingeschoben" } }
            // Music Assistant falls silent; Home Assistant alone tells what comes next.
            answering = false
            queueAnswer = { queueOf(item("Zweites Lied", "zweites"), item("Erstes Lied", "erstes")) }
            play("Zweites Lied")
            withTimeout(5_000) { s.state.first { it.player?.track?.title == "Zweites Lied" && it.queueKnown } }
            // The first song again, another song after it this time.
            queueAnswer = { queueOf(item("Erstes Lied", "erstes"), item("Drittes Lied", "drittes")) }
            play("Erstes Lied")
            val again = withTimeout(5_000) { s.state.first { it.player?.track?.title == "Erstes Lied" && it.queueKnown } }
            assertThat(again.next?.title).isEqualTo("Drittes Lied")
            s.stop()
        } finally {
            ma.close()
        }
    }

    @Test
    fun `without Music Assistant itself it is never asked what comes next`() = runBlocking {
        player = maPlayer("Erstes Lied", "c1")
        queueAnswer = { queueOf(item("Erstes Lied", "erstes"), item("Zweites Lied", "zweites")) }
        val s = source(queue = fast.copy(maQueueMs = 100L))
        s.start()
        withTimeout(5_000) { s.state.first { it.next?.title == "Zweites Lied" } }
        delay(300)
        assertThat(s.state.value.next!!.title).isEqualTo("Zweites Lied")
        assertThat(maCommands).isEmpty()
        s.stop()
    }

    @Test
    fun `a song waits for a silent queue only a moment`() = runBlocking {
        player = maPlayer("Erstes Lied", "c1")
        queueSilent = true
        val s = source(queue = fast.copy(detailsWaitMs = 300L))
        val started = System.currentTimeMillis()
        s.start()
        val track = withTimeout(5_000) { s.state.first { it.player?.track != null } }.player!!.track!!
        // Shown as Home Assistant has it, once the wait is over.
        assertThat(System.currentTimeMillis() - started).isGreaterThanOrEqualTo(250L)
        assertThat(track.artworkUrl).isNotNull().contains("/api/media_player_proxy/")
        s.stop()
    }

    @Test
    fun `the words of the song that plays come by its address, the next song's ahead of it`() = runBlocking {
        player = """{"media_title":"Erstes Lied","media_artist":"A","media_content_id":"library://track/1","app_id":"music_assistant",
            "mass_player_type":"player","active_queue":"q1"}"""
        queueAnswer = { queueOf(item("Erstes Lied", "erstes"), item("Zweites Lied", "zweites")) }
        val asked = CopyOnWriteArrayList<String>()
        val ma = MockWebServer()
        ma.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = Json.parseToJsonElement(request.body!!.utf8()).jsonObject
                val command = body["command"]!!.jsonPrimitive.content
                maCommands += command
                return when (command) {
                    // The song that plays brings its words; the next one does not.
                    "player_queues/items" -> MockResponse.Builder().body(
                        """[{"queue_id":"q1","queue_item_id":"a","name":"Erstes Lied","duration":200,
                              "media_item":{"media_type":"track","name":"Erstes Lied","uri":"library://track/1","artists":[{"name":"A"}],
                                "metadata":{"lrc_lyrics":"[00:05.00]Erste Zeile\n[00:09.00]Zweite Zeile"}}},
                            {"queue_id":"q1","queue_item_id":"b","name":"Zweites Lied","duration":200,
                              "media_item":{"media_type":"track","name":"Zweites Lied","uri":"library://track/2","artists":[{"name":"A"}],"metadata":{}}}]""",
                    ).build()
                    "metadata/get_track_lyrics" -> {
                        asked += body["args"]!!.jsonObject["track"]!!.jsonObject["uri"]!!.jsonPrimitive.content
                        MockResponse.Builder().body("""[null,"[00:03.00]Noch eine Zeile\n[00:07.00]Und noch eine"]""").build()
                    }
                    else -> MockResponse.Builder().body("[]").build()
                }
            }
        }
        ma.start()
        try {
            val s = source(ma = MaClient(http, ma.url("/").toString().trimEnd('/'), "ma-token"))
            s.start()
            val first = withTimeout(5_000) { s.state.first { it.lyrics != null } }
            val known = first.lyrics!!
            assertThat(known.key).isEqualTo(first.player!!.track!!.key)
            assertThat(known.lyrics!!.lines.map { it.text }).containsExactly("Erste Zeile", "Zweite Zeile")
            // Asked ahead for the song up next, and only for it.
            withTimeout(5_000) { while (asked.isEmpty()) delay(20) }
            assertThat(asked).containsExactlyInAnyOrder("library://track/2")
            delay(150)
            // It starts: its words are there with it.
            queueAnswer = { queueOf(item("Zweites Lied", "zweites"), null) }
            report("media_title" to "Zweites Lied", "media_content_id" to "library://track/2")
            val second = withTimeout(5_000) { s.state.first { it.player?.track?.title == "Zweites Lied" } }
            val next = second.lyrics!!
            assertThat(next.key).isEqualTo(second.player!!.track!!.key)
            assertThat(next.lyrics!!.lines.first().text).isEqualTo("Noch eine Zeile")
            delay(150)
            assertThat(asked).hasSize(1)
            s.stop()
        } finally {
            ma.close()
        }
    }

    /** An episode of 40 minutes in Music Assistant's queue, its audio as [stream] describes it. */
    private fun maEpisode(n: Int, stream: String) =
        """{"queue_id":"q1","queue_item_id":"e$n","name":"Folge $n","duration":2400,"streamdetails":$stream,
            "media_item":{"media_type":"podcast_episode","name":"Folge $n","uri":"feeds--1://podcast_episode/e$n","item_id":"e$n","provider":"feeds--1",
              "duration":2400,"podcast":{"name":"Nachtgespräche"},
              "metadata":{"has_transcript":true,"chapters":[{"position":1,"name":"Anfang","start":0.0},{"position":2,"name":"Das Kino","start":840.0}],
                "description":"<p>Zwei Freunde gehen eine Nacht lang durch Essen und reden darüber, was von Folge $n bleibt.</p>"}}}"""

    @Test
    fun `an episode brings its description, and its transcript unless ads shift the times`() = runBlocking {
        fun episode(n: Int) = """{"name":"Folge $n","media_item":{"media_type":"podcast_episode","name":"Folge $n"}}"""
        player = """{"media_title":"Folge 1","media_artist":"Nachtgespräche","media_content_type":"podcast","media_duration":2400,
            "media_content_id":"feeds--1://podcast_episode/e1","app_id":"music_assistant","mass_player_type":"player","active_queue":"q1"}"""
        queueAnswer = { queueOf(episode(1), episode(2)) }
        val opened = """{"duration":%s,"audio_format":{"codec_type":"mp3"}}"""
        val notYet = """{"duration":2400,"audio_format":{"codec_type":"?"}}"""
        var items = "[${maEpisode(1, notYet)},${maEpisode(2, "null")}]"
        val ma = MockWebServer()
        ma.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val command = Json.parseToJsonElement(request.body!!.utf8()).jsonObject["command"]!!.jsonPrimitive.content
                maCommands += command
                return MockResponse.Builder().body(
                    when (command) {
                        "player_queues/items" -> items
                        "music/podcasts/podcast_episode_transcript" -> """["…",[{"start":2.0,"end":5.0,"text":"Guten Abend zusammen.","speaker":null}]]"""
                        else -> "[]"
                    },
                ).build()
            }
        }
        ma.start()
        try {
            val s = source(ma = MaClient(http, ma.url("/").toString().trimEnd('/'), "ma-token"), queue = fast.copy(refreshMs = 100L, settleMs = 100L))
            s.start()
            val first = withTimeout(5_000) { s.state.first { it.about != null } }
            assertThat(first.about!!.key).isEqualTo(first.player!!.track!!.key)
            assertThat(first.about!!.about!!.paragraphs.single().single()).endsWith("was von Folge 1 bleibt.")
            // Music Assistant hasn't opened the audio yet, so nothing is known of the times.
            withTimeout(5_000) { while (maCommands.count { it == "music/podcasts/podcast_episode_transcript" } < 2) delay(20) }
            delay(200)
            assertThat(s.state.value.lyrics).isNull()
            // It has, and the audio is as long as the feed says.
            items = "[${maEpisode(1, opened.format("2400.2"))},${maEpisode(2, "null")}]"
            val known = withTimeout(5_000) { s.state.first { it.lyrics != null } }.lyrics!!
            assertThat(known.lyrics!!.lines.single().text).isEqualTo("Guten Abend zusammen.")
            // After a jump Music Assistant opens it anew: what is known of the words stays meanwhile.
            items = "[${maEpisode(1, notYet)},${maEpisode(2, "null")}]"
            delay(300)
            assertThat(s.state.value.lyrics).isEqualTo(known)
            // The next episode has ads in it: none of its times fit.
            items = "[${maEpisode(2, opened.format("2520.7"))}]"
            queueAnswer = { queueOf(episode(2), null) }
            report("media_title" to "Folge 2", "media_content_id" to "feeds--1://podcast_episode/e2")
            val second = withTimeout(5_000) { s.state.first { it.player?.track?.title == "Folge 2" && it.lyrics != null && it.about != null } }
            assertThat(second.lyrics!!.key).isEqualTo(second.player!!.track!!.key)
            assertThat(second.lyrics!!.lyrics).isNull()
            assertThat(second.lyrics!!.tooOld).isFalse()
            assertThat(second.about!!.about!!.paragraphs.single().single()).endsWith("was von Folge 2 bleibt.")
            // Each was asked for once, although its queue was read again and again.
            assertThat(maCommands.count { it == "music/podcasts/podcast_episode_transcript" }).isEqualTo(2)
            s.stop()
        } finally {
            ma.close()
        }
    }

    @Test
    fun `without Music Assistant itself nothing is known of the words`() = runBlocking {
        player = """{"media_title":"Erstes Lied","media_artist":"A","media_content_id":"library://track/1","app_id":"music_assistant","mass_player_type":"player"}"""
        val s = source()
        s.start()
        withTimeout(5_000) { s.state.first { it.queueKnown } }
        assertThat(s.state.value.lyrics).isNull()
        s.stop()
    }

    @Test
    fun `the songs of a player without a queue come at once`() = runBlocking {
        player = maPlayer("Erstes Lied", "c1")
        queueAnswer = null
        val s = source(queue = calm)
        s.start()
        withTimeout(5_000) { s.state.first { it.player?.track != null } }
        withTimeout(5_000) { while (queueCalls() < 1) delay(20) }
        val before = queueCalls()
        play("Zweites Lied")
        withTimeout(5_000) { s.state.first { it.player?.track?.title == "Zweites Lied" } }
        // Not held for a read: the next one only starts after the burst has settled.
        assertThat(queueCalls()).isEqualTo(before)
        s.stop()
    }


    @Test
    fun `music on this TV shows instead of the chosen speaker, on the same connection, and the chosen one comes back`() = runBlocking {
        registry = """[{"ei":"media_player.wz","pl":"music_assistant","di":"d1"},{"ei":"media_player.tv","pl":"music_assistant","di":"d2"}]"""
        val ma = speakerServer()
        try {
            val speaker = MutableStateFlow(SpeakerStatus(SpeakerLink.CONNECTED, clientId = "Q2xpZW50SWQ"))
            val s = source(ma = MaClient(http, ma.url("/").toString().trimEnd('/'), "ma-token"), speaker = speaker)
            s.start()
            withTimeout(5_000) { s.state.first { it.player?.track?.title == "Erstes Lied" } }
            withTimeout(5_000) { s.state.first { it.ownSpeaker == "media_player.tv" } }
            assertThat(s.state.value.speaker).isEqualTo("media_player.wz")
            assertThat(maCommands).contains("players/all")
            // Nothing plays here yet: the chosen speaker stays.
            withTimeout(5_000) { while (triggers.none { "media_player.tv" in it.second }) delay(20) }
            delay(150)
            assertThat(s.state.value.speaker).isEqualTo("media_player.wz")

            reportTv("playing", "Hier")
            withTimeout(5_000) { s.state.first { it.player?.track?.title == "Hier" } }
            assertThat(s.state.value.speaker).isEqualTo("media_player.tv")
            assertThat(s.state.value.player?.friendlyName).isEqualTo("Fernseher")
            // The volume keys and every other command go to what shows.
            s.send(io.github.hazymorning.klangbild.data.RemoteCommand.VOLUME_UP)
            withTimeout(5_000) { while (calls.none { it["service"]?.jsonPrimitive?.content == "volume_up" }) delay(20) }
            assertThat(calls.first { it["service"]?.jsonPrimitive?.content == "volume_up" }["target"].toString()).isEqualTo("""{"entity_id":"media_player.tv"}""")

            // Paused while the chosen speaker plays, the chosen one comes back; music here again
            // takes the screen again, and once it has stopped the chosen speaker comes back after a moment.
            reportTv("paused", "Hier")
            withTimeout(5_000) { s.state.first { it.player?.track?.title == "Erstes Lied" } }
            assertThat(s.state.value.speaker).isEqualTo("media_player.wz")
            reportTv("playing", "Wieder hier")
            withTimeout(5_000) { s.state.first { it.player?.track?.title == "Wieder hier" } }
            reportTv("idle", null)
            withTimeout(5_000) { s.state.first { it.player?.track?.title == "Erstes Lied" } }
            assertThat(s.state.value.speaker).isEqualTo("media_player.wz")
            assertThat(sockets).hasSize(1)

            // Switched off: this TV is no longer a speaker.
            speaker.value = SpeakerStatus()
            withTimeout(5_000) { s.state.first { it.ownSpeaker == null } }
            s.stop()
        } finally {
            ma.close()
        }
    }

    @Test
    fun `this TV chosen as the speaker shows its own once it is found, and nothing before`() = runBlocking {
        registry = """[{"ei":"media_player.wz","pl":"music_assistant","di":"d1"},{"ei":"media_player.tv","pl":"music_assistant","di":"d2"}]"""
        tvState = "playing"
        tv = """{"friendly_name":"Fernseher","media_title":"Hier","media_artist":"B"}"""
        val ma = speakerServer()
        try {
            val speaker = MutableStateFlow(SpeakerStatus(SpeakerLink.CONNECTING))
            val s = source(ma = MaClient(http, ma.url("/").toString().trimEnd('/'), "ma-token"), entity = EntityId.THIS_TV, speaker = speaker)
            s.start()
            withTimeout(5_000) { s.state.first { it.link == io.github.hazymorning.klangbild.domain.LinkState.CONNECTED } }
            delay(150)
            assertThat(s.state.value.player).isNull()
            assertThat(s.state.value.entityMissing).isFalse()
            assertThat(triggers.first().second).doesNotContain(EntityId.THIS_TV)
            speaker.value = SpeakerStatus(SpeakerLink.CONNECTED, clientId = "Q2xpZW50SWQ")
            withTimeout(5_000) { s.state.first { it.player?.track?.title == "Hier" } }
            assertThat(s.state.value.speaker).isEqualTo("media_player.tv")
            s.stop()
        } finally {
            ma.close()
        }
    }
    @Test
    fun `this TV is found also when Home Assistant's first answer about its registry fails`() = runBlocking {
        registryErrors = 1
        registry = """[{"ei":"media_player.wz","pl":"music_assistant","di":"d1"},{"ei":"media_player.tv","pl":"music_assistant","di":"d2"}]"""
        tvState = "playing"
        tv = """{"friendly_name":"Fernseher","media_title":"Hier","media_artist":"B"}"""
        val ma = speakerServer()
        try {
            val speaker = MutableStateFlow(SpeakerStatus(SpeakerLink.CONNECTED, clientId = "Q2xpZW50SWQ"))
            val s = source(ma = MaClient(http, ma.url("/").toString().trimEnd('/'), "ma-token"), entity = EntityId.THIS_TV, speaker = speaker)
            s.start()
            withTimeout(5_000) { s.state.first { it.player?.track?.title == "Hier" } }
            assertThat(registryErrors).isEqualTo(0)
            assertThat(s.state.value.speaker).isEqualTo("media_player.tv")
            s.stop()
        } finally {
            ma.close()
        }
    }

    /**
     * Music Assistant whose clock runs 100 s behind this one, playing "Erstes Lied" [ahead] seconds
     * ahead of Home Assistant's 61 s at [reportedAtMs], to the millisecond. Its queue says where it
     * stood half a second before it answers, and [answered] is told when that is.
     */
    private fun positionServer(reportedAtMs: Long, ahead: () -> Double, state: () -> String = { "playing" }, answered: (Long) -> Unit = {}) =
        MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val command = Json.parseToJsonElement(request.body!!.utf8()).jsonObject["command"]!!.jsonPrimitive.content
                    maCommands += command
                    val local = System.currentTimeMillis()
                    val maNow = local / 1_000.0 - 100
                    return MockResponse.Builder().body(
                        when (command) {
                            "time" -> "$maNow"
                            "player_queues/items" -> "[${maItem("Erstes Lied")}]"
                            "player_queues/get" -> {
                                answered(local)
                                val elapsed = 61 + ahead() + (local - 500 - reportedAtMs) / 1_000.0
                                """{"queue_id":"q1","current_index":0,"items":1,"current_item":${maItem("Erstes Lied")},"next_item":null,
                                    "state":"${state()}","elapsed_time":$elapsed,"elapsed_time_last_updated":${maNow - 0.5},"playback_speed":1.0}"""
                            }
                            else -> "[]"
                        },
                    ).build()
                }
            }
            start()
        }

    /** Home Assistant's player at 61 s at [reportedAtMs], in whole seconds, in Music Assistant's queue [queue]. */
    private fun playerAt(reportedAtMs: Long, queue: String? = null) =
        """{"media_title":"Erstes Lied","media_artist":"A","app_id":"music_assistant","mass_player_type":"player",
            ${queue?.let { "\"active_queue\":\"$it\"," }.orEmpty()}
            "media_position":61,"media_position_updated_at":"${java.time.Instant.ofEpochMilli(reportedAtMs)}","media_duration":200}"""

    @Test
    fun `a Music Assistant song's position comes from its queue to a fraction of a second while Home Assistant agrees`() = runBlocking {
        // Home Assistant: 61 s, a second ago, in whole seconds.
        val reportedAtMs = System.currentTimeMillis() - 1_000
        player = playerAt(reportedAtMs)
        queueAnswer = { queueOf(item("Erstes Lied", "erstes"), null) }
        // Music Assistant's queue is a quarter of a second ahead of Home Assistant.
        var ahead = 0.25
        var answeredAt = 0L
        var maState = "playing"
        val ma = positionServer(reportedAtMs, { ahead }, { maState }) { answeredAt = it }
        try {
            val s = source(ma = MaClient(http, ma.url("/").toString().trimEnd('/'), "ma-token"), queue = fast.copy(settleMs = 100L, positionMs = 100L))
            s.start()
            val precise = withTimeout(5_000) { s.state.first { it.player?.positionAtEpochMs.let { at -> at != null && at != reportedAtMs } } }
            val p = precise.player!!
            assertThat(maCommands).contains("time")
            // Valid half a second before Music Assistant answered, on Home Assistant's clock (here this one's).
            assertThat(precise.skewMs).isEqualTo(0L)
            assertThat(p.positionAtEpochMs!! - (answeredAt - 500)).isBetween(-50L, 50L)
            // A quarter of a second ahead of Home Assistant's whole seconds, as Music Assistant says, as
            // closely as its clock is known (half a round trip).
            val home = 61_000 + (p.positionAtEpochMs!! - reportedAtMs)
            assertThat(p.positionMs!! - home).isBetween(200L, 300L)
            // A pause lets go of Music Assistant's position: playing again, Home Assistant's stands
            // until Music Assistant says it plays too. Its states are stamped with this clock's time
            // now, as Home Assistant's would be: their stamps tell Klangbild how its clock stands.
            stamp = { java.time.Instant.now().toString() }
            maState = "paused"
            playerStatus = "paused"
            report()
            withTimeout(5_000) { s.state.first { it.player?.status == PlayerStatus.PAUSED } }
            playerStatus = "playing"
            report()
            withTimeout(5_000) { s.state.first { it.player?.status == PlayerStatus.PLAYING } }
            repeat(3) {
                assertThat(s.state.value.player!!.positionAtEpochMs).isEqualTo(reportedAtMs)
                delay(100)
            }
            maState = "playing"
            withTimeout(5_000) { s.state.first { it.player?.positionAtEpochMs.let { at -> at != null && at != reportedAtMs } } }
            // Music Assistant far from Home Assistant (a jump it has not told yet): the song stays where
            // Home Assistant has it, or a report that agrees, Music Assistant's quarter second ahead.
            ahead = -50.0
            val asked = maCommands.count { it == "player_queues/get" }
            withTimeout(5_000) { while (maCommands.count { it == "player_queues/get" } < asked + 3) delay(20) }
            val now = System.currentTimeMillis()
            val shown = Progress.positionAt(s.state.value.player!!, now, skewMs = 0, receivedAtMs = 0)!!
            assertThat(shown - (61_000 + now - reportedAtMs)).isBetween(0L, 300L)
            s.stop()
        } finally {
            ma.close()
        }
    }

    @Test
    fun `where a new song stands is asked of Music Assistant at once`() = runBlocking {
        val reportedAtMs = System.currentTimeMillis() - 1_000
        player = playerAt(reportedAtMs, queue = "q1")
        queueAnswer = { queueOf(item("Erstes Lied", "erstes"), null) }
        val ma = positionServer(reportedAtMs, { 0.5 })
        try {
            // Asked again only after five seconds, and for the queue after fifteen.
            val s = source(ma = MaClient(http, ma.url("/").toString().trimEnd('/'), "ma-token"))
            s.start()
            withTimeout(3_000) { s.state.first { it.player?.positionAtEpochMs.let { at -> at != null && at != reportedAtMs } } }
            assertThat(maCommands.count { it == "player_queues/get" }).isEqualTo(1)
            s.stop()
        } finally {
            ma.close()
        }
    }
}
