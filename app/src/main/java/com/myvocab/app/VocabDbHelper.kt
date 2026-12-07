package com.myvocab.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class VocabDbHelper(appContext: Context) :
    SQLiteOpenHelper(appContext, DB_NAME, null, DB_VERSION) {

    class FileTooLargeException : IllegalArgumentException("File exceeds maximum allowed size")

    companion object {
        private const val DB_NAME = "myvocab.db"
        private const val DB_VERSION = 1
        private const val TABLE_WORDS = "words"
        private const val TABLE_META = "app_meta"
        private const val MAX_CSV_BYTES = 15 * 1024 * 1024
        private const val MAX_EN_LEN = 500
        private const val MAX_KO_LEN = 500
        private const val MAX_TAG_LEN = 100
        private const val MAX_MEMO_LEN = 2000
        private const val MAX_CREATED_AT_LEN = 32
        private const val MAX_BULK_LINES = 10000
        private const val MAX_CSV_ROWS = 50000

        private val FORMULA_TRIGGERS = charArrayOf('=', '+', '-', '@', '\t', '\r')

        private val HEADER_PAIRS = setOf(
            "en" to "ko",
            "english" to "korean",
            "word" to "meaning",
            "영어" to "뜻",
            "영어" to "한국어",
            "영어" to "한글",
            "단어" to "뜻",
            "영단어" to "뜻"
        )
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE_WORDS (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                en TEXT NOT NULL,
                ko TEXT NOT NULL,
                starred INTEGER NOT NULL DEFAULT 0,
                tag TEXT NOT NULL DEFAULT '',
                memo TEXT NOT NULL DEFAULT '',
                sort_order INTEGER NOT NULL,
                created_at TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_words_sort ON $TABLE_WORDS (sort_order DESC)")
        db.execSQL(
            """
            CREATE TABLE $TABLE_META (
                key TEXT PRIMARY KEY,
                val TEXT NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Future migrations
    }

    private fun clip(value: String, maxLen: Int): String = value.trim().take(maxLen)

    private fun unescapeFormulaPrefix(field: String): String {
        return if (field.length >= 2 && field[0] == '\'' && field[1] in FORMULA_TRIGGERS) {
            field.substring(1)
        } else {
            field
        }
    }

    private fun todayString(): String {
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    }

    private fun getMaxSortOrder(db: SQLiteDatabase): Long {
        return db.rawQuery("SELECT COALESCE(MAX(sort_order), 0) FROM $TABLE_WORDS", null).use { c ->
            if (c.moveToFirst()) c.getLong(0) else 0L
        }
    }

    @Synchronized
    fun getAllWordsArray(): JSONArray {
        val arr = JSONArray()
        val db = readableDatabase
        db.rawQuery(
            "SELECT id, en, ko, starred, tag, memo, sort_order, created_at FROM $TABLE_WORDS ORDER BY sort_order DESC, id DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val obj = JSONObject()
                obj.put("id", c.getLong(0))
                obj.put("en", c.getString(1))
                obj.put("ko", c.getString(2))
                obj.put("starred", c.getInt(3) == 1)
                obj.put("tag", c.getString(4))
                obj.put("memo", c.getString(5))
                obj.put("sortOrder", c.getLong(6))
                obj.put("createdAt", c.getString(7))
                arr.put(obj)
            }
        }
        return arr
    }

    fun getAllWordsJson(): String = getAllWordsArray().toString()

    @Synchronized
    fun addWord(en: String, ko: String, tag: String, memo: String): String {
        val cleanEn = clip(en, MAX_EN_LEN)
        val cleanKo = clip(ko, MAX_KO_LEN)
        if (cleanEn.isEmpty() || cleanKo.isEmpty()) {
            return JSONObject().apply {
                put("status", "error")
                put("words", getAllWordsArray())
            }.toString()
        }
        val db = writableDatabase
        val nextOrder = getMaxSortOrder(db) + 1L
        val cv = ContentValues().apply {
            put("en", cleanEn)
            put("ko", cleanKo)
            put("starred", 0)
            put("tag", clip(tag, MAX_TAG_LEN))
            put("memo", clip(memo, MAX_MEMO_LEN))
            put("sort_order", nextOrder)
            put("created_at", todayString())
        }
        val newId = db.insert(TABLE_WORDS, null, cv)
        return JSONObject().apply {
            put("status", "ok")
            put("id", newId)
            put("words", getAllWordsArray())
        }.toString()
    }

    @Synchronized
    fun updateWord(id: Long, en: String, ko: String, tag: String, memo: String): String {
        val cleanEn = clip(en, MAX_EN_LEN)
        val cleanKo = clip(ko, MAX_KO_LEN)
        if (cleanEn.isEmpty() || cleanKo.isEmpty()) {
            return JSONObject().apply {
                put("status", "error")
                put("words", getAllWordsArray())
            }.toString()
        }
        val db = writableDatabase
        val cv = ContentValues().apply {
            put("en", cleanEn)
            put("ko", cleanKo)
            put("tag", clip(tag, MAX_TAG_LEN))
            put("memo", clip(memo, MAX_MEMO_LEN))
        }
        db.update(TABLE_WORDS, cv, "id = ?", arrayOf(id.toString()))
        return JSONObject().apply {
            put("status", "ok")
            put("words", getAllWordsArray())
        }.toString()
    }

    @Synchronized
    fun deleteWord(id: Long): String {
        val db = writableDatabase
        db.delete(TABLE_WORDS, "id = ?", arrayOf(id.toString()))
        return JSONObject().apply {
            put("status", "ok")
            put("words", getAllWordsArray())
        }.toString()
    }

    @Synchronized
    fun setStar(id: Long, starred: Boolean): String {
        val db = writableDatabase
        val cv = ContentValues().apply {
            put("starred", if (starred) 1 else 0)
        }
        db.update(TABLE_WORDS, cv, "id = ?", arrayOf(id.toString()))
        return JSONObject().apply {
            put("status", "ok")
            put("id", id)
            put("starred", starred)
        }.toString()
    }

    @Synchronized
    fun bulkAddLines(rawText: String): String {
        val db = writableDatabase
        val existingSet = HashSet<String>()
        db.rawQuery("SELECT LOWER(en) FROM $TABLE_WORDS", null).use { c ->
            while (c.moveToNext()) existingSet.add(c.getString(0).trim())
        }

        val parsed = ArrayList<Pair<String, String>>()
        val lines = rawText.split(Regex("\\r?\\n"))
        var firstNonEmptyChecked = false
        for (rawLine in lines) {
            if (parsed.size >= MAX_BULK_LINES) break
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val parts = if (line.contains('\t')) {
                line.split('\t', limit = 2)
            } else {
                val csvRow = parseSingleCsvLine(line)
                if (csvRow.size >= 2) listOf(csvRow[0], csvRow[1]) else emptyList()
            }
            if (parts.size >= 2) {
                val en = clip(unescapeFormulaPrefix(parts[0].trim()), MAX_EN_LEN)
                val ko = clip(unescapeFormulaPrefix(parts[1].trim()), MAX_KO_LEN)
                if (en.isNotEmpty() && ko.isNotEmpty()) {
                    if (!firstNonEmptyChecked) {
                        firstNonEmptyChecked = true
                        if (isHeaderRow(en, ko)) continue
                    }
                    parsed.add(en to ko)
                }
            }
        }

        var added = 0
        var skipped = 0
        val toInsert = ArrayList<Pair<String, String>>()
        for (pair in parsed) {
            val key = pair.first.lowercase(Locale.US)
            if (existingSet.contains(key)) {
                skipped++
            } else {
                existingSet.add(key)
                toInsert.add(pair)
                added++
            }
        }

        if (toInsert.isNotEmpty()) {
            val today = todayString()
            val baseOrder = getMaxSortOrder(db)
            db.beginTransaction()
            try {
                db.compileStatement(
                    "INSERT INTO $TABLE_WORDS (en, ko, starred, tag, memo, sort_order, created_at) VALUES (?, ?, 0, '', '', ?, ?)"
                ).use { stmt ->
                    val count = toInsert.size
                    for (i in toInsert.indices) {
                        stmt.clearBindings()
                        stmt.bindString(1, toInsert[i].first)
                        stmt.bindString(2, toInsert[i].second)
                        stmt.bindLong(3, baseOrder + (count - i))
                        stmt.bindString(4, today)
                        stmt.executeInsert()
                    }
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }

        return JSONObject().apply {
            put("status", "ok")
            put("added", added)
            put("skipped", skipped)
            put("words", getAllWordsArray())
        }.toString()
    }

    private fun isHeaderRow(en: String, ko: String): Boolean {
        val pair = en.lowercase(Locale.US) to ko.lowercase(Locale.US)
        return HEADER_PAIRS.contains(pair)
    }

    @Synchronized
    fun importCsvStream(inputStream: InputStream): Pair<Int, Int> {
        val rows = parseCsvStream(inputStream)
        val db = writableDatabase
        val existingSet = HashSet<String>()
        db.rawQuery("SELECT LOWER(en) FROM $TABLE_WORDS", null).use { c ->
            while (c.moveToNext()) existingSet.add(c.getString(0).trim())
        }

        var added = 0
        var skipped = 0
        val validRows = ArrayList<List<String>>()
        for (i in rows.indices) {
            if (validRows.size >= MAX_CSV_ROWS) break
            val row = rows[i]
            if (row.size < 2) continue
            val en = clip(unescapeFormulaPrefix(row[0].trim()), MAX_EN_LEN)
            val ko = clip(unescapeFormulaPrefix(row[1].trim()), MAX_KO_LEN)
            if (en.isEmpty() || ko.isEmpty()) continue
            if (i == 0 && isHeaderRow(en, ko)) {
                continue
            }
            val key = en.lowercase(Locale.US)
            if (existingSet.contains(key)) {
                skipped++
            } else {
                existingSet.add(key)
                val normalizedRow = ArrayList<String>(6)
                normalizedRow.add(en)
                normalizedRow.add(ko)
                normalizedRow.add(if (row.size > 2) row[2].trim() else "")
                normalizedRow.add(if (row.size > 3) clip(unescapeFormulaPrefix(row[3].trim()), MAX_TAG_LEN) else "")
                normalizedRow.add(if (row.size > 4) clip(unescapeFormulaPrefix(row[4].trim()), MAX_MEMO_LEN) else "")
                normalizedRow.add(if (row.size > 5) clip(unescapeFormulaPrefix(row[5].trim()), MAX_CREATED_AT_LEN) else "")
                validRows.add(normalizedRow)
                added++
            }
        }

        if (validRows.isNotEmpty()) {
            val baseOrder = getMaxSortOrder(db)
            db.beginTransaction()
            try {
                db.compileStatement(
                    "INSERT INTO $TABLE_WORDS (en, ko, starred, tag, memo, sort_order, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)"
                ).use { stmt ->
                    val count = validRows.size
                    for (i in validRows.indices) {
                        val row = validRows[i]
                        val starred = if (row.size > 2 && (row[2].trim() == "1" || row[2].trim() == "★")) 1 else 0
                        val tag = if (row.size > 3) row[3].trim() else ""
                        val memo = if (row.size > 4) row[4].trim() else ""
                        val createdAt = if (row.size > 5) row[5].trim() else ""

                        stmt.clearBindings()
                        stmt.bindString(1, row[0].trim())
                        stmt.bindString(2, row[1].trim())
                        stmt.bindLong(3, starred.toLong())
                        stmt.bindString(4, tag)
                        stmt.bindString(5, memo)
                        stmt.bindLong(6, baseOrder + (count - i))
                        stmt.bindString(7, createdAt)
                        stmt.executeInsert()
                    }
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        return added to skipped
    }

    @Synchronized
    fun exportCsvStream(outputStream: OutputStream): Int {
        outputStream.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
        val writer = OutputStreamWriter(outputStream, StandardCharsets.UTF_8)
        var count = 0
        val db = readableDatabase
        db.rawQuery(
            "SELECT en, ko, starred, tag, memo, created_at FROM $TABLE_WORDS ORDER BY sort_order DESC, id DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val en = c.getString(0)
                val ko = c.getString(1)
                val starred = if (c.getInt(2) == 1) "1" else ""
                val tag = c.getString(3)
                val memo = c.getString(4)
                val createdAt = c.getString(5)

                if (starred.isEmpty() && tag.isEmpty() && memo.isEmpty() && createdAt.isEmpty()) {
                    writer.write("${csvEscape(en)},${csvEscape(ko)}\r\n")
                } else {
                    writer.write(
                        "${csvEscape(en)},${csvEscape(ko)},${csvEscape(starred)},${csvEscape(tag)},${csvEscape(memo)},${csvEscape(createdAt)}\r\n"
                    )
                }
                count++
            }
        }
        writer.flush()
        return count
    }

    private fun csvEscape(field: String): String {
        val trimmedStart = field.trimStart()
        val safe = if (trimmedStart.isNotEmpty() && trimmedStart[0] in FORMULA_TRIGGERS) {
            "'$field"
        } else {
            field
        }
        return if (safe.contains(',') || safe.contains('"') || safe.contains('\n') || safe.contains('\r')) {
            "\"${safe.replace("\"", "\"\"")}\""
        } else {
            safe
        }
    }

    private fun readBytesLimited(inputStream: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = inputStream.read(buf)
            if (n <= 0) break
            total += n
            if (total > maxBytes) {
                throw FileTooLargeException()
            }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun readTextAutoCharset(inputStream: InputStream): String {
        val bytes = readBytesLimited(inputStream, MAX_CSV_BYTES)
        if (bytes.size >= 2) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if (b0 == 0xFF && b1 == 0xFE) {
                return String(bytes, 2, bytes.size - 2, StandardCharsets.UTF_16LE)
            }
            if (b0 == 0xFE && b1 == 0xFF) {
                return String(bytes, 2, bytes.size - 2, StandardCharsets.UTF_16BE)
            }
        }
        return try {
            val decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: Exception) {
            try {
                String(bytes, Charset.forName("MS949"))
            } catch (_: Exception) {
                String(bytes, StandardCharsets.UTF_8)
            }
        }
    }

    private fun parseCsvStream(inputStream: InputStream): List<List<String>> {
        val text = readTextAutoCharset(inputStream)
        val cleanText = if (text.startsWith("\uFEFF")) text.substring(1) else text
        val result = ArrayList<List<String>>()
        val currentRow = ArrayList<String>()
        val currentField = StringBuilder()
        var inQuotes = false
        var i = 0
        val len = cleanText.length

        while (i < len) {
            val ch = cleanText[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < len && cleanText[i + 1] == '"') {
                        currentField.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                } else {
                    currentField.append(ch)
                }
            } else {
                when (ch) {
                    '"' -> {
                        if (currentField.isEmpty()) {
                            inQuotes = true
                        } else {
                            currentField.append(ch)
                        }
                    }
                    ',' -> {
                        currentRow.add(currentField.toString())
                        currentField.setLength(0)
                    }
                    '\r' -> {
                        if (i + 1 < len && cleanText[i + 1] == '\n') i++
                        currentRow.add(currentField.toString())
                        currentField.setLength(0)
                        if (currentRow.any { it.isNotBlank() }) {
                            result.add(ArrayList(currentRow))
                        }
                        currentRow.clear()
                    }
                    '\n' -> {
                        currentRow.add(currentField.toString())
                        currentField.setLength(0)
                        if (currentRow.any { it.isNotBlank() }) {
                            result.add(ArrayList(currentRow))
                        }
                        currentRow.clear()
                    }
                    else -> currentField.append(ch)
                }
            }
            i++
        }
        if (currentField.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow.add(currentField.toString())
            if (currentRow.any { it.isNotBlank() }) {
                result.add(ArrayList(currentRow))
            }
        }
        return result
    }

    private fun parseSingleCsvLine(line: String): List<String> {
        val fields = ArrayList<String>()
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < line.length && line[i + 1] == '"') {
                        sb.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                } else {
                    sb.append(ch)
                }
            } else {
                when (ch) {
                    '"' -> {
                        if (sb.isEmpty()) {
                            inQuotes = true
                        } else {
                            sb.append(ch)
                        }
                    }
                    ',' -> {
                        fields.add(sb.toString())
                        sb.setLength(0)
                    }
                    else -> sb.append(ch)
                }
            }
            i++
        }
        fields.add(sb.toString())
        return fields
    }
}
