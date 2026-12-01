package com.customerrecorder

import org.junit.Assert.*
import org.junit.Test

class FollowupDraftStateTest {
    private val draft = FollowupDraft("客户询问 PLC", "需核实协议", "型号", "回复客户",
        "采集停机数据", "人工记录", "停机信号", "一台设备试点")

    @Test fun savingTasksKeepsEditedOpportunity() {
        val remaining = listOf(draft).withoutSavedTasks("降低停机", "现场 PLC", "联网条件", "单机试点")
        assertEquals(1, remaining.size)
        assertEquals("降低停机", remaining.single().opportunityGoal)
        assertEquals("联网条件", remaining.single().missingData)
        assertTrue(remaining.single().action.isBlank())
    }

    @Test fun savingOpportunityKeepsTaskDraft() {
        val remaining = listOf(draft).withoutSavedOpportunity()
        assertEquals(1, remaining.size)
        assertEquals("回复客户", remaining.single().action)
        assertTrue(remaining.single().opportunityGoal.isBlank())
    }
}
