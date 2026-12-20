package dev.brainrotprevention.platform.enforce

/**
 * Settings on Android 16+ (Pixel) forwards a deep link such as `ACTION_WIFI_SETTINGS` from its trampoline activity
 * (`Settings$WifiSettingsActivity`) to one host activity (`homepage.DeepLinkHomepageActivity`) that shows the page.
 * The host's component says nothing about the page, and every deep link (Accessibility included) goes through it.
 * So the host is reported under the component of the trampoline that resumed in the same package just before it
 * (within [WINDOW_MS]); a host resume without one keeps the host's own component. The Strict Mode Settings guard then
 * judges the page that was asked for. Pages reached from there are new activities and are judged again.
 *
 * Each scan of the UsageStats window calls [begin], then [resumed] for its activity resumes in event order. The same
 * events come back in later scans; a host resume too close to the scan's start to see its trampoline keeps the alias
 * an earlier scan found. Not thread-safe; [ForegroundSource] serialises calls.
 */
class DeepLinkHosts(private val hosts: Set<String> = HOSTS) {
    /** host component → the trampoline component it currently shows (latest host resume). */
    private val alias = HashMap<String, String>()

    /** pkg → (component, time) of its last resumed non-host activity. */
    private val lastResume = HashMap<String, Pair<String, Long>>()

    private var scanStart = Long.MIN_VALUE

    fun begin(fromMs: Long) {
        scanStart = fromMs
        lastResume.clear()
    }

    fun resumed(pkg: String, component: String, atMs: Long) {
        if (component in hosts) {
            if (atMs - scanStart < WINDOW_MS) return
            val prev = lastResume[pkg]
            if (prev != null && atMs - prev.second in 0..WINDOW_MS) alias[component] = prev.first else alias.remove(component)
        } else {
            lastResume[pkg] = component to atMs
        }
    }

    /** The component to report for [component]. */
    fun resolve(component: String?): String? = component?.let { alias[it] ?: it }

    companion object {
        const val WINDOW_MS = 3_000L
        val HOSTS: Set<String> = setOf("com.android.settings/com.android.settings.homepage.DeepLinkHomepageActivity")
    }
}
