package io.github.hazymorning.klangbild.app

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.doesNotContain
import assertk.assertions.hasSize
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
import assertk.assertions.isTrue
import io.github.hazymorning.klangbild.config.ColumnChoice
import io.github.hazymorning.klangbild.config.QueueDisplay
import io.github.hazymorning.klangbild.config.QuickItem
import io.github.hazymorning.klangbild.config.Settings
import io.github.hazymorning.klangbild.config.StageView
import io.github.hazymorning.klangbild.data.Log
import io.github.hazymorning.klangbild.data.NowPlayingSource
import io.github.hazymorning.klangbild.data.RemoteCommand
import io.github.hazymorning.klangbild.domain.ArtistBio
import io.github.hazymorning.klangbild.domain.Condition
import io.github.hazymorning.klangbild.domain.EntityState
import io.github.hazymorning.klangbild.domain.KnownAbout
import io.github.hazymorning.klangbild.domain.KnownLyrics
import io.github.hazymorning.klangbild.domain.LinkState
import io.github.hazymorning.klangbild.domain.Lrc
import io.github.hazymorning.klangbild.domain.MaLink
import io.github.hazymorning.klangbild.domain.MediaKind
import io.github.hazymorning.klangbild.domain.PlayerStatus
import io.github.hazymorning.klangbild.domain.QuickAction
import io.github.hazymorning.klangbild.domain.Screen
import io.github.hazymorning.klangbild.domain.SourceState
import io.github.hazymorning.klangbild.domain.TrackInfo
import io.github.hazymorning.klangbild.text.AppLanguage
import io.github.hazymorning.klangbild.text.TestTexts
import io.github.hazymorning.klangbild.text.Texts
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test

