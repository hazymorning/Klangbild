package io.github.hazymorning.klangbild.domain

import assertk.assertThat
import assertk.assertions.isEqualTo
import kotlin.test.Test

/** How the pages about what plays take turns. */
class AboutTest {
    @Test
    fun `a page stands long enough to be read, and after the last one the first comes again`() {
        assertThat(AboutPacing.durationMs(0)).isEqualTo(AboutPacing.MIN_MS)
        assertThat(AboutPacing.durationMs(300)).isEqualTo(AboutPacing.START_MS + 300 * AboutPacing.MS_PER_CHAR)
        assertThat(AboutPacing.durationMs(10_000)).isEqualTo(AboutPacing.MAX_MS)
        val pages = intArrayOf(300, 300, 100)
        val first = AboutPacing.durationMs(300)
        assertThat(AboutPacing.pageAt(0, pages)).isEqualTo(0)
        assertThat(AboutPacing.pageAt(first - 1, pages)).isEqualTo(0)
        assertThat(AboutPacing.pageAt(first, pages)).isEqualTo(1)
        assertThat(AboutPacing.pageAt(2 * first, pages)).isEqualTo(2)
        assertThat(AboutPacing.pageAt(2 * first + AboutPacing.MIN_MS, pages)).isEqualTo(0)
        // A single page stands throughout.
        assertThat(AboutPacing.pageAt(10 * 60_000L, intArrayOf(500))).isEqualTo(0)
    }

    @Test
    fun `after a long text's last page the first one rests before the others come again`() {
        val pages = intArrayOf(300, 100)
        val round = AboutPacing.durationMs(300) + AboutPacing.durationMs(100)
        val rest = 60_000L
        assertThat(AboutPacing.pageAt(round - 1, pages, rest)).isEqualTo(1)
        assertThat(AboutPacing.pageAt(round, pages, rest)).isEqualTo(0)
        assertThat(AboutPacing.pageAt(round + rest + AboutPacing.durationMs(300) - 1, pages, rest)).isEqualTo(0)
        assertThat(AboutPacing.pageAt(round + rest + AboutPacing.durationMs(300), pages, rest)).isEqualTo(1)
    }
}
