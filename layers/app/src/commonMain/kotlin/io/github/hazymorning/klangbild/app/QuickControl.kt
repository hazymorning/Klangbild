package io.github.hazymorning.klangbild.app

import io.github.hazymorning.klangbild.config.ActionState
import io.github.hazymorning.klangbild.config.ColumnChoice
import io.github.hazymorning.klangbild.config.FavoriteState
import io.github.hazymorning.klangbild.config.QueueDisplay
import io.github.hazymorning.klangbild.config.QuickContext
import io.github.hazymorning.klangbild.config.QuickItem
import io.github.hazymorning.klangbild.config.QuickKey
import io.github.hazymorning.klangbild.config.QuickMenu
import io.github.hazymorning.klangbild.config.QuickRow
import io.github.hazymorning.klangbild.config.RoomLightBrightness
import io.github.hazymorning.klangbild.config.SettingsMenu
import io.github.hazymorning.klangbild.config.StageView
import io.github.hazymorning.klangbild.config.step
import io.github.hazymorning.klangbild.domain.ActionKind
import io.github.hazymorning.klangbild.domain.EntityState
import io.github.hazymorning.klangbild.domain.MaLink
import io.github.hazymorning.klangbild.domain.MediaKind
import io.github.hazymorning.klangbild.domain.QuickAction
import io.github.hazymorning.klangbild.domain.Screen
import io.github.hazymorning.klangbild.domain.TrackInfo
import kotlin.concurrent.Volatile
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The quick settings while they are open (down on the remote): which entry the cursor is on,
 * and what OK does to it. Untouched, they close after [IDLE_MS].
 */
internal class QuickControl(private val host: ControllerHost) {
    /** The entry the cursor is on, by what it is, so entries coming and going never move it. */
    @Volatile private var cursor: QuickKey? = null
    @Volatile private var touchedAt = 0L

    /** The view chosen with OK and applied once the presses stop (so stepping through never shows the ones in between). */
    @Volatile private var pendingView: StageView? = null
    private var viewJob: Job? = null

    /** The lights' level before they were switched off from the quick settings. */
    private var lightsBefore = RoomLightBrightness.DEFAULT

    /** The current song's way into the favorites (by the song's key). */
    @Volatile private var favorite: Pair<String, FavoriteState>? = null

    /** Shuffle just asked for, and until when it is shown before the player has reported it. */
    @Volatile private var shuffleWanted: Pair<Boolean, Long>? = null

    /** The buttons whose call is out, by their place among the buttons: OK waits for the answer. */
    private val running = HashSet<Int>()

    /** How each button's last call went, by its place, and until when it says so. */
    private val outcome = HashMap<Int, Pair<ActionState, Long>>()

    /** A switch just turned from the quick settings: shown as asked until Home Assistant reports it, or a while. */
    private val switchWanted = HashMap<String, Pair<Boolean, Long>>()

    /** The party's code should show (OK on "Party code"); a party that ends switches it off. */
    @Volatile private var partyOn = false

    /** The link guests open, while the code should show. It is fetched when the code is switched on, and again now and then (a code expires). */
    @Volatile private var partyUrl: String? = null
    private var partyJob: Job? = null

    val isOpen: Boolean get() = cursor != null

    /** Opens the quick settings on their first entry, View. Once opened, the stage no longer tells how. */
    fun open() {
        synchronized(host.lock) {
            if (cursor != null) return
            cursor = QuickKey(QuickItem.VIEW)
            touchedAt = host.now()
            host.recompute()
        }
        host.settings.let { s -> if (!s.quickSeen) host.applySettings(s.copy(quickSeen = true)) }
    }

    /** Closes the quick settings (up, back, after a while alone); a choice still waiting is taken now. */
    fun close() {
        applyView()
        synchronized(host.lock) { cursor = null }
        host.recompute()
    }

    /** A key in the quick settings that changes nothing: they stay open a while longer. */
    fun touch() {
        touchedAt = host.now()
    }

    /** Left (-1) or right (+1) along the quick settings; it stops at their ends. */
    fun move(delta: Int) {
        synchronized(host.lock) {
            val c = cursor ?: return
            val keys = rows().map { it.key }
            cursor = keys[(indexOf(keys, c) + delta).coerceIn(0, keys.size - 1)]
            touchedAt = host.now()
            host.recompute()
        }
    }

