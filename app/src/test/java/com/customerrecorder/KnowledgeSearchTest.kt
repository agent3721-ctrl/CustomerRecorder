package com.customerrecorder

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class KnowledgeSearchTest {
    @Test fun ranksSeveralTermsAndKeepsCategoryFilter() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = File(context.cacheDir, "ranking.txt")
        source.writeText("PLC 连接 SCADA 平台，电机驱动器型号 P-100。")
        val database = KnowledgeDatabase(context)
        val first = database.importManual(Uri.fromFile(source), "编程手册", "V2")
        val terms = KnowledgeQuery.terms("PLC、SCADA 与电机怎么连接？")
        assertTrue(terms.contains("PLC"))
        assertTrue(terms.contains("SCADA"))
        assertTrue(terms.contains("电机"))
        assertEquals(first.id, database.search("PLC 电机", "编程手册").first().documentId)
        assertTrue(database.search("PLC 电机", "选型手册").isEmpty())
        assertTrue(KnowledgeQuery.terms("P-100 功率").contains("P-100"))
        database.delete(first)
    }

    @Test fun importsFindsCitedPageAndDeletesTextManual() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = File(context.cacheDir, "manual.txt")
        source.writeText("PLC 通信故障先检查站号和波特率。\n电机启动转矩应按负载核算。")
        val database = KnowledgeDatabase(context)
        val manual = database.importManual(Uri.fromFile(source), "编程手册", "V1")
        assertEquals(1, manual.pageCount)
        val hits = database.search("PLC 通信")
        assertEquals(1, hits.size)
        assertTrue(database.search("PLC", "选型手册").isEmpty())
        assertEquals(1, database.search("PLC", "编程手册").size)
        assertEquals(1, hits.first().page)
        assertEquals("V1", hits.first().version)
        assertTrue(database.pageText(manual.id, 1).contains("波特率"))
        database.delete(manual)
        assertTrue(database.search("PLC 通信").isEmpty())
    }

    @Test fun importsPdfAndKeepsPageNumbers() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = File(context.cacheDir, "manual.pdf")
        javaClass.classLoader!!.getResourceAsStream("manual.pdf")!!.use { input ->
            source.outputStream().use { input.copyTo(it) }
        }
        val database = KnowledgeDatabase(context)
        val manual = database.importManual(Uri.fromFile(source), "编程手册", "PDF-V1")
        assertEquals(2, manual.pageCount)
        val hit = database.search("MODBUS").single()
        assertEquals(1, hit.page)
        assertEquals("PDF-V1", hit.version)
        assertTrue(database.pageText(manual.id, 2).contains("Motor torque"))
    }
}
