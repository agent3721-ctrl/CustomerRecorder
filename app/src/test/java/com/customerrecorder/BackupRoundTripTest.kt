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
class BackupRoundTripTest {
    @Test fun restoresCustomerRecordingMeetingAndFollowupWithoutReplacingExistingData() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = CustomerDatabase(context)
        val customerId = database.addCustomer("测试客户", "测试工厂", "", "")
        val recording = File(context.filesDir, "recordings/录音_测试.m4a")
        recording.parentFile!!.mkdirs()
        recording.writeBytes(byteArrayOf(1, 2, 3, 4))
        database.saveMeeting(recording.absolutePath, customerId, "纪要", "电机扭矩不够", "需核算")
        val issueId = database.createIssueAndTask(customerId, "电机扭矩不够",
            "启动带不动", "铭牌与负载", recording.absolutePath,
            "索取铭牌照片", "我", "2026-12-01")
        database.completeTask(database.listTasks(customerId).first().id, "已索取")
        database.addCitation(issueId, ManualHit(1, "电机手册", "V1", 12, "启动转矩曲线"))
        database.addOpportunity(customerId, "减少停机", "人工记录", "停机信号", "单机采集")
        val backup = File(context.cacheDir, "roundtrip.zip")
        BackupManager.export(context, Uri.fromFile(backup))
        assertTrue(backup.length() > 0)

        val restored = BackupManager.import(context, Uri.fromFile(backup))
        assertEquals(Triple(1, 1, 1), restored)
        assertEquals(Triple(0, 0, 0), BackupManager.import(context, Uri.fromFile(backup)))
        assertTrue(File(context.filesDir, "recordings/录音_测试.m4a").exists())
        assertFalse(File(context.filesDir, "recordings").listFiles().orEmpty()
            .any { it.name.startsWith("restored_") })
        val customers = database.listCustomers().filter { it.name == "测试客户" }
        assertEquals(2, customers.size)
        val copied = customers.first { it.id != customerId }
        assertEquals(1, database.listIssues(copied.id).size)
        assertEquals("电机扭矩不够", database.listIssues(copied.id).first().quote)
        assertEquals("已完成", database.listTasks(copied.id).first().status)
        assertEquals("已索取", database.listTasks(copied.id).first().result)
        assertEquals(1, database.listOpportunities(copied.id).size)
        assertEquals("启动转矩曲线",
            database.listCitations(database.listIssues(copied.id).first().id).first().excerpt)
        assertEquals(1, database.listIssues(customerId).count { it.id == issueId })
        assertEquals("电机扭矩不够", database.meetingForAudio(recording.absolutePath)?.transcript)
    }
}
