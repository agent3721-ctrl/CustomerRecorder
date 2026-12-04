package com.customerrecorder

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.security.MessageDigest
import java.security.DigestInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** User initiated, local ZIP backup. Never sends customer content over the network. */
object BackupManager {
    fun export(context: Context, uri: Uri): Triple<Int, Int, Int> {
        val data = CustomerDatabase(context).exportJson()
        val recordings = File(context.filesDir, "recordings")
            .listFiles { file -> file.isFile && file.extension == "m4a" }.orEmpty().sortedBy { it.name }
        val names = recordings.map { it.name }.toSet()
        var missingLinks = 0
        val meetings = data.getJSONArray("meetings")
        for (i in 0 until meetings.length()) {
            val item = meetings.getJSONObject(i)
            if (!item.isNull("audio") && item.getString("audio") !in names) {
                item.put("audio", JSONObject.NULL)
                missingLinks++
            }
        }
        val issues = data.getJSONArray("issues")
        for (i in 0 until issues.length()) {
            val item = issues.getJSONObject(i)
            if (!item.isNull("source_audio") && item.getString("source_audio") !in names) {
                item.put("source_audio", JSONObject.NULL)
                missingLinks++
            }
        }
        val stream = context.contentResolver.openOutputStream(uri, "wt") ?: error("无法写入备份文件")
        ZipOutputStream(stream.buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("data.json"))
            zip.write(data.toString().toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            recordings.forEach { file ->
                zip.putNextEntry(ZipEntry("recordings/${file.name}"))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        return Triple(data.getJSONArray("customers").length(), recordings.size, missingLinks)
    }

    /** Validates the entire archive before merging. Existing records are untouched. */
    fun import(context: Context, uri: Uri): Triple<Int, Int, Int> {
        val staging = File(context.cacheDir, "backup-${UUID.randomUUID()}")
        check(staging.mkdirs()) { "无法准备恢复目录" }
        try {
            val files = mutableMapOf<String, File>()
            val seen = mutableSetOf<String>()
            var json: JSONObject? = null
            var total = 0L
            var count = 0
            val digest = MessageDigest.getInstance("SHA-256")
            val stream = context.contentResolver.openInputStream(uri) ?: error("无法读取备份文件")
            ZipInputStream(DigestInputStream(stream.buffered(), digest)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory) continue
                    count++
                    require(count <= 10_000) { "备份文件过多" }
                    val name = entry.name
                    val recordingName = name.removePrefix("recordings/")
                    require(name == "data.json" ||
                        (name.startsWith("recordings/") && recordingName.endsWith(".m4a") &&
                            recordingName.length in 5..100 && recordingName != "..m4a" &&
                            '/' !in recordingName && '\\' !in recordingName &&
                            recordingName.none { it.isISOControl() })) {
                        "备份包含无效文件名" }
                    require(seen.add(name)) { "备份包含重复文件" }
                    val output = File(staging, if (name == "data.json") "data.json" else name.substringAfter('/'))
                    output.outputStream().use { destination ->
                        val buffer = ByteArray(8192)
                        while (true) {
                            val read = zip.read(buffer)
                            if (read < 0) break
                            total += read
                            require(total <= 4L * 1024 * 1024 * 1024) { "备份文件过大" }
                            destination.write(buffer, 0, read)
                        }
                    }
                    if (name == "data.json") {
                        require(output.length() <= 20L * 1024 * 1024) { "备份索引过大" }
                        json = JSONObject(output.readText())
                    } else files[name.substringAfter('/')] = output
                    zip.closeEntry()
                }
            }
            val data = json ?: error("备份缺少数据索引")
            val backupId = digest.digest().joinToString("") { "%02x".format(it) }
            val imports = context.getSharedPreferences("restored_backups", Context.MODE_PRIVATE)
            if (imports.getBoolean(backupId, false)) return Triple(0, 0, 0)
            require(data.getInt("version") in 1..5) { "不支持此备份版本" }
            val meetings = data.getJSONArray("meetings")
            for (i in 0 until meetings.length()) {
                val item = meetings.getJSONObject(i)
                if (!item.isNull("audio")) require(item.getString("audio") in files) {
                    "备份缺少录音：${item.getString("audio")}" }
            }
            if (data.getInt("version") >= 2) {
                val issues = data.getJSONArray("issues")
                for (i in 0 until issues.length()) {
                    val item = issues.getJSONObject(i)
                    if (!item.isNull("source_audio")) require(item.getString("source_audio") in files) {
                        "备份缺少痛点关联录音：${item.getString("source_audio")}" }
                }
            }
            val targetDir = File(context.filesDir, "recordings")
            check(targetDir.isDirectory || targetDir.mkdirs()) { "无法创建录音目录" }
            val importedPaths = mutableMapOf<String, String>()
            val createdPaths = mutableListOf<File>()
            try {
                files.forEach { (name, source) ->
                    var clean = name
                    val oldPrefix = Regex("^restored_[0-9a-fA-F-]{36}_")
                    while (oldPrefix.containsMatchIn(clean)) clean = clean.replaceFirst(oldPrefix, "")
                    val stem = clean.removeSuffix(".m4a")
                    var target = File(targetDir, clean)
                    var suffix = 2
                    while (target.exists()) {
                        if (target.length() == source.length() && sameFile(target, source)) break
                        target = File(targetDir, "$stem ($suffix).m4a")
                        suffix++
                    }
                    if (!target.exists()) { source.copyTo(target); createdPaths.add(target) }
                    importedPaths[name] = target.absolutePath
                }
                val (customerCount, meetingCount) = CustomerDatabase(context).importJson(data, importedPaths)
                imports.edit().putBoolean(backupId, true).apply()
                return Triple(customerCount, meetingCount, files.size)
            } catch (error: Exception) {
                createdPaths.forEach { it.delete() }
                throw error
            }
        } finally { staging.deleteRecursively() }
    }

    private fun sameFile(first: File, second: File): Boolean {
        first.inputStream().buffered().use { a -> second.inputStream().buffered().use { b ->
            val left = ByteArray(8192)
            val right = ByteArray(8192)
            while (true) {
                val count = a.read(left)
                if (count != b.read(right)) return false
                if (count < 0) return true
                for (index in 0 until count) if (left[index] != right[index]) return false
            }
        } }
    }
}
