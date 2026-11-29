package com.customerrecorder

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class FollowupDraft(
    val quote: String, val description: String, val missingInfo: String,
    val action: String, val opportunityGoal: String, val currentState: String,
    val missingData: String, val pilot: String
)

/** Sends only user-approved transcript text to Bailian after an explicit tap. */
internal object BailianClient {
    fun summarize(apiKey: String, transcript: String): String {
        require(apiKey.isNotBlank()) { "请填写百炼 API Key" }
        require(transcript.isNotBlank()) { "请先填写转写文本" }
        return request(apiKey,
            "你是会议记录整理助手。对任何主题的录音转写都要忠实整理，不能因为内容与工业自动化、PLC或数字化无关而拒绝。" +
            "请用简洁中文输出：主要内容、已确认事项、待办、待确认问题。没有的项目写‘未提及’。" +
            "仅在原文实际提到时，额外整理设备、型号、工艺或数字化机会。不得编造客户承诺、日期或技术参数。",
            transcript)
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

    internal fun parseFollowupDraft(raw: String, transcript: String): FollowupDraft {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        require(start >= 0 && end > start) { "AI 未返回可编辑的跟进草稿，请手动填写" }
        val json = JSONObject(raw.substring(start, end + 1))
        fun field(key: String) = if (json.isNull(key)) "" else json.optString(key).trim()
        val quote = field("quote")
        return FollowupDraft(
            if (quote.isNotBlank() && transcript.contains(quote)) quote else "",
            field("description"), field("missingInfo"), field("action"),
            field("opportunityGoal"), field("currentState"),
            field("missingData"), field("pilot"))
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
