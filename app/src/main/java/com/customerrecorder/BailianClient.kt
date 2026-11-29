package com.customerrecorder

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.io.File
import java.net.URLEncoder
import java.util.UUID

/** One request at a time. The API key is supplied by the caller and is never stored. */
internal object BailianClient {
    fun transcribe(apiKey: String, audio: File): String {
        require(apiKey.isNotBlank()) { "请填写百炼 API Key" }
        require(audio.isFile && audio.length() > 0) { "录音文件不可用" }
        val model = "paraformer-v2"
        val policyConnection = URL(
            "https://dashscope.aliyuncs.com/api/v1/uploads?action=getPolicy&model=$model"
        ).openConnection() as HttpURLConnection
        policyConnection.connectTimeout = 15000
        policyConnection.readTimeout = 30000
        policyConnection.setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
        val policy = try {
            checkResponse(policyConnection).getJSONObject("data")
        } finally {
            policyConnection.disconnect()
        }
        val maxBytes = policy.optLong("max_file_size_mb", 100L) * 1024L * 1024L
        require(audio.length() <= maxBytes) { "录音超过百炼临时上传大小限制" }
        val uploadUrl = URL(policy.getString("upload_host"))
        require(uploadUrl.protocol == "https" && uploadUrl.host.endsWith(".aliyuncs.com")) {
            "上传地址不可信"
        }
        val objectKey = policy.getString("upload_dir") + "/" + UUID.randomUUID() + ".m4a"
        val boundary = "CustomerRecorder" + UUID.randomUUID().toString().replace("-", "")
        val upload = uploadUrl.openConnection() as HttpURLConnection
        upload.requestMethod = "POST"
        upload.connectTimeout = 15000
        upload.readTimeout = 120000
        upload.doOutput = true
        upload.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        try {
            upload.outputStream.use { out ->
                fun field(name: String, value: String) {
                    out.write("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n"
                        .toByteArray(Charsets.UTF_8))
                }
                field("OSSAccessKeyId", policy.getString("oss_access_key_id"))
                field("Signature", policy.getString("signature"))
                field("policy", policy.getString("policy"))
                field("x-oss-object-acl", policy.getString("x_oss_object_acl"))
                field("x-oss-forbid-overwrite", policy.getString("x_oss_forbid_overwrite"))
                field("key", objectKey)
                field("success_action_status", "200")
                out.write("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"recording.m4a\"\r\nContent-Type: audio/mp4\r\n\r\n"
                    .toByteArray(Charsets.UTF_8))
                audio.inputStream().use { it.copyTo(out) }
                out.write("\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8))
            }
            if (upload.responseCode != 200) {
                throw IllegalStateException("录音上传失败（HTTP ${upload.responseCode}）")
            }
        } finally {
            upload.disconnect()
        }
        val body = JSONObject().put("model", model)
            .put("input", JSONObject().put("file_urls", JSONArray().put("oss://$objectKey")))
        val submission = URL("https://dashscope.aliyuncs.com/api/v1/services/audio/asr/transcription")
            .openConnection() as HttpURLConnection
        submission.requestMethod = "POST"
        submission.connectTimeout = 15000
        submission.readTimeout = 30000
        submission.doOutput = true
        submission.setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
        submission.setRequestProperty("Content-Type", "application/json")
        submission.setRequestProperty("X-DashScope-Async", "enable")
        submission.setRequestProperty("X-DashScope-OssResourceResolve", "enable")
        val taskId = try {
            submission.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            checkResponse(submission).getJSONObject("output").getString("task_id")
        } finally {
            submission.disconnect()
        }
        repeat(60) {
            Thread.sleep(5000)
            val taskUrl = URL("https://dashscope.aliyuncs.com/api/v1/tasks/" +
                URLEncoder.encode(taskId, "UTF-8"))
            val task = taskUrl.openConnection() as HttpURLConnection
            task.connectTimeout = 15000
            task.readTimeout = 30000
            task.setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
            val output = try { checkResponse(task).getJSONObject("output") } finally { task.disconnect() }
            when (output.getString("task_status")) {
                "SUCCEEDED" -> {
                    val results = output.getJSONArray("results")
                    val resultUrl = URL(results.getJSONObject(0).getString("transcription_url"))
                    require(resultUrl.protocol == "https" && resultUrl.host.endsWith(".aliyuncs.com")) {
                        "识别结果地址不可信"
                    }
                    val result = resultUrl.openConnection() as HttpURLConnection
                    result.connectTimeout = 15000
                    result.readTimeout = 30000
                    try {
                        val document = checkResponse(result)
                        val transcripts = document.getJSONArray("transcripts")
                        return (0 until transcripts.length()).joinToString("\n") {
                            transcripts.getJSONObject(it).getString("text")
                        }
                    } finally { result.disconnect() }
                }
                "FAILED", "CANCELED" -> throw IllegalStateException("语音识别任务失败")
            }
        }
        throw IllegalStateException("语音识别仍在处理，请稍后重试")
    }

    private fun checkResponse(connection: HttpURLConnection): JSONObject {
        if (connection.responseCode !in 200..299) {
            throw IllegalStateException("百炼请求失败（HTTP ${connection.responseCode}）")
        }
        return JSONObject(connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
    }

    fun summarize(apiKey: String, transcript: String): String {
        require(apiKey.isNotBlank()) { "请填写百炼 API Key" }
        require(transcript.isNotBlank()) { "请先填写转写文本" }
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content",
                "你是会议记录整理助手。对任何主题的录音转写都要忠实整理，不能因为内容与工业自动化、PLC或数字化无关而拒绝。" +
                "请用简洁中文输出：主要内容、已确认事项、待办、待确认问题。没有的项目写‘未提及’。" +
                "仅在原文实际提到时，额外整理设备、型号、工艺或数字化机会。不得编造客户承诺、日期或技术参数。"))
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
