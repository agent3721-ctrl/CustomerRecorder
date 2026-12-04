package com.customerrecorder

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import java.time.LocalDate

/** Customer facts are saved only after the user reviews and confirms these fields. */
private data class DraftEditor(val selected: Boolean, val quote: String,
    val description: String, val missingInfo: String, val action: String,
    val owner: String, val dueDate: String, val evidenceType: String)

@Composable
private fun DueDatePicker(value: String, onChange: (String) -> Unit) {
    val context = LocalContext.current
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text(if (value.isBlank()) "截止日期：未设置" else "截止日期：$value",
            modifier = Modifier.weight(1f))
        TextButton(onClick = {
            val initial = runCatching { LocalDate.parse(value) }.getOrDefault(LocalDate.now())
            android.app.DatePickerDialog(context, { _, year, month, day ->
                onChange(LocalDate.of(year, month + 1, day).toString())
            }, initial.year, initial.monthValue - 1, initial.dayOfMonth).show()
        }) { Text("选择日期") }
        if (value.isNotBlank()) TextButton(onClick = { onChange("") }) { Text("清除") }
    }
}

@Composable
fun FollowupScreen(database: CustomerDatabase, customers: List<Customer>,
    initialCustomerId: Long?, drafts: List<FollowupDraft>, sourceAudio: String?,
    onTasksSaved: (String, String, String, String) -> Unit,
    onOpportunitySaved: () -> Unit,
    onCustomerSelected: (Long) -> Unit) {
    var customerId by remember(initialCustomerId) { mutableStateOf(initialCustomerId) }
    var companySearch by remember { mutableStateOf("") }
    var quote by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var missingInfo by remember { mutableStateOf("") }
    var action by remember { mutableStateOf("") }
    var owner by remember { mutableStateOf("我") }
    var dueDate by remember { mutableStateOf("") }
    val opportunityDraft = drafts.firstOrNull {
        listOf(it.opportunityGoal, it.currentState, it.missingData, it.pilot)
            .any(String::isNotBlank)
    }
    var goal by remember(drafts) { mutableStateOf(opportunityDraft?.opportunityGoal.orEmpty()) }
    var currentState by remember(drafts) { mutableStateOf(opportunityDraft?.currentState.orEmpty()) }
    var missingData by remember(drafts) { mutableStateOf(opportunityDraft?.missingData.orEmpty()) }
    var pilot by remember(drafts) { mutableStateOf(opportunityDraft?.pilot.orEmpty()) }
    val taskDrafts = drafts.filter { it.action.isNotBlank() }
    val taskKey = taskDrafts.map {
        listOf(it.quote, it.description, it.missingInfo, it.action, it.owner, it.dueDate, it.evidenceType)
    }
    var editors by remember(taskKey) { mutableStateOf(taskDrafts.map {
        DraftEditor(true, it.quote, it.description, it.missingInfo,
            it.action, it.owner.ifBlank { "我" }, it.dueDate, it.evidenceType)
    }) }
    var message by remember { mutableStateOf<String?>(null) }
    var showManualFollowup by remember { mutableStateOf(false) }
    var showOpportunity by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var finishingTask by remember { mutableStateOf<FollowupTask?>(null) }
    var taskResult by remember { mutableStateOf("") }
    val context = LocalContext.current

    finishingTask?.let { task ->
        AlertDialog(onDismissRequest = { finishingTask = null },
            title = { Text("完成待办") },
            text = { OutlinedTextField(value = taskResult, onValueChange = { taskResult = it },
                label = { Text("实际处理结果") }, minLines = 2) },
            confirmButton = { TextButton(onClick = {
                runCatching { database.completeTask(task.id, taskResult) }
                    .onSuccess { refresh++; finishingTask = null; taskResult = ""; message = "处理结果已保存" }
                    .onFailure { message = it.message ?: "保存失败" }
            }) { Text("保存结果") } },
            dismissButton = { TextButton(onClick = { finishingTask = null }) { Text("取消") } })
    }

    Text("客户跟进", style = MaterialTheme.typography.headlineSmall)
    Text("客户原话、待办和数字化机会由你确认后保存",
        style = MaterialTheme.typography.bodySmall)
    OutlinedTextField(companySearch, { companySearch = it },
        label = { Text("搜索公司") }, modifier = Modifier.fillMaxWidth())
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        customers.filter { companySearch.isBlank() || it.company.contains(companySearch, true) }
            .forEach { customer ->
            FilterChip(selected = customerId == customer.id,
                onClick = {
                    customerId = customer.id
                    onCustomerSelected(customer.id)
                    message = null
                },
                label = { Text(customer.company) })
            Spacer(Modifier.width(8.dp))
        }
    }
    if (customerId == null) {
        Text(if (editors.isNotEmpty())
            "已保留 ${editors.size} 条待办草稿。请先在上方选择公司，草稿不会被清除。"
            else "请先在「客户」页建立或选择公司")
        return
    }
    val chosenId = customerId ?: return
    val issues = remember(chosenId, refresh) { database.listIssues(chosenId) }
    val tasks = remember(chosenId, refresh) { database.listTasks(chosenId) }
    val opportunities = remember(chosenId, refresh) { database.listOpportunities(chosenId) }

    if (editors.isNotEmpty()) {
        Spacer(Modifier.height(14.dp))
        Text("本次待办建议 · ${editors.size} 条", style = MaterialTheme.typography.titleLarge)
        Text("按实际行动生成，逐条核对来源和动作，勾选后一次保存。未提及的日期保持空白。",
            style = MaterialTheme.typography.bodySmall)
        editors.forEachIndexed { index, item ->
            Card(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Column(Modifier.padding(14.dp)) {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Checkbox(item.selected, { checked ->
                            editors = editors.toMutableList().also { it[index] = item.copy(selected = checked) }
                        })
                        Text("待办 ${index + 1} · ${if (item.selected) "将保存" else "不保存"}")
                    }
                    fun update(value: DraftEditor) {
                        editors = editors.toMutableList().also { it[index] = value }
                    }
                    if (item.selected && ((item.evidenceType == "客户原句" && item.quote.isBlank()) || item.description.isBlank() ||
                            item.action.isBlank() || item.owner.isBlank())) {
                        Text("请补齐带 * 的字段后保存", color = MaterialTheme.colorScheme.error)
                    }
                    Text("依据来源：${item.evidenceType}", style = MaterialTheme.typography.labelLarge)
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                        listOf("客户原句", "AI建议", "待核对").forEach { type ->
                            FilterChip(selected = item.evidenceType == type,
                                onClick = { update(item.copy(evidenceType = type)) },
                                label = { Text(type) })
                            Spacer(Modifier.width(8.dp))
                        }
                    }
                    OutlinedTextField(item.quote, { changed ->
                        update(item.copy(quote = changed,
                            evidenceType = if (changed == item.quote) item.evidenceType else "待核对"))
                    }, label = { Text(if (item.evidenceType == "客户原句") "转写原句 *" else "转写原句（可留空）") },
                        modifier = Modifier.fillMaxWidth())
                    if (item.evidenceType == "AI建议") Text("这是建议动作，未找到逐字对应的客户原句。",
                        style = MaterialTheme.typography.bodySmall)
                    if (item.evidenceType == "待核对") Text("原句或来源尚未核实；保存后仍会标注待核对。",
                        style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(item.description, { update(item.copy(description = it)) },
                        label = { Text("观察到的痛点 / 来源 *") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(item.missingInfo, { update(item.copy(missingInfo = it)) },
                        label = { Text("还需核实") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(item.action, { update(item.copy(action = it)) },
                        label = { Text("下一步动作 *") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(item.owner, { update(item.copy(owner = it)) },
                        label = { Text("负责人 *") }, modifier = Modifier.fillMaxWidth())
                    DueDatePicker(item.dueDate) { update(item.copy(dueDate = it)) }
                }
            }
        }
        Button(onClick = {
            val chosen = editors.filter { it.selected }.map {
                ReviewedTask(it.quote, it.description, it.missingInfo, it.action, it.owner, it.dueDate,
                    it.evidenceType)
            }
            runCatching { database.saveReviewedTasks(chosenId, sourceAudio, chosen) }
                .onSuccess { count ->
                    onTasksSaved(goal, currentState, missingData, pilot)
                    refresh++; message = "$count 条待办已保存到当前公司；数字化机会草稿仍保留"
                    android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
                }.onFailure {
                    message = it.message ?: "保存失败"
                    android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_LONG).show()
                }
        }, modifier = Modifier.fillMaxWidth()) { Text("确认并保存选中待办") }
        message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
    }

    Card(Modifier.fillMaxWidth().padding(top = 12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.padding(16.dp)) {
            Text("拜访前速览", style = MaterialTheme.typography.titleMedium)
            Text("未完成待办 ${tasks.count { it.status != "已完成" }} 项 · 未解决痛点 ${issues.count { it.status != "已解决" }} 项")
            tasks.firstOrNull { it.status != "已完成" }?.let {
                Text("下一步：${it.action}")
            }
        }
    }

    Spacer(Modifier.height(16.dp))
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
    TextButton(onClick = { showManualFollowup = !showManualFollowup },
        modifier = Modifier.fillMaxWidth()) {
        Text(if (showManualFollowup) "新增痛点与待办  ·  收起" else "新增痛点与待办  ·  展开")
    }
    if (showManualFollowup) {
    OutlinedTextField(quote, { quote = it }, label = { Text("客户原话 *") },
        modifier = Modifier.fillMaxWidth(), minLines = 2)
    OutlinedTextField(description, { description = it }, label = { Text("观察到的痛点 *") },
        modifier = Modifier.fillMaxWidth(), minLines = 2)
    OutlinedTextField(missingInfo, { missingInfo = it }, label = { Text("还需核实") },
        modifier = Modifier.fillMaxWidth())
    OutlinedTextField(action, { action = it }, label = { Text("下一步具体动作 *") },
        modifier = Modifier.fillMaxWidth())
    Row {
        OutlinedTextField(owner, { owner = it }, label = { Text("负责人 *") },
            modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
    }
    DueDatePicker(dueDate) { dueDate = it }
    Button(onClick = {
        runCatching {
            database.createIssueAndTask(chosenId, quote, description, missingInfo,
                sourceAudio, action, owner, dueDate)
        }.onSuccess {
            quote = ""; description = ""; missingInfo = ""; action = ""; dueDate = ""
            refresh++; message = "痛点和待办已保存"
            android.widget.Toast.makeText(context, "待办保存成功", android.widget.Toast.LENGTH_SHORT).show()
        }.onFailure { message = it.message ?: "保存失败" }
    }, modifier = Modifier.fillMaxWidth()) { Text("确认并保存痛点与待办") }
    }
        }
    }
    message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }

    Spacer(Modifier.height(12.dp))
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
    TextButton(onClick = { showOpportunity = !showOpportunity },
        modifier = Modifier.fillMaxWidth()) {
        Text(if (showOpportunity) "数字化机会（可选） · 收起" else "数字化机会（可选） · 展开")
    }
    if (showOpportunity) {
    Text("有明确改善目标时再保存，线索不等于项目承诺。",
        style = MaterialTheme.typography.bodySmall)
    OutlinedTextField(goal, { goal = it }, label = { Text("客户希望改善的指标或目标") },
        modifier = Modifier.fillMaxWidth())
    OutlinedTextField(currentState, { currentState = it }, label = { Text("现有设备与数据") },
        modifier = Modifier.fillMaxWidth())
    OutlinedTextField(missingData, { missingData = it }, label = { Text("缺少的数据") },
        modifier = Modifier.fillMaxWidth())
    OutlinedTextField(pilot, { pilot = it }, label = { Text("可行的小试点") },
        modifier = Modifier.fillMaxWidth())
    OutlinedButton(onClick = {
        runCatching { database.addOpportunity(chosenId, goal, currentState, missingData, pilot) }
            .onSuccess {
                goal = ""; currentState = ""; missingData = ""; pilot = ""
                onOpportunitySaved()
                refresh++; message = "数字化机会已保存为线索"
            }.onFailure { message = it.message ?: "保存失败" }
    }, modifier = Modifier.fillMaxWidth()) { Text("保存数字化线索") }
    }
        }
    }

    Spacer(Modifier.height(20.dp))
    Text("未完成待办", style = MaterialTheme.typography.titleLarge)
    tasks.filter { it.status != "已完成" }.forEach { task ->
        Card(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Column(Modifier.padding(14.dp)) {
                Text(task.action, style = MaterialTheme.typography.titleMedium)
                Text("负责人：${task.owner} · 截止：${task.dueDate.ifBlank { "待定" }}")
                TextButton(onClick = { finishingTask = task; taskResult = "" }) { Text("填写处理结果") }
            }
        }
    }
    Spacer(Modifier.height(16.dp))
    Text("历史痛点", style = MaterialTheme.typography.titleLarge)
    issues.forEach { issue ->
        Card(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Column(Modifier.padding(14.dp)) {
                Text(issue.description, style = MaterialTheme.typography.titleMedium)
                Text("依据来源：${issue.evidenceType}")
                if (issue.quote.isNotBlank()) Text("转写原句：${issue.quote}")
                if (issue.missingInfo.isNotBlank()) Text("待核实：${issue.missingInfo}")
                Text("状态：${issue.status}")
                database.listCitations(issue.id).forEach { citation ->
                    Text("参考：${citation.manualName} ${citation.version} 第 ${citation.page} 页")
                    Text(citation.excerpt, style = MaterialTheme.typography.bodySmall)
                }
                if (issue.status != "已解决") TextButton(onClick = {
                    database.setIssueStatus(issue.id, "已解决"); refresh++
                }) { Text("标记已解决") }
            }
        }
    }
    if (tasks.any { it.status == "已完成" }) {
        Spacer(Modifier.height(16.dp))
        Text("已完成待办", style = MaterialTheme.typography.titleLarge)
        tasks.filter { it.status == "已完成" }.forEach { task ->
            Text("${task.action} · ${task.result}", modifier = Modifier.padding(vertical = 5.dp))
        }
    }
    Spacer(Modifier.height(16.dp))
    Text("数字化线索", style = MaterialTheme.typography.titleLarge)
    opportunities.forEach { item ->
        Card(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Column(Modifier.padding(14.dp)) {
                Text(item.goal, style = MaterialTheme.typography.titleMedium)
                if (item.currentState.isNotBlank()) Text("现状：${item.currentState}")
                if (item.missingData.isNotBlank()) Text("缺少数据：${item.missingData}")
                if (item.pilot.isNotBlank()) Text("试点：${item.pilot}")
                Text("状态：${item.status}")
                if (item.status == "线索") TextButton(onClick = {
                    database.setOpportunityStatus(item.id, "试点中"); refresh++
                }) { Text("开始试点") }
                if (item.status == "试点中") TextButton(onClick = {
                    database.setOpportunityStatus(item.id, "已结束"); refresh++
                }) { Text("结束试点") }
            }
        }
    }
}
