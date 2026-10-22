// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.database

import android.content.Context
import androidx.core.content.edit
import helium314.keyboard.latin.utils.ThaiGestureDecoder
import helium314.keyboard.latin.utils.ThaiGestureWordPriorities
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.ByteArrayInputStream
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class WordPriorityDatabaseTest {
    private val context = RuntimeEnvironment.getApplication()
    private val prefs = context.getSharedPreferences("thai-word-test", Context.MODE_PRIVATE)
    private val name = "thai-word-test.db"
    private lateinit var database: WordPriorityDatabase
    private val preferred = "\u0E08\u0E39\u0E1A"
    private val alternative = "\u0E08\u0E38\u0E1A"
    private val words = listOf(
        ThaiGestureDecoder.Word(preferred, 50, false),
        ThaiGestureDecoder.Word(alternative, 200, true)
    )

    @Before fun setup() {
        context.deleteDatabase(name)
        prefs.edit { clear() }
        database = WordPriorityDatabase(context, name, prefs)
    }

    @After fun cleanup() {
        database.close()
        context.deleteDatabase(name)
    }

    @Test fun migratesLegacyOnceAndKeepsEditsAcrossReopening() {
        prefs.edit { putString(ThaiGestureWordPriorities.PREF_KEY, "$preferred 240 0.05") }
        database.initialize()
        assertEquals(ThaiGestureWordPriorities.Priority(240, 0.05f), database.priorities[preferred])
        database.replaceCatalog(words)
        database.setPriority(preferred, ThaiGestureWordPriorities.Priority(100, 0.1f))
        database.close()
        database = WordPriorityDatabase(context, name, prefs)
        database.initialize()
        assertEquals(ThaiGestureWordPriorities.Priority(100, 0.1f), database.priorities[preferred])
        database.resetPriorities()
        database.close()
        database = WordPriorityDatabase(context, name, prefs)
        database.initialize()
        assertTrue(database.priorities.isEmpty()) // old preference must not reappear after reset
    }

    @Test fun migrationFailureDoesNotMarkItAsDoneOrDestroyData() {
        prefs.edit { putString(ThaiGestureWordPriorities.PREF_KEY, "$preferred 999 0") }
        assertFailsWith<IllegalArgumentException> { database.initialize() }
        prefs.edit { putString(ThaiGestureWordPriorities.PREF_KEY, "$preferred 240 0") }
        database.initialize()
        assertEquals(240, database.priorities[preferred]?.frequency)
    }

    @Test fun searchPaginationEditsAndRefreshPreserveBaselineAndOverrides() {
        database.replaceCatalog(words + (0..202).map { ThaiGestureDecoder.Word("ก%03d".format(it), it, false) })
        assertEquals(100, database.page("ก", false).entries.size)
        assertEquals(100, database.page("ก", false, 100).entries.size)
        assertEquals(3, database.page("ก", false, 200).entries.size)
        assertEquals(203, database.page("ก", false).total)
        assertTrue(database.page("%", false).entries.isEmpty())
        assertTrue(database.page("' OR 1=1", false).entries.isEmpty())
        database.setPriority(preferred, ThaiGestureWordPriorities.Priority(255, 0.05f))
        assertEquals(preferred, database.page("", true).entries.single().word)
        assertEquals(50, database.page(preferred, true).entries.single().dictionaryFrequency)
        database.replaceCatalog(listOf(words.last()))
        assertEquals(null, database.page(preferred, true).entries.single().dictionaryFrequency)
        assertEquals(255, database.priorities[preferred]?.frequency)
        database.setPriority(preferred, null)
        assertTrue(database.priorities.isEmpty())
        assertTrue(database.page("", true).entries.isEmpty())
        assertFailsWith<IllegalArgumentException> {
            database.setPriority("not-a-word", ThaiGestureWordPriorities.Priority(1, 0f))
        }
        assertFailsWith<IllegalArgumentException> { database.replaceCatalog(emptyList()) }
        assertEquals(1, database.catalogSize())
    }

    @Test fun duplicateCatalogWordsKeepHighestFrequencyAndOffensiveFlag() {
        database.replaceCatalog(listOf(words[0], words[0].copy(frequency = 240, offensive = true), words[0]))
        assertEquals(1, database.catalogSize())
        assertEquals(240, database.page("", false).entries.single().dictionaryFrequency)
        assertTrue(JSONObject(database.exportBackup()).getJSONArray("catalog").getJSONArray(0).getBoolean(3))
    }

    @Test fun backupRestoreRoundTripPreservesCatalogAndPrioritiesExactly() {
        database.replaceCatalog(words)
        database.setPriority(preferred, ThaiGestureWordPriorities.Priority(null, 0.075f))
        database.setPriority(alternative, ThaiGestureWordPriorities.Priority(0, -0.2f))
        val backup = database.exportBackup()
        database.resetPriorities()
        database.replaceCatalog(listOf(words.first().copy(frequency = 123)))
        database.restoreBackup(WordPriorityDatabase.readBackup(ByteArrayInputStream(backup.toByteArray())))
        assertEquals(backup, database.exportBackup())
        database.close()
        database = WordPriorityDatabase(context, name, prefs)
        database.initialize()
        assertEquals(backup, database.exportBackup())
        assertEquals(ThaiGestureWordPriorities.Priority(null, 0.075f), database.priorities[preferred])
    }

    @Test fun malformedBackupsNeverPartiallyReplaceExistingState() {
        database.replaceCatalog(words)
        database.setPriority(preferred, ThaiGestureWordPriorities.Priority(255, 0.1f))
        val backup = database.exportBackup()
        val invalid = listOf(
            JSONObject(backup).put("version", 4),
            JSONObject(backup).put("format", "other"),
            JSONObject(backup).put("catalog", JSONArray().put(JSONArray().put("th").put(preferred).put(999).put(false))),
            JSONObject(backup).put("priorities", JSONArray().put(JSONArray().put("th").put(preferred).put(1).put(0.81))),
            JSONObject(backup).put("priorities", JSONArray().put(JSONArray().put("th").put(preferred).put(1.5).put(0))),
            JSONObject(backup).put("priorities", JSONArray().put(JSONArray().put("th").put(preferred).put(1).put("0.1"))),
            JSONObject(backup).put("priorities", JSONArray().put(JSONArray().put("th").put(preferred).put(1).put(0.80000001))),
            JSONObject(backup).put("catalog", JSONArray().put(JSONArray().put("bad locale").put(preferred).put(1).put(false))),
            JSONObject(backup).apply {
                getJSONArray("catalog").put(getJSONArray("catalog").getJSONArray(0))
            },
            JSONObject(backup).apply {
                getJSONArray("priorities").put(getJSONArray("priorities").getJSONArray(0))
            }
        )
        invalid.forEach {
            assertFailsWith<IllegalArgumentException> { database.restoreBackup(it.toString()) }
            assertEquals(backup, database.exportBackup())
        }
        assertFailsWith<org.json.JSONException> { database.restoreBackup("{broken") }
        assertEquals(backup, database.exportBackup())
    }

    @Test fun oversizedBackupIsRejectedBeforeRestore() {
        assertFailsWith<IllegalArgumentException> {
            WordPriorityDatabase.readBackup(object : java.io.InputStream() {
                private var left = 32 * 1024 * 1024 + 1
                override fun read(): Int = if (left-- > 0) 32 else -1
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    if (left <= 0) return -1
                    val count = minOf(left, length)
                    buffer.fill(32, offset, offset + count)
                    left -= count
                    return count
                }
            })
        }
    }

    @Test fun databaseSnapshotsChangeRankingWithoutChangingDictionaryOrTemplates() {
        database.replaceCatalog(words)
        val start = ThaiGestureDecoder.KeyPosition(0f, 0f, 100f)
        val mid = ThaiGestureDecoder.KeyPosition(100f, 0f, 100f)
        val end = ThaiGestureDecoder.KeyPosition(200f, 0f, 100f)
        val layout = mapOf(0x0E08 to start, 0x0E39 to mid, 0x0E38 to mid, 0x0E1A to end)
        val decoder = ThaiGestureDecoder()
        fun ranked() = decoder.match(words, layout, intArrayOf(0, 100, 200), IntArray(3), 3, false, database.priorities)
        assertEquals(alternative, ranked().first().word.text)
        val before = database.priorities
        database.setPriority(preferred, ThaiGestureWordPriorities.Priority(255, 0.05f))
        assertTrue(before.isEmpty()) // snapshots already used by another thread remain unchanged
        assertEquals(preferred, ranked().first().word.text)
        database.close()
        assertEquals(preferred, ranked().first().word.text) // hot path must not access SQLite
        database = WordPriorityDatabase(context, name, prefs)
        database.initialize()
        database.setPriority(preferred, null)
        assertEquals(alternative, ranked().first().word.text)
        assertEquals(50, words.first().frequency)
        assertFalse(database.page("", false).entries.isEmpty())
    }

    @Test fun oldSettingsBackupCanReplacePrioritiesAfterMigration() {
        database.replaceCatalog(words)
        database.setPriority(preferred, ThaiGestureWordPriorities.Priority(255, 0.1f))
        database.restoreLegacyPriorities("$alternative 80 -0.1")
        assertEquals(setOf(alternative), database.priorities.keys)
        assertEquals(80, database.priorities[alternative]?.frequency)
        assertEquals(2, database.catalogSize())
    }

    @Test fun sameSpellingInDifferentLanguagesHasIndependentOverridesAndBackup() {
        val english = listOf(ThaiGestureDecoder.Word("test", 100, false))
        database.replaceCatalog(english, "en-US")
        database.replaceCatalog(english.map { it.copy(frequency = 50) }, "fr")
        database.replaceCatalog(words)
        database.setPriority("test", ThaiGestureWordPriorities.Priority(240, 0.1f), "en-US")
        database.setPriority("test", ThaiGestureWordPriorities.Priority(80, -0.1f), "fr")
        assertEquals(240, database.getPriorities("en-US")["test"]?.frequency)
        assertEquals(80, database.getPriorities("fr")["test"]?.frequency)
        assertTrue(database.priorities.isEmpty())
        assertEquals(100, database.page("test", true, language = "en-US").entries.single().dictionaryFrequency)
        assertEquals(50, database.page("test", true, language = "fr").entries.single().dictionaryFrequency)
        val backup = database.exportBackup()
        database.resetPriorities("en-US")
        assertTrue(database.getPriorities("en-US").isEmpty())
        assertEquals(80, database.getPriorities("fr")["test"]?.frequency)
        database.restoreBackup(backup)
        assertEquals(backup, database.exportBackup())
        assertEquals(listOf("en-US", "fr", "th"), database.languages())
        assertEquals(240, database.getPriorities("en-US")["test"]?.frequency)
    }

    @Test fun logicalBackupCanBeReadInsideSettingsZipWithoutConsumingNextEntry() {
        database.replaceCatalog(words)
        val output = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(output).use {
            it.putNextEntry(java.util.zip.ZipEntry(WordPriorityDatabase.BACKUP_FILE))
            it.write(database.exportBackup().toByteArray())
            it.closeEntry()
            it.putNextEntry(java.util.zip.ZipEntry("other-settings"))
            it.write("preserved".toByteArray())
            it.closeEntry()
        }
        java.util.zip.ZipInputStream(ByteArrayInputStream(output.toByteArray())).use {
            assertEquals(WordPriorityDatabase.BACKUP_FILE, it.nextEntry.name)
            val backup = WordPriorityDatabase.readBackup(it)
            database.restoreBackup(backup)
            assertEquals(backup, database.exportBackup())
            assertEquals("other-settings", it.nextEntry.name)
            assertEquals("preserved", it.reader().readText())
        }
    }

    @Test fun catalogAtThaiVocabularySizeIsPagedAndNotLoadedIntoRankingCache() {
        val start = System.nanoTime()
        database.replaceCatalog((0 until 87_329).map {
            ThaiGestureDecoder.Word("\u0E01%05d".format(Locale.ROOT, it), it % 256, false)
        })
        val loaded = System.nanoTime()
        val page = database.page("\u0E01", false, 87_300)
        assertEquals(87_329, page.total)
        assertEquals(29, page.entries.size)
        assertTrue(database.getPriorities("th").isEmpty())
        println("87,329-word catalog: importMs=${(loaded - start) / 1_000_000}, " +
            "pageMs=${(System.nanoTime() - loaded) / 1_000_000}")
    }

    @Test fun upgradesStageOneSchemaWithoutLosingCatalogOrOverrides() {
        database.close()
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { db ->
            db.execSQL("CREATE TABLE catalog (language TEXT NOT NULL, word TEXT NOT NULL, frequency INTEGER NOT NULL, offensive INTEGER NOT NULL, PRIMARY KEY(language, word))")
            db.execSQL("CREATE TABLE priorities (language TEXT NOT NULL, word TEXT NOT NULL, frequency INTEGER, boost REAL NOT NULL, PRIMARY KEY(language, word))")
            db.execSQL("CREATE TABLE metadata (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
            db.execSQL("INSERT INTO metadata VALUES ('legacy_migrated', '1')")
            db.execSQL("INSERT INTO catalog VALUES ('th', ?, 170, 0)", arrayOf(preferred))
            db.execSQL("INSERT INTO priorities VALUES ('th', ?, 20, -0.1)", arrayOf(preferred))
            db.version = 1
        }
        database = WordPriorityDatabase(context, name, prefs)
        database.initialize()
        assertEquals(170, database.page(preferred, true).entries.single().dictionaryFrequency)
        assertEquals(20, database.priorities[preferred]?.frequency)
        database.saveCustomWord("\u0E14\u0E14\u0E22", 190, "th")
        assertEquals(1, database.getCustomWords("th").size)
    }

    @Test fun customAddEditRenameDeleteRefreshAndReopen() {
        val text = "\u0E14\u0E14\u0E22"
        val renamed = "\u0E14\u0E14\u0E14\u0E22"
        database.replaceCatalog(words)
        database.saveCustomWord(text, 180, "th")
        val before = database.getCustomWords("th")
        assertEquals(180, before.single().frequency)
        assertEquals(180, database.page(text, false).entries.single().customFrequency)
        database.setPriority(text, ThaiGestureWordPriorities.Priority(255, 0.1f))
        assertEquals(text, database.page(text, true).entries.single().word)
        database.saveCustomWord(text, 190, "th", original = text)
        assertEquals(180, before.single().frequency)
        assertEquals(190, database.getCustomWords("th").single().frequency)
        database.replaceCatalog(words)
        assertEquals(text, database.getCustomWords("th").single().text)
        database.saveCustomWord(renamed, 200, "th", original = text)
        assertTrue(database.priorities.isEmpty())
        assertTrue(database.page(text, false).entries.isEmpty())
        database.close()
        database = WordPriorityDatabase(context, name, prefs)
        database.initialize()
        assertEquals(renamed, database.getCustomWords("th").single().text)
        database.setPriority(renamed, ThaiGestureWordPriorities.Priority(220, 0.05f))
        database.deleteCustomWord(renamed, "th")
        assertTrue(database.getCustomWords("th").isEmpty())
        assertTrue(database.priorities.isEmpty())
        assertEquals(2, database.catalogSize())
        assertFailsWith<IllegalArgumentException> { database.deleteCustomWord(preferred, "th") }
    }

    @Test fun duplicateAndInvalidCustomWritesNeverDestroyOriginal() {
        val text = "\u0E14\u0E14\u0E22"
        database.replaceCatalog(words)
        database.saveCustomWord(text, 180, "th")
        database.setPriority(text, ThaiGestureWordPriorities.Priority(255, 0.1f))
        val backup = database.exportBackup()
        assertFailsWith<IllegalArgumentException> { database.saveCustomWord(text, 1, "th") }
        assertFailsWith<IllegalArgumentException> { database.saveCustomWord(preferred, 1, "th") }
        assertFailsWith<IllegalArgumentException> { database.saveCustomWord(preferred, 1, "th", text) }
        assertFailsWith<IllegalArgumentException> { database.saveCustomWord(text, 256, "th", text) }
        assertEquals(backup, database.exportBackup())
        listOf("", " ", "a b", "a\nb", "a\u0000b", "a".repeat(49), "\uD800").forEach {
            assertFailsWith<IllegalArgumentException> { database.saveCustomWord(it, 100, "en-US") }
        }
        assertFailsWith<IllegalArgumentException> { database.saveCustomWord("english", 100, "th") }
        database.saveCustomWord("hello", 150, "en-US")
        database.saveCustomWord("hello", 200, "fr")
        assertEquals(150, database.getCustomWords("en-US").single().frequency)
        assertEquals(200, database.getCustomWords("fr").single().frequency)
        assertEquals(text, database.getCustomWords("th").single().text)
    }

    @Test fun customBackupRoundTripAndOldVersionRestore() {
        database.replaceCatalog(words)
        database.saveCustomWord("\u0E14\u0E14\u0E22", 200, "th")
        database.saveCustomWord("hello", 210, "en-US")
        database.setPriority("hello", ThaiGestureWordPriorities.Priority(255, 0.8f), "en-US")
        database.setPriority("\u0E14\u0E14\u0E22", ThaiGestureWordPriorities.Priority(null, -0.8f))
        val backup = database.exportBackup()
        database.deleteCustomWord("hello", "en-US")
        database.restoreBackup(backup)
        assertEquals(backup, database.exportBackup())
        assertEquals("hello", database.getCustomWords("en-US").single().text)
        val old = JSONObject(backup).put("version", 1).apply { remove("customWords") }
        database.restoreBackup(old.toString())
        assertTrue(database.getCustomWords("th").isEmpty())
        assertTrue(database.getCustomWords("en-US").isEmpty())
        assertEquals(2, database.catalogSize())
        assertEquals(0.8f, database.getPriorities("en-US")["hello"]?.boost)
    }

    @Test fun malformedCustomBackupIsRejectedAtomically() {
        database.replaceCatalog(words)
        database.saveCustomWord("\u0E14\u0E14\u0E22", 200, "th")
        val backup = database.exportBackup()
        val invalid = listOf(
            JSONArray().put(JSONArray().put("th").put("english").put(100)),
            JSONArray().put(JSONArray().put("en-US").put("two words").put(100)),
            JSONArray().put(JSONArray().put("en-US").put("hello").put(256)),
            JSONArray().put(JSONArray().put("en-US").put("hello").put(1.5)),
            JSONObject(backup).getJSONArray("customWords").apply { put(getJSONArray(0)) }
        )
        invalid.forEach {
            assertFailsWith<IllegalArgumentException> {
                database.restoreBackup(JSONObject(backup).put("customWords", it).toString())
            }
            assertEquals(backup, database.exportBackup())
        }
    }

    @Test fun customWordsJoinSwipeCandidatesAndDeletionRemovesThemWithoutReopening() {
        val custom = "\u0E14\u0E14\u0E22"
        val start = ThaiGestureDecoder.KeyPosition(0f, 0f, 100f)
        val end = ThaiGestureDecoder.KeyPosition(200f, 0f, 100f)
        val layout = mapOf(0x0E14 to start, 0x0E22 to end)
        val decoder = ThaiGestureDecoder()
        fun ranked() = decoder.match(emptyList(), layout, intArrayOf(0, 200), IntArray(2), 2,
            true, database.priorities, database.getCustomWords("th"))
        database.initialize()
        assertTrue(ranked().isEmpty())
        database.saveCustomWord(custom, 200, "th")
        assertEquals(custom, ranked().single().word.text)
        database.resetPriorities()
        assertEquals(custom, ranked().single().word.text)
        database.deleteCustomWord(custom, "th")
        assertTrue(ranked().isEmpty())
    }

    @Test fun exclusionsAreReversiblePersistentLanguageScopedAndKeepOriginals() {
        database.replaceCatalog(words)
        database.setPriority(preferred, ThaiGestureWordPriorities.Priority(255, 0.1f))
        database.setExcluded(preferred, true)
        database.setExcluded("hello", true, "en-US")
        val old = database.getExcludedWords("th")
        assertEquals(setOf(preferred), old)
        assertEquals(setOf("hello"), database.getExcludedWords("en-US"))
        assertTrue(database.getExcludedWords("fr").isEmpty())
        assertTrue(database.page(preferred, true).entries.single().excluded)
        assertEquals(50, database.page(preferred, false).entries.single().dictionaryFrequency)
        database.resetPriorities()
        database.replaceCatalog(listOf(words.last()))
        assertTrue(database.page(preferred, true).entries.single().excluded)
        database.close()
        database = WordPriorityDatabase(context, name, prefs)
        database.initialize()
        assertEquals(old, database.getExcludedWords("th"))
        database.setPriority(preferred, null)
        database.setExcluded(preferred, false)
        assertTrue(database.getExcludedWords("th").isEmpty())
        assertEquals(setOf(preferred), old)
        assertTrue(database.page(preferred, false).entries.isEmpty())
        assertEquals(setOf("hello"), database.getExcludedWords("en-US"))
        database.replaceCatalog(words)
        assertFalse(database.page(preferred, false).entries.single().excluded)
        assertEquals(50, database.page(preferred, false).entries.single().dictionaryFrequency)
    }

    @Test fun excludedBackupsRoundTripAndOldBackupsClearExclusions() {
        database.replaceCatalog(words)
        database.setExcluded(preferred, true)
        database.setExcluded("hello", true, "en-US")
        val backup = database.exportBackup()
        database.setExcluded(preferred, false)
        database.restoreBackup(backup)
        assertEquals(backup, database.exportBackup())
        assertEquals(setOf(preferred), database.getExcludedWords("th"))
        assertEquals(listOf("en-US", "th"), database.languages())
        val duplicate = JSONObject(backup).apply {
            getJSONArray("excludedWords").put(getJSONArray("excludedWords").getJSONArray(0))
        }
        assertFailsWith<IllegalArgumentException> { database.restoreBackup(duplicate.toString()) }
        assertEquals(backup, database.exportBackup())
        val invalid = JSONObject(backup).put("excludedWords", JSONArray().put(
            JSONArray().put("bad locale").put("hello")))
        assertFailsWith<IllegalArgumentException> { database.restoreBackup(invalid.toString()) }
        assertEquals(backup, database.exportBackup())
        for (version in listOf(1, 2)) {
            database.restoreBackup(backup)
            val old = JSONObject(backup).put("version", version).apply { remove("excludedWords") }
            database.restoreBackup(old.toString())
            assertTrue(database.getExcludedWords("th").isEmpty())
            assertTrue(database.getExcludedWords("en-US").isEmpty())
        }
    }

    @Test fun schemaTwoUpgradeKeepsCustomWordsAndPriorities() {
        database.replaceCatalog(words)
        database.saveCustomWord("hello", 170, "en-US")
        database.setPriority(preferred, ThaiGestureWordPriorities.Priority(240, 0.1f))
        database.writableDatabase.execSQL("DROP TABLE excluded_words")
        database.writableDatabase.version = 2
        database.close()
        database = WordPriorityDatabase(context, name, prefs)
        database.initialize()
        assertEquals(240, database.priorities[preferred]?.frequency)
        assertEquals("hello", database.getCustomWords("en-US").single().text)
        database.setExcluded(preferred, true)
        assertTrue(database.page(preferred, true).entries.single().excluded)
    }
}
