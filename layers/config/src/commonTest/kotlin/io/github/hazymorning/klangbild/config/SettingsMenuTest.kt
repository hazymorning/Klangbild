package io.github.hazymorning.klangbild.config

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.containsExactly
import assertk.assertions.doesNotContain
import assertk.assertions.endsWith
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNotEmpty
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import assertk.assertions.isTrue
import io.github.hazymorning.klangbild.domain.EntityId
import io.github.hazymorning.klangbild.domain.LinkState
import io.github.hazymorning.klangbild.domain.MaLink
import io.github.hazymorning.klangbild.domain.MediaKind
import io.github.hazymorning.klangbild.domain.OwnValue
import io.github.hazymorning.klangbild.domain.SleepChoice
import io.github.hazymorning.klangbild.domain.SpeakerLink
import io.github.hazymorning.klangbild.domain.UpdateInfo
import io.github.hazymorning.klangbild.domain.UpdateState
import io.github.hazymorning.klangbild.text.Strings
import io.github.hazymorning.klangbild.text.TestTexts
import kotlin.test.Test

class SettingsMenuTest {
    private val de = TestTexts.german
    private val configured = Settings(haUrl = "http://192.168.1.10:8123", haToken = "t", entityId = "media_player.wz")

    @Test
    fun `switches flip with any key`() {
        val s = Settings()
        assertThat(SettingsMenu.step(MenuEntry.CLOCK, s, +1)!!.showClock).isFalse()
        assertThat(SettingsMenu.step(MenuEntry.CLOCK, s, -1)!!.showClock).isFalse()
        assertThat(SettingsMenu.step(MenuEntry.ALBUM, s, +1, wrap = true)!!.showAlbum).isFalse()
        assertThat(SettingsMenu.value(MenuEntry.UP_DOWN, s, MenuContext(), de)).isEqualTo("Einstellungen")
        assertThat(SettingsMenu.step(MenuEntry.UP_DOWN, s, +1)!!.volumeKeys).isTrue()
        assertThat(SettingsMenu.step(MenuEntry.SLEEP_ACTION, s, +1)!!.sleepAction).isEqualTo(SleepAction.CLOSE)
    }

    @Test
    fun `scales stop at their ends with left and right and wrap around with OK`() {
        val normal = Settings()
        assertThat(SettingsMenu.step(MenuEntry.INTENSITY, normal, +1)!!.intensity).isEqualTo(Intensity.STRONG)
        assertThat(SettingsMenu.step(MenuEntry.INTENSITY, normal, -1)!!.intensity).isEqualTo(Intensity.SUBTLE)
        val strong = normal.copy(intensity = Intensity.STRONG)
        assertThat(SettingsMenu.step(MenuEntry.INTENSITY, strong, +1)!!.intensity).isEqualTo(Intensity.STRONG)
        assertThat(SettingsMenu.step(MenuEntry.INTENSITY, strong, +1, wrap = true)!!.intensity).isEqualTo(Intensity.OFF)
        assertThat(SettingsMenu.step(MenuEntry.VOLUME, normal, -1)!!.volumeDisplay).isEqualTo(VolumeDisplay.OFF)
        assertThat(SettingsMenu.step(MenuEntry.VOLUME, normal, +1)!!.volumeDisplay).isEqualTo(VolumeDisplay.ALWAYS)
    }

    @Test
    fun `a held key runs only along the scales, which stop at both ends, and every other line flips with any key`() {
        val all = configured.copy(
            maUrl = "http://192.168.1.5:8095",
            maToken = "t",
            roomLights = RoomLights(left = "light.links"),
            ownValues = listOf(OwnValue("Außen", "sensor.outside")),
            otherRooms = listOf("media_player.kitchen"),
            presenceSensors = listOf("binary_sensor.couch"),
        )
        for (e in SettingsMenu.entries) {
            // The sleep timer and the language are stepped elsewhere, the actions not at all.
            val right = SettingsMenu.step(e, all, +1) ?: continue
            if (SettingsMenu.isScale(e)) {
                for (direction in listOf(-1, +1)) {
                    var s = all
                    repeat(30) { s = SettingsMenu.step(e, s, direction)!! }
                    assertThat(SettingsMenu.step(e, s, direction)).isEqualTo(s)
                }
            } else {
                assertThat(SettingsMenu.step(e, all, -1)).isEqualTo(right)
            }
        }
    }

    @Test
    fun `sleep time steps through the offered values, also from odd ones`() {
        assertThat(SettingsMenu.nextSleep(10, +1)).isEqualTo(15)
        assertThat(SettingsMenu.nextSleep(10, -1)).isEqualTo(5)
        assertThat(SettingsMenu.nextSleep(7, +1)).isEqualTo(10)
        assertThat(SettingsMenu.nextSleep(7, -1)).isEqualTo(5)
        assertThat(SettingsMenu.nextSleep(120, +1)).isEqualTo(120)
        assertThat(SettingsMenu.nextSleep(120, +1, wrap = true)).isEqualTo(5)
        assertThat(SettingsMenu.nextSleep(5, -1)).isEqualTo(5)
        assertThat(SettingsMenu.duration(10, de)).isEqualTo("Zehn Minuten")
        assertThat(SettingsMenu.duration(45, de)).isEqualTo("45 Minuten")
        assertThat(SettingsMenu.duration(60, de)).isEqualTo("Eine Stunde")
        assertThat(SettingsMenu.duration(120, de)).isEqualTo("Zwei Stunden")
        assertThat(SettingsMenu.duration(90, de)).isEqualTo("90 Minuten")
        val en = TestTexts.english()
        assertThat(SettingsMenu.duration(10, en)).isEqualTo("Ten minutes")
        assertThat(SettingsMenu.duration(60, en)).isEqualTo("One hour")
        assertThat(SettingsMenu.duration(120, en)).isEqualTo("Two hours")
    }

