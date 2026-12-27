package io.github.hazymorning.klangbild.config

import io.github.hazymorning.klangbild.color.Appearance
import io.github.hazymorning.klangbild.domain.EntityId
import io.github.hazymorning.klangbild.domain.LinkState
import io.github.hazymorning.klangbild.domain.MaLink
import io.github.hazymorning.klangbild.domain.MediaKind
import io.github.hazymorning.klangbild.domain.SleepChoice
import io.github.hazymorning.klangbild.domain.SpeakerLink
import io.github.hazymorning.klangbild.domain.UpdateInfo
import io.github.hazymorning.klangbild.domain.UpdateState
import io.github.hazymorning.klangbild.text.AppLanguage
import io.github.hazymorning.klangbild.text.Plurals
import io.github.hazymorning.klangbild.text.StringId
import io.github.hazymorning.klangbild.text.Strings
import io.github.hazymorning.klangbild.text.Texts

/** The groups of the settings, in order: the menu's first level. [about] says what is in one. */
enum class MenuSection(val title: StringId, val about: StringId) {
    PICTURE(Strings.sectionPicture, Strings.aboutSectionPicture),
    INFO(Strings.sectionInfo, Strings.aboutSectionInfo),
    LIGHTS(Strings.sectionLights, Strings.aboutSectionLights),
    REMOTE(Strings.sectionRemote, Strings.aboutSectionRemote),
    TIMER(Strings.sectionTimer, Strings.aboutSectionTimer),
    SYSTEM(Strings.sectionSystem, Strings.aboutSectionSystem),
}

/** What a setting can need set up on the phone before it works. */
internal enum class Prerequisite {
    MUSIC_ASSISTANT,

    /** The lights behind the TV. */
    LIGHTS,

    /** Values of one's own for the status line. */
    VALUES,

    /** Speakers in other rooms. */
    OTHER_ROOMS,
    PRESENCE_SENSORS,
    ;

    /** Whether [s] still lacks it. */
    fun missingIn(s: Settings): Boolean = when (this) {
        MUSIC_ASSISTANT -> !s.hasMusicAssistant
        LIGHTS -> !s.roomLights.isSet
        VALUES -> s.ownValues.isEmpty()
        OTHER_ROOMS -> s.otherRooms.isEmpty()
        PRESENCE_SENSORS -> s.presenceSensors.isEmpty()
    }
}

/** What a setting needs set up first ([what]), and what its line says until then: its [value] and the explanation ([about]). */
internal class Needs(val what: Prerequisite, val value: StringId, val about: StringId)

/**
 * One setting, in its group's order; [label] is null for a line named after what it connects to.
 * A setting that [needs] something set up first is dimmed until then, and OK sets it up.
 */
enum class MenuEntry(val section: MenuSection, val label: StringId?, internal val needs: Needs? = null) {
    VIEW(MenuSection.PICTURE, Strings.entryView),
    QUEUE(MenuSection.PICTURE, Strings.entryQueue),
    APPEARANCE(MenuSection.PICTURE, Strings.entryAppearance),
    BACKGROUND(MenuSection.PICTURE, Strings.entryBackground),
    INTENSITY(MenuSection.PICTURE, Strings.entryIntensity),
    MOTION(MenuSection.PICTURE, Strings.entryMotion),
    CLOCK(MenuSection.INFO, Strings.entryClock),
    PROGRESS_BAR(MenuSection.INFO, Strings.entryProgress),
    NEXT(MenuSection.INFO, Strings.entryNext),
    TRACK_NUMBER(MenuSection.INFO, Strings.entryTrackNumber),
    ALBUM(MenuSection.INFO, Strings.entryAlbum),
    GROUP(MenuSection.INFO, Strings.entryGroup),
    VOLUME(MenuSection.INFO, Strings.entryVolume),
    VALUES(MenuSection.INFO, Strings.entryValues, Needs(Prerequisite.VALUES, Strings.setUp, Strings.aboutValuesSetUp)),
    NOTIFICATIONS(MenuSection.INFO, Strings.entryNotifications),
    LYRICS(MenuSection.INFO, Strings.entryLyrics, Needs(Prerequisite.MUSIC_ASSISTANT, Strings.needsMusicAssistant, Strings.aboutLyricsSetUp)),
    // "Needs Music Assistant" would not fit beside these labels in German.
    LYRICS_DELAY(MenuSection.INFO, Strings.entryLyricsDelay, Needs(Prerequisite.MUSIC_ASSISTANT, Strings.setUp, Strings.aboutLyricsSetUp)),
    ARTIST_INFO(MenuSection.INFO, Strings.entryArtistInfo, Needs(Prerequisite.MUSIC_ASSISTANT, Strings.setUp, Strings.aboutArtistInfoSetUp)),
    TRANSCRIPT(MenuSection.INFO, Strings.entryTranscript, Needs(Prerequisite.MUSIC_ASSISTANT, Strings.setUp, Strings.aboutTranscriptSetUp)),
    SPOKEN_INFO(MenuSection.INFO, Strings.entrySpokenInfo, Needs(Prerequisite.MUSIC_ASSISTANT, Strings.setUp, Strings.aboutSpokenInfoSetUp)),
    BRIGHTNESS(MenuSection.LIGHTS, Strings.entryBrightness, Needs(Prerequisite.LIGHTS, Strings.setUp, Strings.aboutLightsSetUp)),
    OFF_LIGHTS(MenuSection.LIGHTS, Strings.entryOffLights, Needs(Prerequisite.LIGHTS, Strings.setUp, Strings.aboutLightsSetUp)),
    REMOTE(MenuSection.REMOTE, Strings.entryRemote),
    UP_DOWN(MenuSection.REMOTE, Strings.entryUpDown),
    SPOKEN(MenuSection.REMOTE, Strings.entrySpoken),
    SLEEP_TIMER(MenuSection.TIMER, Strings.entrySleepTimer),
    SLEEP_AFTER(MenuSection.TIMER, Strings.entrySleepAfter),
    SLEEP_ACTION(MenuSection.TIMER, Strings.entrySleepAction),
    SCREEN_OFF(MenuSection.TIMER, Strings.entryScreenOff, Needs(Prerequisite.PRESENCE_SENSORS, Strings.setUp, Strings.aboutScreenOffSetUp)),
    PHONE_SETUP(MenuSection.SYSTEM, Strings.entryPhoneSetup),
    CONNECTION(MenuSection.SYSTEM, null),
    MUSIC_ASSISTANT(MenuSection.SYSTEM, null),
    SPEAKER(MenuSection.SYSTEM, Strings.entrySpeaker, Needs(Prerequisite.MUSIC_ASSISTANT, Strings.needsMusicAssistant, Strings.aboutPlayHereSetUp)),
    OTHER_ROOMS(MenuSection.SYSTEM, Strings.entryOtherRooms, Needs(Prerequisite.OTHER_ROOMS, Strings.setUp, Strings.aboutOtherRoomsSetUp)),
    PLAY_HERE(MenuSection.SYSTEM, Strings.entryPlayHere, Needs(Prerequisite.MUSIC_ASSISTANT, Strings.needsMusicAssistant, Strings.aboutPlayHereSetUp)),
    LANGUAGE(MenuSection.SYSTEM, Strings.entryLanguage),
    UPDATE(MenuSection.SYSTEM, Strings.entryUpdate),
    UPDATE_CHECK(MenuSection.SYSTEM, Strings.entryUpdateCheck),
}

