package com.customerrecorder

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FollowupDraftTest {
    @Test fun meetingDraftKeepsSummaryAndOnlyTranscriptBackedFollowup() {
        val source = "电机扭矩不够，请帮我查型号。"
        val raw = """{"summary":"客户反映电机扭矩不足。待办：查型号。",
            "followup":{"quote":"电机扭矩不够","description":"扭矩不足",
            "missingInfo":"型号","action":"核对型号","opportunityGoal":"",
            "currentState":"","missingData":"","pilot":""}}"""
        val meeting = BailianClient.parseMeetingDraft(raw, source)
        assertTrue(meeting.summary.contains("查型号"))
        assertEquals("核对型号", meeting.followup?.action)
        assertNull(BailianClient.parseMeetingDraft(
            raw.replace("电机扭矩不够\"", "已同意采购\""), source).followup)
    }

    @Test fun keepsExactCustomerQuoteAndLeavesUnsupportedClaimsForReview() {
        val source = "这个电机扭矩不够，启动带不起来。请下周回复。"
        val raw = """```json
          {"quote":"这个电机扭矩不够","description":"启动带不动负载",
           "missingInfo":"电机铭牌","action":"索取铭牌照片",
           "opportunityGoal":"","currentState":"","missingData":"","pilot":""}
        ```"""
        val draft = BailianClient.parseFollowupDraft(raw, source)
        assertEquals("这个电机扭矩不够", draft.quote)
        assertEquals("索取铭牌照片", draft.action)
        assertTrue(draft.opportunityGoal.isBlank())
        val invented = raw.replace("这个电机扭矩不够", "客户已同意采购新电机")
        assertTrue(BailianClient.parseFollowupDraft(invented, source).quote.isBlank())
    }
}