    @Test
    fun `lights that are off are set up first, then turned on or left off`() {
        assertThat(SettingsMenu.value(MenuEntry.OFF_LIGHTS, configured, MenuContext(), de)).isEqualTo("Einrichten")
        assertThat(SettingsMenu.step(MenuEntry.OFF_LIGHTS, configured, +1)).isNull()
        val lights = configured.copy(roomLights = RoomLights(left = "light.links"))
        assertThat(SettingsMenu.value(MenuEntry.OFF_LIGHTS, lights, MenuContext(), de)).isEqualTo("Einschalten")
        val leaveOff = SettingsMenu.step(MenuEntry.OFF_LIGHTS, lights, +1)!!
        assertThat(leaveOff.lightsOnlyOn).isTrue()
        assertThat(SettingsMenu.value(MenuEntry.OFF_LIGHTS, leaveOff, MenuContext(), de)).isEqualTo("Auslassen")
        assertThat(SettingsMenu.step(MenuEntry.OFF_LIGHTS, leaveOff, -1)!!.lightsOnlyOn).isFalse()
    }

    @Test
    fun `every line has a value and an explanation, actions have no step`() {
        val withMa = configured.copy(maUrl = "http://192.168.1.5:8095", maToken = "t")
        val withLights = configured.copy(roomLights = RoomLights(left = "light.links", right = "light.rechts"))
        val withValues = configured.copy(ownValues = listOf(OwnValue("Außen", "sensor.outside")))
        val withRooms = configured.copy(otherRooms = listOf("media_player.kitchen"))
        val withSensors = configured.copy(presenceSensors = listOf("binary_sensor.couch"))
        val contexts = listOf(
            MenuContext(),
            MenuContext(LinkState.CONNECTED, ma = MaLink.CONNECTED),
            MenuContext(LinkState.AUTH_FAILED, ma = MaLink.AUTH_FAILED),
            MenuContext(sleep = SleepChoice.MIN_30, sleepAt = 1_791_483_667_000L),
            MenuContext(sleep = SleepChoice.ITEM_END, kind = MediaKind.PODCAST),
            MenuContext(LinkState.CONNECTED, ma = MaLink.CONNECTED, speaker = SpeakerLink.TOO_OLD),
            MenuContext(update = UpdateInfo("2026.10.5", "v2026.11.0")),
            MenuContext(update = UpdateInfo("2026.10.5", "v2026.11.0", state = UpdateState.DOWNLOADING)),
            MenuContext(update = UpdateInfo("2026.10.5", "v2026.10.5", state = UpdateState.FAILED)),
            MenuContext(update = UpdateInfo("2026.10.24 (abc1234)")),
            MenuContext(LinkState.CONNECTED, ma = MaLink.CONNECTED, transcriptsTooOld = true),
        )
        for (s in listOf(Settings(), configured, configured.copy(intensity = Intensity.OFF, volumeKeys = true), withMa, withMa.copy(playHere = PlayHere.OPEN), withMa.copy(playHere = PlayHere.ALWAYS), withLights, withValues, withRooms, withSensors)) {
            // The lines that are no stored setting: the connections, the sleep timer, the language
            // (the system keeps it), the update, and the lights, the values, the other rooms and
            // the presence sensors until they are set up.
            val needs = setOfNotNull(
                MenuEntry.BRIGHTNESS.takeIf { !s.roomLights.isSet },
                MenuEntry.OFF_LIGHTS.takeIf { !s.roomLights.isSet },
                MenuEntry.VALUES.takeIf { s.ownValues.isEmpty() },
                MenuEntry.OTHER_ROOMS.takeIf { s.otherRooms.isEmpty() },
                MenuEntry.SCREEN_OFF.takeIf { s.presenceSensors.isEmpty() },
                MenuEntry.LYRICS.takeIf { !s.hasMusicAssistant },
                MenuEntry.LYRICS_DELAY.takeIf { !s.hasMusicAssistant },
                MenuEntry.ARTIST_INFO.takeIf { !s.hasMusicAssistant },
                MenuEntry.TRANSCRIPT.takeIf { !s.hasMusicAssistant },
                MenuEntry.SPOKEN_INFO.takeIf { !s.hasMusicAssistant },
                MenuEntry.SPEAKER.takeIf { !s.hasMusicAssistant },
                MenuEntry.PLAY_HERE.takeIf { !s.hasMusicAssistant },
            )
            val actions = setOf(MenuEntry.PHONE_SETUP, MenuEntry.CONNECTION, MenuEntry.MUSIC_ASSISTANT, MenuEntry.SLEEP_TIMER, MenuEntry.LANGUAGE, MenuEntry.UPDATE) + needs
            for (ctx in contexts) {
                for (row in SettingsMenu.sections.flatMap { SettingsMenu.rows(s, ctx, de, it) }) {
                    val entry = row.entry!!
                    assertThat(row.value).isNotEmpty()
                    assertThat(row.description).endsWith(".")
                    assertThat(SettingsMenu.step(entry, s, +1) == null).isEqualTo(entry in actions)
                    // What needs something set up first is dimmed, and says so.
                    assertThat(row.dimmed).isEqualTo(entry in needs)
                }
            }
        }
        assertThat(SettingsMenu.sleepValue(SleepChoice.ITEM_END, MediaKind.PODCAST, de)).isEqualTo("Ende der Folge")
        assertThat(SettingsMenu.sleepValue(SleepChoice.MIN_60, null, de)).isEqualTo("Eine Stunde")
        assertThat(SettingsMenu.value(MenuEntry.CONNECTION, Settings(), MenuContext(), de)).isEqualTo("Einrichten")
        assertThat(SettingsMenu.value(MenuEntry.CONNECTION, configured, MenuContext(LinkState.CONNECTED), de)).isEqualTo("Verbunden")
        assertThat(SettingsMenu.value(MenuEntry.CONNECTION, configured, MenuContext(LinkState.AUTH_FAILED), de)).isEqualTo("Zugang abgelehnt")
        assertThat(SettingsMenu.value(MenuEntry.MUSIC_ASSISTANT, configured, MenuContext(ma = MaLink.CONNECTED), de)).isEqualTo("Nicht eingerichtet")
        assertThat(SettingsMenu.value(MenuEntry.MUSIC_ASSISTANT, withMa, MenuContext(ma = MaLink.UNREACHABLE), de)).isEqualTo("Nicht erreichbar")
        // The values: set up on the phone first, then shown or hidden.
        assertThat(SettingsMenu.value(MenuEntry.VALUES, configured, MenuContext(), de)).isEqualTo("Einrichten")
        assertThat(SettingsMenu.value(MenuEntry.VALUES, withValues, MenuContext(), de)).isEqualTo("An")
        assertThat(SettingsMenu.step(MenuEntry.VALUES, withValues, +1)!!.showValues).isFalse()
        // The other rooms likewise; hidden, none shows.
        assertThat(SettingsMenu.value(MenuEntry.OTHER_ROOMS, configured, MenuContext(), de)).isEqualTo("Einrichten")
        assertThat(SettingsMenu.value(MenuEntry.OTHER_ROOMS, withRooms, MenuContext(), de)).isEqualTo("An")
        assertThat(withRooms.shownOtherRooms).containsExactly("media_player.kitchen")
        assertThat(SettingsMenu.step(MenuEntry.OTHER_ROOMS, withRooms, +1)!!.shownOtherRooms).isEmpty()
        // The screen goes dark while no one is in the room once there is a sensor to tell, and
        // "Turn off after" then counts that time too.
        assertThat(SettingsMenu.value(MenuEntry.SCREEN_OFF, configured, MenuContext(), de)).isEqualTo("Einrichten")
        assertThat(SettingsMenu.value(MenuEntry.SCREEN_OFF, withSensors, MenuContext(), de)).isEqualTo("Wenn niemand da ist")
        assertThat(withSensors.darkWhenNobody).isTrue()
        assertThat(SettingsMenu.description(MenuEntry.SLEEP_AFTER, withSensors, MenuContext(), de)).contains("niemand")
        val never = SettingsMenu.step(MenuEntry.SCREEN_OFF, withSensors, +1)!!
        assertThat(SettingsMenu.value(MenuEntry.SCREEN_OFF, never, MenuContext(), de)).isEqualTo("Nie")
        assertThat(never.darkWhenNobody).isFalse()
        assertThat(SettingsMenu.description(MenuEntry.SLEEP_AFTER, never, MenuContext(), de)).doesNotContain("niemand")
        // Notifications are a switch, off at first. Turned off after a registration, the TV stays
        // listed in Home Assistant; a registration Home Assistant didn't take says so.
        assertThat(SettingsMenu.value(MenuEntry.NOTIFICATIONS, configured, MenuContext(), de)).isEqualTo("Aus")
        val notifying = SettingsMenu.step(MenuEntry.NOTIFICATIONS, configured, +1)!!
        assertThat(notifying.notifications).isTrue()
        assertThat(SettingsMenu.description(MenuEntry.NOTIFICATIONS, notifying, MenuContext(notifyFailed = true), de)).contains("nicht")
        assertThat(SettingsMenu.description(MenuEntry.NOTIFICATIONS, configured.copy(notifyWebhook = "hook"), MenuContext(), de)).contains("löschst")
    }

