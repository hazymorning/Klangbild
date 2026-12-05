package io.github.hazymorning.klangbild.app

import io.github.hazymorning.klangbild.config.SecretBox
import io.github.hazymorning.klangbild.config.SettingsStore
import io.github.hazymorning.klangbild.config.ValueStore
import io.github.hazymorning.klangbild.data.ha.HaDevice
import io.github.hazymorning.klangbild.setup.SetupInfo
import io.github.hazymorning.klangbild.setup.SetupServer
import io.github.hazymorning.klangbild.text.AppLanguage
import io.github.hazymorning.klangbild.text.LanguageStore
import io.github.hazymorning.klangbild.text.Locale
import io.github.hazymorning.klangbild.text.Localizer
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** A controller on the settings in [values], in English, with secrets kept as they are and a setup page that is never served. */
internal fun testController(
    scope: CoroutineScope,
    http: HttpClient,
    values: ValueStore,
    now: () -> Long = { System.currentTimeMillis() },
    device: HaDevice? = null,
) = NowPlayingController(scope, http, http, SettingsStore(values, PlainBox), Localizer(English), { null }, { _, _ -> NoSetupPage }, QuietLog, now, device = device)

/** Keeps secrets as they are. */
private object PlainBox : SecretBox {
    override fun seal(plain: String) = plain

    override fun open(stored: String) = stored

    override fun isPlain(stored: String) = false
}

private object English : LanguageStore {
    override fun get() = AppLanguage.ENGLISH

    override fun set(language: AppLanguage) = Unit

    override fun systemLocales() = listOf(Locale("en", "US"))

    override fun clock24(locales: List<Locale>) = false
}

/** A setup page that is never served. */
private object NoSetupPage : SetupServer {
    override val info: StateFlow<SetupInfo?> = MutableStateFlow(null)
    override val origin: String? = null

    override fun start() = Unit

    override fun stop() = Unit
}