/**
 * What the menu needs to know besides the settings: the connections and the wall as they are
 * now, the sleep timer ([sleep], pausing at [sleepAt]), what kind of thing plays, the language
 * chosen, how this TV stands as a speaker ([speaker]), Klangbild's own new versions, whether Home
 * Assistant let this TV sign up for notifications, and whether Music Assistant is too old for
 * transcripts.
 */
data class MenuContext(
    val link: LinkState? = null,
    val appearance: Appearance = Appearance.DARK,
    val ma: MaLink? = null,
    val sleep: SleepChoice = SleepChoice.OFF,
    val sleepAt: Long? = null,
    val kind: MediaKind? = null,
    val language: AppLanguage = AppLanguage.SYSTEM,
    val speaker: SpeakerLink = SpeakerLink.OFF,
    /** The name of the speaker followed, once Home Assistant has told it. */
    val speakerName: String? = null,
    val update: UpdateInfo = UpdateInfo(),
    /** Home Assistant didn't take this TV's registration for notifications. */
    val notifyFailed: Boolean = false,
    /** Music Assistant is too old to have transcripts, as the podcast episode that plays shows. */
    val transcriptsTooOld: Boolean = false,
)

/**
 * A line as the menu shows it: a setting ([entry]) with its label, the value in words and what
 * the option does, or a group of settings ([section]) with what is in it. [level] (0 to 1) for a
 * value shown on a slider. A [dimmed] setting cannot work yet: its value says what it needs, and
 * OK sets that up.
 */
data class MenuRow(
    val entry: MenuEntry?,
    val label: String,
    val value: String,
    val description: String,
    val level: Float? = null,
    val section: MenuSection? = null,
    val dimmed: Boolean = false,
)

/**
 * The choice one step from [current] along these: [direction] -1 (left) or +1 (right, OK). Left
 * and right stop at the ends, [wrap] goes round. A [current] that is none of them counts as the
 * first.
 */
fun <T> List<T>.step(current: T, direction: Int, wrap: Boolean): T {
    val i = indexOf(current).coerceAtLeast(0) + direction
    return if (wrap) this[i.mod(size)] else this[i.coerceIn(0, size - 1)]
}

/**
 * The settings menu, operated with the remote, in two levels: first the groups, then the
 * settings of the one opened. Up and down choose a line, OK (or right) opens a group, left and
 * right (or OK) change a setting at once; there is nothing to confirm. Back goes up a level.
 * Every text comes from the resources, in the language shown.
 */
object SettingsMenu {
    val entries: List<MenuEntry> = MenuEntry.entries

    val sections: List<MenuSection> = MenuSection.entries

    /** The settings of [section], in order. */
    fun entriesOf(section: MenuSection): List<MenuEntry> = entries.filter { it.section == section }

    /** Minutes offered for the sleep timeout. */
    val sleepChoices = listOf(5, 10, 15, 20, 30, 45, 60, 90, 120)

    /** The lines of [section]'s settings. */
    fun rows(s: Settings, ctx: MenuContext, t: Texts, section: MenuSection): List<MenuRow> = entriesOf(section).map { row(it, s, ctx, t) }