/**
 * The quick settings' own buttons on the TV: OK does what a button says, once at a time, and the
 * row says how it went; a switch shows its new state at once; a button whose entity cannot be
 * used, or whose condition does not hold, is left out.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class QuickControlTest {
    private val dispatcher = StandardTestDispatcher()
    private val test = TestScope(dispatcher)

    private val ungroup = QuickAction("Ungroup", "script.ungroup_speakers")
    private val party = QuickAction("Party", "input_boolean.party")
    private val gone = QuickAction("Gone", "scene.gone")

    /** Runs what it is asked; answers when told to. */
    private inner class FakeSource : NowPlayingSource {
        override val state: StateFlow<SourceState> = MutableStateFlow(SourceState(LinkState.CONNECTED))
        val ran = mutableListOf<String>()
        val variables = mutableListOf<JsonObject>()
        var answer = CompletableDeferred<Boolean>()
        override fun start() = Unit
        override fun stop() = Unit
        override suspend fun send(command: RemoteCommand) = Unit
        override suspend fun seek(positionMs: Long) = Unit
        override suspend fun run(action: QuickAction): Boolean {
            ran += action.entity
            variables += action.variables
            return answer.await()
        }

        /** What adding the song to the favorites comes to. */
        var favoriteAnswer: Result<Unit> = Result.success(Unit)
        override suspend fun favorite(): Result<Unit> = favoriteAnswer

        /** The link a party's guests open, as Music Assistant hands it out now; how often it was asked for. */
        var partyLink: String? = null
        var partyAsked = 0
        override suspend fun partyUrl(): String? {
            partyAsked++
            return partyLink
        }
    }

    private val source = FakeSource()
    private var ui = UiState(
        screen = Screen.Stage(TrackInfo("Song", listOf("A")), PlayerStatus.PLAYING, null),
        source = SourceState(LinkState.CONNECTED, entities = states(ungroup.entity to "off", party.entity to "off", gone.entity to "unavailable")),
    )

    /** Home Assistant's states for entities (`id to state`, attributes as JSON after a `|`). */
    private fun states(vararg s: Pair<String, String>): Map<String, EntityState> = s.associate { (id, v) ->
        val attrs = v.substringAfter('|', "{}")
        id to EntityState(id, v.substringBefore('|'), Json.parseToJsonElement(attrs).jsonObject, 0.0)
    }

    private fun report(vararg s: Pair<String, String>) {
        ui = ui.copy(source = ui.source.copy(entities = ui.source.entities + states(*s)))
    }

    private var actions = listOf(ungroup, gone, party)

    /** The words of a song or an episode, and those about an episode or a book, in the text column, as the quick settings set them. */
    private var lyrics = false
    private var transcript = false
    private var spokenInfo = false

    /** The quick settings have been opened once (the stage's hint ends). */
    private var quickSeen = false

    /** The view and the queue as the quick settings set them, and the view still waiting as it was set. */
    private var view = StageView.NORMAL
    private var queue = QueueDisplay.OFF
    private var pendingWhileSet: StageView? = null

    /** How often the settings menu opened. */
    private var menuOpened = 0

    /** How often the screen was turned off. */
    private var screenTurnedOff = 0

    private val host = object : ControllerHost {
        override val lock = SynchronizedObject()
        override val log: Log = QuietLog
        override val scope = test
        override val now: () -> Long = { test.testScheduler.currentTime }
        override val settings get() = Settings(
            quickActions = actions, lyrics = lyrics, transcript = transcript, spokenInfo = spokenInfo, quickSeen = quickSeen, view = view, queue = queue,
        )
        override val ui: UiState get() = this@QuickControlTest.ui
        override val source: NowPlayingSource = this@QuickControlTest.source
        override val texts: Texts = TestTexts.english()
        override var language: AppLanguage = AppLanguage.ENGLISH
        override val speaker = io.github.hazymorning.klangbild.domain.SpeakerLink.OFF
        override val update = io.github.hazymorning.klangbild.domain.UpdateInfo()
        override fun updateOk() = Unit
        override fun recompute() = Unit
        override fun showMenu() = Unit
        override fun openMenu() {
            menuOpened++
        }
        override fun turnScreenOff() {
            screenTurnedOff++
        }
        override fun applySettings(updated: Settings) {
            lyrics = updated.lyrics
            transcript = updated.transcript
            spokenInfo = updated.spokenInfo
            quickSeen = updated.quickSeen
            if (updated.view != view) pendingWhileSet = this@QuickControlTest.quick.pending
            view = updated.view
            queue = updated.queue
        }
        override fun send(command: RemoteCommand) = Unit
        override fun requestSetup(show: Boolean) = Unit
    }

    private val quick: QuickControl = QuickControl(host)

    private fun rows() = quick.state(ui.screen)!!.rows

    private fun value(entity: String) = rows().first { it.item == QuickItem.ACTION && host.settings.quickActions[it.key.action].entity == entity }.value

    /** Opens the quick settings and goes right to the button for [entity]. */
    private fun choose(entity: String) {
        if (!quick.isOpen) quick.open()
        repeat(rows().size) {
            val s = quick.state(ui.screen)!!
            val row = s.rows[s.cursor]
            if (row.item == QuickItem.ACTION && host.settings.quickActions[row.key.action].entity == entity) return
            quick.move(+1)
        }
        error("no button for $entity")
    }

    @Test
    fun `a button runs once at a time, says how it went, then what it does again`() {
        choose(ungroup.entity)
        assertThat(value(ungroup.entity)).isEqualTo("Run")
        quick.change()
        quick.change()
        test.runCurrent()
        assertThat(source.ran).containsExactlyInAnyOrder(ungroup.entity)
        source.answer.complete(true)
        test.runCurrent()
        assertThat(value(ungroup.entity)).isEqualTo("Done")
        test.advanceTimeBy(QuickControl.RESULT_MS + 100)
        assertThat(value(ungroup.entity)).isEqualTo("Run")
        // Pressed again: it runs again.
        source.answer = CompletableDeferred(false)
        quick.change()
        test.runCurrent()
        assertThat(source.ran).hasSize(2)
        assertThat(value(ungroup.entity)).isEqualTo("Failed")
    }

    @Test
    fun `a favorite that failed says so, until Music Assistant counts the song as one`() {
        ui = ui.copy(source = ui.source.copy(favorites = true))
        source.favoriteAnswer = Result.failure(IllegalStateException("No current item to add to favorites"))
        quick.open()
        while (rows()[quick.state(ui.screen)!!.cursor].item != QuickItem.FAVORITE) quick.move(+1)
        fun favorite() = rows().first { it.item == QuickItem.FAVORITE }.value
        assertThat(favorite()).isEqualTo("Add")
        quick.change()
        test.runCurrent()
        assertThat(favorite()).isEqualTo("Failed")
        // Music Assistant's queue tells a moment later that the song is a favorite after all.
        ui = ui.copy(screen = Screen.Stage(TrackInfo("Song", listOf("A"), favorite = true), PlayerStatus.PLAYING, null))
        assertThat(favorite()).isEqualTo("Added")
    }

    @Test
    fun `a switch shows its new state at once and keeps it until Home Assistant says so`() {
        choose(party.entity)
        assertThat(value(party.entity)).isEqualTo("Off")
        quick.change()
        assertThat(value(party.entity)).isEqualTo("On")
        source.answer.complete(true)
        test.runCurrent()
        assertThat(value(party.entity)).isEqualTo("On")
        report(party.entity to "on")
        assertThat(value(party.entity)).isEqualTo("On")
        // Home Assistant could not switch it: it says so, then shows what Home Assistant reports.
        source.answer = CompletableDeferred(false)
        quick.change()
        assertThat(value(party.entity)).isEqualTo("Off")
        test.runCurrent()
        assertThat(value(party.entity)).isEqualTo("Failed")
        test.advanceTimeBy(QuickControl.RESULT_MS + 100)
        assertThat(value(party.entity)).isEqualTo("On")
    }

    @Test
    fun `a button whose entity cannot be used is left out, and comes when it can`() {
        quick.open()
        val shown = rows().filter { it.item == QuickItem.ACTION }.map { it.label }
        assertThat(shown).containsExactly("Ungroup", "Party")
        report(gone.entity to "2026-10-10T20:00:00+00:00")
        assertThat(rows().filter { it.item == QuickItem.ACTION }.map { it.label }).containsExactly("Ungroup", "Gone", "Party")
        ui = ui.copy(source = ui.source.copy(entities = emptyMap()))
        assertThat(rows().none { it.item == QuickItem.ACTION }).isTrue()
    }

    @Test
    fun `a button with a condition shows only while it holds, and says how it went before it goes`() {
        // Ungroup only while the speaker plays in a group (it counts itself among the members).
        val grouped = Condition("media_player.wz", "group_members", Condition.Test.ABOVE, "1")
        actions = listOf(ungroup.copy(condition = grouped), party)
        report("media_player.wz" to """playing|{"group_members":["media_player.wz"]}""")
        quick.open()
        assertThat(rows().filter { it.item == QuickItem.ACTION }.map { it.label }).containsExactlyInAnyOrder("Party")
        report("media_player.wz" to """playing|{"group_members":["media_player.wz","media_player.kitchen"]}""")
        assertThat(rows().filter { it.item == QuickItem.ACTION }.map { it.label }).containsExactly("Ungroup", "Party")
        // Pressed, it ungroups: the condition ends, but the button still says it is done.
        choose(ungroup.entity)
        quick.change()
        source.answer.complete(true)
        test.runCurrent()
        report("media_player.wz" to """playing|{"group_members":["media_player.wz"]}""")
        assertThat(value(ungroup.entity)).isEqualTo("Done")
        test.advanceTimeBy(QuickControl.RESULT_MS + 100)
        assertThat(rows().filter { it.item == QuickItem.ACTION }.map { it.label }).containsExactlyInAnyOrder("Party")
        // A condition on an entity Home Assistant does not have never holds.
        actions = listOf(ungroup.copy(condition = Condition("sensor.gone", null, Condition.Test.IS_NOT, "x")))
        assertThat(rows().none { it.item == QuickItem.ACTION }).isTrue()
    }

    @Test
    fun `the lyrics entry shows with Music Assistant and a song, says On quietly for a song without words, and OK turns it on and off`() {
        val song = TrackInfo("Song", listOf("A"), durationMs = 200_000L)
        ui = ui.copy(screen = Screen.Stage(song, PlayerStatus.PLAYING, null))
        quick.open()
        // Without Music Assistant's own link, no words can come: no entry.
        assertThat(rows().map { it.item }).doesNotContain(QuickItem.LYRICS)
        ui = ui.copy(source = ui.source.copy(ma = MaLink.CONNECTED))
        fun lyricsRow() = rows().first { it.item == QuickItem.LYRICS }
        fun lyricsValue() = lyricsRow().value
        assertThat(rows().map { it.item }.take(3)).containsExactly(QuickItem.VIEW, QuickItem.QUEUE, QuickItem.LYRICS)
        assertThat(lyricsValue()).isEqualTo("Off")
        chooseEntry(QuickItem.LYRICS)
        quick.change()
        assertThat(lyrics).isTrue()
        // Not known yet: on. Known to have none: still on, said quietly. With words: on.
        assertThat(lyricsValue()).isEqualTo("On")
        assertThat(lyricsRow().muted).isFalse()
        ui = ui.copy(source = ui.source.copy(lyrics = KnownLyrics(song.key, null)))
        assertThat(lyricsValue()).isEqualTo("On")
        assertThat(lyricsRow().muted).isTrue()
        // OK on the quiet On turns the words off, and on again (still quiet: this song has none).
        quick.change()
        assertThat(lyrics).isFalse()
        assertThat(lyricsValue()).isEqualTo("Off")
        assertThat(lyricsRow().muted).isFalse()
        quick.change()
        assertThat(lyrics).isTrue()
        assertThat(lyricsValue()).isEqualTo("On")
        assertThat(lyricsRow().muted).isTrue()
        ui = ui.copy(source = ui.source.copy(lyrics = KnownLyrics(song.key, Lrc.parse("[00:01.00]Eins\n[00:05.00]Zwei"))))
        assertThat(lyricsValue()).isEqualTo("On")
        assertThat(lyricsRow().muted).isFalse()
        quick.change()
        assertThat(lyrics).isFalse()
        assertThat(lyricsValue()).isEqualTo("Off")
        // A station's song: no entry.
        ui = ui.copy(screen = Screen.Stage(song.copy(kind = MediaKind.RADIO), PlayerStatus.PLAYING, null))
        assertThat(rows().map { it.item }).doesNotContain(QuickItem.LYRICS)
        assertThat(ColumnChoice.entries).hasSize(3)
    }

    @Test
    fun `an episode or a book has an entry for its words and for what is said about it only once there are any`() {
        val words = Lrc.parse("[00:01.00]Eins\n[00:05.00]Zwei")
        val said = ArtistBio.of("Zwei Freunde gehen eine Nacht lang durch Essen.")
        val episode = TrackInfo("Folge 12", listOf("Nachtgespräche"), durationMs = 2_400_000L, kind = MediaKind.PODCAST)
        ui = ui.copy(screen = Screen.Stage(episode, PlayerStatus.PLAYING, null), source = ui.source.copy(ma = MaLink.CONNECTED))
        quick.open()
        val entries = setOf(QuickItem.LYRICS, QuickItem.ARTIST, QuickItem.TRANSCRIPT, QuickItem.PODCAST_INFO, QuickItem.BOOK_INFO)
        fun shown() = rows().map { it.item }.filter { it in entries }
        // Few episodes have a transcript, so while there is none, nothing is said of it.
        assertThat(shown()).isEmpty()
        ui = ui.copy(source = ui.source.copy(lyrics = KnownLyrics(episode.key, null), about = KnownAbout(episode.key, null)))
        assertThat(shown()).isEmpty()
        ui = ui.copy(source = ui.source.copy(lyrics = KnownLyrics(episode.key, words), about = KnownAbout(episode.key, said)))
        assertThat(shown()).containsExactly(QuickItem.TRANSCRIPT, QuickItem.PODCAST_INFO)
        chooseEntry(QuickItem.TRANSCRIPT)
        quick.change()
        assertThat(transcript).isTrue()
        assertThat(rows().first { it.item == QuickItem.TRANSCRIPT }.value).isEqualTo("On")
        chooseEntry(QuickItem.PODCAST_INFO)
        quick.change()
        assertThat(spokenInfo).isTrue()
        // A book shares the setting, in words of its own.
        val book = TrackInfo("Das leere Haus", listOf("Carla Weiss"), durationMs = 36_000_000L, kind = MediaKind.AUDIOBOOK)
        ui = ui.copy(screen = Screen.Stage(book, PlayerStatus.PLAYING, null), source = ui.source.copy(lyrics = null, about = KnownAbout(book.key, said)))
        assertThat(shown()).containsExactly(QuickItem.BOOK_INFO)
        assertThat(rows().first { it.item == QuickItem.BOOK_INFO }.value).isEqualTo("On")
        assertThat(lyrics).isFalse()
    }

    @Test
    fun `two buttons for one script are two buttons`() {
        val join = QuickAction("Join", "script.group", Json.parseToJsonElement("""{"mode":"join"}""").jsonObject)
        val leave = QuickAction("Leave", "script.group", Json.parseToJsonElement("""{"mode":"leave"}""").jsonObject)
        actions = listOf(join, leave)
        report("script.group" to "off")
        choose(join.entity)
        quick.change()
        test.runCurrent()
        // The one is running; the other can still be pressed.
        quick.move(+1)
        quick.change()
        test.runCurrent()
        assertThat(source.ran).containsExactlyInAnyOrder("script.group", "script.group")
        assertThat(source.variables).containsExactly(join.variables, leave.variables)
    }

    /** Opens the quick settings and goes right to [item]. */
    private fun chooseEntry(item: QuickItem) {
        if (!quick.isOpen) quick.open()
        repeat(rows().size) {
            val s = quick.state(ui.screen)!!
            if (s.rows[s.cursor].item == item) return
            quick.move(+1)
        }
        error("no entry $item")
    }

    private fun partyValue() = rows().first { it.item == QuickItem.PARTY }.value

    private fun partyHere(here: Boolean) {
        ui = ui.copy(source = ui.source.copy(party = here))
    }

    @Test
    fun `the party code shows once switched on, and goes for good when the party ends`() {
        source.partyLink = "http://192.168.1.5:8095/?join=Q4WZ8TNP"
        partyHere(true)
        chooseEntry(QuickItem.PARTY)
        assertThat(partyValue()).isEqualTo("Off")
        quick.change()
        test.runCurrent()
        assertThat(partyValue()).isEqualTo("On")
        assertThat(quick.partyWanted(true)).isTrue()
        assertThat(quick.partyCode).isEqualTo("http://192.168.1.5:8095/?join=Q4WZ8TNP")
        // The code expired: Music Assistant's new link comes with the next question.
        source.partyLink = "http://192.168.1.5:8095/?join=M2KD7RXA"
        test.advanceTimeBy(QuickControl.PARTY_URL_MS)
        test.runCurrent()
        assertThat(quick.partyCode).isEqualTo("http://192.168.1.5:8095/?join=M2KD7RXA")
        // The party ends: the code goes and nobody asks for its link any more.
        assertThat(quick.partyWanted(false)).isFalse()
        assertThat(quick.partyCode).isNull()
        partyHere(false)
        assertThat(rows().map { it.item }).doesNotContain(QuickItem.PARTY)
        val asked = source.partyAsked
        test.advanceTimeBy(5 * QuickControl.PARTY_URL_MS)
        test.runCurrent()
        assertThat(source.partyAsked).isEqualTo(asked)
        // The next party starts without it.
        partyHere(true)
        assertThat(partyValue()).isEqualTo("Off")
        assertThat(quick.partyWanted(true)).isFalse()
    }

    @Test
    fun `a party link that could not be had is asked for again soon, and one once had stays`() {
        partyHere(true)
        chooseEntry(QuickItem.PARTY)
        quick.change()
        test.runCurrent()
        assertThat(quick.partyWanted(true)).isTrue()
        assertThat(quick.partyCode).isNull()
        source.partyLink = "http://192.168.1.5:8095/?join=Q4WZ8TNP"
        test.advanceTimeBy(QuickControl.PARTY_RETRY_MS)
        test.runCurrent()
        assertThat(quick.partyCode).isEqualTo("http://192.168.1.5:8095/?join=Q4WZ8TNP")
        // No answer later on: the code stays as it was.
        source.partyLink = null
        test.advanceTimeBy(QuickControl.PARTY_URL_MS)
        test.runCurrent()
        assertThat(quick.partyCode).isEqualTo("http://192.168.1.5:8095/?join=Q4WZ8TNP")
        // Off: no code, no more questions.
        quick.change()
        assertThat(partyValue()).isEqualTo("Off")
        assertThat(quick.partyCode).isNull()
        val asked = source.partyAsked
        test.advanceTimeBy(5 * QuickControl.PARTY_URL_MS)
        test.runCurrent()
        assertThat(source.partyAsked).isEqualTo(asked)
    }

    @Test
    fun `Settings opens all settings, and the quick settings make way`() {
        if (!quick.isOpen) quick.open()
        val settings = rows().first { it.item == QuickItem.SETTINGS }
        assertThat(settings.label).isEqualTo("Settings")
        assertThat(settings.value).isEqualTo("Open")
        chooseEntry(QuickItem.SETTINGS)
        quick.change()
        assertThat(quick.isOpen).isFalse()
        assertThat(menuOpened).isEqualTo(1)
    }

    @Test
    fun `the last entry turns the screen off, and the quick settings make way`() {
        if (!quick.isOpen) quick.open()
        assertThat(rows().last().item).isEqualTo(QuickItem.SCREEN)
        assertThat(rows().last().label to rows().last().value).isEqualTo("Screen" to "Turn off")
        chooseEntry(QuickItem.SCREEN)
        quick.change()
        assertThat(quick.isOpen).isFalse()
        assertThat(screenTurnedOff).isEqualTo(1)
        assertThat(menuOpened).isEqualTo(0)
    }

    @Test
    fun `the view steps on from how it shows and is taken once the presses stop`() {
        quick.open()
        fun viewValue() = rows().first { it.item == QuickItem.VIEW }.value
        assertThat(viewValue()).isEqualTo("Normal")
        assertThat(quick.pending).isNull()
        // Stepped round to how it was, nothing changes.
        repeat(3) { quick.change() }
        assertThat(viewValue()).isEqualTo("Normal")
        assertThat(quick.pending).isEqualTo(StageView.NORMAL)
        test.advanceTimeBy(QuickControl.SETTLE_MS + 50)
        assertThat(quick.pending).isNull()
        assertThat(view).isEqualTo(StageView.NORMAL)
        // Steps that follow quickly show only the last.
        quick.change()
        assertThat(viewValue()).isEqualTo("Edge to edge")
        quick.change()
        assertThat(viewValue()).isEqualTo("Cover Flow")
        assertThat(view).isEqualTo(StageView.NORMAL)
        // Waiting from the press on (the View value breathes), and until the setting has it.
        assertThat(quick.pending).isEqualTo(StageView.FLOW)
        test.advanceTimeBy(QuickControl.SETTLE_MS + 50)
        assertThat(view).isEqualTo(StageView.FLOW)
        assertThat(pendingWhileSet).isEqualTo(StageView.FLOW)
        assertThat(quick.pending).isNull()
        // Closing takes a choice still waiting.
        quick.change()
        quick.close()
        assertThat(view).isEqualTo(StageView.NORMAL)
        assertThat(quick.pending).isNull()
    }

    @Test
    fun `the list comes and goes at once, with Music Assistant and beside a cover`() {
        quick.open()
        fun items() = rows().map { it.item }
        // Without Music Assistant only the next track is known: no list to show.
        assertThat(items()).doesNotContain(QuickItem.QUEUE)
        ui = ui.copy(source = ui.source.copy(ma = MaLink.CONNECTED))
        assertThat(items().take(2)).containsExactly(QuickItem.VIEW, QuickItem.QUEUE)
        chooseEntry(QuickItem.QUEUE)
        quick.change()
        assertThat(queue).isEqualTo(QueueDisplay.LIST)
        assertThat(rows().first { it.item == QuickItem.QUEUE }.value).isEqualTo("List")
        quick.change()
        assertThat(queue).isEqualTo(QueueDisplay.OFF)
        // Cover Flow shows the next tracks as covers.
        view = StageView.FLOW
        assertThat(items()).doesNotContain(QuickItem.QUEUE)
        // A station and spoken word keep their own last line.
        view = StageView.NORMAL
        for (kind in listOf(MediaKind.RADIO, MediaKind.PODCAST, MediaKind.AUDIOBOOK)) {
            ui = ui.copy(screen = Screen.Stage(TrackInfo("Song", listOf("A"), kind = kind), PlayerStatus.PLAYING, null))
            assertThat(items()).doesNotContain(QuickItem.QUEUE)
        }
    }

    @Test
    fun `once opened, the quick settings are known and the stage no longer tells how`() {
        assertThat(quickSeen).isFalse()
        quick.open()
        assertThat(quickSeen).isTrue()
    }
}
