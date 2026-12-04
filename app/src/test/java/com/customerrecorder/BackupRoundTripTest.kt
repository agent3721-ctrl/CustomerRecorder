package com.customerrecorder

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.zip.ZipFile
import org.json.JSONObject

@RunWith(RobolectricTestRunner::class)
class BackupRoundTripTest {
    @Test fun renamingRecordingKeepsMeetingAndIssueBackupLinks() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = CustomerDatabase(context)
        val customerId = database.addCustomer("王工", "改名测试公司", "", "")
        val original = File(context.filesDir, "recordings/录音20261202_121137.m4a")
        original.parentFile!!.mkdirs()
        original.writeBytes(byteArrayOf(1, 2, 3))
        database.saveMeeting(original.absolutePath, customerId, "纪要", "转写", "总结")
        database.createIssueAndTask(customerId, "原话", "痛点", "", original.absolutePath,
            "待办", "我", "")
        val renamed = database.renameRecording(original, "现场拜访")
        assertEquals(renamed.absolutePath, database.meetingForAudio(renamed.absolutePath)?.audioPath)
        val backup = File(context.cacheDir, "renamed-audio.zip")
        assertEquals(0, BackupManager.export(context, Uri.fromFile(backup)).third)
        ZipFile(backup).use { zip ->
            val data = JSONObject(zip.getInputStream(zip.getEntry("data.json")).bufferedReader().readText())
            assertEquals("现场拜访.m4a", data.getJSONArray("issues")
                .getJSONObject(0).getString("source_audio"))
        }
    }

    @Test fun exportsTextRecordsWhenLinkedRecordingWasLost() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = CustomerDatabase(context)
        val customerId = database.addCustomer("李工", "缺失录音测试公司", "", "")
        val missing = File(context.filesDir, "recordings/录音20261202_121137.m4a")
        missing.delete()
        database.saveMeeting(missing.absolutePath, customerId, "现场纪要", "客户原话", "处理建议")
        database.createIssueAndTask(customerId, "客户原话", "现场痛点", "参数",
            missing.absolutePath, "回复客户", "我", "")
        val backup = File(context.cacheDir, "missing-audio.zip")
        val result = BackupManager.export(context, Uri.fromFile(backup))
        assertEquals(2, result.third)
        val data = ZipFile(backup).use { zip ->
            JSONObject(zip.getInputStream(zip.getEntry("data.json")).bufferedReader().readText())
        }
        assertTrue(data.getJSONArray("meetings").getJSONObject(0).isNull("audio"))
        assertTrue(data.getJSONArray("issues").getJSONObject(0).isNull("source_audio"))
        BackupManager.import(context, Uri.fromFile(backup))
        val restored = database.listCustomers().filter { it.company == "缺失录音测试公司" }
        assertEquals(2, restored.size)
        val copied = restored.single { it.id != customerId }
        assertEquals("现场痛点", database.listIssues(copied.id).single().description)
        assertEquals("回复客户", database.listTasks(copied.id).single().action)
    }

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

    @Test fun backupPreservesSuggestionSourceWithoutCustomerQuote() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = CustomerDatabase(context)
        val customer = database.addCustomer("", "来源备份公司", "", "")
        database.saveReviewedTasks(customer, null, listOf(
            ReviewedTask("", "AI 建议核对软件范围", "", "联系技术同事", "我", "", "AI建议")))
        val backup = File(context.cacheDir, "source-roundtrip.zip")
        BackupManager.export(context, Uri.fromFile(backup))
        BackupManager.import(context, Uri.fromFile(backup))
        val restored = database.listCustomers().single { it.company == "来源备份公司" && it.id != customer }
        assertEquals("AI建议", database.listIssues(restored.id).single().evidenceType)
        assertEquals("", database.listIssues(restored.id).single().quote)
    }
}