    /** The menu's first level: a line for each group, saying what is in it; System tells of a new version. */
    fun groups(s: Settings, ctx: MenuContext, t: Texts): List<MenuRow> = sections.map {
        val value = if (it == MenuSection.SYSTEM && s.updateCheck && ctx.update.available != null) t[Strings.updateNotice] else ""
        MenuRow(null, t[it.title], value, t[it.about], section = it)
    }

    private fun row(e: MenuEntry, s: Settings, ctx: MenuContext, t: Texts) =
        MenuRow(e, label(e, t), value(e, s, ctx, t), description(e, s, ctx, t), level(e, s), dimmed = needsSetup(e, s))

    /**
     * Whether [e] cannot work until something is set up on the phone ([MenuEntry.needs]): the words
     * beside the cover and playing here without Music Assistant, the lights, the values, the other
     * rooms and the presence sensors while none are chosen. OK opens the setup.
     */
    fun needsSetup(e: MenuEntry, s: Settings): Boolean = missing(e, s) != null

    /** What [e] needs set up first and [s] still lacks; null while nothing is missing. */
    private fun missing(e: MenuEntry, s: Settings): Needs? = e.needs?.takeIf { it.what.missingIn(s) }

    /**
     * Whether Klangbild follows this TV's own speaker ("This TV"): then it keeps playing here, and
     * leaving it goes back to the speaker followed before, or, without one, to the phone.
     */
    fun followsThisTv(s: Settings): Boolean = s.entityId == EntityId.THIS_TV && s.tvSpeaker

    /**
     * Whether OK on [e] opens the setup: always on Set up on phone and the connections, on what
     * needs setting up first, and on leaving this TV while no other speaker was ever followed, by
     * Speaker or by turning playing here off. Left and right never open it.
     */
    fun opensSetup(e: MenuEntry, s: Settings): Boolean {
        if (e == MenuEntry.PHONE_SETUP || e == MenuEntry.CONNECTION || e == MenuEntry.MUSIC_ASSISTANT || needsSetup(e, s)) return true
        val leavesThisTv = when (e) {
            MenuEntry.SPEAKER -> true
            MenuEntry.PLAY_HERE -> PLAY_HERE_ORDER.step(s.playHere, +1, wrap = true) == PlayHere.OFF
            else -> false
        }
        return leavesThisTv && followsThisTv(s) && s.otherSpeaker == null
    }

    /**
     * Whether [e]'s values form a scale, which left and right step along up to its ends: a held
     * key runs along it. Any other line changes once per press.
     */
    fun isScale(e: MenuEntry): Boolean = e in SCALES

    /** A line's label; the two connection lines are named after what they connect to. */
    fun label(e: MenuEntry, t: Texts): String = when (e) {
        MenuEntry.CONNECTION -> HOME_ASSISTANT
        MenuEntry.MUSIC_ASSISTANT -> MUSIC_ASSISTANT
        else -> t[checkNotNull(e.label)]
    }

    /** Where a slider stands: the lights' brightness. */
    fun level(e: MenuEntry, s: Settings): Float? = if (needsSetup(e, s)) null else when (e) {
        MenuEntry.BRIGHTNESS -> s.roomLightBrightness.brightness
        else -> null
    }

