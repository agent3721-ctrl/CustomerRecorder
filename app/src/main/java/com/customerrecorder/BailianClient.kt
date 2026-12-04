package com.customerrecorder

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class FollowupDraft(
    val quote: String, val description: String, val missingInfo: String,
    val action: String, val opportunityGoal: String, val currentState: String,
    val missingData: String, val pilot: String, val owner: String = "", val dueDate: String = "",
    val evidenceType: String = "客户原句"
)

data class MeetingDraft(val summary: String, val followups: List<FollowupDraft>)
data class ManualAnalysis(val conclusion: String, val evidence: String, val questions: String)

/** Sends only user-approved transcript text to Bailian after an explicit tap. */
internal object BailianClient {
    private const val MEETING_DETAIL_RULES =
        "纪要应保留原文中的客户问题、产品参数、软件需求、项目阶段和我方答复，不能为了简短而省略不同主题。" +
        "summary 按换行分栏：主要内容、已确认事项、待办、待确认问题、未提及信息。" +
        "纪要细节不受待办条数限制；原文较长时适当展开，原文很短时不凑字数。" +
        "区分客户原话、已确认事实和待核实建议。原文未出现的品牌、型号、HMI、SCADA、方案及我方能力，" +
        "不得写成事实或客户要求；必要时标为‘建议核实’。数字、单位、时间和型号不确定时写‘待核实’。"

    fun summarize(apiKey: String, transcript: String): String {
        require(apiKey.isNotBlank()) { "请填写百炼 API Key" }
        require(transcript.isNotBlank()) { "请先填写转写文本" }
        return request(apiKey,
            "你是会议记录整理助手。对任何主题的录音转写都要忠实整理，不能因为内容与工业自动化、PLC或数字化无关而拒绝。" +
            MEETING_DETAIL_RULES +
            "仅在原文实际提到时，额外整理设备、型号、工艺或数字化机会。不得编造客户承诺、日期或技术参数。",
            transcript)
    }

    fun summarizeWithFollowup(apiKey: String, transcript: String): MeetingDraft {
        require(transcript.isNotBlank()) { "请先填写转写文本" }
        val raw = request(apiKey,
            "请忠实整理任何主题的会议，不因内容与工业自动化无关而拒绝。" +
            MEETING_DETAIL_RULES + "只输出 JSON 对象：" +
            "summary 为按上述栏目分行的详细中文纪要；" +
            "followups 从 summary 的待办与原始转写中提取可执行的下一步动作，条数由实际独立事项决定，可以为 0 条，不设固定条数。" +
            "同一交付物的重复请求合并；不同交付物、负责人或截止日期的动作分别保留。不要为凑数拆分或编造事项。" +
            "每条字段 quote,description,missingInfo,action," +
            "opportunityGoal,currentState,missingData,pilot,owner,dueDate。没有明确待办时为空数组。" +
            "客户询问资料、参数或开发能力时，可提出需人工确认的回复动作，不必已有承诺。" +
            "quote 只能是转写原文中逐字一致的短句；若只是根据纪要提出的建议，quote 留空并在 description 标明 AI 建议。" +
            "没有的字段填空字符串。不得编造型号、参数、负责人、日期或承诺。",
            transcript)
        return parseMeetingDraft(raw, transcript)
    }

    internal fun parseMeetingDraft(raw: String, transcript: String): MeetingDraft {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        require(start >= 0 && end > start) { "AI 返回格式有误，请重试" }
        val json = JSONObject(raw.substring(start, end + 1))
        val summary = json.optString("summary").trim()
        require(summary.isNotBlank()) { "AI 未返回纪要，请重试" }
        val array = json.optJSONArray("followups") ?: JSONArray().apply {
            json.optJSONObject("followup")?.let { put(it) }
        }
        val followups = (0 until array.length()).mapNotNull { index ->
            array.optJSONObject(index)?.let { parseFollowupDraft(it.toString(), transcript) }
        }.filter { it.action.isNotBlank() }
        return MeetingDraft(summary, coalesceDrafts(if (followups.isNotEmpty()) followups else summaryActionDrafts(summary)))
    }

    internal fun coalesceDrafts(drafts: List<FollowupDraft>): List<FollowupDraft> {
        // Merge exact duplicate actions only. A numeric cap or positional grouping can
        // silently combine unrelated commitments and lose their owners or dates.
        fun key(draft: FollowupDraft) = Triple(
            draft.action.trim().replace(Regex("\\s+"), ""), draft.owner.trim(), draft.dueDate.trim())
        fun join(values: List<String>) = values.filter(String::isNotBlank).distinct().joinToString("；")
        return drafts.groupBy(::key).values.map { group ->
            val supported = group.firstOrNull { it.evidenceType == "客户原句" && it.quote.isNotBlank() }
            group.first().copy(
                quote = supported?.quote.orEmpty(),
                evidenceType = supported?.evidenceType ?: if (group.any { it.evidenceType == "待核对" }) "待核对" else "AI建议",
                description = join(group.map { it.description }),
                missingInfo = join(group.map { it.missingInfo }),
                opportunityGoal = join(group.map { it.opportunityGoal }),
                currentState = join(group.map { it.currentState }),
                missingData = join(group.map { it.missingData }),
                pilot = join(group.map { it.pilot })
            )
        }
    }

