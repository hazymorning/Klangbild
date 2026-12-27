package io.github.hazymorning.klangbild.data.ha

import io.github.hazymorning.klangbild.data.ha.TrackMatch.sameItem
import io.github.hazymorning.klangbild.data.ha.TrackMatch.sameTitle
import io.github.hazymorning.klangbild.data.orNull
import io.github.hazymorning.klangbild.data.ma.MaAbout
import io.github.hazymorning.klangbild.data.ma.MaAuthException
import io.github.hazymorning.klangbild.data.ma.MaClient
import io.github.hazymorning.klangbild.data.ma.MaLyrics
import io.github.hazymorning.klangbild.data.ma.MaPosition
import io.github.hazymorning.klangbild.data.ma.MaQueue
import io.github.hazymorning.klangbild.data.ma.MaUnknownCommandException
import io.github.hazymorning.klangbild.data.ma.QueueItem
import io.github.hazymorning.klangbild.data.ma.QueueState
import io.github.hazymorning.klangbild.data.ma.QueueWindow
import io.github.hazymorning.klangbild.domain.EntityState
import io.github.hazymorning.klangbild.domain.KnownAbout
import io.github.hazymorning.klangbild.domain.KnownLyrics
import io.github.hazymorning.klangbild.domain.MaLink
import io.github.hazymorning.klangbild.domain.MediaKind
import io.github.hazymorning.klangbild.domain.PlayerSnapshot
import io.github.hazymorning.klangbild.domain.PlayerStatus
import io.github.hazymorning.klangbild.domain.QueueInfo
import io.github.hazymorning.klangbild.domain.QueuePlace
import io.github.hazymorning.klangbild.domain.TrackInfo
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlin.concurrent.Volatile

/** How often [QueueReader] reads the queue and how long it waits; shorter in tests. */
data class QueueTiming(
    /** How often the queue is read again while music plays. */
    val refreshMs: Long = 60_000L,
    /** How long a new track may wait for Music Assistant's queue to describe it. */
    val detailsWaitMs: Long = 2_000L,
    /**
     * How long after a new track's first read the queue is read once more. Music Assistant's
     * players report about once a second while they play; this leaves a margin.
     */
    val settleMs: Long = 2_500L,
    /** How often Music Assistant itself is asked for its queue while a track plays. */
    val maQueueMs: Long = 15_000L,
    /**
     * How often Music Assistant itself is asked where the song stands while it plays: about as
     * often as its players report, and each report can be a little late ([PositionReports]).
     */
    val positionMs: Long = 5_000L,
    /** Home Assistant reports a track change in several updates; the queue is read once they have settled. */
    val burstMs: Long = 350L,
)

/**
 * The queue around the song that plays, for a Music Assistant player: Home Assistant's
 * `get_queue` (what comes next, full-size artwork, the album's year, the artists one by one)
 * and, with Music Assistant itself set up ([ma]), the whole queue around the current item, the
 * words of the song or the episode that plays ([MaLyrics]) and a few sentences about the song's
 * artist, the episode or the book ([MaAbout]). One read at a time: a new song cancels the read
 * under way, so quick skips leave nothing running. A Music Assistant song waits for its queue to
 * describe it ([awaitsDetails]), and the song is enriched with what the queue knows ([enrich]),
 * its position too: Home Assistant rounds it down to whole seconds, Music Assistant does not
 * ([MaPosition]).
 *
 * It shares [HaSource]'s [lock]; what it learns it hands on by [publish].
 */
