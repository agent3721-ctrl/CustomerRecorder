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
    customerDatabase: CustomerDatabase, customerId: Long?, bailianKey: String) {
    var kind by remember { mutableStateOf("选型手册") }
    var version by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var searchKind by remember { mutableStateOf<String?>(null) }
    var hits by remember { mutableStateOf<List<ManualHit>>(emptyList()) }
    var selectedHits by remember { mutableStateOf<Set<Pair<Long, Int>>>(emptySet()) }
    var analysis by remember { mutableStateOf<ManualAnalysis?>(null) }
    var analysisSources by remember { mutableStateOf<List<ManualHit>>(emptyList()) }
    var refresh by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var openHit by remember { mutableStateOf<ManualHit?>(null) }
    var deleting by remember { mutableStateOf<Manual?>(null) }
    var selectedIssueId by remember(customerId) { mutableStateOf<Long?>(null) }
    val saveReport = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) {
            val report = analysis
            runCatching {
                require(report != null) { "请先生成分析" }
                val content = buildString {
                    appendLine("资料分析报告")
                    appendLine("问题：$query")
                    appendLine()
                    appendLine("资料结论")
                    appendLine(report.conclusion)
                    appendLine()
                    appendLine("依据")
                    appendLine(report.evidence)
                    appendLine()
                    appendLine("待核实参数")
                    appendLine(report.questions)
                    appendLine()
                    appendLine("引用资料")
                    analysisSources.forEachIndexed { index, hit ->
                        appendLine("[${index + 1}] ${hit.manualName} · ${hit.version} · 第 ${hit.page} 页")
                    }
                    appendLine("请核对手册原文后再用于选型或对外回复。")
                }
                activity.contentResolver.openOutputStream(uri)?.use {
                    it.write(content.toByteArray(Charsets.UTF_8))
                } ?: error("无法写入报告")
            }.onSuccess { message = "资料报告已保存" }
                .onFailure { message = it.message ?: "保存失败" }
        }
    }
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
    Text("资料类别", style = MaterialTheme.typography.bodySmall)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        FilterChip(selected = searchKind == null, onClick = { searchKind = null },
            label = { Text("全部") })
        database.listManuals().map { it.kind }.filter { it.isNotBlank() }.distinct().forEach { category ->
            Spacer(Modifier.width(8.dp))
            FilterChip(selected = searchKind == category,
                onClick = { searchKind = category }, label = { Text(category) })
        }
    }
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
        val category = searchKind
        Thread {
            val result = runCatching { database.search(term, category) }
            activity.runOnUiThread {
                result.onSuccess {
                    hits = it
                    selectedHits = it.take(5).map { hit -> hit.documentId to hit.page }.toSet()
                    analysis = null
                    analysisSources = emptyList()
                    message = if (it.isEmpty()) "没有找到匹配章节；请检查型号和资料版本" else null
                }.onFailure { message = it.message ?: "检索失败" }
                busy = false
            }
        }.start()
    }, modifier = Modifier.fillMaxWidth()) { Text("搜索本机资料") }
    if (hits.isNotEmpty()) {
        Spacer(Modifier.height(12.dp))
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer)) {
            Column(Modifier.padding(16.dp)) {
                Text("资料检索卡", style = MaterialTheme.typography.titleLarge)
                Text("问题：$query")
                Text("找到 ${hits.size} 个相关页；已选 ${selectedHits.size} 页。先核对手册版本和原文。")
                Text("以下是关键词命中结果，不代表已经完成选型或故障诊断。",
                    style = MaterialTheme.typography.bodySmall)
            }
        }
        Spacer(Modifier.height(12.dp))
        Button(enabled = !busy && bailianKey.isNotBlank() && selectedHits.isNotEmpty(),
            modifier = Modifier.fillMaxWidth(), onClick = {
                val chosen = hits.filter { (it.documentId to it.page) in selectedHits }.take(8)
                    .map { it.copy(excerpt = database.pageText(it.documentId, it.page).take(1500)) }
                busy = true
                message = "将所选 ${chosen.size} 页的命中文字片段和问题发送到百炼分析；不上传 PDF 文件"
                Thread {
                    val result = runCatching { BailianClient.analyzeManual(bailianKey, query, chosen) }
                    activity.runOnUiThread {
                        result.onSuccess {
                            analysis = it
                            analysisSources = chosen
                            message = "资料分析已生成，请按页码核对原文"
                        }
                            .onFailure { message = it.message ?: "分析失败" }
                        busy = false
                    }
                }.start()
            }) { Text("分析所选资料（发送文字到百炼）") }
        if (bailianKey.isBlank()) Text("要使用 AI 分析，请先在「纪要」页保存百炼 API Key。")
        analysis?.let { report -> Card(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text("资料分析", style = MaterialTheme.typography.titleLarge)
                Text("资料结论", style = MaterialTheme.typography.titleMedium)
                Text(report.conclusion)
                Text("依据", style = MaterialTheme.typography.titleMedium)
                Text(report.evidence.ifBlank { "所选片段没有足够依据" })
                Text("待核实参数", style = MaterialTheme.typography.titleMedium)
                Text(report.questions.ifBlank { "暂无" })
                Text("请点下方对应资料页核对参数与上下文。",
                    style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { saveReport.launch("资料分析报告.txt") }) {
                    Text("保存为文本报告")
                }
            }
        } }
    }
    hits.forEach { hit ->
        Card(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Column(Modifier.padding(14.dp)) {
                val hitKey = hit.documentId to hit.page
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(checked = hitKey in selectedHits,
                        onCheckedChange = { checked ->
                            selectedHits = if (checked) selectedHits + hitKey else selectedHits - hitKey
                        })
                    Text("用于资料分析")
                }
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
