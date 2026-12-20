package dev.brainrotprevention.platform

import dev.brainrotprevention.platform.enforce.DeepLinkHosts
import org.junit.Assert.assertEquals
import org.junit.Test

class DeepLinkHostsTest {
    private val s = "com.android.settings"
    private val host = "$s/$s.homepage.DeepLinkHomepageActivity"
    private val wifi = "$s/$s.Settings\$WifiSettingsActivity"
    private val a11y = "$s/$s.Settings\$AccessibilitySettingsActivity"

    // The Pixel 9a report: the bed app opens Wi-Fi settings, which hands over to the host 200 ms later.
    private fun scan(d: DeepLinkHosts, from: Long, vararg resumes: Pair<String, Long>) {
        d.begin(from)
        for ((c, t) in resumes) d.resumed(c.substringBefore('/'), c, t)
    }

    @Test
    fun hostShowsThePageItWasOpenedFor() {
        val d = DeepLinkHosts()
        scan(d, 0, "app/app.Main" to 10_000, wifi to 20_000, host to 20_200)
        assertEquals(wifi, d.resolve(host))
        assertEquals("app/app.Main", d.resolve("app/app.Main"))
        assertEquals(null, d.resolve(null))
    }

    @Test
    fun eachHostResumeIsJudgedAgain() {
        val d = DeepLinkHosts()
        scan(d, 0, wifi to 20_000, host to 20_200, a11y to 30_000, host to 30_150)
        assertEquals(a11y, d.resolve(host))
        // Back to the host from a page reached inside Settings: whatever resumed just before it.
        scan(d, 0, wifi to 20_000, host to 20_200, "$s/$s.SubSettings" to 25_000, host to 26_000)
        assertEquals("$s/$s.SubSettings", d.resolve(host))
        // Resumed with no trampoline just before (from Recents, long after): the host itself.
        scan(d, 0, wifi to 20_000, host to 20_200, host to 40_000)
        assertEquals(host, d.resolve(host))
    }

    @Test
    fun aliasSurvivesTheTrampolineLeavingTheScanWindow() {
        val d = DeepLinkHosts()
        scan(d, 0, wifi to 20_000, host to 20_200)
        // 60 s later the trampoline is out of the window but the host resume (200 ms later) is still in it.
        scan(d, 20_100, host to 20_200)
        assertEquals(wifi, d.resolve(host))
        // Both out of the window: the alias stays (the host is still the page it was).
        scan(d, 30_000)
        assertEquals(wifi, d.resolve(host))
    }

    @Test
    fun trampolineFromAnotherPackageDoesNotCount() {
        val d = DeepLinkHosts()
        scan(d, 0, "other/other.Settings\$WifiSettingsActivity" to 20_000, host to 20_200)
        assertEquals(host, d.resolve(host))
    }
}