    @Test
    fun `sections stay together in menu order`() {
        val sections = SettingsMenu.entries.map { it.section }
        assertThat(sections).isEqualTo(sections.sortedBy { it.ordinal })
    }

    @Test
    fun `the first level shows the groups, each saying what is in it, and every setting is in one`() {
        val groups = SettingsMenu.groups(configured, MenuContext(), de)
        assertThat(groups.map { it.label }).containsExactly("Bild", "Informationen", "Licht", "Fernbedienung", "Timer", "System")
        for (g in groups) {
            assertThat(g.entry).isNull()
            assertThat(g.description).endsWith(".")
            assertThat(SettingsMenu.rows(configured, MenuContext(), de, g.section!!)).isNotEmpty()
        }
        assertThat(SettingsMenu.sections.flatMap { SettingsMenu.entriesOf(it) }).containsExactly(*(SettingsMenu.entries).toTypedArray())
        assertThat(SettingsMenu.entriesOf(MenuSection.PICTURE)).containsExactly(
            MenuEntry.VIEW, MenuEntry.QUEUE, MenuEntry.APPEARANCE, MenuEntry.BACKGROUND, MenuEntry.INTENSITY, MenuEntry.MOTION,
        )
        assertThat(SettingsMenu.entriesOf(MenuSection.SYSTEM)).containsExactly(
            MenuEntry.PHONE_SETUP, MenuEntry.CONNECTION, MenuEntry.MUSIC_ASSISTANT, MenuEntry.SPEAKER, MenuEntry.OTHER_ROOMS, MenuEntry.PLAY_HERE, MenuEntry.LANGUAGE, MenuEntry.UPDATE,
            MenuEntry.UPDATE_CHECK,
        )
    }

