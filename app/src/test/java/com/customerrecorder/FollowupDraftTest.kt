package com.customerrecorder

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FollowupDraftTest {
    @Test fun keepsFiveIndependentActionsWithoutArbitraryCap() {
        val source = "请提供电机清单，确认驱动器参数，介绍工业软件、上位机开发和采购支持"
        val actions = listOf("电机清单", "驱动器参数", "工业软件", "上位机开发", "采购支持")
        val json = org.json.JSONObject().put("summary", "待办：" + actions.joinToString("；"))
            .put("followups", org.json.JSONArray().apply {
                actions.forEach { put(org.json.JSONObject().put("quote", "请提供电机清单")
                    .put("description", "客户询问资料").put("action", it)) }
            }).toString()
        val result = BailianClient.parseMeetingDraft(json, source)
        assertEquals(5, result.followups.size)
        actions.forEach { action -> assertTrue(result.followups.any { it.action.contains(action) }) }
    }

    @Test fun acceptsOlderSingleDraftFormatWithoutLosingSummary() {
        val source = "请提供电机清单"
        val raw = """{"summary":"客户需要产品资料","followup":{
            "quote":"请提供电机清单","description":"客户索取资料",
            "missingInfo":"电机范围","action":"提供电机清单"}}"""
        val result = BailianClient.parseMeetingDraft(raw, source)
        assertEquals("客户需要产品资料", result.summary)
        assertEquals("提供电机清单", result.followups.single().action)
    }

    @Test fun showsReviewableActionsWhenModelOnlyReturnsSummary() {
        val raw = """{"summary":"主要内容：讨论电机。\n待办：\n- 提供电机清单\n- 核对驱动器参数\n待确认问题：型号未定","followups":[]}"""
        val result = BailianClient.parseMeetingDraft(raw, "客户询问电机和驱动器")
        assertEquals(2, result.followups.size)
        assertEquals("提供电机清单", result.followups[0].action)
        assertTrue(result.followups.none { it.quote.isNotBlank() })
        assertTrue(result.followups.all { it.evidenceType == "待核对" })
    }

    @Test fun meetingDraftKeepsSummaryAndOnlyTranscriptBackedFollowup() {
        val source = "电机扭矩不够，请帮我查型号。"
        val raw = """{"summary":"客户反映电机扭矩不足。待办：查型号。",
            "followups":[{"quote":"电机扭矩不够","description":"扭矩不足",
            "missingInfo":"型号","action":"核对型号","opportunityGoal":"",
            "currentState":"","missingData":"","pilot":"","owner":"我","dueDate":""},
            {"quote":"请帮我查型号","description":"客户请求核对型号",
            "missingInfo":"铭牌","action":"索取铭牌","opportunityGoal":"",
            "currentState":"","missingData":"","pilot":""}]}"""
        val meeting = BailianClient.parseMeetingDraft(raw, source)
        assertTrue(meeting.summary.contains("查型号"))
        assertEquals(2, meeting.followups.size)
        assertEquals("核对型号", meeting.followups.first().action)
        assertEquals("索取铭牌", meeting.followups.last().action)
        assertEquals("我", meeting.followups.first().owner)
        assertTrue(BailianClient.parseMeetingDraft(
            raw.replace("电机扭矩不够\"", "已同意采购\""), source).followups.first().quote.isBlank())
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
        assertEquals("待核对", BailianClient.parseFollowupDraft(invented, source).evidenceType)
    }

    @Test fun mergesOnlySameActionWithSameOwnerAndDate() {
        val drafts = listOf(
            FollowupDraft("原句", "资料请求", "", "提供电机清单", "", "", "", "", "张工", "2026-12-10"),
            FollowupDraft("原句", "重复请求", "", "提供电机清单", "", "", "", "", "张工", "2026-12-10"),
            FollowupDraft("原句", "另一期限", "", "提供电机清单", "", "", "", "", "张工", "2026-12-12"),
            FollowupDraft("原句", "另一负责人", "", "提供电机清单", "", "", "", "", "李工", "2026-12-10"))
        val result = BailianClient.coalesceDrafts(drafts)
        assertEquals(3, result.size)
        assertTrue(result.first().description.contains("重复请求"))
    }
}
