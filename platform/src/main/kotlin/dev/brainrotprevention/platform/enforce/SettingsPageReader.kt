package dev.brainrotprevention.platform.enforce

import android.content.Context
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import dev.brainrotprevention.model.ForegroundApp
import dev.brainrotprevention.model.SettingsPages
import dev.brainrotprevention.platform.log.Brp
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Reads the Settings windows in front for Strict Mode's "Block Settings" (1.0.7): which settings-guard packages show
 * a page that can turn the blocker off ([SettingsPages]). Read before every evaluation while Strict Mode is ACTIVE with
 * the option on (the 300 ms poll runs then), so a page that scrolls or changes is judged again.
 *
 * Protected titles are read from the Settings app in the device language, so switching the language doesn't get past
 * them. A window whose root can't be read (a transition) counts as not protected until the next read.
 */
class SettingsPageReader(private val context: Context, private val windows: () -> List<AccessibilityWindowInfo>) {
    /** package → why its page is protected, from the last read. */
    private val last = ConcurrentHashMap<String, String>()

    @Volatile private var titles: Pair<Locale, Set<String>>? = null

    fun read(foreground: List<ForegroundApp>, guard: Collection<String>): Set<String> {
        val pkgs = foreground.mapTo(HashSet()) { it.packageName }.filter { it in guard }
        if (pkgs.isEmpty()) {
            last.clear()
            return emptySet()
        }
        val protectedTitles = titles()
        val found = HashMap<String, String>()
        for (w in windows()) {
            if (w.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val root = runCatching { w.root }.getOrNull() ?: continue
            val pkg = root.packageName?.toString() ?: continue
            if (pkg !in pkgs || pkg in found) continue
            SettingsPages.protectedReason(w.title, nodes(root), protectedTitles)?.let { found[pkg] = it }
        }
        for ((pkg, why) in found) if (last[pkg] != why) Brp.event("settings_protected", "pkg" to pkg, "why" to why)
        last.keys.retainAll(found.keys)
        last.putAll(found)
        return found.keys
    }

    /** Why [pkg]'s page was protected at the last read (for block reports), or null. */
    fun reason(pkg: String): String? = last[pkg]

    /**
     * The protected titles: English defaults plus the Settings app's strings in the current language. The app has no
     * per-app locale, so its configuration follows the device language.
     */
    private fun titles(): Set<String> {
        val locale = context.resources.configuration.locales[0]
        titles?.takeIf { it.first == locale }?.let { return it.second }
        val set = HashSet(SettingsPages.DEFAULT_TITLES)
        runCatching {
            val res = context.packageManager.getResourcesForApplication(SETTINGS)
            for (name in SettingsPages.TITLE_RESOURCES) {
                val id = res.getIdentifier(name, "string", SETTINGS)
                if (id != 0) runCatching { res.getString(id) }.getOrNull()?.let { set += SettingsPages.normalize(it) }
            }
        }
        titles = locale to set
        return set
    }

    /** [root]'s nodes depth first, at most [MAX_NODES], each with its nearest clickable ancestor (itself included). */
    private fun nodes(root: AccessibilityNodeInfo): List<SettingsPages.Node> {
        val out = ArrayList<SettingsPages.Node>()
        val stack = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        stack.addLast(root to -1)
        var nextRow = 0
        while (stack.isNotEmpty() && out.size < MAX_NODES) {
            val (n, parentRow) = stack.removeLast()
            val row = if (parentRow < 0 && (n.isClickable || isCard(n))) nextRow++ else parentRow
            out += SettingsPages.Node(n.text ?: n.contentDescription, row)
            if (n.text != null && n.contentDescription != null) out += SettingsPages.Node(n.contentDescription, row)
            for (i in n.childCount - 1 downTo 0) runCatching { n.getChild(i) }.getOrNull()?.let { stack.addLast(it to row) }
        }
        return out
    }

    /**
     * A card or banner, such as Safety Center's Play Protect warning ("Brainrot Prevention is displaying controls over
     * other apps"). Its text names the app without the page being about the app, so it counts as a row, not a heading.
     */
    private fun isCard(n: AccessibilityNodeInfo): Boolean =
        n.className?.toString()?.endsWith("CardView") == true ||
            n.viewIdResourceName?.substringAfter(":id/", "")?.startsWith("banner_") == true

    companion object {
        const val MAX_NODES = 600
        private const val SETTINGS = "com.android.settings"
    }
}
