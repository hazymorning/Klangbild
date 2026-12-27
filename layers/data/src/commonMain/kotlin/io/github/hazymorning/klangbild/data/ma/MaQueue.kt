package io.github.hazymorning.klangbild.data.ma

import io.github.hazymorning.klangbild.data.formEncode
import io.github.hazymorning.klangbild.domain.Chapter
import io.github.hazymorning.klangbild.domain.Chapters
import io.github.hazymorning.klangbild.domain.MediaKind
import io.github.hazymorning.klangbild.domain.TrackInfo
import io.github.hazymorning.klangbild.json.boolean
import io.github.hazymorning.klangbild.json.double
import io.github.hazymorning.klangbild.json.int
import io.github.hazymorning.klangbild.json.string
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * The part of a queue around its current item: what was played (most recent last), what
 * comes, and how fast the current item plays (a book at 1.5×). [currentItem] and [nextItem] are
 * the current item and the next as Music Assistant gave them, for their words and the sentences
 * about them.
 */
data class QueueWindow(
    val played: List<TrackInfo>,
    val current: TrackInfo?,
    val coming: List<TrackInfo>,
    val speed: Float = 1f,
    val currentItem: QueueItem? = null,
    val nextItem: QueueItem? = null,
)

/**
 * A song, a podcast episode or a book of Music Assistant's queue: its URI and its [media] item as
 * Music Assistant gave it, to ask for its words with and to read what it brought along.
 */
data class QueueItem(
    val uri: String,
    val kind: MediaKind,
    val media: JsonObject,
    /**
     * Whether the audio is about as long as its publisher says, as far as both lengths are known,
     * or null before Music Assistant has opened it. A podcast's host may add ads for each
     * listener, and then no time in the transcript fits.
     */
    val asPublished: Boolean? = null,
) {
    private val metadata: JsonObject? get() = media["metadata"] as? JsonObject

    /** The words a song brought along: [lyrics] plain or with times, [lrcLyrics] with times. */
    val lyrics: String? get() = text("lyrics")
    val lrcLyrics: String? get() = text("lrc_lyrics")

    /** Whether an episode has a transcript, null while its provider can't tell. */
    val hasTranscript: Boolean? get() = metadata?.boolean("has_transcript")

    private fun text(key: String): String? = metadata?.string(key)?.takeIf { it.isNotBlank() }
}

/**
 * Music Assistant's queue as it stands (`player_queues/get`): the current item's index, the
 * current item, the next one (null when nothing follows) and its ID, and how many items it has.
 */
data class QueueState(val index: Int?, val current: TrackInfo?, val next: TrackInfo?, val nextId: String?, val items: Int?)

/**
 * Where Music Assistant's queue stands in its current item: [elapsedMs] in the item's own time at
 * [atMs] on Music Assistant's clock (its wall clock), moving on while [playing].
 */
data class QueuePosition(val elapsedMs: Long, val atMs: Long, val playing: Boolean)

/** Reads Music Assistant's queue items (`player_queues/items`). */
object MaQueue {
    /**
     * How many items before and after the current one are read: enough to find the next two
     * albums and the last few behind, even when every album has twenty songs.
     */
    const val REACH = 40

    /** The offset and limit that read [REACH] items around [currentIndex]. */
    fun range(currentIndex: Int): Pair<Int, Int> {
        val offset = (currentIndex - REACH).coerceAtLeast(0)
        return offset to (currentIndex - offset) + 1 + REACH
    }

    /** The window around [currentIndex] from [items] read from [offset]; [baseUrl] resolves pictures. */
    fun window(items: JsonArray, offset: Int, currentIndex: Int, baseUrl: String): QueueWindow {
        val tracks = items.map { (it as? JsonObject)?.let { o -> track(o, baseUrl) } }
        val at = currentIndex - offset
        return QueueWindow(
            played = tracks.take(at.coerceIn(0, tracks.size)).filterNotNull(),
            current = tracks.getOrNull(at),
            coming = if (at < 0) emptyList() else tracks.drop(at + 1).filterNotNull(),
            speed = (items.getOrNull(at) as? JsonObject)?.let(::speed) ?: 1f,
            currentItem = (items.getOrNull(at) as? JsonObject)?.let(::item),
            nextItem = (items.getOrNull(at + 1) as? JsonObject)?.takeIf { at >= 0 }?.let(::item),
        )
    }

