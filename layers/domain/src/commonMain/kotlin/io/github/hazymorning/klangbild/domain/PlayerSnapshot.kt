package io.github.hazymorning.klangbild.domain

/** Playback state of the speaker, independent of Home Assistant's string values. */
enum class PlayerStatus { PLAYING, PAUSED, BUFFERING, IDLE, OFF, UNAVAILABLE, UNKNOWN }

/** Music plays, or is about to while the speaker fills its buffer. */
val PlayerStatus?.sounding: Boolean get() = this == PlayerStatus.PLAYING || this == PlayerStatus.BUFFERING

/**
 * One consistent view of the speaker. [positionMs] was valid at [positionAtEpochMs]
 * (wall clock of the *server*); [Progress.positionAt] extrapolates from there.
 */
data class PlayerSnapshot(
    val status: PlayerStatus,
    val track: TrackInfo?,
    val positionMs: Long? = null,
    val positionAtEpochMs: Long? = null,
    val friendlyName: String? = null,
    /** Music Assistant's queue id while Music Assistant drives the player, to read its queue. */
    val activeQueue: String? = null,
    val isMusicAssistant: Boolean = false,
    /** Entity ids of the other speakers playing in sync with this one (this one excluded). */
    val groupMembers: List<String> = emptyList(),
    /** Volume 0..1, null when the player does not report one (a group: the members' average). */
    val volume: Float? = null,
    val muted: Boolean = false,
    /** The entity is a Music Assistant group player ("Ground floor"), not a speaker. */
    val isGroupPlayer: Boolean = false,
    /**
     * How fast the track plays (a book at 1.5×). Only Music Assistant itself knows this; the
     * position runs at this pace.
     */
    val speed: Float = 1f,
    /** Shuffle on or off; null when the player cannot shuffle. */
    val shuffle: Boolean? = null,
    /** What the player lets the remote do. */
    val abilities: PlayerAbilities = PlayerAbilities(),
    /**
     * Music Assistant's address as it reports it in the player's picture (`http://host:8095`),
     * which the setup page suggests; null when the picture doesn't give it away.
     */
    val maAddress: String? = null,
)

/**
 * What a player lets the remote do, from Home Assistant's supported features: only what it
 * supports is offered and called. A player that does not say is taken to support everything.
 */
data class PlayerAbilities(
    val play: Boolean = true,
    val pause: Boolean = true,
    val seek: Boolean = true,
    val next: Boolean = true,
    val previous: Boolean = true,
    /** Volume up and down (by steps, or by setting the level). */
    val volume: Boolean = true,
    val shuffle: Boolean = true,
)

/** The speakers playing together with the configured one. */
data class SpeakerGroup(
    /** Name of the configured speaker. */
    val self: String?,
    /** Names of the others, in Home Assistant's order; null where a name is not known (yet). */
    val others: List<String?>,
    /** The group's own name, when it has one (a Music Assistant group player). */
    val name: String? = null,
    /** Every speaker of the house plays along. */
    val everywhere: Boolean = false,
)

/** What Music Assistant's queue adds on top of the player entity. */
data class QueueInfo(
    val current: TrackInfo?,
    val next: TrackInfo?,
    /** False right after a skip, while Music Assistant still names the item that plays as the next one: [next] leaves it out. */
    val nextKnown: Boolean = true,
    /**
     * Name of the queue the speaker plays from: its own, or that of a group player it
     * plays in, whose members do not list each other in `group_members`.
     */
    val name: String? = null,
    /** Music Assistant's id of the queue and the current item's place in it (to read the whole queue). */
    val queueId: String? = null,
    val currentIndex: Int? = null,
    /** How many items the queue holds. */
    val items: Int? = null,
) {
    /** Where the current item stands in the queue; null when the queue doesn't say. */
    val place: QueuePlace? get() = QueuePlace.of(currentIndex, items)
}

/** Where a track stands in its queue: the [number]th (from 1) of [count] items. */
data class QueuePlace(val number: Int, val count: Int) {
    companion object {
        /** The place of the item at [index] (from 0) in a queue of [items]; null unless both are known and agree. */
        fun of(index: Int?, items: Int?): QueuePlace? =
            if (index == null || items == null || index < 0 || index >= items) null else QueuePlace(index + 1, items)
    }
}