    @Test
    fun `the update line says what is known of a new version, the system group tells of one, and looking for them is a switch`() {
        fun ctx(latest: String?, state: UpdateState = UpdateState.IDLE, name: String = "2026.10.5") =
            MenuContext(update = UpdateInfo(name, latest, state))
        fun value(c: MenuContext) = SettingsMenu.value(MenuEntry.UPDATE, configured, c, de)
        assertThat(value(ctx(null))).isEqualTo("Nicht geprüft")
        assertThat(value(ctx(null, state = UpdateState.CHECKING))).isEqualTo("Wird geprüft")
        assertThat(value(ctx("v2026.10.5"))).isEqualTo("Auf dem neuesten Stand")
        assertThat(value(ctx("v2026.11.0"))).isEqualTo("Version\u00A02026.11.0")
        assertThat(value(ctx("v2026.11.0", state = UpdateState.DOWNLOADING))).isEqualTo("Wird geladen")
        assertThat(value(ctx("v2026.11.0", state = UpdateState.FAILED))).isEqualTo("Hat nicht geklappt")
        // A build of one's own names itself and looks for nothing.
        assertThat(value(ctx("v2026.11.0", name = "2026.10.24 (abc1234)"))).isEqualTo("2026.10.24 (abc1234)")
        // Looking is off until it is turned on.
        val on = configured.copy(updateCheck = true)
        val off = configured
        fun system(c: MenuContext, s: Settings = on) = SettingsMenu.groups(s, c, de).single { it.section == MenuSection.SYSTEM }.value
        assertThat(system(ctx("v2026.11.0"))).isEqualTo("Neue Version")
        assertThat(system(ctx("v2026.10.5"))).isEqualTo("")
        // Turned off, Klangbild looks for nothing by itself and the group tells of nothing; the
        // Update line still says what is known, and only OK acts on it.
        assertThat(system(ctx("v2026.11.0"), off)).isEqualTo("")
        assertThat(SettingsMenu.value(MenuEntry.UPDATE, off, ctx(null), de)).isEqualTo("Nicht geprüft")
        assertThat(SettingsMenu.step(MenuEntry.UPDATE, configured, -1)).isNull()
        // Check for updates is a switch like the others.
        assertThat(SettingsMenu.value(MenuEntry.UPDATE_CHECK, on, ctx(null), de)).isEqualTo("An")
        assertThat(SettingsMenu.value(MenuEntry.UPDATE_CHECK, off, ctx(null), de)).isEqualTo("Aus")
        assertThat(SettingsMenu.step(MenuEntry.UPDATE_CHECK, on, -1)).isEqualTo(off)
        assertThat(SettingsMenu.step(MenuEntry.UPDATE_CHECK, off, +1, wrap = true)).isEqualTo(on)
        // The explanations say what each line does now.
        assertThat(SettingsMenu.description(MenuEntry.UPDATE, configured, ctx("v2026.11.0"), de)).contains("zeigt, was neu ist")
        assertThat(SettingsMenu.description(MenuEntry.UPDATE_CHECK, on, ctx(null), de)).contains("höchstens einmal am\u00A0Tag")
        assertThat(SettingsMenu.description(MenuEntry.UPDATE_CHECK, off, ctx(null), de)).contains("OK\u00A0bei Update fragt trotzdem")
    }