    /** OK on the entry under the cursor: its next value, or what it says. */
    fun change() {
        val row = synchronized(host.lock) {
            val c = cursor ?: return
            touchedAt = host.now()
            val rows = rows()
            rows.getOrNull(indexOf(rows.map { it.key }, c))
        } ?: return
        when (row.item) {
            QuickItem.VIEW -> synchronized(host.lock) {
                val shown = pendingView ?: host.settings.view
                pendingView = SettingsMenu.VIEW_ORDER.step(shown, +1, wrap = true)
                viewJob?.cancel()
                viewJob = host.scope.launch {
                    delay(SETTLE_MS)
                    applyView()
                }
                host.recompute()
            }
            // The list on and off, at once, as the lyrics.
            QuickItem.QUEUE -> host.settings.let { s ->
                host.applySettings(s.copy(queue = if (s.queue == QueueDisplay.LIST) QueueDisplay.OFF else QueueDisplay.LIST))
            }
            // On and off, at once: the stage changes its text as it does for a new song. A quiet On
            // (a song without words) goes off too.
            QuickItem.LYRICS -> host.settings.let { s -> host.applySettings(s.copy(lyrics = !s.lyrics)) }
            QuickItem.ARTIST -> host.settings.let { s -> host.applySettings(s.copy(artistInfo = !s.artistInfo)) }
            QuickItem.TRANSCRIPT -> host.settings.let { s -> host.applySettings(s.copy(transcript = !s.transcript)) }
            QuickItem.PODCAST_INFO, QuickItem.BOOK_INFO -> host.settings.let { s -> host.applySettings(s.copy(spokenInfo = !s.spokenInfo)) }
            QuickItem.FAVORITE -> addFavorite()
            QuickItem.LIGHTS -> {
                // On and off: off remembers the level, on brings it back.
                val s = host.settings
                val level = if (s.roomLightBrightness == RoomLightBrightness.OFF) lightsBefore else RoomLightBrightness.OFF
                if (s.roomLightBrightness != RoomLightBrightness.OFF) lightsBefore = s.roomLightBrightness
                host.applySettings(s.copy(roomLightBrightness = level))
            }
            QuickItem.SHUFFLE -> toggleShuffle()
            QuickItem.PARTY -> toggleParty()
            QuickItem.ACTION -> host.settings.quickActions.getOrNull(row.key.action)?.let { runAction(row.key.action, it) }
            // The way into all settings: the row makes way for the menu.
            QuickItem.SETTINGS -> {
                close()
                host.openMenu()
            }
            // The row goes, then the screen fades to black.
            QuickItem.SCREEN -> {
                close()
                host.turnScreenOff()
            }
        }
    }

    /**
     * Closes quick settings nobody has touched for [IDLE_MS], or that the settings menu replaced
     * (called under the lock).
     */
    fun expire(t: Long, menuOpen: Boolean) {
        if (cursor != null && (t - touchedAt > IDLE_MS || menuOpen)) {
            cursor = null
            if (pendingView != null) host.scope.launch { applyView() }
        }
    }

    /** The view chosen with OK and not applied yet (the presses have not stopped). */
    val pending: StageView? get() = pendingView

    /** The quick settings as they show for [screen], null while they are closed (called under the lock). */
    fun state(screen: Screen): QuickState? {
        val c = cursor ?: return null
        val rows = rows(context(screen))
        return QuickState(rows, indexOf(rows.map { it.key }, c))
    }

    /**
     * Applies the view chosen in the quick settings; stepped round to the one it had, nothing
     * changes. The choice counts as waiting until the setting has it, so the screen never works
     * out a moment with neither (the dots after the View value would stop for it).
     */
    private fun applyView() {
        val next = synchronized(host.lock) {
            viewJob?.cancel()
            viewJob = null
            pendingView
        } ?: return
        val s = host.settings
        if (next != s.view) host.applySettings(s.copy(view = next))
        synchronized(host.lock) { if (pendingView == next) pendingView = null }
    }

    /**
     * The queue can show as a list: Music Assistant, which tells the whole queue, is connected,
     * and [track] is no station or spoken word, which keep their own last line.
     */
    private fun listCanShow(track: TrackInfo?): Boolean =
        host.ui.source.ma == MaLink.CONNECTED && (track == null || track.kind == MediaKind.MUSIC)

    /** Adds what plays to Music Assistant's favorites; the quick settings say how it went. */
    private fun addFavorite() {
        val track = (host.ui.screen as? Screen.Stage)?.track ?: return
        val src = host.source ?: return
        synchronized(host.lock) {
            val state = favoriteState(track)
            if (state == FavoriteState.BUSY || state == FavoriteState.DONE) return
            favorite = track.key to FavoriteState.BUSY
        }
        host.recompute()
        host.scope.launch {
            val result = src.favorite()
            val ok = result.isSuccess
            // What Home Assistant or Music Assistant answered, for `adb logcat -s Klangbild`.
            result.exceptionOrNull()?.let { host.log.warn("Favorite failed: ${it.message ?: it::class.simpleName}") }
            synchronized(host.lock) {
                if (favorite?.first == track.key) favorite = track.key to if (ok) FavoriteState.DONE else FavoriteState.FAILED
            }
            host.recompute()
        }
    }

