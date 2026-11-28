package com.customerrecorder

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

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
}