    @Test
    fun `the view goes from the normal one to edge to edge and Cover Flow`() {
        val view = SettingsMenu.rows(configured, MenuContext(), de, MenuSection.PICTURE).first { it.entry == MenuEntry.VIEW }
        assertThat(view.label).isEqualTo("Ansicht")
        assertThat(view.value).isEqualTo("Normal")
        assertThat(view.dimmed).isFalse()
        val edge = SettingsMenu.step(MenuEntry.VIEW, configured, +1)!!
        assertThat(edge.view).isEqualTo(StageView.EDGE)
        assertThat(SettingsMenu.value(MenuEntry.VIEW, edge, MenuContext(), de)).isEqualTo("Randlos")
        assertThat(SettingsMenu.value(MenuEntry.VIEW, edge, MenuContext(), TestTexts.english())).isEqualTo("Edge to edge")
        val flow = SettingsMenu.step(MenuEntry.VIEW, edge, +1)!!
        assertThat(flow.view).isEqualTo(StageView.FLOW)
        assertThat(SettingsMenu.value(MenuEntry.VIEW, flow, MenuContext(), de)).isEqualTo("Cover Flow")
        // Right stops at Cover Flow, OK goes round.
        assertThat(SettingsMenu.step(MenuEntry.VIEW, flow, +1)!!.view).isEqualTo(StageView.FLOW)
        assertThat(SettingsMenu.step(MenuEntry.VIEW, flow, +1, wrap = true)!!.view).isEqualTo(StageView.NORMAL)
    }

    @Test
    fun `the queue is off or a list, and in Cover Flow it says where the list shows`() {
        val en = TestTexts.english()
        assertThat(SettingsMenu.value(MenuEntry.QUEUE, configured, MenuContext(), de)).isEqualTo("Aus")
        val list = SettingsMenu.step(MenuEntry.QUEUE, configured.copy(maUrl = "http://192.168.1.5:8095", maToken = "ma"), +1)!!
        assertThat(list.queue).isEqualTo(QueueDisplay.LIST)
        assertThat(SettingsMenu.value(MenuEntry.QUEUE, list, MenuContext(), de)).isEqualTo("Liste")
        assertThat(SettingsMenu.step(MenuEntry.QUEUE, list, +1, wrap = true)!!.queue).isEqualTo(QueueDisplay.OFF)
        assertThat(SettingsMenu.description(MenuEntry.QUEUE, list, MenuContext(), en)).isEqualTo(en[Strings.aboutQueueList])
        // Cover Flow shows the next tracks as covers: the list keeps its setting for the other views.
        val inFlow = list.copy(view = StageView.FLOW)
        assertThat(SettingsMenu.value(MenuEntry.QUEUE, inFlow, MenuContext(), de)).isEqualTo("Liste")
        assertThat(SettingsMenu.description(MenuEntry.QUEUE, inFlow, MenuContext(), en)).isEqualTo(en[Strings.aboutQueueInFlow])
        assertThat(SettingsMenu.rows(inFlow, MenuContext(), de, MenuSection.PICTURE).first { it.entry == MenuEntry.QUEUE }.dimmed).isFalse()
    }

    @Test
    fun `the track number is off at first, then in the top line or the last`() {
        val en = TestTexts.english()
        val row = SettingsMenu.rows(configured, MenuContext(), en, MenuSection.INFO).first { it.entry == MenuEntry.TRACK_NUMBER }
        assertThat(row.label).isEqualTo("Track number")
        assertThat(row.value).isEqualTo("Off")
        // Home Assistant asks Music Assistant for the queue: nothing to set up in Klangbild.
        assertThat(row.dimmed).isFalse()
        assertThat(row.description).isEqualTo(en[Strings.aboutTrackNumberOff])
        val top = SettingsMenu.step(MenuEntry.TRACK_NUMBER, configured, +1)!!
        assertThat(top.trackNumber).isEqualTo(TrackNumber.TOP)
        assertThat(top.display.trackNumber).isEqualTo(TrackNumber.TOP)
        assertThat(SettingsMenu.value(MenuEntry.TRACK_NUMBER, top, MenuContext(), de)).isEqualTo("Oben")
        assertThat(SettingsMenu.description(MenuEntry.TRACK_NUMBER, top, MenuContext(), en))
            .isEqualTo("${en[Strings.aboutTrackNumberTop]} ${en[Strings.aboutTrackNumberNeeds]}")
        val bottom = SettingsMenu.step(MenuEntry.TRACK_NUMBER, top, +1)!!
        assertThat(bottom.trackNumber).isEqualTo(TrackNumber.BOTTOM)
        assertThat(SettingsMenu.value(MenuEntry.TRACK_NUMBER, bottom, MenuContext(), en)).isEqualTo("Bottom")
        assertThat(SettingsMenu.description(MenuEntry.TRACK_NUMBER, bottom, MenuContext(), en))
            .isEqualTo("${en[Strings.aboutTrackNumberBottom]} ${en[Strings.aboutTrackNumberNeeds]}")
        // Right stops at the end, OK goes round.
        assertThat(SettingsMenu.step(MenuEntry.TRACK_NUMBER, bottom, +1)!!.trackNumber).isEqualTo(TrackNumber.BOTTOM)
        assertThat(SettingsMenu.step(MenuEntry.TRACK_NUMBER, bottom, +1, wrap = true)!!.trackNumber).isEqualTo(TrackNumber.OFF)
    }