    /**
     * Does what the button at [index] says, once at a time. A switch shows its new state at once
     * (Home Assistant reports it a moment later); the others say how it went for [RESULT_MS].
     */
    private fun runAction(index: Int, action: QuickAction) {
        val src = host.source ?: return
        val kind = action.kind ?: return
        val entity = action.entity
        synchronized(host.lock) {
            if (index in running) return
            if (kind == ActionKind.TOGGLE) {
                val on = switchShown(entity) ?: return
                switchWanted[entity] = !on to host.now() + TRUST_MS
            }
            running += index
            outcome.remove(index)
        }
        host.recompute()
        host.scope.launch {
            val ok = src.run(action)
            synchronized(host.lock) {
                running -= index
                if (!ok) switchWanted.remove(entity)
                // A switch tells by its state; only a failure is said in words.
                if (kind != ActionKind.TOGGLE || !ok) outcome[index] = (if (ok) ActionState.DONE else ActionState.FAILED) to host.now() + RESULT_MS
            }
            host.recompute()
            // Back to what the button does once the word has been read.
            delay(RESULT_MS + 50)
            host.recompute()
        }
    }

    /**
     * Turns the party's code on or off. While it's on, its link is fetched at once and again every
     * [PARTY_URL_MS] (sooner when no answer came), and the last link stays until a new one comes.
     * The code shows at once.
     */
    private fun toggleParty() {
        val src = host.source ?: return
        synchronized(host.lock) {
            partyOn = !partyOn
            partyJob?.cancel()
            partyJob = null
            partyUrl = null
            if (partyOn) {
                partyJob = host.scope.launch {
                    while (true) {
                        val url = src.partyUrl()
                        synchronized(host.lock) { if (partyOn && url != null) partyUrl = url }
                        host.recompute()
                        delay(if (url != null) PARTY_URL_MS else PARTY_RETRY_MS)
                    }
                }
            }
        }
        host.recompute()
    }

    /**
     * Whether the party's code should show, with a party playing [here]: a party that has ended
     * (or plays elsewhere) switches it off, so the next one starts without it (called under the lock).
     */
    fun partyWanted(here: Boolean): Boolean {
        if (!here && partyOn) {
            partyOn = false
            partyUrl = null
            partyJob?.cancel()
            partyJob = null
        }
        return partyOn
    }

    /** The link to show as a code now, once it has come (called under the lock, after [partyWanted]). */
    val partyCode: String? get() = partyUrl.takeIf { partyOn }

    /**
     * Turns shuffle the other way: shown at once and sent to the player, which reports it back in
     * a moment. Until then (a few seconds at most) the quick settings show what was asked for.
     */
    private fun toggleShuffle() {
        val src = host.source ?: return
        val on = synchronized(host.lock) {
            val now = shuffleShown() ?: return
            shuffleWanted = !now to host.now() + TRUST_MS
            !now
        }
        host.recompute()
        host.scope.launch {
            if (!src.shuffle(on)) synchronized(host.lock) { shuffleWanted = null }
            host.recompute()
        }
    }

    /** Shuffle as the quick settings show it: what was just asked for, else what the player says. */
    private fun shuffleShown(): Boolean? {
        val reported = host.ui.source.player?.shuffle ?: return null
        stillWanted(shuffleWanted, reported)?.let { return it }
        shuffleWanted = null
        return reported
    }

    /** Whether the switch [entity] shows as on: what was just asked for, else what Home Assistant says; null without a state. */
    private fun switchShown(entity: String): Boolean? {
        val reported = when (host.ui.source.entities[entity]?.state) {
            EntityState.ON -> true
            EntityState.OFF -> false
            else -> null
        }
        stillWanted(switchWanted[entity], reported)?.let { return it }
        switchWanted.remove(entity)
        return reported
    }

    /**
     * What [wanted] asked for (the value, and until when it shows), while [reported] is still
     * something else and that time has not passed; null once it is over.
     */
    private fun stillWanted(wanted: Pair<Boolean, Long>?, reported: Boolean?): Boolean? =
        wanted?.takeIf { (value, until) -> value != reported && host.now() <= until }?.first

