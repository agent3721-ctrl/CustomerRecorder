package com.customerrecorder

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DatabaseMigrationTest {
    @Test fun upgradingOldDatabasePreservesCustomersAndMeetings() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val old = object : SQLiteOpenHelper(context, "customer_recorder.db", null, 1) {
            override fun onCreate(db: SQLiteDatabase) {
                db.execSQL("CREATE TABLE customers (id INTEGER PRIMARY KEY AUTOINCREMENT,name TEXT NOT NULL,company TEXT NOT NULL,phone TEXT NOT NULL,notes TEXT NOT NULL,created_at INTEGER NOT NULL)")
                db.execSQL("CREATE TABLE meetings (id INTEGER PRIMARY KEY AUTOINCREMENT,customer_id INTEGER,title TEXT NOT NULL,audio_path TEXT,transcript TEXT NOT NULL,summary TEXT NOT NULL,created_at INTEGER NOT NULL)")
                db.execSQL("INSERT INTO customers VALUES (1,'原客户','','','','123')")
                db.execSQL("INSERT INTO meetings VALUES (1,1,'原纪要','/tmp/old.m4a','旧转写','旧纪要',123)")
            }
            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }
        old.writableDatabase.close()
        old.close()

        val upgraded = CustomerDatabase(context)
        assertEquals("原客户", upgraded.listCustomers().single().name)
        assertEquals("原客户", upgraded.listCustomers().single().company)
        assertEquals("原客户", upgraded.listContacts(1).single().name)
        assertEquals("旧纪要", upgraded.meetingForAudio("/tmp/old.m4a")?.summary)
        assertTrue(upgraded.listIssues(1).isEmpty())
        assertTrue(upgraded.listTasks(1).isEmpty())
    }
}
