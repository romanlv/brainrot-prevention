package dev.brainrotprevention.platform.enforce

import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import dev.brainrotprevention.engine.Decision
import dev.brainrotprevention.engine.ReasonSource
import dev.brainrotprevention.model.ConfigSnapshot
import dev.brainrotprevention.model.ForegroundApp
import dev.brainrotprevention.platform.BlockerAccessibilityService
import dev.brainrotprevention.platform.Events
import dev.brainrotprevention.platform.PlatformGraph
import dev.brainrotprevention.platform.time.SystemTimeAndroid
import java.time.Instant
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * What the app saw when it blocked something, taken before HOME is sent (afterwards the evidence is gone). It stays
 * in memory unless the user taps "Blocked by mistake? Report". Screen text is left out: windows are described by
 * class names and view ids, page URLs lose their query and fragment, and window titles are kept only for the Strict
 * Mode guards (the Settings page's name is what tells such blocks apart); `settingsPage` names the rule that matched
 * and only ever quotes a protected title.
 *
 * Engine dispatcher only.
 */
class BlockCapture(private val service: BlockerAccessibilityService, private val g: PlatformGraph) {
    private val trail = ArrayDeque<Pair<Long, List<ForegroundApp>>>()

    /** Remembers the last [TRAIL] foreground sets: which app led to the blocked one. */
    fun seen(foreground: List<ForegroundApp>) {
        if (trail.lastOrNull()?.second == foreground) return
        trail.addLast(SystemTimeAndroid.elapsedRealtime() to foreground)
        while (trail.size > TRAIL) trail.removeFirst()
    }

    /** Null when anything goes wrong: a report must never get in the way of blocking. */
    fun take(pkg: String, d: Decision.Block, snapshot: ConfigSnapshot, foreground: List<ForegroundApp>, url: String?): JsonObject? =
        runCatching { build(pkg, d, snapshot, foreground, url) }.getOrNull()

    private fun build(
        pkg: String,
        d: Decision.Block,
        snapshot: ConfigSnapshot,
        foreground: List<ForegroundApp>,
        url: String?,
    ): JsonObject {
        val rt = SystemTimeAndroid.elapsedRealtime()
        val guard = d.reasons.any { it.source == ReasonSource.StrictSettings || it.source == ReasonSource.StrictUninstall }
        val own = service.packageName
        val info = runCatching { service.packageManager.getPackageInfo(own, 0).versionName }.getOrNull()
        val targetVersion = runCatching { service.packageManager.getPackageInfo(pkg, 0).versionName }.getOrNull()
        return buildJsonObject {
            put("at", Instant.ofEpochMilli(g.clock.now()).atZone(g.clock.zone()).toOffsetDateTime().toString())
            put("app", info)
            put("android", Build.VERSION.SDK_INT)
            put("device", "${Build.MANUFACTURER} ${Build.MODEL}")
            put("target", pkg)
            put("targetVersion", targetVersion)
            put("component", foreground.firstOrNull { it.packageName == pkg }?.component)
            if (url != null) put("url", stripUrl(url))
            putJsonArray("reasons") { d.reasons.forEach { add(toJson(Events.reason(it))) } }
            putJsonArray("schedules") {
                val ids = d.reasons.mapNotNull {
                    when (val s = it.source) {
                        is ReasonSource.Schedule -> s.scheduleId
                        is ReasonSource.UnsupportedBrowser -> s.scheduleId
                        else -> null
                    }
                }.toSet()
                snapshot.schedules.filter { it.id in ids }.forEach { s ->
                    addJsonObject {
                        put("id", s.id)
                        put("name", s.name)
                        put("mode", s.mode.name)
                        put("listsTarget", pkg in s.apps)
                        put("webRules", s.webRules.size)
                    }
                }
            }
            put("unsupportedBrowser", pkg in snapshot.unsupportedBrowsers)
            put("urlBarMissing", pkg in service.urlBarMissing())
            service.settingsPages.reason(pkg)?.let { put("settingsPage", it) }
            // A blocked package that is here but in no window below was reported by UsageStats alone (maybe stale).
            putJsonArray("foreground") { foreground.forEach { add(app(it)) } }
            putJsonArray("trail") {
                trail.forEach { (t, apps) ->
                    addJsonObject {
                        put("agoMs", rt - t)
                        putJsonArray("foreground") { apps.forEach { add(app(it)) } }
                    }
                }
            }
            putJsonArray("windows") {
                for (w in service.foreground.windowsSafe()) {
                    val root = runCatching { w.root }.getOrNull()
                    val p = root?.packageName?.toString()
                    addJsonObject {
                        put("id", w.id)
                        put("type", w.type)
                        put("package", p)
                        put("active", w.isActive)
                        put("focused", w.isFocused)
                        put("pip", w.isInPictureInPictureMode)
                        if (w.type == AccessibilityWindowInfo.TYPE_APPLICATION) {
                            // A block often comes before the window has content (root == null); its title may be known.
                            if (guard && (p == pkg || p == null)) put("title", w.title?.toString())
                            if (p == pkg && root != null) putJsonArray("nodes") { describe(root).forEach { add(it) } }
                        }
                    }
                }
            }
        }
    }

    private fun app(f: ForegroundApp) = JsonPrimitive((f.component ?: f.packageName) + if (f.secondary) " (pip)" else "")

    /** `depth class #view-id`, breadth first; bounded in nodes and time because HOME waits for it. */
    private fun describe(root: AccessibilityNodeInfo): List<String> {
        val deadline = SystemTimeAndroid.elapsedRealtime() + MAX_NODES_MS
        val out = ArrayList<String>()
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>().apply { add(root to 0) }
        while (queue.isNotEmpty() && out.size < MAX_NODES && SystemTimeAndroid.elapsedRealtime() < deadline) {
            val (n, depth) = queue.removeFirst()
            out += "$depth ${n.className}" + (n.viewIdResourceName?.let { " #$it" } ?: "")
            for (i in 0 until n.childCount) {
                if (queue.size + out.size >= MAX_NODES || SystemTimeAndroid.elapsedRealtime() >= deadline) break
                n.getChild(i)?.let { queue.addLast(it to depth + 1) }
            }
        }
        return out
    }

    companion object {
        const val TRAIL = 12
        const val MAX_NODES = 80
        const val MAX_NODES_MS = 80L

        fun stripUrl(url: String): String = url.substringBefore('#').substringBefore('?')

        internal fun toJson(v: Any?): JsonElement = when (v) {
            null -> JsonNull
            is JsonElement -> v
            is Number -> JsonPrimitive(v)
            is Boolean -> JsonPrimitive(v)
            is Map<*, *> -> JsonObject(v.entries.associate { it.key.toString() to toJson(it.value) })
            is Iterable<*> -> buildJsonArray { v.forEach { add(toJson(it)) } }
            else -> JsonPrimitive(v.toString())
        }
    }
}
