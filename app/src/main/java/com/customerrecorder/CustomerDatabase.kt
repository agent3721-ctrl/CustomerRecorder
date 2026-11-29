package com.customerrecorder

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject

data class Meeting(
    val id: Long,
    val customerId: Long?,
    val title: String,
    val audioPath: String?,
    val transcript: String,
    val summary: String
)

data class Customer(
    val id: Long,
    val name: String,
    val company: String,
    val phone: String,
    val notes: String
)

/** Local-only customer database. No network permission or remote sync is required. */
class CustomerDatabase(context: Context) : SQLiteOpenHelper(context, "customer_recorder.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE customers (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                company TEXT NOT NULL DEFAULT '',
                phone TEXT NOT NULL DEFAULT '',
                notes TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL
            )"""
        )
        db.execSQL(
            """CREATE TABLE meetings (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                customer_id INTEGER REFERENCES customers(id),
                title TEXT NOT NULL,
                audio_path TEXT,
                transcript TEXT NOT NULL DEFAULT '',
                summary TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL
            )"""
        )
        db.execSQL("CREATE INDEX idx_meetings_customer ON meetings(customer_id)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Add non-destructive migrations here when increasing the schema version.
    }

    fun addCustomer(name: String, company: String, phone: String, notes: String): Long {
        require(name.isNotBlank()) { "客户姓名不能为空" }
        val values = ContentValues().apply {
            put("name", name.trim())
            put("company", company.trim())
            put("phone", phone.trim())
            put("notes", notes.trim())
            put("created_at", System.currentTimeMillis())
        }
        return writableDatabase.insertOrThrow("customers", null, values)
    }

    fun listCustomers(): List<Customer> {
        val customers = mutableListOf<Customer>()
        readableDatabase.query(
            "customers", arrayOf("id", "name", "company", "phone", "notes"),
            null, null, null, null, "created_at DESC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                customers.add(
                    Customer(
                        cursor.getLong(0), cursor.getString(1),
                        cursor.getString(2), cursor.getString(3), cursor.getString(4)
                    )
                )
            }
        }
        return customers
    }

    fun meetingForAudio(audioPath: String): Meeting? {
        readableDatabase.query(
            "meetings", arrayOf("id", "customer_id", "title", "audio_path", "transcript", "summary"),
            "audio_path = ?", arrayOf(audioPath), null, null, "id DESC", "1"
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            return Meeting(cursor.getLong(0), if (cursor.isNull(1)) null else cursor.getLong(1),
                cursor.getString(2), cursor.getString(3), cursor.getString(4), cursor.getString(5))
        }
    }

    fun saveMeeting(
        audioPath: String, customerId: Long?, title: String, transcript: String, summary: String
    ) {
        require(title.isNotBlank()) { "请填写会议标题" }
        val existing = meetingForAudio(audioPath)
        val values = ContentValues().apply {
            if (customerId == null) putNull("customer_id") else put("customer_id", customerId)
            put("title", title.trim())
            put("audio_path", audioPath)
            put("transcript", transcript.trim())
            put("summary", summary.trim())
            if (existing == null) put("created_at", System.currentTimeMillis())
        }
        if (existing == null) writableDatabase.insertOrThrow("meetings", null, values)
        else writableDatabase.update("meetings", values, "id = ?", arrayOf(existing.id.toString()))
    }

    fun addMeeting(customerId: Long?, title: String, audioPath: String?): Long {
        val values = ContentValues().apply {
            if (customerId != null) put("customer_id", customerId) else putNull("customer_id")
            put("title", title)
            put("audio_path", audioPath)
            put("created_at", System.currentTimeMillis())
        }
        return writableDatabase.insertOrThrow("meetings", null, values)
    }

    fun renameRecording(old: java.io.File, label: String): java.io.File {
        val clean = label.trim().removeSuffix(".m4a")
        require(clean.isNotBlank() && clean.length <= 60 &&
            !clean.contains('/') && !clean.contains('\\') &&
            clean.none { it.isISOControl() } && clean != "." && clean != "..") {
            "名称需为 1–60 字，且不能含路径符号" }
        val next = java.io.File(old.parentFile, "$clean.m4a")
        require(old.isFile) { "录音不存在" }
        if (old.absolutePath == next.absolutePath) return old
        require(!next.exists()) { "已有同名录音" }
        check(old.renameTo(next)) { "重命名失败" }
        try {
            writableDatabase.execSQL("UPDATE meetings SET audio_path = ? WHERE audio_path = ?",
                arrayOf(next.absolutePath, old.absolutePath))
        } catch (error: Exception) {
            next.renameTo(old)
            throw error
        }
        return next
    }

    fun deleteRecording(file: java.io.File) {
        require(file.isFile) { "录音不存在" }
        check(file.delete()) { "删除录音失败" }
        writableDatabase.delete("meetings", "audio_path = ?", arrayOf(file.absolutePath))
    }

    fun exportJson(): JSONObject {
        val result = JSONObject().put("version", 1)
        val customers = JSONArray()
        readableDatabase.rawQuery(
            "SELECT id,name,company,phone,notes,created_at FROM customers ORDER BY id", null
        ).use { cursor ->
            while (cursor.moveToNext()) customers.put(JSONObject()
                .put("id", cursor.getLong(0)).put("name", cursor.getString(1))
                .put("company", cursor.getString(2)).put("phone", cursor.getString(3))
                .put("notes", cursor.getString(4)).put("created_at", cursor.getLong(5)))
        }
        val meetings = JSONArray()
        readableDatabase.rawQuery(
            "SELECT id,customer_id,title,audio_path,transcript,summary,created_at FROM meetings ORDER BY id", null
        ).use { cursor ->
            while (cursor.moveToNext()) meetings.put(JSONObject()
                .put("id", cursor.getLong(0))
                .put("customer_id", if (cursor.isNull(1)) JSONObject.NULL else cursor.getLong(1))
                .put("title", cursor.getString(2))
                .put("audio", if (cursor.isNull(3)) JSONObject.NULL else
                    java.io.File(cursor.getString(3)).name)
                .put("transcript", cursor.getString(4)).put("summary", cursor.getString(5))
                .put("created_at", cursor.getLong(6)))
        }
        return result.put("customers", customers).put("meetings", meetings)
    }

    /** Merge validated backup data; existing rows are never deleted or changed. */
    fun importJson(data: JSONObject, audioPaths: Map<String, String>): Pair<Int, Int> {
        require(data.getInt("version") == 1) { "不支持此备份版本" }
        val customers = data.getJSONArray("customers")
        val meetings = data.getJSONArray("meetings")
        val db = writableDatabase
        val idMap = mutableMapOf<Long, Long>()
        db.beginTransaction()
        try {
            for (i in 0 until customers.length()) {
                val item = customers.getJSONObject(i)
                val values = ContentValues().apply {
                    put("name", item.getString("name"))
                    put("company", item.getString("company"))
                    put("phone", item.getString("phone"))
                    put("notes", item.getString("notes"))
                    put("created_at", item.getLong("created_at"))
                }
                idMap[item.getLong("id")] = db.insertOrThrow("customers", null, values)
            }
            for (i in 0 until meetings.length()) {
                val item = meetings.getJSONObject(i)
                val oldCustomer = if (item.isNull("customer_id")) null else item.getLong("customer_id")
                val audioName = if (item.isNull("audio")) null else item.getString("audio")
                val values = ContentValues().apply {
                    if (oldCustomer == null) putNull("customer_id")
                    else put("customer_id", idMap[oldCustomer] ?: error("备份中缺少关联客户"))
                    put("title", item.getString("title"))
                    if (audioName == null) putNull("audio_path")
                    else put("audio_path", audioPaths[audioName] ?: error("备份中缺少录音：$audioName"))
                    put("transcript", item.getString("transcript"))
                    put("summary", item.getString("summary"))
                    put("created_at", item.getLong("created_at"))
                }
                db.insertOrThrow("meetings", null, values)
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        return customers.length() to meetings.length()
    }
}
