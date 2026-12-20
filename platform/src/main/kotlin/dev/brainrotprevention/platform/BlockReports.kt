package dev.brainrotprevention.platform

import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * "Blocked by mistake" reports, one JSON file each in the app's private storage, newest [MAX] kept. Nothing is sent
 * anywhere: they leave the phone only through Settings → Export, or `dumpsys activity service` over USB debugging.
 * Every function does file I/O; call off the main thread.
 */
class BlockReports(private val dir: File) {
    private val _count = MutableStateFlow(0)
    val count: StateFlow<Int> = _count.asStateFlow()
    private val json = Json { prettyPrint = true }

    @Synchronized
    fun refresh() {
        _count.value = files().size
    }

    /** Saves [report]; false when it couldn't be written. */
    @Synchronized
    fun save(report: JsonObject, atMs: Long): Boolean = runCatching {
        dir.mkdirs()
        var n = 0
        var f: File
        do f = File(dir, "%015d-%03d.json".format(java.util.Locale.ROOT, atMs, n++)) while (f.exists())
        val tmp = File(dir, f.name + ".tmp")
        tmp.writeText(json.encodeToString(JsonElement.serializer(), report))
        check(tmp.renameTo(f))
        files().dropLast(MAX).forEach { it.delete() }
        refresh()
    }.isSuccess

    /** All reports as one JSON array, oldest first; unreadable files are skipped. */
    @Synchronized
    fun exportText(): String {
        val all = files().mapNotNull { f -> runCatching { json.parseToJsonElement(f.readText()) }.getOrNull() }
        return json.encodeToString(JsonElement.serializer(), JsonArray(all))
    }

    @Synchronized
    fun clear() {
        files().forEach { it.delete() }
        refresh()
    }

    private fun files(): List<File> = dir.listFiles { f -> f.name.endsWith(".json") }?.sortedBy { it.name } ?: emptyList()

    companion object {
        const val MAX = 50
    }
}
