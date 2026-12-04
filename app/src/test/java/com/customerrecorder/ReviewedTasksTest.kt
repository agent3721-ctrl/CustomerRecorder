package com.customerrecorder

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ReviewedTasksTest {
    @Test fun savesMultipleReviewedTasksAndRejectsIncompleteBatch() {
        val db = CustomerDatabase(ApplicationProvider.getApplicationContext<Context>())
        val company = db.addCustomer("张工", "测试公司", "", "")
        val tasks = listOf(
            ReviewedTask("要电机清单", "客户询问产品线", "是否含电机", "提供清单", "我", ""),
            ReviewedTask("上位机开发", "客户询问开发能力", "协议要求", "回复开发范围", "我", ""))
        assertEquals(2, db.saveReviewedTasks(company, null, tasks))
        assertEquals(2, db.listTasks(company).size)
        assertEquals(2, db.listIssues(company).size)
        assertThrows(IllegalArgumentException::class.java) {
            db.saveReviewedTasks(company, null, tasks + tasks[0].copy(owner = ""))
        }
        assertEquals(2, db.listTasks(company).size)
    }

    @Test fun savesSuggestionWithoutInventingCustomerQuote() {
        val db = CustomerDatabase(ApplicationProvider.getApplicationContext<Context>())
        val company = db.addCustomer("", "建议测试公司", "", "")
        val suggestion = ReviewedTask("", "AI 根据纪要建议确认产品清单", "", "核对并回复客户", "我", "", "AI建议")
        assertEquals(1, db.saveReviewedTasks(company, null, listOf(suggestion)))
        val saved = db.listIssues(company).single()
        assertEquals("", saved.quote)
        assertEquals("AI建议", saved.evidenceType)
        assertThrows(IllegalArgumentException::class.java) {
            db.saveReviewedTasks(company, null, listOf(suggestion.copy(evidenceType = "客户原句")))
        }
    }
}