    @Test
    fun `the song's words are a setting too, and without Music Assistant they say what they need`() {
        val lyrics = SettingsMenu.rows(configured, MenuContext(), de, MenuSection.INFO).first { it.entry == MenuEntry.LYRICS }
        assertThat(lyrics.label).isEqualTo("Songtext")
        assertThat(lyrics.value).isEqualTo("Nur mit Music\u00A0Assistant")
        assertThat(lyrics.dimmed).isTrue()
        assertThat(SettingsMenu.step(MenuEntry.LYRICS, configured, +1)).isNull()
        val withMa = configured.copy(maUrl = "http://192.168.1.5:8095", maToken = "t")
        val on = SettingsMenu.step(MenuEntry.LYRICS, withMa, +1)!!
        assertThat(on.lyrics).isTrue()
        assertThat(SettingsMenu.value(MenuEntry.LYRICS, on, MenuContext(), de)).isEqualTo("An")
        assertThat(SettingsMenu.rows(on, MenuContext(), de, MenuSection.INFO).first { it.entry == MenuEntry.LYRICS }.dimmed).isFalse()
        assertThat(SettingsMenu.value(MenuEntry.LYRICS, withMa, MenuContext(), TestTexts.english())).isEqualTo("Off")
    }

    @Test
    fun `the artist info is a setting too, and without Music Assistant it says what it needs`() {
        val info = SettingsMenu.rows(configured, MenuContext(), de, MenuSection.INFO).first { it.entry == MenuEntry.ARTIST_INFO }
        assertThat(info.label).isEqualTo("Künstlerinfo")
        assertThat(info.dimmed).isTrue()
        assertThat(SettingsMenu.step(MenuEntry.ARTIST_INFO, configured, +1)).isNull()
        assertThat(SettingsMenu.opensSetup(MenuEntry.ARTIST_INFO, configured)).isTrue()
        val withMa = configured.copy(maUrl = "http://192.168.1.5:8095", maToken = "t")
        val on = SettingsMenu.step(MenuEntry.ARTIST_INFO, withMa, +1)!!
        assertThat(on.artistInfo).isTrue()
        assertThat(SettingsMenu.value(MenuEntry.ARTIST_INFO, on, MenuContext(), de)).isEqualTo("An")
        assertThat(SettingsMenu.value(MenuEntry.ARTIST_INFO, withMa, MenuContext(), TestTexts.english())).isEqualTo("Off")
        assertThat(SettingsMenu.rows(on, MenuContext(), de, MenuSection.INFO).map { it.entry }).containsExactly(
            MenuEntry.CLOCK, MenuEntry.PROGRESS_BAR, MenuEntry.NEXT, MenuEntry.TRACK_NUMBER, MenuEntry.ALBUM, MenuEntry.GROUP, MenuEntry.VOLUME, MenuEntry.VALUES,
            MenuEntry.NOTIFICATIONS, MenuEntry.LYRICS, MenuEntry.LYRICS_DELAY, MenuEntry.ARTIST_INFO, MenuEntry.TRANSCRIPT, MenuEntry.SPOKEN_INFO,
        )
    }

    @Test
    fun `the transcript and the info about books and podcasts are settings of their own, off at first`() {
        val withMa = configured.copy(maUrl = "http://192.168.1.5:8095", maToken = "t")
        fun row(entry: MenuEntry, s: Settings, ctx: MenuContext = MenuContext()) = SettingsMenu.rows(s, ctx, de, MenuSection.INFO).first { it.entry == entry }
        assertThat(row(MenuEntry.TRANSCRIPT, withMa).let { it.label to it.value }).isEqualTo("Podcast-Transkript" to "Aus")
        assertThat(row(MenuEntry.SPOKEN_INFO, withMa).let { it.label to it.value }).isEqualTo("Buch- und Podcast-Info" to "Aus")
        val transcript = SettingsMenu.step(MenuEntry.TRANSCRIPT, withMa, +1)!!
        assertThat(transcript).isEqualTo(withMa.copy(transcript = true))
        assertThat(row(MenuEntry.TRANSCRIPT, transcript).value).isEqualTo("An")
        assertThat(SettingsMenu.step(MenuEntry.SPOKEN_INFO, withMa, +1)).isEqualTo(withMa.copy(spokenInfo = true))
        // Both come from Music Assistant, and the setup is a press of OK away.
        for (entry in listOf(MenuEntry.TRANSCRIPT, MenuEntry.SPOKEN_INFO)) {
            assertThat(row(entry, configured).dimmed).isTrue()
            assertThat(SettingsMenu.step(entry, configured, +1)).isNull()
            assertThat(SettingsMenu.opensSetup(entry, configured)).isTrue()
        }
        // Switched on with a version that has no transcripts, it says so.
        val tooOld = MenuContext(transcriptsTooOld = true)
        assertThat(row(MenuEntry.TRANSCRIPT, transcript, tooOld).description).contains("2.11")
        assertThat(row(MenuEntry.TRANSCRIPT, transcript).description).doesNotContain("2.11")
        assertThat(row(MenuEntry.TRANSCRIPT, withMa, tooOld).description).doesNotContain("2.11")
    }

