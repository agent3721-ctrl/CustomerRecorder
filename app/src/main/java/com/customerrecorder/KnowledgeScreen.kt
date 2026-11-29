package com.customerrecorder

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun KnowledgeScreen(activity: Activity, database: KnowledgeDatabase,
    customerDatabase: CustomerDatabase, customerId: Long?) {
    var kind by remember { mutableStateOf("选型手册") }
    var version by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<ManualHit>>(emptyList()) }
    var refresh by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var openHit by remember { mutableStateOf<ManualHit?>(null) }
    var deleting by remember { mutableStateOf<Manual?>(null) }
    var selectedIssueId by remember(customerId) { mutableStateOf<Long?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = true
            message = "正在提取文字，请稍候"
            Thread {
                val result = runCatching { database.importManual(uri, kind, version) }
                activity.runOnUiThread {
                    message = result.fold({ "已导入 ${it.name}，共 ${it.pageCount} 页" },
                        { it.message ?: "导入失败" })
                    if (result.isSuccess) refresh++
                    busy = false
                }
            }.start()
        }
    }
    openHit?.let { hit ->
        AlertDialog(onDismissRequest = { openHit = null },
            title = { Text("${hit.manualName} · 第 ${hit.page} 页") },
            text = { Text(database.pageText(hit.documentId, hit.page).take(12000),
                modifier = Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = { openHit = null }) { Text("关闭") } })
    }
    deleting?.let { manual ->
        AlertDialog(onDismissRequest = { deleting = null },
            title = { Text("删除资料？") },
            text = { Text("将删除 ${manual.name} 的本机副本和检索索引。") },
            confirmButton = { TextButton(onClick = {
                runCatching { database.delete(manual) }
                    .onSuccess { refresh++; hits = emptyList(); deleting = null; message = "资料已删除" }
                    .onFailure { message = it.message ?: "删除失败" }
            }) { Text("删除") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } })
    }

    Text("个人资料库", style = MaterialTheme.typography.headlineSmall)
    Text("手册只保存在本机；检索结果提供文件名、版本和页码。",
        style = MaterialTheme.typography.bodySmall)
    Spacer(Modifier.height(14.dp))
    OutlinedTextField(kind, { kind = it }, label = { Text("资料类别") },
        modifier = Modifier.fillMaxWidth(), singleLine = true)
    OutlinedTextField(version, { version = it }, label = { Text("手册版本 / 日期") },
        modifier = Modifier.fillMaxWidth(), singleLine = true)
    Button(enabled = !busy, onClick = {
        pick.launch(arrayOf("application/pdf", "text/plain", "application/octet-stream"))
    }, modifier = Modifier.fillMaxWidth()) { Text("导入 PDF 或 TXT") }
    Text("扫描图片版 PDF 暂无法提取；导入文件不超过 30 MB。",
        style = MaterialTheme.typography.bodySmall)
    message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }

    Spacer(Modifier.height(20.dp))
    Text("查找手册", style = MaterialTheme.typography.titleLarge)
    val issues = remember(customerId) {
        if (customerId == null) emptyList() else customerDatabase.listIssues(customerId)
    }
    if (issues.isNotEmpty()) {
        Text("可选：把检索结果引用到当前客户的痛点", style = MaterialTheme.typography.bodySmall)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            issues.forEach { issue ->
                FilterChip(selected = selectedIssueId == issue.id,
                    onClick = { selectedIssueId = issue.id },
                    label = { Text(issue.description.take(20)) })
                Spacer(Modifier.width(8.dp))
            }
        }
    }
    OutlinedTextField(query, { query = it }, label = { Text("型号、参数或关键词") },
        modifier = Modifier.fillMaxWidth(), singleLine = true)
    OutlinedButton(enabled = !busy, onClick = {
        busy = true
        message = "正在检索本机资料"
        val term = query
        Thread {
            val result = runCatching { database.search(term) }
            activity.runOnUiThread {
                result.onSuccess {
                    hits = it
                    message = if (it.isEmpty()) "没有找到匹配章节；请检查型号和资料版本" else null
                }.onFailure { message = it.message ?: "检索失败" }
                busy = false
            }
        }.start()
    }, modifier = Modifier.fillMaxWidth()) { Text("搜索本机资料") }
    hits.forEach { hit ->
        Card(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Column(Modifier.padding(14.dp)) {
                Text("${hit.manualName} · 第 ${hit.page} 页",
                    style = MaterialTheme.typography.titleMedium)
                if (hit.version.isNotBlank()) Text("版本：${hit.version}")
                Text(hit.excerpt)
                TextButton(onClick = { openHit = hit }) { Text("查看该页文字") }
                if (selectedIssueId != null) TextButton(onClick = {
                    runCatching { customerDatabase.addCitation(selectedIssueId!!, hit) }
                        .onSuccess { message = "已引用到客户痛点" }
                        .onFailure { message = it.message ?: "引用失败" }
                }) { Text("引用到选中痛点") }
            }
        }
    }
    Spacer(Modifier.height(20.dp))
    Text("已导入资料", style = MaterialTheme.typography.titleLarge)
    val manuals = remember(refresh) { database.listManuals() }
    manuals.forEach { manual ->
        Card(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Column(Modifier.padding(14.dp)) {
                Text(manual.name, style = MaterialTheme.typography.titleMedium)
                Text("${manual.kind} · ${manual.version.ifBlank { "版本未填" }} · ${manual.pageCount} 页")
                TextButton(onClick = { deleting = manual }) { Text("删除资料") }
            }
        }
    }
}
