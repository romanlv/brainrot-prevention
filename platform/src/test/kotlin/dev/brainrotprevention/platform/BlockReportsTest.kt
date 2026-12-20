package dev.brainrotprevention.platform

import dev.brainrotprevention.platform.enforce.BlockCapture
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BlockReportsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun report(n: Int) = buildJsonObject { put("n", n) }

    private fun exported(r: BlockReports) =
        Json.parseToJsonElement(r.exportText()).jsonArray.map { it.jsonObject["n"].toString().toInt() }

    @Test
    fun keepsTheNewestReports() {
        val r = BlockReports(File(tmp.root, "reports"))
        for (i in 1..BlockReports.MAX + 5) assertTrue(r.save(report(i), 1_000L + i))
        assertEquals(BlockReports.MAX, r.count.value)
        assertEquals((6..BlockReports.MAX + 5).toList(), exported(r))
    }

    @Test
    fun sameInstantKeepsBothAndDamagedFilesAreSkipped() {
        val r = BlockReports(tmp.root)
        r.save(report(1), 5)
        r.save(report(2), 5)
        File(tmp.root, "000000000000006-000.json").writeText("{broken")
        assertEquals(listOf(1, 2), exported(r))
        r.clear()
        assertEquals(0, r.count.value)
        assertEquals("[]", r.exportText())
    }

    @Test
    fun unwritableFolderIsReported() {
        assertFalse(BlockReports(tmp.newFile("not-a-folder")).save(report(1), 1))
    }

    @Test
    fun urlsLoseQueryAndFragment() {
        assertEquals("example.org/a", BlockCapture.stripUrl("example.org/a?token=1#x"))
        assertEquals("example.org/a", BlockCapture.stripUrl("example.org/a#x?y"))
    }
}