    fun value(e: MenuEntry, s: Settings, ctx: MenuContext, t: Texts): String = missing(e, s)?.let { t[it.value] } ?: when (e) {
        MenuEntry.VIEW -> viewValue(s.view, t)
        MenuEntry.QUEUE -> queueValue(s.queue, t)
        MenuEntry.CLOCK -> onOff(s.showClock, t)
        MenuEntry.PROGRESS_BAR -> onOff(s.showProgressBar, t)
        MenuEntry.NEXT -> onOff(s.showNext, t)
        MenuEntry.TRACK_NUMBER -> t[
            when (s.trackNumber) {
                TrackNumber.OFF -> Strings.off
                TrackNumber.TOP -> Strings.trackNumberTop
                TrackNumber.BOTTOM -> Strings.trackNumberBottom
            },
        ]
        MenuEntry.ALBUM -> onOff(s.showAlbum, t)
        MenuEntry.GROUP -> onOff(s.showGroup, t)
        MenuEntry.VOLUME -> t[
            when (s.volumeDisplay) {
                VolumeDisplay.ON_CHANGE -> Strings.volumeOnChange
                VolumeDisplay.ALWAYS -> Strings.volumeAlways
                VolumeDisplay.OFF -> Strings.off
            },
        ]
        MenuEntry.VALUES -> onOff(s.showValues, t)
        MenuEntry.NOTIFICATIONS -> onOff(s.notifications, t)
        MenuEntry.LYRICS -> onOff(s.lyrics, t)
        MenuEntry.LYRICS_DELAY -> when {
            s.lyricsGroupDelayMs == 0 -> t[Strings.off]
            else -> t.format(Strings.lyricsDelayLater, seconds(s.lyricsGroupDelayMs, t))
        }
        MenuEntry.ARTIST_INFO -> onOff(s.artistInfo, t)
        MenuEntry.TRANSCRIPT -> onOff(s.transcript, t)
        MenuEntry.SPOKEN_INFO -> onOff(s.spokenInfo, t)
        MenuEntry.BACKGROUND -> t[if (s.background == BackgroundMode.COVER) Strings.backgroundCover else Strings.backgroundPlain]
        MenuEntry.MOTION -> t[
            when (s.motion) {
                MotionLevel.OFF -> Strings.off
                MotionLevel.GENTLE -> Strings.motionSlow
                MotionLevel.MEDIUM -> Strings.motionMedium
                MotionLevel.LIVELY -> Strings.motionFast
            },
        ]
        MenuEntry.BRIGHTNESS -> when {
            s.roomLightBrightness == RoomLightBrightness.OFF -> t[Strings.off]
            else -> t.percent(s.roomLightBrightness.percent)
        }
        MenuEntry.OFF_LIGHTS -> t[
            when {
                s.lightsOnlyOn -> Strings.offLightsLeave
                else -> Strings.offLightsTurnOn
            },
        ]
        MenuEntry.APPEARANCE -> t[
            when (s.appearance) {
                AppearanceMode.AUTO -> Strings.appearanceAuto
                AppearanceMode.LIGHT -> Strings.appearanceLight
                AppearanceMode.DARK -> Strings.appearanceDark
            },
        ]
        MenuEntry.INTENSITY -> t[
            when (s.intensity) {
                Intensity.STRONG -> Strings.intensityStrong
                Intensity.NORMAL -> Strings.intensityNormal
                Intensity.SUBTLE -> Strings.intensityLow
                Intensity.OFF -> Strings.off
            },
        ]
        MenuEntry.REMOTE -> onOff(s.remoteControl, t)
        MenuEntry.UP_DOWN -> t[if (s.volumeKeys) Strings.upDownVolume else Strings.upDownSettings]
        MenuEntry.SPOKEN -> t[if (s.spokenSkip) Strings.spokenJump else Strings.spokenChange]
        MenuEntry.SLEEP_TIMER -> sleepValue(ctx.sleep, ctx.kind, t)
        MenuEntry.SLEEP_AFTER -> duration(s.sleepAfterMinutes, t)
        MenuEntry.SLEEP_ACTION -> t[if (s.sleepAction == SleepAction.CLOSE) Strings.sleepActionClose else Strings.sleepActionRelease]
        MenuEntry.SCREEN_OFF -> t[
            when {
                s.screenOff -> Strings.screenOffNobody
                else -> Strings.screenOffNever
            },
        ]
        MenuEntry.PHONE_SETUP -> t[Strings.phoneSetupQr]
        MenuEntry.CONNECTION -> t[
            when {
                !s.isConfigured -> Strings.setUp
                ctx.link == LinkState.CONNECTED -> Strings.connected
                ctx.link == LinkState.AUTH_FAILED -> Strings.linkRejected
                else -> Strings.connecting
            },
        ]
        MenuEntry.MUSIC_ASSISTANT -> t[
            when {
                !s.hasMusicAssistant -> Strings.maNotSetUp
                ctx.ma == MaLink.CONNECTED -> Strings.connected
                ctx.ma == MaLink.AUTH_FAILED -> Strings.maRejected
                ctx.ma == MaLink.UNREACHABLE -> Strings.maUnreachable
                else -> Strings.connecting
            },
        ]
        MenuEntry.SPEAKER -> when {
            s.entityId == EntityId.THIS_TV -> t[Strings.pageThisTv]
            else -> ctx.speakerName ?: s.entityId?.let(QuickActions::nameOf) ?: t[Strings.setUp]
        }
        MenuEntry.OTHER_ROOMS -> onOff(s.showOtherRooms, t)
        MenuEntry.PLAY_HERE -> t[
            when {
                s.playHere == PlayHere.OPEN -> Strings.playHereOpen
                s.playHere == PlayHere.ALWAYS -> Strings.playHereAlways
                else -> Strings.off
            },
        ]
        MenuEntry.LANGUAGE -> languageValue(ctx.language, t)
        MenuEntry.UPDATE -> updateValue(ctx.update, t)
        MenuEntry.UPDATE_CHECK -> onOff(s.updateCheck, t)
    }