    @Test
    fun `the lyrics can wait in a group, a tenth of a second at a time, with Music Assistant`() {
        val delay = SettingsMenu.rows(configured, MenuContext(), de, MenuSection.INFO).first { it.entry == MenuEntry.LYRICS_DELAY }
        assertThat(delay.label).isEqualTo("Songtext in der Gruppe")
        assertThat(delay.value).isEqualTo("Einrichten")
        assertThat(delay.description).contains("Music\u00A0Assistant")
        assertThat(delay.dimmed).isTrue()
        assertThat(SettingsMenu.step(MenuEntry.LYRICS_DELAY, configured, +1)).isNull()
        // Off at first.
        val withMa = configured.copy(maUrl = "http://192.168.1.5:8095", maToken = "t")
        assertThat(SettingsMenu.value(MenuEntry.LYRICS_DELAY, withMa, MenuContext(), de)).isEqualTo("Aus")
        assertThat(SettingsMenu.description(MenuEntry.LYRICS_DELAY, withMa, MenuContext(), de)).contains("Gruppenverzögerung")
        val later = SettingsMenu.step(MenuEntry.LYRICS_DELAY, withMa.copy(lyricsGroupDelayMs = 700), +1)!!
        assertThat(later.lyricsGroupDelayMs).isEqualTo(800)
        assertThat(SettingsMenu.value(MenuEntry.LYRICS_DELAY, later, MenuContext(), de)).isEqualTo("0,8\u00A0s später")
        assertThat(SettingsMenu.value(MenuEntry.LYRICS_DELAY, later, MenuContext(), TestTexts.english())).isEqualTo("0.8\u00A0s later")
        assertThat(SettingsMenu.description(MenuEntry.LYRICS_DELAY, later, MenuContext(), de)).contains("0,8\u00A0Sekunden")
        // Left from the first step turns it off; right stops at two seconds, and OK goes round.
        assertThat(SettingsMenu.step(MenuEntry.LYRICS_DELAY, withMa.copy(lyricsGroupDelayMs = 100), -1)!!.lyricsGroupDelayMs).isEqualTo(0)
        val most = withMa.copy(lyricsGroupDelayMs = 2_000)
        assertThat(SettingsMenu.step(MenuEntry.LYRICS_DELAY, most, +1)!!.lyricsGroupDelayMs).isEqualTo(2_000)
        assertThat(SettingsMenu.step(MenuEntry.LYRICS_DELAY, most, +1, wrap = true)!!.lyricsGroupDelayMs).isEqualTo(0)
    }

    @Test
    fun `playing here needs Music Assistant, plays while Klangbild is open or always, and says what keeps it from playing`() {
        val row = SettingsMenu.rows(configured, MenuContext(), de, MenuSection.SYSTEM).first { it.entry == MenuEntry.PLAY_HERE }
        assertThat(row.label).isEqualTo("Hier abspielen")
        assertThat(row.value).isEqualTo("Nur mit Music\u00A0Assistant")
        assertThat(row.dimmed).isTrue()
        assertThat(SettingsMenu.step(MenuEntry.PLAY_HERE, configured, +1)).isNull()
        val withMa = configured.copy(maUrl = "http://192.168.1.5:8095", maToken = "t")
        assertThat(withMa.tvSpeaker).isFalse()
        // Turned on, it plays while Klangbild is open; a step further, always.
        val on = SettingsMenu.step(MenuEntry.PLAY_HERE, withMa, +1)!!
        assertThat(on.playHere).isEqualTo(PlayHere.OPEN)
        assertThat(on.speakerOn).isTrue()
        assertThat(on.speakerRuns(open = true)).isTrue()
        assertThat(on.speakerRuns(open = false)).isFalse()
        assertThat(SettingsMenu.value(MenuEntry.PLAY_HERE, on, MenuContext(), de)).isEqualTo("Solange geöffnet")
        val always = SettingsMenu.step(MenuEntry.PLAY_HERE, on, +1)!!
        assertThat(always.playHere).isEqualTo(PlayHere.ALWAYS)
        assertThat(always.speakerRuns(open = false)).isTrue()
        assertThat(SettingsMenu.value(MenuEntry.PLAY_HERE, always, MenuContext(), de)).isEqualTo("Immer")
        assertThat(SettingsMenu.step(MenuEntry.PLAY_HERE, always, +1)!!.playHere).isEqualTo(PlayHere.ALWAYS)
        assertThat(SettingsMenu.step(MenuEntry.PLAY_HERE, always, +1, wrap = true)!!.playHere).isEqualTo(PlayHere.OFF)
        val en = TestTexts.english()
        assertThat(SettingsMenu.label(MenuEntry.PLAY_HERE, en)).isEqualTo("Play here")
        assertThat(SettingsMenu.description(MenuEntry.PLAY_HERE, on, MenuContext(), en)).contains("never interrupts another app")
        assertThat(SettingsMenu.description(MenuEntry.PLAY_HERE, always, MenuContext(), en)).contains("keeps playing while Klangbild is closed")
        val said = SpeakerLink.entries.associateWith { SettingsMenu.description(MenuEntry.PLAY_HERE, on, MenuContext(speaker = it), en) }
        assertThat(said[SpeakerLink.TOO_OLD]).isNotNull().contains("2.10.7")
        assertThat(said[SpeakerLink.UNREACHABLE]).isNotNull().contains("8927")
        assertThat(said[SpeakerLink.CONNECTED]).isEqualTo(said[SpeakerLink.CONNECTING])
        // What keeps it from playing is said only while it is on.
        assertThat(SettingsMenu.description(MenuEntry.PLAY_HERE, withMa, MenuContext(speaker = SpeakerLink.TOO_OLD), en)).doesNotContain("2.10.7")
        // While this TV is the speaker followed, it stays on here: left does nothing, OK opens the
        // setup where it would turn it off, and the other steps go as ever.
        val followed = on.copy(entityId = EntityId.THIS_TV)
        assertThat(SettingsMenu.step(MenuEntry.PLAY_HERE, followed, -1)).isNull()
        assertThat(SettingsMenu.opensSetup(MenuEntry.PLAY_HERE, followed)).isFalse()
        val followedAlways = SettingsMenu.step(MenuEntry.PLAY_HERE, followed, +1, wrap = true)!!
        assertThat(followedAlways.playHere).isEqualTo(PlayHere.ALWAYS)
        assertThat(SettingsMenu.opensSetup(MenuEntry.PLAY_HERE, followedAlways)).isTrue()
        assertThat(SettingsMenu.opensSetup(MenuEntry.PLAY_HERE, always)).isFalse()
        assertThat(SettingsMenu.description(MenuEntry.PLAY_HERE, followed, MenuContext(), en)).contains("choose another speaker")
        // What keeps it from playing is still said then.
        assertThat(SettingsMenu.description(MenuEntry.PLAY_HERE, followed, MenuContext(speaker = SpeakerLink.TOO_OLD), en)).contains("2.10.7")
        assertThat(SettingsMenu.description(MenuEntry.PLAY_HERE, followed, MenuContext(speaker = SpeakerLink.NO_KEY), en)).contains("keeps trying")
    }