    /** The state of [queue] (`player_queues/get`); [baseUrl] resolves pictures. */
    fun state(queue: JsonObject, baseUrl: String): QueueState {
        val current = queue["current_item"] as? JsonObject
        val next = queue["next_item"] as? JsonObject
        return QueueState(
            index = queue.int("current_index")?.takeIf { it >= 0 },
            current = current?.let { track(it, baseUrl) },
            next = next?.let { track(it, baseUrl) },
            nextId = next?.string("queue_item_id"),
            items = queue.int("items"),
        )
    }

    /**
     * Whether [queue] (`player_queues/get`, or Home Assistant's `get_queue`, which uses the same
     * names) says what comes next. Music Assistant names the next item anew only when the player
     * reports, so right after a skip it is still the item that plays now. An item only follows
     * itself when it repeats, or when the queue does and holds nothing else.
     */
    fun nextKnown(queue: JsonObject): Boolean {
        val next = (queue["next_item"] as? JsonObject)?.string("queue_item_id") ?: return true
        if (next != (queue["current_item"] as? JsonObject)?.string("queue_item_id")) return true
        return when (queue.string("repeat_mode")) {
            "one" -> true
            "all" -> queue.int("items") == 1
            else -> false
        }
    }

    /**
     * Where [queue] (`player_queues/get`) stands in its current item: its elapsed time, in its
     * own time to the fraction of a second, as it was at a moment of Music Assistant's clock;
     * null when it does not say.
     */
    fun position(queue: JsonObject): QueuePosition? {
        val elapsed = queue.double("elapsed_time") ?: return null
        val updated = queue.double("elapsed_time_last_updated") ?: return null
        return QueuePosition(
            elapsedMs = (elapsed * 1_000).roundToLong(),
            atMs = (updated * 1_000).roundToLong(),
            playing = queue.string("state") == "playing",
        )
    }

    /** A queue item that is a song, an episode or a book, by its URI; null for anything else, like a station. */
    fun item(item: JsonObject): QueueItem? {
        val media = item["media_item"] as? JsonObject ?: return null
        val kind = MediaKind.fromType(media.string("media_type"))?.takeIf { it != MediaKind.RADIO } ?: return null
        val uri = media.string("uri")?.takeIf { it.isNotBlank() } ?: return null
        return QueueItem(uri, kind, media, asPublished(media, item["streamdetails"] as? JsonObject))
    }

    /**
     * [QueueItem.asPublished] for [media] and the [stream] that plays it. Music Assistant names
     * the codec once it has opened the audio. Until then the stream only repeats [media]'s length.
     */
    private fun asPublished(media: JsonObject, stream: JsonObject?): Boolean? {
        val codec = (stream?.get("audio_format") as? JsonObject)?.string("codec_type")
        if (codec == null || codec == UNKNOWN_CODEC) return null
        val published = media.double("duration")?.takeIf { it > 0 }
        val played = stream.double("duration")?.takeIf { it > 0 }
        return published == null || played == null || abs(played - published) <= LENGTH_SLACK_S
    }

    /** How fast an item plays: Music Assistant keeps a book's or an episode's speed with its queue item. */
    fun speed(item: JsonObject): Float =
        (item["extra_attributes"] as? JsonObject)?.double("playback_speed")
            ?.takeIf { it in MIN_SPEED..MAX_SPEED }?.toFloat() ?: 1f