    fun description(e: MenuEntry, s: Settings, ctx: MenuContext, t: Texts): String = missing(e, s)?.let { t[it.about] } ?: when (e) {
        MenuEntry.VIEW -> t[
            when (s.view) {
                StageView.NORMAL -> Strings.aboutViewNormal
                StageView.EDGE -> Strings.aboutViewEdge
                StageView.FLOW -> Strings.aboutViewFlow
            },
        ]
        // Cover Flow shows the next tracks as covers, and the list waits for the other views.
        MenuEntry.QUEUE -> t[
            when (s.shownQueue) {
                QueueDisplay.OFF -> Strings.aboutQueueOff
                QueueDisplay.LIST -> if (s.hasMusicAssistant) Strings.aboutQueueList else Strings.aboutQueueListSetUp
                QueueDisplay.FLOW -> Strings.aboutQueueInFlow
            },
        ]
        MenuEntry.APPEARANCE -> t[
            when (s.appearance) {
                AppearanceMode.AUTO -> Strings.aboutAppearanceAuto
                AppearanceMode.LIGHT -> Strings.aboutAppearanceLight
                AppearanceMode.DARK -> Strings.aboutAppearanceDark
            },
        ]
        MenuEntry.CLOCK -> t[Strings.aboutClock]
        MenuEntry.PROGRESS_BAR -> t[Strings.aboutProgress]
        MenuEntry.NEXT -> t[Strings.aboutNext]
        // The list takes the last line's place (it shows only with Music Assistant set up).
        MenuEntry.TRACK_NUMBER -> when (s.trackNumber) {
            TrackNumber.OFF -> t[Strings.aboutTrackNumberOff]
            TrackNumber.TOP -> sentences(t[Strings.aboutTrackNumberTop], t[Strings.aboutTrackNumberNeeds])
            TrackNumber.BOTTOM -> sentences(t[Strings.aboutTrackNumberBottom], t[Strings.aboutTrackNumberNeeds])
        }
        MenuEntry.ALBUM -> t[Strings.aboutAlbum]
        MenuEntry.GROUP -> t[Strings.aboutGroup]
        MenuEntry.VOLUME -> t[
            when (s.volumeDisplay) {
                VolumeDisplay.ON_CHANGE -> Strings.aboutVolumeOnChange
                VolumeDisplay.ALWAYS -> Strings.aboutVolumeAlways
                VolumeDisplay.OFF -> Strings.aboutVolumeOff
            },
        ]
        MenuEntry.VALUES -> t[
            when {
                s.showValues -> Strings.aboutValuesOn
                else -> Strings.aboutValuesOff
            },
        ]
        MenuEntry.NOTIFICATIONS -> t[
            when {
                s.notifications && ctx.notifyFailed -> Strings.aboutNotificationsFailed
                s.notifications -> Strings.aboutNotificationsOn
                s.notifyWebhook != null -> Strings.aboutNotificationsOffListed
                else -> Strings.aboutNotificationsOff
            },
        ]
        MenuEntry.LYRICS -> t[
            when {
                s.lyrics -> Strings.aboutLyricsOn
                else -> Strings.aboutLyricsOff
            },
        ]
        MenuEntry.ARTIST_INFO -> t[
            when {
                s.artistInfo -> Strings.aboutArtistInfoOn
                else -> Strings.aboutArtistInfoOff
            },
        ]
        MenuEntry.TRANSCRIPT -> t[
            when {
                !s.transcript -> Strings.aboutTranscriptOff
                ctx.transcriptsTooOld -> Strings.aboutTranscriptTooOld
                else -> Strings.aboutTranscriptOn
            },
        ]
        MenuEntry.SPOKEN_INFO -> t[if (s.spokenInfo) Strings.aboutSpokenInfoOn else Strings.aboutSpokenInfoOff]
        MenuEntry.LYRICS_DELAY -> when {
            s.lyricsGroupDelayMs == 0 -> t[Strings.aboutLyricsDelayOff]
            else -> t.format(Strings.aboutLyricsDelayOn, seconds(s.lyricsGroupDelayMs, t))
        }
        MenuEntry.BACKGROUND -> t[if (s.background == BackgroundMode.COVER) Strings.aboutBackgroundCover else Strings.aboutBackgroundPlain]
        MenuEntry.INTENSITY -> intensity(s, ctx, t)
        MenuEntry.MOTION -> {
            val what = when {
                s.background == BackgroundMode.COVER && s.roomLights.isSet -> Strings.aboutMotionBoth
                s.roomLights.isSet -> Strings.aboutMotionLights
                else -> Strings.aboutMotionScreen
            }
            val how = when (s.motion) {
                MotionLevel.OFF -> Strings.aboutMotionOff
                MotionLevel.GENTLE -> Strings.aboutMotionSlow
                MotionLevel.MEDIUM -> Strings.aboutMotionMedium
                MotionLevel.LIVELY -> Strings.aboutMotionFast
            }
            sentences(t[what], t[how], t[Strings.aboutMotionPlaying])
        }
        MenuEntry.BRIGHTNESS -> t[
            when {
                s.roomLightBrightness == RoomLightBrightness.OFF -> Strings.aboutLightsOff
                else -> Strings.aboutLightsOn
            },
        ]
        MenuEntry.OFF_LIGHTS -> t[
            when {
                s.lightsOnlyOn -> Strings.aboutLightsOnlyOn
                else -> Strings.aboutLightsSwitchOn
            },
        ]
        MenuEntry.REMOTE -> t[if (s.remoteControl) Strings.aboutRemoteOn else Strings.aboutRemoteOff]
        MenuEntry.UP_DOWN -> t[if (s.volumeKeys) Strings.aboutUpDownVolume else Strings.aboutUpDownSettings]
        MenuEntry.SPOKEN -> t[if (s.spokenSkip) Strings.aboutSpokenJump else Strings.aboutSpokenChange]
        MenuEntry.SLEEP_TIMER -> when {
            ctx.sleep == SleepChoice.OFF -> t[Strings.aboutSleepTimerOff]
            ctx.sleepAt != null -> t.format(Strings.aboutSleepTimerAt, t.clock(ctx.sleepAt))
            else -> t.format(Strings.aboutSleepTimerEnd, t[endPhrase(ctx.sleep, ctx.kind)])
        }
        MenuEntry.SLEEP_AFTER -> t[if (s.darkWhenNobody) Strings.aboutSleepAfterNobody else Strings.aboutSleepAfter]
        MenuEntry.SLEEP_ACTION -> t[if (s.sleepAction == SleepAction.CLOSE) Strings.aboutSleepActionClose else Strings.aboutSleepActionRelease]
        MenuEntry.SCREEN_OFF -> t[
            when {
                s.screenOff -> Strings.aboutScreenOffOn
                else -> Strings.aboutScreenOffOff
            },
        ]
        MenuEntry.PHONE_SETUP -> t[Strings.aboutPhoneSetup]
        MenuEntry.CONNECTION -> t[if (!s.isConfigured) Strings.aboutConnectionSetUp else Strings.aboutConnection]
        MenuEntry.MUSIC_ASSISTANT -> t[if (!s.hasMusicAssistant) Strings.aboutMaSetUp else Strings.aboutMa]
        MenuEntry.SPEAKER -> t[
            when {
                followsThisTv(s) && s.otherSpeaker == null -> Strings.aboutSpeakerThisTv
                else -> Strings.aboutSpeaker
            },
        ]
        MenuEntry.OTHER_ROOMS -> t[
            when {
                s.showOtherRooms -> Strings.aboutOtherRoomsOn
                else -> Strings.aboutOtherRoomsOff
            },
        ]
        MenuEntry.PLAY_HERE -> t[playHere(s, ctx.speaker)]
        MenuEntry.LANGUAGE -> t[Strings.aboutLanguage]
        MenuEntry.UPDATE -> updateAbout(ctx.update, t)
        MenuEntry.UPDATE_CHECK -> t[
            when {
                ctx.update.installed == null -> Strings.aboutUpdateOwn
                s.updateCheck -> Strings.aboutUpdateCheckOn
                else -> Strings.aboutUpdateCheckOff
            },
        ]
    }