    /**
     * How each button stands now, by its place among the buttons. A button whose entity Home
     * Assistant does not know (yet), or has as unavailable, is left out; so is a switch that is
     * neither on nor off, and a button whose condition does not hold (unless it is just saying
     * how its call went: what it did may have ended the condition).
     */
    private fun actionStates(): Map<Int, ActionState> {
        val entities = host.ui.source.entities
        val t = host.now()
        val out = HashMap<Int, ActionState>()
        for ((i, a) in host.settings.quickActions.withIndex()) {
            val kind = a.kind ?: continue
            val state = entities[a.entity]?.state ?: continue
            if (state == EntityState.UNAVAILABLE) continue
            val said = outcome[i]?.takeIf { t < it.second }?.first
            val c = a.condition
            if (c != null && i !in running && said == null && !entities[c.entity].let { e -> c.holds(e?.state, e?.attributes) }) continue
            out[i] = when {
                said != null -> said
                kind == ActionKind.TOGGLE -> when (switchShown(a.entity)) {
                    true -> ActionState.ON
                    false -> ActionState.OFF
                    null -> continue
                }
                else -> ActionState.READY
            }
        }
        return out
    }

    /**
     * What can take the text column for [track], while Music Assistant, which all of it comes
     * from, is connected. A song's entries stay where there is nothing for this song (NONE: still
     * On, said quietly). An episode's and a book's come only with something to show, since most
     * episodes have no transcript.
     */
    private fun columnChoices(track: TrackInfo): Map<QuickItem, ColumnChoice> {
        val source = host.ui.source
        if (source.ma != MaLink.CONNECTED) return emptyMap()
        val s = host.settings
        val words = source.lyrics?.takeIf { it.key == track.key }
        val about = source.about?.takeIf { it.key == track.key }
        // Words follow the track, so it needs a length.
        val follows = track.durationMs != null
        fun choice(on: Boolean, none: Boolean = false) = if (!on) ColumnChoice.OFF else if (none) ColumnChoice.NONE else ColumnChoice.ON
        return buildMap {
            when (track.kind) {
                MediaKind.MUSIC -> {
                    put(QuickItem.LYRICS, choice(s.lyrics, none = !follows || (words != null && words.lyrics == null)))
                    put(QuickItem.ARTIST, choice(s.artistInfo, none = about != null && about.about == null))
                }
                MediaKind.PODCAST -> {
                    if (follows && words?.lyrics != null) put(QuickItem.TRANSCRIPT, choice(s.transcript))
                    if (about?.about != null) put(QuickItem.PODCAST_INFO, choice(s.spokenInfo))
                }
                MediaKind.AUDIOBOOK -> if (about?.about != null) put(QuickItem.BOOK_INFO, choice(s.spokenInfo))
                MediaKind.RADIO -> Unit
            }
        }
    }

    /**
     * How far [track]'s way into the favorites has come: known from Music Assistant, else asked
     * here. Music Assistant's word wins, so a song that became a favorite after all says so.
     */
    private fun favoriteState(track: TrackInfo): FavoriteState =
        if (track.favorite) FavoriteState.DONE else favorite?.takeIf { it.first == track.key }?.second ?: FavoriteState.NONE

    /**
     * What the quick settings need to know: by default what the screen shows now, while working out
     * the screen what it is about to show.
     */
    private fun context(screen: Screen = host.ui.screen): QuickContext {
        val track = (screen as? Screen.Stage)?.track
        return QuickContext(
            pending = pendingView,
            list = listCanShow(track),
            music = track != null,
            favorite = track?.takeIf { host.ui.source.favorites }?.let { favoriteState(it) },
            shuffle = shuffleShown(),
            actions = actionStates(),
            column = track?.let { columnChoices(it) }.orEmpty(),
            party = partyOn.takeIf { host.ui.source.party },
        )
    }

    private fun rows(ctx: QuickContext = context()): List<QuickRow> = QuickMenu.rows(host.settings, ctx, host.texts)

    /**
     * Where [key] stands among [keys]; once it is gone (the favorite when the music stops), the
     * entry that took its place.
     */
    private fun indexOf(keys: List<QuickKey>, key: QuickKey): Int {
        keys.indexOf(key).takeIf { it >= 0 }?.let { return it }
        val after = keys.indexOfFirst { it.item.ordinal > key.item.ordinal || (it.item == key.item && it.action > key.action) }
        return after.takeIf { it >= 0 } ?: (keys.size - 1)
    }

    companion object {
        /** Untouched quick settings close after this long: they are for a moment's choice. */
        const val IDLE_MS = 20_000L

        /** The view chosen in the quick settings is applied this long after the last press. */
        const val SETTLE_MS = 900L

        /** Shuffle or a switch just turned is shown as asked this long at most before it is reported. */
        const val TRUST_MS = 6_000L

        /** How long a button says how its call went before it says again what it does. */
        const val RESULT_MS = 4_000L

        /** While the party's code shows, its link is asked for again this often: Music Assistant renews an expired code. */
        const val PARTY_URL_MS = 60_000L

        /** When the party's link could not be fetched, it is asked for again after this long. */
        const val PARTY_RETRY_MS = 5_000L
    }
}