    internal fun summaryActionDrafts(summary: String): List<FollowupDraft> {
        var inActions = false
        val actions = mutableListOf<String>()
        summary.lines().forEach { raw ->
            val line = raw.trim().trimStart('#', '*', ' ')
            if (line.startsWith("待办") || line.startsWith("行动项")) {
                inActions = true
                val afterColon = line.substringAfter('：', "").trim()
                if (afterColon.isNotBlank() && afterColon != "未提及") actions.add(afterColon)
            } else if (inActions && (line.startsWith("待确认") || line.startsWith("未提及") ||
                    line.startsWith("设备") || line.startsWith("主要内容"))) {
                inActions = false
            } else if (inActions && line.isNotBlank()) {
                val action = line.replace(Regex("^[-•*\\d.、)\\s]+"), "").trim()
                if (action.isNotBlank() && action != "未提及") actions.add(action)
            }
        }
        return actions.map { action ->
            FollowupDraft("", "AI 从纪要整理，需核对客户原话", "", action,
                "", "", "", "", evidenceType = "待核对")
        }
    }

    fun extractFollowups(apiKey: String, transcript: String, summary: String = ""): List<FollowupDraft> {
        val raw = request(apiKey,
            "根据已整理的纪要和转写原文提取独立、可执行的待办。数量随实际事项变化，没有就返回空数组。" +
            "重复交付物合并；不同交付物、负责人或截止日期分开。只输出 JSON 对象，字段 followups 为数组。" +
            "每条包含 quote,description,missingInfo,action,opportunityGoal,currentState," +
            "missingData,pilot,owner,dueDate。quote 必须逐字出现于转写原文；没有直接原句的建议 quote 留空。" +
            "没有明确负责人和日期则填空。" +
            "客户明确要求、我方承诺、AI 建议须在 description 中说明来源，不要编造事实。",
            "会议纪要：\n$summary\n转写原文：\n$transcript")
        val parsed = JSONObject(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1))
        val array = parsed.optJSONArray("followups") ?: JSONArray()
        return coalesceDrafts((0 until array.length()).mapNotNull { index ->
            array.optJSONObject(index)?.let { parseFollowupDraft(it.toString(), transcript) }
        }.filter { it.action.isNotBlank() })
    }

    fun extractFollowup(apiKey: String, transcript: String): FollowupDraft {
        require(transcript.isNotBlank()) { "请先完成或填写转写文本" }
        val raw = request(apiKey,
            "从客户谈话中提取最值得跟进的一条痛点和待办草稿。只依据原文，未提及的字段填空字符串。" +
            "不要把推测当作事实，不要编造型号、价格、日期或承诺。" +
            "仅在确有工业数字化目标时填写数字化机会。只输出一个 JSON 对象，字段为" +
            "quote,description,missingInfo,action,opportunityGoal,currentState,missingData,pilot。" +
            "quote 必须是原文中的短句；action 是下一步可执行动作，不是未经核实的解决方案。",
            transcript)
        return parseFollowupDraft(raw, transcript)
    }

    fun analyzeManual(apiKey: String, question: String, hits: List<ManualHit>): ManualAnalysis {
        require(question.isNotBlank()) { "请填写问题" }
        require(hits.isNotEmpty()) { "请先选择资料片段" }
        val source = hits.take(8).mapIndexed { index, hit ->
            "[${index + 1}] ${hit.manualName}，版本 ${hit.version.ifBlank { "未填" }}，第 ${hit.page} 页：${hit.excerpt.take(1500)}"
        }.joinToString("\n")
        val raw = request(apiKey,
            "你是工业资料整理助手。只依据提供的资料片段回答，不要编造参数或选型结论。" +
            "只输出 JSON 对象，字段 conclusion、evidence、questions，值均为简洁中文字符串。" +
            "evidence 中每条依据必须引用 [编号]、文件名和页码；" +
            "片段不足时明确说明，并建议查完整原文。",
            "问题：$question\n资料片段：\n$source")
        return parseManualAnalysis(raw)
    }

    internal fun parseManualAnalysis(raw: String): ManualAnalysis {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        require(start >= 0 && end > start) { "AI 返回格式有误，请重试" }
        val json = JSONObject(raw.substring(start, end + 1))
        val conclusion = json.optString("conclusion").trim()
        require(conclusion.isNotBlank()) { "AI 未返回资料结论，请重试" }
        return ManualAnalysis(conclusion, json.optString("evidence").trim(),
            json.optString("questions").trim())
    }

    internal fun parseFollowupDraft(raw: String, transcript: String): FollowupDraft {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        require(start >= 0 && end > start) { "AI 未返回可编辑的跟进草稿，请手动填写" }
        val json = JSONObject(raw.substring(start, end + 1))
        fun field(key: String) = if (json.isNull(key)) "" else json.optString(key).trim()
        val quote = field("quote")
        val supportedQuote = quote.isNotBlank() && transcript.contains(quote)
        return FollowupDraft(
            if (supportedQuote) quote else "",
            field("description"), field("missingInfo"), field("action"),
            field("opportunityGoal"), field("currentState"),
            field("missingData"), field("pilot"), field("owner"), field("dueDate"),
            when { supportedQuote -> "客户原句"; quote.isNotBlank() -> "待核对"; else -> "AI建议" })
    }

    private fun request(apiKey: String, system: String, transcript: String): String {
        require(apiKey.isNotBlank()) { "请填写百炼 API Key" }
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", system))
            .put(JSONObject().put("role", "user").put("content", transcript.take(24000)))
        val body = JSONObject()
            .put("model", "qwen-plus")
            .put("messages", messages)
            .put("stream", false)
        val connection = URL("https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions")
            .openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.connectTimeout = 15000
        connection.readTimeout = 60000
        connection.doOutput = true
        connection.setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
        connection.setRequestProperty("Content-Type", "application/json")
        try {
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            if (connection.responseCode !in 200..299) {
                throw IllegalStateException("百炼请求失败（HTTP ${connection.responseCode}）")
            }
            val response = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            return JSONObject(response).getJSONArray("choices")
                .getJSONObject(0).getJSONObject("message").getString("content")
        } finally {
            connection.disconnect()
        }
    }
}