    /** Where Klangbild stands with a new version, in a word or two. */
    private fun updateValue(u: UpdateInfo, t: Texts): String {
        val available = u.available
        return when {
            u.installed == null -> u.name.ifEmpty { t[Strings.updateUnknown] }
            u.state == UpdateState.DOWNLOADING -> t[Strings.updateDownloading]
            u.state == UpdateState.FAILED -> t[Strings.updateFailed]
            available != null -> t.format(Strings.updateVersion, available.removePrefix("v"))
            u.state == UpdateState.CHECKING -> t[Strings.updateChecking]
            u.latest == null -> t[Strings.updateUnknown]
            else -> t[Strings.updateCurrent]
        }
    }

    /** What the Update line does now. */
    private fun updateAbout(u: UpdateInfo, t: Texts): String {
        val available = u.available
        return when {
            u.installed == null -> t[Strings.aboutUpdateOwn]
            u.state == UpdateState.DOWNLOADING -> t[Strings.aboutUpdateDownloading]
            u.state == UpdateState.FAILED -> t[Strings.aboutUpdateFailed]
            available != null -> t.format(Strings.aboutUpdateAvailable, available.removePrefix("v"))
            u.latest == null -> t[Strings.aboutUpdateUnknown]
            else -> t.format(Strings.aboutUpdateCurrent, u.name)
        }
    }

    /**
     * What playing here does, or, while it is on, what keeps it from playing: that comes first,
     * also while this TV is the speaker followed.
     */
    private fun playHere(s: Settings, speaker: SpeakerLink): StringId = when {
        !s.tvSpeaker -> Strings.aboutPlayHereOff
        else -> when (speaker) {
            SpeakerLink.UNREACHABLE -> Strings.aboutPlayHereUnreachable
            SpeakerLink.TOO_OLD -> Strings.aboutPlayHereTooOld
            SpeakerLink.TOO_NEW -> Strings.aboutPlayHereTooNew
            SpeakerLink.REFUSED -> Strings.aboutPlayHereRefused
            SpeakerLink.NO_KEY -> Strings.aboutPlayHereNoKey
            SpeakerLink.OFF, SpeakerLink.CONNECTING, SpeakerLink.CONNECTED ->
                when {
                    !followsThisTv(s) -> if (s.playHere == PlayHere.ALWAYS) Strings.aboutPlayHereAlways else Strings.aboutPlayHereOpen
                    s.otherSpeaker == null -> Strings.aboutPlayHereFollowed
                    else -> Strings.aboutPlayHereFollowedBack
                }
        }
    }

    /** What "Intensity" does: with the cover's colors how strong they are, else how the cover lights the wall. */
    private fun intensity(s: Settings, ctx: MenuContext, t: Texts): String {
        val (what, how) = when {
            s.background == BackgroundMode.COVER -> Strings.aboutIntensityCover to when (s.intensity) {
                Intensity.STRONG -> Strings.aboutIntensityCoverStrong
                Intensity.NORMAL -> Strings.aboutIntensityCoverNormal
                Intensity.SUBTLE -> Strings.aboutIntensityCoverLow
                Intensity.OFF -> if (ctx.appearance == Appearance.LIGHT) Strings.aboutIntensityCoverOffLight else Strings.aboutIntensityCoverOffDark
            }
            ctx.appearance == Appearance.LIGHT -> Strings.aboutIntensityLight to when (s.intensity) {
                Intensity.STRONG -> Strings.aboutIntensityLightStrong
                Intensity.NORMAL -> Strings.aboutIntensityLightNormal
                Intensity.SUBTLE -> Strings.aboutIntensityLightLow
                Intensity.OFF -> Strings.aboutIntensityLightOff
            }
            else -> Strings.aboutIntensityDark to when (s.intensity) {
                Intensity.STRONG -> Strings.aboutIntensityDarkStrong
                Intensity.NORMAL -> Strings.aboutIntensityDarkNormal
                Intensity.SUBTLE -> Strings.aboutIntensityDarkLow
                Intensity.OFF -> Strings.aboutIntensityDarkOff
            }
        }
        return sentences(t[what], t[how])
    }