    /**
     * One queue item as a track: title (with its version), artists, album and year, picture. A
     * book names its authors and an episode its show where a song names its artists; both bring
     * their chapters. A station's item is the song it plays now, as far as the stream says
     * (title, artist, album and the song's own picture). The station is its source, and the
     * station's picture only comes behind the song's.
     */
    fun track(item: JsonObject, baseUrl: String): TrackInfo? {
        val media = item["media_item"] as? JsonObject
        val name = media?.string("name") ?: item.string("name") ?: return null
        val version = media?.string("version")?.takeIf { it.isNotBlank() }
        val album = media?.get("album") as? JsonObject
        val kind = MediaKind.fromType(media?.string("media_type")) ?: MediaKind.MUSIC
        val isRadio = kind == MediaKind.RADIO
        val stream = item["streamdetails"] as? JsonObject
        val streamTitle = stream?.string("stream_title")?.takeIf { it.isNotBlank() }
        val playing = (stream?.get("stream_metadata") as? JsonObject).takeIf { isRadio }
        val picture = image(item["image"] as? JsonObject, baseUrl)
            ?: image(media?.get("image") as? JsonObject, baseUrl)
            ?: image(album?.get("image") as? JsonObject, baseUrl)
        // The song's own picture, as the stream gives it: before the station's, always. A plain
        // http address outside the home goes through Music Assistant's proxy (Klangbild fetches
        // cleartext only inside the home network).
        val songPicture = playing?.string("image_url")?.let { url ->
            when {
                url.startsWith("https://") || url.startsWith("$baseUrl/") -> url
                url.startsWith("http://") -> "$baseUrl/imageproxy?path=${formEncode(url)}&provider=builtin&size=$PROXY_SIZE"
                else -> null
            }
        }
        val durationMs = (playing?.get("duration") ?: item["duration"]).double()?.takeIf { it > 0 }?.let { (it * 1000).roundToLong() }
        val artists = when (kind) {
            MediaKind.AUDIOBOOK -> names(media?.get("authors"))
            MediaKind.PODCAST -> listOfNotNull((media?.get("podcast") as? JsonObject)?.string("name")?.trim()?.takeIf { it.isNotEmpty() })
            MediaKind.RADIO -> listOfNotNull(playing?.string("artist")?.trim()?.takeIf { it.isNotEmpty() })
            else -> names(media?.get("artists"))
        }
        return TrackInfo(
            title = when {
                isRadio -> playing?.string("title")?.takeIf { it.isNotBlank() } ?: streamTitle ?: name
                version != null -> "$name ($version)"
                else -> name
            },
            artists = artists,
            album = if (isRadio) playing?.string("album")?.takeIf { it.isNotBlank() && !it.equals(name, ignoreCase = true) } else album?.string("name")?.takeIf { it.isNotBlank() },
            year = album?.int("year")?.takeIf { it > 0 && !isRadio },
            durationMs = durationMs,
            artworkUrl = songPicture ?: picture?.url,
            artworkFallbackUrl = if (songPicture != null) picture?.url else picture?.fallback,
            source = if (isRadio) name else null,
            kind = kind,
            chapters = if (kind.spoken) chapters(media, durationMs) else emptyList(),
            favorite = !isRadio && media?.boolean("favorite") == true,
            songPicture = songPicture != null,
            queueItemId = item.string("queue_item_id")?.takeIf { it.isNotBlank() },
        )
    }

    /** Names from a list of artists or authors: objects with a name, or plain strings (a book's authors may be either). */
    private fun names(list: JsonElement?): List<String> =
        (list as? JsonArray)?.mapNotNull { e ->
            when (e) {
                is JsonObject -> e.string("name")
                is JsonPrimitive -> e.takeIf { it.isString }?.content
                else -> null
            }?.trim()?.takeIf { it.isNotEmpty() }
        }?.distinct().orEmpty()

    /** A book's or an episode's chapters (`metadata.chapters`: number, name, start and end in seconds). */
    private fun chapters(media: JsonObject?, durationMs: Long?): List<Chapter> {
        val list = ((media?.get("metadata") as? JsonObject)?.get("chapters") as? JsonArray) ?: return emptyList()
        val raw = list.take(MAX_CHAPTERS).mapNotNull { e ->
            val c = e as? JsonObject ?: return@mapNotNull null
            val start = c.double("start") ?: return@mapNotNull null
            Chapters.Raw(
                position = c.int("position") ?: 0,
                name = c.string("name"),
                start = start,
                end = c.double("end"),
            )
        }
        return Chapters.of(raw, durationMs)
    }

    /** An item's artwork: the URL to load and the one to try when that fails. */
    private class Artwork(val url: String, val fallback: String?)

    /**
     * The artwork of an [image]: a public one (a streaming service's CDN) as it is, with Music
     * Assistant's image proxy behind it; anything else through the proxy only.
     */
    private fun image(image: JsonObject?, baseUrl: String): Artwork? {
        val path = image?.string("path")?.takeIf { it.isNotBlank() } ?: return null
        val proxy = image.string("proxy_id")?.takeIf { it.isNotBlank() }?.let { "$baseUrl/imageproxy/$it?size=$PROXY_SIZE" }
        val remote = image.boolean("remotely_accessible") == true &&
            (path.startsWith("https://") || path.startsWith("http://"))
        return when {
            remote -> Artwork(path, proxy)
            proxy != null -> Artwork(proxy, null)
            else -> null
        }
    }

    /** Size asked of the proxy; the artwork loader tries a larger one first. */
    private const val PROXY_SIZE = 512

    /** Music Assistant plays spoken word from half to three times as fast. */
    private const val MIN_SPEED = 0.5
    private const val MAX_SPEED = 3.0

    /** More chapters than any book has; a list longer than this is cut, never trusted to be small. */
    private const val MAX_CHAPTERS = 1_000

    /** The audio of an episode as published is within a few seconds of the length its feed gives, and an ad is longer than this. */
    private const val LENGTH_SLACK_S = 8.0

    /** What Music Assistant calls a codec it doesn't know (yet). */
    private const val UNKNOWN_CODEC = "?"
}
