package com.brainiac.booklark

import com.brainiac.booklark.audiobook.Audiobooks
import com.brainiac.booklark.data.Storage
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser
import java.io.File

/**
 * What Android's own backups take: Google's backup (25 MB at most, or nothing at all) leaves out books, covers, fonts
 * and audiobooks, and keeps the library's database, settings and mods; a move to a new phone takes everything but the
 * browser's data. Checked against the folders the app really uses.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BackupRulesTest {
    private val app = RuntimeEnvironment.getApplication()
    private val storage = Storage(app)

    /** The excludes of each section of an XML rules file, as "domain:path". */
    private fun excludes(xml: Int): Map<String, Set<String>> {
        val parser = app.resources.getXml(xml)
        val found = LinkedHashMap<String, MutableSet<String>>()
        var section = ""
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType != XmlPullParser.START_TAG) continue
            when (parser.name) {
                "cloud-backup", "device-transfer", "full-backup-content" -> section = parser.name
                "include" -> error("$section includes ${parser.getAttributeValue(null, "path")}: an include leaves out all the rest")
                "exclude" -> found.getOrPut(section) { LinkedHashSet() } +=
                    parser.getAttributeValue(null, "domain") + ":" + parser.getAttributeValue(null, "path")
            }
        }
        return found
    }

    private fun inFiles(dir: File) = "file:" + dir.relativeTo(app.filesDir).path + "/"

    private val cloud get() = setOf(
        inFiles(storage.books), inFiles(storage.covers), inFiles(storage.fonts), inFiles(File(app.filesDir, Audiobooks.FOLDER)),
        "root:app_webview/",
    )

    @Test fun googlesBackupLeavesOutTheLargeFiles() {
        val rules = excludes(R.xml.data_extraction_rules)
        assertEquals(cloud, rules["cloud-backup"])
        assertEquals("a new phone gets everything but the browser's data", setOf("root:app_webview/"), rules["device-transfer"])
    }

    @Test fun olderAndroidsBackUpAlike() {
        assertEquals(cloud, excludes(R.xml.backup_rules)["full-backup-content"])
    }

    @Test fun theLibraryAndSettingsAreKept() {
        // the library's database, settings, mods and notes waiting for their book are not in folders left out
        val left = cloud.filter { it.startsWith("file:") }.map { it.removePrefix("file:") }
        for (kept in listOf("mods/", "waiting-notes.json", "datastore/settings.preferences_pb"))
            assert(left.none { kept.startsWith(it) }) { "$kept is left out" }
        assertEquals("databases", app.getDatabasePath("library.db").parentFile!!.name)
    }
}