    /**
     * The settings after one step of [e]: [direction] -1 (left) or +1 (right, OK). Left and
     * right stop at the ends of a scale, OK ([wrap]) goes round. Switches simply flip. Null for
     * the lines that are no setting (the connections, the sleep timer, the language) and for the
     * lines that need something set up first ([opensSetup]: OK sets it up).
     */
    fun step(e: MenuEntry, s: Settings, direction: Int, wrap: Boolean = false): Settings? = if (needsSetup(e, s)) null else when (e) {
        MenuEntry.VIEW -> s.copy(view = VIEW_ORDER.step(s.view, direction, wrap))
        MenuEntry.QUEUE -> s.copy(queue = QUEUE_ORDER.step(s.queue, direction, wrap))
        MenuEntry.CLOCK -> s.copy(showClock = !s.showClock)
        MenuEntry.PROGRESS_BAR -> s.copy(showProgressBar = !s.showProgressBar)
        MenuEntry.NEXT -> s.copy(showNext = !s.showNext)
        MenuEntry.TRACK_NUMBER -> s.copy(trackNumber = TRACK_NUMBER_ORDER.step(s.trackNumber, direction, wrap))
        MenuEntry.ALBUM -> s.copy(showAlbum = !s.showAlbum)
        MenuEntry.GROUP -> s.copy(showGroup = !s.showGroup)
        MenuEntry.VOLUME -> s.copy(volumeDisplay = VOLUME_ORDER.step(s.volumeDisplay, direction, wrap))
        MenuEntry.VALUES -> s.copy(showValues = !s.showValues)
        MenuEntry.NOTIFICATIONS -> s.copy(notifications = !s.notifications)
        MenuEntry.LYRICS -> s.copy(lyrics = !s.lyrics)
        MenuEntry.ARTIST_INFO -> s.copy(artistInfo = !s.artistInfo)
        MenuEntry.TRANSCRIPT -> s.copy(transcript = !s.transcript)
        MenuEntry.SPOKEN_INFO -> s.copy(spokenInfo = !s.spokenInfo)
        MenuEntry.LYRICS_DELAY -> s.copy(lyricsGroupDelayMs = Settings.LYRICS_GROUP_DELAYS_MS.step(s.lyricsGroupDelayMs, direction, wrap))
        // "This TV" turns playing here on; leaving it goes back to the speaker followed before.
        MenuEntry.SPEAKER -> when {
            s.entityId == EntityId.THIS_TV -> s.otherSpeaker?.let(s::following)
            else -> s.following(EntityId.THIS_TV).withPlayHere(true)
        }
        MenuEntry.OTHER_ROOMS -> s.copy(showOtherRooms = !s.showOtherRooms)
        MenuEntry.PLAY_HERE -> {
            val next = PLAY_HERE_ORDER.step(s.playHere, direction, wrap)
            when {
                // Turned off while this TV is followed, it goes back to the speaker followed before.
                next == PlayHere.OFF && followsThisTv(s) -> s.otherSpeaker?.let { s.following(it).copy(playHere = next) }
                else -> s.copy(playHere = next)
            }
        }
        MenuEntry.BACKGROUND -> s.copy(background = if (s.background == BackgroundMode.COVER) BackgroundMode.WALL else BackgroundMode.COVER)
        MenuEntry.MOTION -> s.copy(motion = MOTION_ORDER.step(s.motion, direction, wrap))
        MenuEntry.BRIGHTNESS -> s.copy(roomLightBrightness = BRIGHTNESS_ORDER.step(s.roomLightBrightness, direction, wrap))
        MenuEntry.OFF_LIGHTS -> s.copy(lightsOnlyOn = !s.lightsOnlyOn)
        MenuEntry.APPEARANCE -> s.copy(appearance = APPEARANCE_ORDER.step(s.appearance, direction, wrap))
        MenuEntry.INTENSITY -> s.copy(intensity = INTENSITY_ORDER.step(s.intensity, direction, wrap))
        MenuEntry.REMOTE -> s.copy(remoteControl = !s.remoteControl)
        MenuEntry.UP_DOWN -> s.copy(volumeKeys = !s.volumeKeys)
        MenuEntry.SPOKEN -> s.copy(spokenSkip = !s.spokenSkip)
        MenuEntry.SLEEP_AFTER -> s.copy(sleepAfterMinutes = nextSleep(s.sleepAfterMinutes, direction, wrap))
        MenuEntry.SLEEP_ACTION -> s.copy(
            sleepAction = if (s.sleepAction == SleepAction.CLOSE) SleepAction.RELEASE else SleepAction.CLOSE,
        )
        MenuEntry.SCREEN_OFF -> s.copy(screenOff = !s.screenOff)
        MenuEntry.UPDATE_CHECK -> s.copy(updateCheck = !s.updateCheck)
        // OK on Update installs a new version or asks for one (MenuControl).
        MenuEntry.PHONE_SETUP, MenuEntry.CONNECTION, MenuEntry.MUSIC_ASSISTANT, MenuEntry.SLEEP_TIMER, MenuEntry.LANGUAGE, MenuEntry.UPDATE -> null
    }

    /** "Ten minutes", "One hour", "90 minutes", "Two hours": numbers up to twelve in words. */
    fun duration(minutes: Int, t: Texts): String =
        if (minutes >= 60 && minutes % 60 == 0) t.plural(Plurals.hours, minutes / 60) else t.plural(Plurals.minutes, minutes)

