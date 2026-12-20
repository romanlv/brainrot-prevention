package dev.brainrotprevention.model

import java.util.Locale

/**
 * Which Settings pages Strict Mode's "Block Settings" blocks: only the ones that can turn the blocker off. The rest
 * of Settings stays usable (1.0.7; before, every page of a guarded package was blocked, which locked the user out
 * of Wi-Fi, display and every other setting while Strict Mode ran).
 *
 * A page is protected when:
 * - it is about this app: its name is in the window title or in a heading (a node with no clickable ancestor), as on
 *   its App info, its accessibility page, its device admin, usage access, notification access or battery page;
 * - its title (window title or a heading) is one of the protected titles: Developer options and Wireless debugging
 *   (adb can turn the service off), Date & time and Time zone (moving the clock or the zone shifts schedules and
 *   limits), Users (another user or Guest has no blocker) and Accessibility shortcuts (a shortcut toggles the service
 *   off), in English and in the device language.
 *
 * Lists that show the app only in a tappable row stay open (the Apps page's recently opened apps, All apps, the
 * Accessibility list, Settings search, notification lists with a switch per app, battery lists): the row leads to a
 * page that is protected. Labels are matched by [APP_NAME], which isn't translated; the app, service and admin labels
 * all start with it.
 */
object SettingsPages {
    const val APP_NAME = "Brainrot Prevention"

    /** English titles (AOSP/Pixel, and Samsung's "Date and time"), used besides the translated ones. */
    val DEFAULT_TITLES: Set<String> = setOf(
        "developer options",
        "wireless debugging",
        "date & time",
        "date and time",
        "time zone",
        "select time zone",
        "users",
        "multiple users",
        "accessibility shortcuts",
    )

    /** Settings string resources of the protected titles (same names in AOSP Settings and SettingsGoogle, API 37). */
    val TITLE_RESOURCES: List<String> = listOf(
        "development_settings_title",
        "adb_wireless_settings",
        "date_and_time",
        "date_time_set_timezone_title",
        "date_time_set_timezone",
        "user_settings_title",
        "accessibility_shortcuts_settings_title",
    )

    /** One node of a Settings window. [row]: an id of its nearest clickable ancestor (itself included), or -1. */
    data class Node(val text: CharSequence?, val row: Int)

    fun normalize(title: CharSequence): String = title.toString().trim().lowercase(Locale.ROOT)

    /** Why the page is protected, or null. [protectedTitles] are [normalize]d. */
    fun protectedReason(title: CharSequence?, nodes: List<Node>, protectedTitles: Set<String> = DEFAULT_TITLES): String? {
        title?.let { t ->
            if (t.contains(APP_NAME, ignoreCase = true)) return "title:app"
            if (normalize(t) in protectedTitles) return "title:$t"
        }
        for (n in nodes) {
            if (n.row >= 0) continue
            val s = n.text ?: continue
            if (s.contains(APP_NAME, ignoreCase = true)) return "heading:app"
            if (normalize(s) in protectedTitles) return "heading:$s"
        }
        return null
    }
}