    @Test
    fun `the speaker switches between the one followed and this TV, which then plays here`() {
        val en = TestTexts.english()
        assertThat(SettingsMenu.label(MenuEntry.SPEAKER, en)).isEqualTo("Speaker")
        assertThat(SettingsMenu.value(MenuEntry.SPEAKER, configured, MenuContext(), de)).isEqualTo("Nur mit Music\u00A0Assistant")
        assertThat(SettingsMenu.step(MenuEntry.SPEAKER, configured, +1)).isNull()
        val withMa = configured.copy(maUrl = "http://192.168.1.5:8095", maToken = "t")
        assertThat(SettingsMenu.value(MenuEntry.SPEAKER, withMa, MenuContext(speakerName = "Wohnzimmer"), de)).isEqualTo("Wohnzimmer")
        // Until Home Assistant has told its name, the entity's stands in.
        assertThat(SettingsMenu.value(MenuEntry.SPEAKER, withMa, MenuContext(), de)).isEqualTo("Wz")
        val tv = SettingsMenu.step(MenuEntry.SPEAKER, withMa, +1)!!
        assertThat(tv.entityId).isEqualTo(EntityId.THIS_TV)
        assertThat(tv.speakerOn).isTrue()
        assertThat(tv.otherSpeaker).isEqualTo("media_player.wz")
        // Playing here, which this TV turns on, stays always if it was.
        assertThat(SettingsMenu.step(MenuEntry.SPEAKER, withMa.copy(playHere = PlayHere.ALWAYS), +1)!!.playHere).isEqualTo(PlayHere.ALWAYS)
        assertThat(SettingsMenu.value(MenuEntry.SPEAKER, tv, MenuContext(speakerName = "Wohnzimmer"), de)).isEqualTo("Dieser Fernseher")
        assertThat(SettingsMenu.opensSetup(MenuEntry.SPEAKER, tv)).isFalse()
        // Back again, and this TV still plays as one of the speakers.
        val back = SettingsMenu.step(MenuEntry.SPEAKER, tv, -1)!!
        assertThat(back.entityId).isEqualTo("media_player.wz")
        assertThat(back.tvSpeaker).isTrue()
        // Playing here turned off while this TV is followed goes back too.
        assertThat(SettingsMenu.opensSetup(MenuEntry.PLAY_HERE, tv.copy(playHere = PlayHere.ALWAYS))).isFalse()
        assertThat(SettingsMenu.description(MenuEntry.PLAY_HERE, tv, MenuContext(), en)).contains("Turned off")
        val off = SettingsMenu.step(MenuEntry.PLAY_HERE, tv, -1)!!
        assertThat(off.entityId).isEqualTo("media_player.wz")
        assertThat(off.tvSpeaker).isFalse()
        // This TV chosen on the phone with no speaker before it: another one is chosen there.
        val only = withMa.copy(entityId = EntityId.THIS_TV, playHere = PlayHere.OPEN)
        assertThat(SettingsMenu.step(MenuEntry.SPEAKER, only, +1)).isNull()
        assertThat(SettingsMenu.opensSetup(MenuEntry.SPEAKER, only)).isTrue()
        assertThat(SettingsMenu.description(MenuEntry.SPEAKER, only, MenuContext(), en)).contains("QR")
    }
}