internal class QueueReader(
    private val scope: CoroutineScope,
    private val connection: HaConnection,
    /** The speaker whose queue is read: the one shown (none while "This TV" is not found yet). */
    private val entity: () -> String?,
    private val baseUrl: String,
    private val ma: MaClient?,
    private val now: () -> Long,
    /** The player as Home Assistant last reported it. */
    private val latest: () -> PlayerSnapshot?,
    /** The player as last published (while a new song waits, still the one before). */
    private val shown: () -> PlayerSnapshot?,
    private val lock: SynchronizedObject,
    private val timing: QueueTiming,
    /** Publishes the source's state anew. */
    private val publish: () -> Unit,
) {
    private var queuePoller: Job? = null
    private var maPoller: Job? = null
    private var positionPoller: Job? = null

    /** The one queue read under way: a newer track cancels it (quick skips leave nothing running). */
    private var queueJob: Job? = null
    @Volatile private var queue: QueueInfo? = null
    @Volatile private var window: QueueWindow? = null

    /** The track [queue] and [window] were read for ([TrackMatch.looseKey]). */
    @Volatile private var queueReadFor: String? = null

    /** The track that plays ([TrackMatch.looseKey]). */
    @Volatile private var trackKey: String? = null

    /** How the link to Music Assistant itself stands, as its last answer showed. */
    @Volatile var maLink: MaLink? = null
        private set

    /**
     * Home Assistant answered the last `get_queue` (null: not asked yet). A player without a
     * queue is not asked again until its track changes, and its songs do not wait for one.
     */
    @Volatile private var queueWorks: Boolean? = null

    /** The song that waits for the queue to describe it, since when, and what publishes it when the wait is over. */
    private var awaited: String? = null
    private var awaitedSince = 0L
    private var awaitEnd: Job? = null

    /** A station's pictures, ranked and steady while a song plays (only touched while publishing). */
    private val stationPictures = StationPictures()

    /** The words of what plays and of what is up next, from Music Assistant itself. */
    private val lyrics: MaLyrics? = ma?.let { MaLyrics(it, scope, now, publish) }

    /** What was last known of the words of the track that plays (only touched while publishing). */
    private var lastLyrics: KnownLyrics? = null

    /** What Music Assistant can tell about what plays and about what is up next. */
    private val about: MaAbout? = ma?.let { MaAbout(it, scope, now, publish) }

    /** What was last known about the track that plays (only touched while publishing). */
    private var lastAbout: KnownAbout? = null

    /** Where the song that plays stands, from Music Assistant's queue as it stands. */
    private val maPosition: MaPosition? = ma?.let { client ->
        MaPosition(
            client,
            scope,
            now,
            song = { trackKey },
            queue = { key -> maQueueId(queueFor(key))?.let { queueAsItStands(client, it)?.first } },
            changed = publish,
        )
    }

    /**
     * What comes next as Music Assistant itself has it, for the track [key]: [next] (null: nothing
     * follows), and the [shape] of the queue that said so.
     */
    private class MaNext(val key: String, val next: TrackInfo?, val shape: QueueShape)

    /** Where Music Assistant's queue stood: the current item's index, the next item's ID and how many items it had. */
    private data class QueueShape(val index: Int?, val nextId: String?, val items: Int?)

    @Volatile private var maNext: MaNext? = null

    /** When Music Assistant's queue was last read, and for which of Home Assistant's queues. */
    private var windowReadAt = 0L
    private var windowReadFor: WindowBasis? = null

    /** Home Assistant's queue as a read of Music Assistant's was made for: its ID, its current index and the next track. */
    private data class WindowBasis(val queueId: String?, val currentIndex: Int?, val nextKey: String?)

    private fun basisOf(q: QueueInfo) = WindowBasis(q.queueId, q.currentIndex, q.next?.key)

    fun start() {
        queuePoller = scope.launch {
            ma?.let {
                maLink = it.check()
                publish()
            }
            // Light periodic refresh: the queue can change without the track changing. It is asked
            // only of a Music Assistant player that has a queue, and only while it plays.
            while (isActive) {
                delay(timing.refreshMs)
                val p = shown()
                if (p?.status == PlayerStatus.PLAYING && p.isMusicAssistant && queueWorks == true) startReread()
            }
        }
        // Home Assistant hears nothing of a queue changed while the same song plays (a song added
        // to play next, the order changed): Music Assistant itself is asked, if it is set up.
        maPoller = ma?.let { client ->
            scope.launch {
                while (isActive) {
                    delay(timing.maQueueMs)
                    val p = shown()
                    if (p?.status == PlayerStatus.PLAYING && p.isMusicAssistant && queueWorks == true) startMaCheck(client)
                }
            }
        }
        positionPoller = maPosition?.let { position ->
            scope.launch {
                while (isActive) {
                    delay(timing.positionMs)
                    val p = shown()
                    if (p?.status == PlayerStatus.PLAYING && p.isMusicAssistant) position.ask()
                }
            }
        }
    }

    fun stop() {
        queuePoller?.cancel()
        maPoller?.cancel()
        positionPoller?.cancel()
        queueJob?.cancel()
        maPosition?.stop()
        awaitEnd?.cancel()
        lyrics?.stop()
        about?.stop()
    }

    /**
     * Another speaker shows (this TV's own, or back to the one chosen): what was read belongs to
     * the one before, and its read under way is canceled (called under the [lock]).
     */
    fun retarget() {
        queueJob?.cancel()
        maPosition?.forget()
        awaitEnd?.cancel()
        queue = null
        window = null
        queueReadFor = null
        trackKey = null
        maNext = null
        queueWorks = null
        awaited = null
        windowReadFor = null
    }

    /** The song [key] plays on [player]: a new one starts its queue's read (called under the [lock]). */
    fun onTrack(key: String, player: PlayerSnapshot) {
        if (key == trackKey) return
        // What Music Assistant itself said comes next belonged to the song before (the same
        // song again later has a queue of its own).
        maNext = null
        trackKey = key
        if (player.isMusicAssistant) {
            startFirstRead()
            // Where the new song stands is asked at once: its first lines may come soon.
            maPosition?.askAnew()
        }
    }

    /** Whether the queue has been read for the song [key]. */
    fun knows(key: String?): Boolean = key != null && queueReadFor == key

    /** The queue as read for the song [key], if it has been. */
    fun queueFor(key: String?): QueueInfo? = queue?.takeIf { knows(key) }

    /** Music Assistant's queue around the song [key], if it has been read. */
    fun windowFor(key: String?): QueueWindow? = window?.takeIf { knows(key) }

    /**
     * Whether the song [key] on [p] waits for Music Assistant's queue: Home Assistant reports a
     * new song first with a small picture (512 px) and without the album's year, and the queue
     * tells the rest a moment later. A song the queue has described or announced as next does not
     * wait, nor does a player whose queue does not answer; none waits longer than [QueueTiming.detailsWaitMs].
     */
    fun awaitsDetails(p: PlayerSnapshot, key: String, t: Long): Boolean {
        val track = p.track
        if (track == null || !p.isMusicAssistant || queueWorks == false || queueReadFor == key || announced(track) != null) {
            awaited = null
            return false
        }
        if (awaited != key) {
            awaited = key
            awaitedSince = t
            awaitEnd?.cancel()
            awaitEnd = scope.launch {
                delay(timing.detailsWaitMs)
                publish()
            }
        }
        return t - awaitedSince < timing.detailsWaitMs
    }

    /**
     * What Music Assistant knows of the words of [track], which plays: a song's lyrics, found by
     * the URI Home Assistant names as what plays, else by the queue's item ([itemOf]), or an
     * episode's transcript, found by the queue's item, which also tells whether its times fit.
     * Null while nothing is known. What was known of [track] stays while the queue says nothing.
     */
    fun lyricsOf(track: TrackInfo, entity: EntityState?, w: QueueWindow?): KnownLyrics? {
        val loader = lyrics ?: return null
        val item = itemOf(track, entity, w)
        val named = entity?.string("media_content_id")?.takeIf { it.contains("://") && track.kind == MediaKind.MUSIC }
        val words = (named ?: item?.uri)?.let(loader::known)
        val asPublished = if (track.kind == MediaKind.PODCAST) item?.asPublished else true
        if (words != null && (words.lyrics == null || asPublished != null)) {
            // Words still sung after the track has ended were timed for another recording: none.
            val length = track.durationMs
            val fitting = words.lyrics?.takeIf { asPublished == true && (length == null || it.fit(length)) }
            lastLyrics = KnownLyrics(track.key, fitting, words.tooOld)
        }
        return lastLyrics?.takeIf { it.key == track.key }
    }

    /**
     * What Music Assistant can tell about [track], which plays: about a song's first artist, or
     * about the episode or the book itself, by the queue's item ([itemOf]). Null while nothing is
     * known. What was known about [track] stays while the queue says nothing.
     */
    fun aboutOf(track: TrackInfo, entity: EntityState?, w: QueueWindow?): KnownAbout? {
        val known = itemOf(track, entity, w)?.let { about?.known(it) }
        if (known != null) lastAbout = KnownAbout(track.key, known.about)
        return lastAbout?.takeIf { it.key == track.key }
    }

    /** The queue's current item when it is [track], by the URI Home Assistant names as what plays or by its title. */
    private fun itemOf(track: TrackInfo, entity: EntityState?, w: QueueWindow?): QueueItem? = w?.currentItem?.takeIf { item ->
        item.kind == track.kind && (entity?.string("media_content_id") == item.uri || w.current?.let { sameTitle(it.title, track.title) } == true)
    }

    /**
     * What comes next: Home Assistant's word ([q]), unless Music Assistant itself has since said
     * otherwise for the song [key] (the queue changed while it plays). The same song keeps Home
     * Assistant's description, the one it brings when it starts, with Music Assistant's own
     * picture ([pictured]), the one it shows when it plays.
     */
    fun nextOf(q: QueueInfo?, key: String?): TrackInfo? {
        val ha = q?.next
        val mine = maNext?.takeIf { q != null && it.key == key } ?: return ha?.pictured(windowFor(key)?.coming?.firstOrNull())
        val next = mine.next ?: return null
        return if (ha != null && ha.kind == next.kind && sameTitle(ha.title, next.title)) ha.pictured(next) else next
    }

    /**
     * Where the song [key] stands in its queue: as Music Assistant itself last told while it
     * plays (songs added or removed since Home Assistant's read), else as Home Assistant's [q] says.
     */
    fun placeOf(q: QueueInfo?, key: String?): QueuePlace? {
        val shape = maNext?.takeIf { q != null && it.key == key }?.shape
        return shape?.let { QueuePlace.of(it.index, it.items) } ?: q?.place
    }

    /**
     * This song with the picture Music Assistant's own queue has for it ([own], when it is the
     * same song), at the address Klangbild reaches Music Assistant by, as Cover Flow's cards and
     * the list have it. Home Assistant's picture stays behind it: its address is the one Music
     * Assistant reports for itself, which this TV may not reach.
     */
    private fun TrackInfo.pictured(own: TrackInfo?): TrackInfo {
        val url = own?.takeIf { it.kind == kind && sameTitle(it.title, title) }?.artworkUrl ?: return this
        return copy(artworkUrl = url, artworkFallbackUrl = own.artworkFallbackUrl ?: artworkUrl)
    }

    /**
     * The song Music Assistant's queue announced as next, when [track] is it: described before
     * its own read (music only; a book's or an episode's chapters come with that read).
     */
    private fun announced(track: TrackInfo): TrackInfo? =
        queue?.next?.takeIf { it.kind == MediaKind.MUSIC && track.kind == MediaKind.MUSIC && sameTitle(it.title, track.title) }

    /**
     * Prefer the queue's richer data when it describes the same track (or announced it as next,
     * before its own read); Music Assistant's own queue adds a book's authors, an episode's show,
     * the chapters, the speed, the position without Home Assistant's rounding, and the picture at
     * the address Klangbild reaches it by. [skewMs] is the local clock minus Home Assistant's, the
     * one the position is published on.
     */
    fun enrich(p: PlayerSnapshot, skewMs: Long): PlayerSnapshot {
        val detailed = details(p)
        val track = detailed.track ?: return detailed
        return maPosition?.appliedTo(detailed, TrackMatch.looseKey(track), skewMs) ?: detailed
    }

    private fun details(p: PlayerSnapshot): PlayerSnapshot {
        val track = p.track ?: return p
        if (track.kind == MediaKind.RADIO) return enrichStation(p, track)
        val known = queueReadFor == TrackMatch.looseKey(track)
        val current = (if (known) queue?.current else announced(track)) ?: return p
        if (!sameTitle(current.title, track.title)) return p
        val w = window?.takeIf { w -> known && w.current?.let { sameTitle(it.title, track.title) } == true }
        val mine = w?.current
        // Music Assistant's own picture of the song: its current item, or the next one of the
        // queue read before while the song is only announced.
        val own = if (known) mine else window?.coming?.firstOrNull()?.takeIf { it.kind == track.kind && sameTitle(it.title, track.title) }
        return p.copy(
            track = track.copy(
                artists = current.artists.ifEmpty { mine?.artists.orEmpty() }.ifEmpty { track.artists },
                album = track.album ?: current.album,
                // Only a queue knows the album's year: Home Assistant's, else Music Assistant's own.
                year = current.year ?: mine?.year ?: track.year,
                artworkUrl = own?.artworkUrl ?: current.artworkUrl ?: track.artworkUrl,
                // Behind it Music Assistant's proxy for a service's picture, else Home Assistant's
                // own where it offers one, which works as long as Home Assistant does.
                artworkFallbackUrl = own?.artworkFallbackUrl ?: track.artworkFallbackUrl ?: track.artworkUrl,
                source = current.source ?: track.source,
                kind = listOf(track.kind, mine?.kind, current.kind).firstOrNull { it != null && it != MediaKind.MUSIC } ?: MediaKind.MUSIC,
                chapters = mine?.chapters.orEmpty(),
                favorite = mine?.favorite == true,
            ),
            speed = w?.speed ?: p.speed,
        )
    }

    /**
     * A station: the queue names the station, and a name in the album's place that is not the
     * station's is the song's album. The picture is [StationPictures]' choice from what is
     * offered: the song's picture from Music Assistant's own queue, Home Assistant's picture
     * (Music Assistant's choice of the moment) and the station's from the queue.
     */
    private fun enrichStation(p: PlayerSnapshot, track: TrackInfo): PlayerSnapshot {
        val known = queueReadFor == TrackMatch.looseKey(track)
        val mine = window?.current?.takeIf { known && it.kind == MediaKind.RADIO && sameTitle(it.title, track.title) }
        val item = queue?.current?.takeIf { known && it.kind == MediaKind.RADIO }
        val station = item?.source ?: mine?.source ?: track.source
        val album = track.album ?: mine?.album ?: track.source?.takeIf { known && station != null && !it.equals(station, ignoreCase = true) }
        val picture = stationPictures.choose(
            TrackMatch.looseKey(track),
            listOfNotNull(
                mine?.takeIf { it.songPicture }?.artworkUrl?.let { StationPictures.Offer(it, mine.artworkFallbackUrl, StationPictures.Rank.SONG, certain = true) },
                track.artworkUrl?.let { url ->
                    // Home Assistant serves the station's picture through its own proxy; an address of its own is the song's.
                    val rank = if (HaUrls.isPlayerProxy(url)) StationPictures.Rank.UNKNOWN else StationPictures.Rank.SONG
                    StationPictures.Offer(url, track.artworkFallbackUrl, rank)
                },
                item?.artworkUrl?.let { StationPictures.Offer(it, item.artworkFallbackUrl, StationPictures.Rank.STATION, certain = true) },
            ),
        )
        return p.copy(track = track.copy(album = album, artworkUrl = picture?.url, artworkFallbackUrl = picture?.fallback, source = station))
    }

    /** Asks Music Assistant what comes next, unless a queue read is under way (a new song cancels the question). */
    private fun startMaCheck(client: MaClient) {
        synchronized(lock) {
            if (queueJob?.isActive == true) return
            queueJob = scope.launch { checkMaQueue(client) }
        }
    }

    /**
     * What Music Assistant itself says comes next, while the song Home Assistant described plays,
     * and the songs to come with it, read anew each time: a song moved further down keeps the
     * next one and the count, and Music Assistant tells of no change otherwise. Only what has
     * changed is published.
     */
    private suspend fun checkMaQueue(client: MaClient) {
        val key = trackKey ?: return
        val q = queueFor(key) ?: return
        val id = maQueueId(q) ?: return
        val (answer, state) = queueAsItStands(client, id) ?: return
        val shape = QueueShape(state.index, state.nextId, state.items)
        val same = maNext?.let { it.key == key && it.shape == shape } == true
        val read = state.index?.let { windowAt(client, id, it) }?.takeIf { matches(it, state.current) }
        if (trackKey != key) return
        if (same && (read == null || read == window)) return
        maNext = MaNext(key, if (MaQueue.nextKnown(answer)) state.next else read?.coming?.firstOrNull(), shape)
        if (read != null) {
            window = read
            want(read)
        }
        publish()
    }

    /**
     * Music Assistant's queue [id] as it stands (`player_queues/get`): its answer and what that
     * says. Null when it cannot be read, and when Music Assistant has moved on to another item
     * than Home Assistant reports, whose own read follows.
     */
    private suspend fun queueAsItStands(client: MaClient, id: String): Pair<JsonObject, QueueState>? {
        val answer = try {
            client.queue(id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: MaUnknownCommandException) {
            // A version that cannot say: it is not asked again.
            maPoller?.cancel()
            positionPoller?.cancel()
            null
        } catch (_: Exception) {
            null
        } ?: return null
        val state = MaQueue.state(answer, client.baseUrl)
        val current = state.current ?: return null
        val shown = latest()?.track ?: return null
        return (answer to state).takeIf { sameItem(current, shown) }
    }

    /** The id Music Assistant knows the queue [q] by, else the player's active queue. */
    private fun maQueueId(q: QueueInfo?): String? = q?.queueId ?: latest()?.activeQueue

    /** Reads the queue for a new track, canceling a read under way for the one before. */
    private fun startFirstRead() {
        synchronized(lock) {
            queueJob?.cancel()
            queueJob = scope.launch { readQueue(reread = false) }
        }
    }

    /** Reads the queue of the track that plays again, unless a read is under way. */
    private fun startReread() {
        synchronized(lock) {
            if (queueJob?.isActive == true) return
            queueJob = scope.launch { readQueue(reread = true) }
        }
    }

    /**
     * Reads the queue for the track that plays. A first read is skipped when the track's queue is
     * known; it reads once more after [QueueTiming.settleMs]. A [reread] that fails keeps what is known.
     */
    private suspend fun readQueue(reread: Boolean) {
        val key = trackKey ?: return
        if (!reread && queueReadFor == key) return
        delay(timing.burstMs)
        if (trackKey != key) return
        val target = entity() ?: return
        val response = orNull { connection.callService("music_assistant", "get_queue", target, returnResponse = true) }
        queueWorks = response != null
        // No answer (a source without a queue, like a streaming app playing on the speaker directly):
        // nothing is known to follow. A periodic refresh that fails keeps what is known.
        val again = reread && queueReadFor == key
        val parsed = response?.let { PlayerParser.queue(it, target, baseUrl) }
        if (parsed == null && again) return
        // Music Assistant's queue is read again only when something moved, or for spoken word,
        // whose speed can change at any time.
        val read = parsed?.let { q -> if (!again || windowStale(q)) readWindow(q) else window } ?: window.takeIf { again }
        if (trackKey != key) return
        // Right after a skip only Music Assistant's own queue, if it is set up, says what comes next.
        queue = if (parsed?.nextKnown == false) parsed.copy(next = read?.coming?.firstOrNull()) else parsed
        window = read
        queueReadFor = key
        read?.let(::want)
        publish()
        if (again || parsed == null) return
        // Music Assistant names the next item anew only when the player reports after the new one
        // has started: a queue replaced as it starts still names the old queue's next for a moment.
        delay(timing.settleMs)
        if (trackKey != key) return
        readQueue(reread = true)
        // A book's or an episode's chapters may follow a moment after it starts (Music Assistant 2.11).
        val current = window?.current
        if (current != null && current.kind.spoken && current.chapters.isEmpty()) {
            delay(CHAPTERS_AGAIN_MS)
            if (trackKey == key) readQueue(reread = true)
        }
    }

    /** Has the words of what plays and of what is up next looked up, and what there is to say about them; never waited for. */
    private fun want(w: QueueWindow) {
        val items = listOfNotNull(w.currentItem, w.nextItem)
        lyrics?.want(items)
        about?.want(items)
    }

    /** Whether Music Assistant's queue is worth reading again: it moved, it is old, or it is spoken word. */
    private fun windowStale(q: QueueInfo): Boolean =
        basisOf(q) != windowReadFor ||
            now() - windowReadAt > WINDOW_MAX_AGE_MS ||
            q.current?.kind?.spoken == true ||
            window?.current?.kind?.spoken == true

    /**
     * The whole queue around the current item, from Music Assistant itself (if set up), but only
     * if it is the same item Home Assistant reports (the queue may have moved in between).
     */
    private suspend fun readWindow(q: QueueInfo): QueueWindow? {
        val client = ma ?: return null
        val id = maQueueId(q) ?: return null
        val index = q.currentIndex ?: return null
        val w = windowAt(client, id, index) ?: return null
        windowReadFor = basisOf(q)
        return w.takeIf { matches(it, q.current) }
    }

    /** Whether [w] is the queue around [current] (the queue may have moved on in between). */
    private fun matches(w: QueueWindow, current: TrackInfo?): Boolean {
        val a = w.current
        return a != null && current != null && sameItem(a, current)
    }

    /** Queue [id] around [index] as Music Assistant has it; null when it cannot be read. */
    private suspend fun windowAt(client: MaClient, id: String, index: Int): QueueWindow? {
        val (offset, limit) = MaQueue.range(index)
        return try {
            MaQueue.window(client.items(id, offset, limit), offset, index, client.baseUrl).also {
                maLink = MaLink.CONNECTED
                windowReadAt = now()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: MaAuthException) {
            maLink = MaLink.AUTH_FAILED
            null
        } catch (_: Exception) {
            maLink = MaLink.UNREACHABLE
            null
        }
    }

    companion object {
        /** Music Assistant's queue is read again after this long even when nothing seems to have moved. */
        const val WINDOW_MAX_AGE_MS = 5 * 60_000L

        /** A book without chapters is asked once more after this long. */
        const val CHAPTERS_AGAIN_MS = 10_000L
    }
}