    /** "Off", "30 minutes", "1 hour", "End of chapter", "End of episode" and so on. */
    fun sleepValue(choice: SleepChoice, kind: MediaKind?, t: Texts): String = when (choice) {
        SleepChoice.OFF -> t[Strings.off]
        SleepChoice.CHAPTER_END -> t[Strings.sleepChapterEnd]
        SleepChoice.ITEM_END -> t[
            when (kind) {
                MediaKind.PODCAST -> Strings.sleepEpisodeEnd
                MediaKind.AUDIOBOOK -> Strings.sleepBookEnd
                else -> Strings.sleepTrackEnd
            },
        ]
        else -> duration(choice.minutes, t)
    }

    /** "end of the chapter", for the sentence that says when the music pauses. */
    private fun endPhrase(choice: SleepChoice, kind: MediaKind?): StringId = when {
        choice == SleepChoice.CHAPTER_END -> Strings.aboutSleepTimerEndChapter
        kind == MediaKind.PODCAST -> Strings.aboutSleepTimerEndEpisode
        kind == MediaKind.AUDIOBOOK -> Strings.aboutSleepTimerEndBook
        else -> Strings.aboutSleepTimerEndTrack
    }

    /** The view, in a word or two: Normal, Edge to edge, Cover Flow. */
    fun viewValue(view: StageView, t: Texts): String = t[
        when (view) {
            StageView.NORMAL -> Strings.viewNormal
            StageView.EDGE -> Strings.viewEdge
            StageView.FLOW -> Strings.viewFlow
        },
    ]

    /** How the queue shows, in a word: Off or List (Cover Flow, while it's the view). */
    fun queueValue(queue: QueueDisplay, t: Texts): String = t[
        when (queue) {
            QueueDisplay.OFF -> Strings.off
            QueueDisplay.LIST -> Strings.queueList
            QueueDisplay.FLOW -> Strings.viewFlow
        },
    ]

    /** A language as the menu names it: English and German in their own words, the system's in the language shown. */
    fun languageValue(language: AppLanguage, t: Texts): String = t[
        when (language) {
            AppLanguage.SYSTEM -> Strings.languageSystem
            AppLanguage.ENGLISH -> Strings.languageEnglish
            AppLanguage.GERMAN -> Strings.languageGerman
        },
    ]

    /** From quiet to present: left means less, right means more. */
    val VIEW_ORDER = listOf(StageView.NORMAL, StageView.EDGE, StageView.FLOW)
    val QUEUE_ORDER = listOf(QueueDisplay.OFF, QueueDisplay.LIST)
    private val VOLUME_ORDER = listOf(VolumeDisplay.OFF, VolumeDisplay.ON_CHANGE, VolumeDisplay.ALWAYS)
    private val TRACK_NUMBER_ORDER = listOf(TrackNumber.OFF, TrackNumber.TOP, TrackNumber.BOTTOM)
    private val PLAY_HERE_ORDER = listOf(PlayHere.OFF, PlayHere.OPEN, PlayHere.ALWAYS)
    private val INTENSITY_ORDER = listOf(Intensity.OFF, Intensity.SUBTLE, Intensity.NORMAL, Intensity.STRONG)
    private val APPEARANCE_ORDER = listOf(AppearanceMode.DARK, AppearanceMode.AUTO, AppearanceMode.LIGHT)
    private val MOTION_ORDER = listOf(MotionLevel.OFF, MotionLevel.GENTLE, MotionLevel.MEDIUM, MotionLevel.LIVELY)
    private val BRIGHTNESS_ORDER = RoomLightBrightness.entries
    val LANGUAGE_ORDER = listOf(AppLanguage.SYSTEM, AppLanguage.ENGLISH, AppLanguage.GERMAN)

    private val SCALES = setOf(
        MenuEntry.VIEW, MenuEntry.QUEUE, MenuEntry.APPEARANCE, MenuEntry.INTENSITY, MenuEntry.MOTION, MenuEntry.TRACK_NUMBER,
        MenuEntry.VOLUME, MenuEntry.LYRICS_DELAY, MenuEntry.BRIGHTNESS, MenuEntry.SLEEP_TIMER, MenuEntry.SLEEP_AFTER,
        MenuEntry.PLAY_HERE, MenuEntry.LANGUAGE,
    )

    /** The next offered value from [minutes] (which may be any value set from outside). */
    fun nextSleep(minutes: Int, direction: Int, wrap: Boolean = false): Int {
        val choices = sleepChoices
        return if (direction > 0) {
            choices.firstOrNull { it > minutes } ?: if (wrap) choices.first() else choices.last()
        } else {
            choices.lastOrNull { it < minutes } ?: if (wrap) choices.last() else choices.first()
        }
    }

    internal fun onOff(on: Boolean, t: Texts) = t[if (on) Strings.on else Strings.off]

    /** [ms] as seconds to a tenth, as the language writes them: "0.8", "0,8". */
    private fun seconds(ms: Int, t: Texts) = t.number(ms / 1_000.0, 1)

    /** Sentences one after the other. */
    private fun sentences(vararg s: String) = s.joinToString(" ")

    const val HOME_ASSISTANT = "Home Assistant"
    const val MUSIC_ASSISTANT = "Music Assistant"
}
