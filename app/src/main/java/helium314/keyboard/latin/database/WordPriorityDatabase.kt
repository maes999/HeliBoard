// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.database

import android.content.Context
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Build
import android.os.SystemClock
import androidx.core.database.sqlite.transaction
import helium314.keyboard.latin.dictionary.DictionaryFactory
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.latin.utils.ThaiGestureDecoder
import helium314.keyboard.latin.utils.ThaiGestureWordPriorities
import helium314.keyboard.latin.utils.prefs
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Locale

/** Database operations run on a worker thread; suggestion code reads immutable snapshots. */
class WordPriorityDatabase internal constructor(
    context: Context,
    name: String = NAME,
    private val legacyPrefs: SharedPreferences = context.prefs()
) : SQLiteOpenHelper(context, name, null, 3) {
    @Volatile
    private var snapshots: Map<String, Map<String, ThaiGestureWordPriorities.Priority>> = emptyMap()
    @Volatile
    private var customSnapshots: Map<String, List<ThaiGestureDecoder.Word>> = emptyMap()
    @Volatile
    private var excludedSnapshots: Map<String, Set<String>> = emptyMap()

    fun getExcludedWords(language: String): Set<String> = excludedSnapshots[language].orEmpty()

    fun getCustomWords(language: String): List<ThaiGestureDecoder.Word> = customSnapshots[language].orEmpty()
    val priorities: Map<String, ThaiGestureWordPriorities.Priority>
        get() = getPriorities("th")

    fun getPriorities(language: String): Map<String, ThaiGestureWordPriorities.Priority> =
        snapshots[language].orEmpty()
    private var initialized = false

    data class Entry(
        val word: String, val dictionaryFrequency: Int?,
        val priority: ThaiGestureWordPriorities.Priority?,
        val customFrequency: Int? = null,
        val excluded: Boolean = false
    )
    data class Page(val entries: List<Entry>, val total: Int, val catalogSize: Int)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE catalog (language TEXT NOT NULL, word TEXT NOT NULL, frequency INTEGER NOT NULL, offensive INTEGER NOT NULL, PRIMARY KEY(language, word))")
        db.execSQL("CREATE TABLE priorities (language TEXT NOT NULL, word TEXT NOT NULL, frequency INTEGER, boost REAL NOT NULL, PRIMARY KEY(language, word))")
        db.execSQL("CREATE TABLE metadata (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
        createCustomTable(db)
        createExcludedTable(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createCustomTable(db)
        if (oldVersion < 3) createExcludedTable(db)
    }

    private fun createExcludedTable(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE excluded_words (language TEXT NOT NULL, word TEXT NOT NULL, PRIMARY KEY(language, word))")
    }

    private fun publishExcludedWords() {
        val loaded = mutableMapOf<String, MutableSet<String>>()
        readableDatabase.rawQuery("SELECT language, word FROM excluded_words ORDER BY language, word", null).use {
            while (it.moveToNext()) loaded.getOrPut(it.getString(0)) { mutableSetOf() }.add(it.getString(1))
        }
        excludedSnapshots = loaded.mapValues { it.value.toSet() }
    }

    @Synchronized
    fun setExcluded(word: String, excluded: Boolean, language: String = "th") {
        require(word.isNotBlank() && word.length <= 256) { "Invalid word" }
        require(language.isNotBlank() && language.length <= 64 &&
            Locale.forLanguageTag(language).toLanguageTag() == language) { "Invalid language tag" }
        initialize()
        if (excluded)
            writableDatabase.execSQL("INSERT OR IGNORE INTO excluded_words VALUES (?, ?)", arrayOf(language, word))
        else
            writableDatabase.execSQL("DELETE FROM excluded_words WHERE language = ? AND word = ?", arrayOf(language, word))
        publishExcludedWords()
    }

    private fun createCustomTable(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE custom_words (language TEXT NOT NULL, word TEXT NOT NULL, frequency INTEGER NOT NULL, PRIMARY KEY(language, word))")
    }

    @Synchronized
    fun initialize() {
        if (initialized) return
        val start = SystemClock.elapsedRealtime()
        val db = writableDatabase
        db.transaction {
            val migrated = rawQuery("SELECT value FROM metadata WHERE key = 'legacy_migrated'", null)
                .use { it.moveToFirst() }
            if (!migrated) {
                val legacy = ThaiGestureWordPriorities.parse(
                    legacyPrefs.getString(ThaiGestureWordPriorities.PREF_KEY, "").orEmpty()
                )
                legacy.forEach { (word, priority) ->
                    execSQL("INSERT OR IGNORE INTO priorities VALUES ('th', ?, ?, ?)",
                        arrayOf<Any?>(word, priority.frequency, priority.boost))
                }
                execSQL("INSERT INTO metadata VALUES ('legacy_migrated', '1')")
            }
        }
        publishPriorities()
        publishCustomWords()
        publishExcludedWords()
        initialized = true
        Log.d(TAG, "Loaded priorities=${snapshots.values.sumOf { it.size }}, ms=${SystemClock.elapsedRealtime() - start}")
    }

    private fun publishCustomWords() {
        val loaded = mutableMapOf<String, MutableList<ThaiGestureDecoder.Word>>()
        readableDatabase.rawQuery("SELECT language, word, frequency FROM custom_words ORDER BY language, word", null).use {
            while (it.moveToNext())
                loaded.getOrPut(it.getString(0)) { mutableListOf() }
                    .add(ThaiGestureDecoder.Word(it.getString(1), it.getInt(2), false))
        }
        customSnapshots = loaded.mapValues { it.value.toList() }
    }

    @Synchronized
    fun saveCustomWord(word: String, frequency: Int, language: String, original: String? = null) {
        validateCustomWord(word, language)
        require(frequency in 0..255) { "Frequency must be 0–255" }
        initialize()
        val db = writableDatabase
        db.transaction {
            if (original != null) {
                require(rawQuery("SELECT 1 FROM custom_words WHERE language = ? AND word = ?",
                    arrayOf(language, original)).use { it.moveToFirst() }) { "Custom word no longer exists" }
            }
            if (original != word) {
                require(!rawQuery("SELECT 1 FROM catalog WHERE language = ? AND word = ? UNION " +
                    "SELECT 1 FROM custom_words WHERE language = ? AND word = ?",
                    arrayOf(language, word, language, word)).use { it.moveToFirst() }) {
                    "Word already exists; edit its priority instead"
                }
            }
            if (original != null && original != word) {
                execSQL("DELETE FROM custom_words WHERE language = ? AND word = ?", arrayOf(language, original))
                execSQL("DELETE FROM priorities WHERE language = ? AND word = ?", arrayOf(language, original))
            }
            execSQL("INSERT OR REPLACE INTO custom_words VALUES (?, ?, ?)", arrayOf<Any>(language, word, frequency))
        }
        publishCustomWords()
        publishPriorities()
    }

    @Synchronized
    fun deleteCustomWord(word: String, language: String) {
        initialize()
        writableDatabase.transaction {
            val count = delete("custom_words", "language = ? AND word = ?", arrayOf(language, word))
            require(count == 1) { "Custom word no longer exists" }
            execSQL("DELETE FROM priorities WHERE language = ? AND word = ?", arrayOf(language, word))
        }
        publishCustomWords()
        publishPriorities()
    }

    @Synchronized
    private fun publishPriorities() {
        val loaded = mutableMapOf<String, MutableMap<String, ThaiGestureWordPriorities.Priority>>()
        readableDatabase.rawQuery("SELECT language, word, frequency, boost FROM priorities", null).use { cursor ->
            while (cursor.moveToNext()) {
                loaded.getOrPut(cursor.getString(0)) { mutableMapOf() }[cursor.getString(1)] =
                    ThaiGestureWordPriorities.Priority(
                        if (cursor.isNull(2)) null else cursor.getInt(2), cursor.getFloat(3)
                    )
            }
        }
        snapshots = loaded.mapValues { it.value.toMap() }
    }

    @Synchronized
    fun catalogSize(language: String = "th"): Int {
        initialize()
        return readableDatabase.rawQuery("SELECT count(*) FROM catalog WHERE language = ?", arrayOf(language)).use {
            it.moveToFirst()
            it.getInt(0)
        }

    }

    @Synchronized
    fun languages(): List<String> {
        initialize()
        return readableDatabase.rawQuery("SELECT language FROM catalog UNION SELECT language FROM priorities UNION SELECT language FROM custom_words UNION SELECT language FROM excluded_words ORDER BY language", null)
            .use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getString(0)) } }
    }

    /** Refresh never changes manual overrides, including overrides for temporarily absent words. */
    @Synchronized
    fun replaceCatalog(words: List<ThaiGestureDecoder.Word>, language: String = "th") {
        initialize()
        require(words.isNotEmpty()) { "No main-dictionary words are available for $language" }
        val start = SystemClock.elapsedRealtime()
        writableDatabase.transaction {
            execSQL("DELETE FROM catalog WHERE language = ?", arrayOf(language))
            compileStatement("INSERT OR REPLACE INTO catalog VALUES (?, ?, " +
                "max(?, coalesce((SELECT frequency FROM catalog WHERE language = ? AND word = ?), 0)), " +
                "max(?, coalesce((SELECT offensive FROM catalog WHERE language = ? AND word = ?), 0)))").use { statement ->
                words.forEach { word ->
                    statement.bindString(1, language)
                    statement.bindString(2, word.text)
                    statement.bindLong(3, word.frequency.coerceIn(0, 255).toLong())
                    statement.bindString(4, language)
                    statement.bindString(5, word.text)
                    statement.bindLong(6, if (word.offensive) 1 else 0)
                    statement.bindString(7, language)
                    statement.bindString(8, word.text)
                    statement.executeInsert()
                }
            }
        }
        Log.d(TAG, "Catalog language=$language, words=${words.size}, ms=${SystemClock.elapsedRealtime() - start}")
    }

    fun loadInstalledCatalog(context: Context, force: Boolean = false, language: String = "th") {
        initialize()
        if (!force && catalogSize(language) != 0) return
        val dictionary = DictionaryFactory.createMainDictionaryCollection(context, Locale.forLanguageTag(language), false)
        try {
            replaceCatalog(dictionary.wordsForEditing, language)
        } finally {
            dictionary.close()
        }
    }

    @Synchronized
    fun page(prefix: String, editedOnly: Boolean, offset: Int = 0, language: String = "th"): Page {
        initialize()
        require(offset >= 0)
        val selection = "SELECT w.word AS word, c.frequency, p.word AS priority_word, p.frequency, p.boost, u.frequency, e.word " +
            "FROM (SELECT word FROM catalog WHERE language = ? UNION SELECT word FROM custom_words WHERE language = ? " +
            "UNION SELECT word FROM priorities WHERE language = ? UNION SELECT word FROM excluded_words WHERE language = ?) w " +
            "LEFT JOIN catalog c ON c.language = ? AND c.word = w.word " +
            "LEFT JOIN priorities p ON p.language = ? AND p.word = w.word " +
            "LEFT JOIN custom_words u ON u.language = ? AND u.word = w.word " +
            "LEFT JOIN excluded_words e ON e.language = ? AND e.word = w.word " +
            "WHERE w.word >= ? AND w.word < ?" +
            if (editedOnly) " AND (p.word IS NOT NULL OR e.word IS NOT NULL)" else ""
        val args = Array(8) { language } + arrayOf(prefix, prefix + '\uFFFF')
        val total = readableDatabase.rawQuery("SELECT count(*) FROM ($selection)", args).use {
            it.moveToFirst()
            it.getInt(0)
        }
        val entries = readableDatabase.rawQuery(
            "$selection ORDER BY word LIMIT $PAGE_SIZE OFFSET $offset", args
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(Entry(cursor.getString(0), if (cursor.isNull(1)) null else cursor.getInt(1),
                        if (cursor.isNull(2)) null else ThaiGestureWordPriorities.Priority(
                            if (cursor.isNull(3)) null else cursor.getInt(3), cursor.getFloat(4)
                        ), if (cursor.isNull(5)) null else cursor.getInt(5), !cursor.isNull(6)))
                }
            }
        }
        return Page(entries, total, catalogSize(language))
    }

    @Synchronized
    fun setPriority(word: String, priority: ThaiGestureWordPriorities.Priority?, language: String = "th") {
        initialize()
        val exists = readableDatabase.rawQuery(
            "SELECT word FROM catalog WHERE language = ? AND word = ? UNION SELECT word FROM priorities WHERE language = ? AND word = ? " +
                "UNION SELECT word FROM custom_words WHERE language = ? AND word = ? " +
                "UNION SELECT word FROM excluded_words WHERE language = ? AND word = ?",
            arrayOf(language, word, language, word, language, word, language, word)
        ).use { it.moveToFirst() }
        require(exists) { "Word is not in the catalog" }
        if (priority == null)
            writableDatabase.execSQL("DELETE FROM priorities WHERE language = ? AND word = ?", arrayOf(language, word))
        else
            writableDatabase.execSQL("INSERT OR REPLACE INTO priorities VALUES (?, ?, ?, ?)",
                arrayOf<Any?>(language, word, priority.frequency, priority.boost))
        publishPriorities()
    }

    @Synchronized
    fun resetPriorities(language: String = "th") {
        initialize()
        writableDatabase.execSQL("DELETE FROM priorities WHERE language = ?", arrayOf(language))
        publishPriorities()
    }

    @Synchronized
    fun restoreLegacyPriorities(text: String) {
        val restored = ThaiGestureWordPriorities.parse(text)
        initialize()
        writableDatabase.transaction {
            execSQL("DELETE FROM priorities WHERE language = 'th'")
            restored.forEach { (word, priority) ->
                execSQL("INSERT INTO priorities VALUES ('th', ?, ?, ?)", arrayOf<Any?>(word, priority.frequency, priority.boost))
            }
        }
        publishPriorities()
    }

    /** Logical, versioned backup, not a copy of a possibly open SQLite file. */
    @Synchronized
    fun exportBackup(): String {
        initialize()
        val catalog = JSONArray()
        readableDatabase.rawQuery("SELECT language, word, frequency, offensive FROM catalog ORDER BY language, word", null).use { cursor ->
            while (cursor.moveToNext())
                catalog.put(JSONArray().put(cursor.getString(0)).put(cursor.getString(1)).put(cursor.getInt(2)).put(cursor.getInt(3) != 0))
        }
        val edits = JSONArray()
        val custom = JSONArray()
        val excluded = JSONArray()
        excludedSnapshots.toSortedMap().forEach { (language, words) ->
            words.sorted().forEach { excluded.put(JSONArray().put(language).put(it)) }
        }
        customSnapshots.toSortedMap().forEach { (language, words) ->
            words.forEach { custom.put(JSONArray().put(language).put(it.text).put(it.frequency)) }
        }
        snapshots.toSortedMap().forEach { (language, priorities) ->
            priorities.toSortedMap().forEach { (word, priority) ->
                edits.put(JSONArray().put(language).put(word).put(priority.frequency ?: JSONObject.NULL)
                    .put(priority.boost.toString().toDouble()))
            }
        }
        val backup = JSONObject().put("format", BACKUP_FORMAT).put("version", 3)
            .put("catalog", catalog).put("priorities", edits).put("customWords", custom)
            .put("excludedWords", excluded).toString()
        require(catalog.length() <= MAX_WORDS && edits.length() <= MAX_WORDS && custom.length() <= MAX_WORDS
            && excluded.length() <= MAX_WORDS
            && backup.toByteArray(Charsets.UTF_8).size <= MAX_BACKUP_BYTES) { "Backup exceeds supported size" }
        return backup
    }

    @Synchronized
    fun restoreBackup(text: String) {
        require(text.length <= MAX_BACKUP_BYTES) { "Backup exceeds 32 MiB" }
        val root = JSONObject(text)
        val version = root.get("version")
        require(root.getString("format") == BACKUP_FORMAT && (version == 1 || version == 2 || version == 3)) {
            "Unsupported word database backup format or version"
        }
        val catalog = root.getJSONArray("catalog")
        val edits = root.getJSONArray("priorities")
        val custom = if (version != 1) root.getJSONArray("customWords") else JSONArray()
        val excluded = if (version == 3) root.getJSONArray("excludedWords") else JSONArray()
        require(catalog.length() <= MAX_WORDS && edits.length() <= MAX_WORDS && custom.length() <= MAX_WORDS
            && excluded.length() <= MAX_WORDS) { "Too many backup entries" }
        fun word(row: JSONArray): String {
            val value = row.get(1)
            require(value is String && value.isNotBlank() && value.length <= 256) { "Invalid word" }
            return value
        }
        fun frequency(value: Any): Int {
            require(value is Int && value in 0..255) { "Invalid frequency" }
            return value
        }
        fun language(row: JSONArray): String {
            val tag = row.get(0)
            require(tag is String && tag.length <= 64 && tag.isNotBlank()
                && Locale.forLanguageTag(tag).toLanguageTag() == tag) { "Invalid language tag" }
            return tag
        }
        val seen = HashSet<Pair<String, String>>()
        val words = (0 until catalog.length()).map { i ->
            val row = catalog.getJSONArray(i)
            val word = word(row)
            val language = language(row)
            require(row.length() == 4 && seen.add(language to word) && row.get(3) is Boolean) { "Invalid or duplicate catalog entry" }
            language to ThaiGestureDecoder.Word(word, frequency(row.get(2)), row.getBoolean(3))
        }
        val restoredPriorities = buildMap {
            for (i in 0 until edits.length()) {
                val row = edits.getJSONArray(i)
                val word = word(row)
                val language = language(row)
                require(row.length() == 4 && (language to word) !in this && row.get(3) is Number) {
                    "Invalid or duplicate priority entry"
                }
                val boost = row.getDouble(3)
                require(boost.isFinite() && boost in -0.8..0.8) { "Invalid boost" }
                val priority = ThaiGestureWordPriorities.Priority(
                    if (row.isNull(2)) null else frequency(row.get(2)), boost.toFloat())
                put(language to word, priority)
            }
        }
        val customSeen = HashSet<Pair<String, String>>()
        val restoredCustom = (0 until custom.length()).map {
            val row = custom.getJSONArray(it)
            val word = word(row)
            val language = language(row)
            require(row.length() == 3 && customSeen.add(language to word)) { "Invalid or duplicate custom word" }
            validateCustomWord(word, language)
            Triple(language, word, frequency(row.get(2)))
        }
        val excludedSeen = HashSet<Pair<String, String>>()
        val restoredExcluded = (0 until excluded.length()).map {
            val row = excluded.getJSONArray(it)
            val key = language(row) to word(row)
            require(row.length() == 2 && excludedSeen.add(key)) { "Invalid or duplicate excluded word" }
            key
        }
        // Validate the entire file before opening a write transaction.
        initialize()
        writableDatabase.transaction {
            execSQL("DELETE FROM catalog")
            execSQL("DELETE FROM priorities")
            execSQL("DELETE FROM custom_words")
            execSQL("DELETE FROM excluded_words")
            compileStatement("INSERT INTO catalog VALUES (?, ?, ?, ?)").use { statement ->
                words.forEach { (language, word) ->
                    statement.bindString(1, language)
                    statement.bindString(2, word.text)
                    statement.bindLong(3, word.frequency.toLong())
                    statement.bindLong(4, if (word.offensive) 1 else 0)
                    statement.executeInsert()
                }
            }
            restoredPriorities.forEach { (key, priority) ->
                execSQL("INSERT INTO priorities VALUES (?, ?, ?, ?)", arrayOf<Any?>(key.first, key.second, priority.frequency, priority.boost))
            }
            restoredCustom.forEach { (language, word, frequency) ->
                execSQL("INSERT INTO custom_words VALUES (?, ?, ?)", arrayOf<Any>(language, word, frequency))
            }
            restoredExcluded.forEach { (language, word) ->
                execSQL("INSERT INTO excluded_words VALUES (?, ?)", arrayOf(language, word))
            }
        }
        publishPriorities()
        publishCustomWords()
        publishExcludedWords()
    }

    companion object {
        const val PAGE_SIZE = 100
        const val BACKUP_FILE = "word-priorities.json"
        private const val NAME = "word_priorities.db"
        private const val TAG = "WordPriorityDatabase"
        private const val BACKUP_FORMAT = "heliboard-word-priorities"
        private const val MAX_BACKUP_BYTES = 32 * 1024 * 1024
        private const val MAX_WORDS = 1_000_000
        private var instance: WordPriorityDatabase? = null

        fun validateCustomWord(word: String, language: String) {
            require(language.isNotBlank() && Locale.forLanguageTag(language).toLanguageTag() == language) {
                "Invalid language tag"
            }
            require(word.isNotBlank() && word.length <= 48 && word.none { it.isWhitespace() || it.isISOControl() }
                && word.indices.all { index ->
                    val c = word[index]
                    when {
                        Character.isHighSurrogate(c) -> index < word.lastIndex && Character.isLowSurrogate(word[index + 1])
                        Character.isLowSurrogate(c) -> index > 0 && Character.isHighSurrogate(word[index - 1])
                        else -> true
                    }
                }) {
                "Enter one word of 1–48 characters, without spaces or control characters"
            }
            if (Locale.forLanguageTag(language).language == "th")
                require(word.all { it.code in 0x0E01..0x0E3A || it.code in 0x0E40..0x0E4E }) {
                    "Thai swipe words must contain Thai letters and marks only"
                }
        }

        @Synchronized
        fun get(context: Context): WordPriorityDatabase {
            instance?.let { return it }
            val app = context.applicationContext
            val storage = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N)
                app.createDeviceProtectedStorageContext() else app
            return WordPriorityDatabase(storage).also { instance = it }
        }

        fun readBackup(input: InputStream): String {
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(output.size().toLong() + count <= MAX_BACKUP_BYTES) { "Backup exceeds 32 MiB" }
                output.write(buffer, 0, count)
            }
            return output.toString(Charsets.UTF_8.name())
        }
    }
}
