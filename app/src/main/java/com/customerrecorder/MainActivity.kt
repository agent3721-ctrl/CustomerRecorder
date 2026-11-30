package com.customerrecorder

import android.Manifest
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.os.Build
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import java.io.File

class MainActivity : ComponentActivity() {
    private var onGranted: (() -> Unit)? = null
    private var recordingState = mutableStateOf(false)
    private var pausedState = mutableStateOf(false)
    private var fileState = mutableStateOf<List<File>>(emptyList())
    private val recordingReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            recordingState.value = RecordingService.startedAt > 0
            pausedState.value = RecordingService.paused
            fileState.value = recordings()
        }
    }

    override fun onStart() {
        super.onStart()
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(recordingReceiver, IntentFilter(RecordingService.CHANGED), RECEIVER_NOT_EXPORTED)
        } else {
            registerLegacyReceiver()
        }
        recordingState.value = RecordingService.startedAt > 0
        pausedState.value = RecordingService.paused
        fileState.value = recordings()
    }

    @Suppress("UnspecifiedRegisterReceiverFlag")
    private fun registerLegacyReceiver() {
        registerReceiver(recordingReceiver, IntentFilter(RecordingService.CHANGED),
            "$packageName.RECORDING_STATUS", null)
    }

    override fun onStop() {
        unregisterReceiver(recordingReceiver)
        super.onStop()
    }
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) onGranted?.invoke()
        onGranted = null
    }
    private fun start(onStarted: () -> Unit) {
        val action = {
            ContextCompat.startForegroundService(this, Intent(this, RecordingService::class.java).setAction("START"))
            onStarted()
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) action()
        else { onGranted = action; permission.launch(Manifest.permission.RECORD_AUDIO) }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val recording by recordingState
            val paused by pausedState
            val files by fileState
            var player by remember { mutableStateOf<MediaPlayer?>(null) }
            val database = remember { CustomerDatabase(applicationContext) }
            val knowledgeDatabase = remember { KnowledgeDatabase(applicationContext) }
            var customers by remember { mutableStateOf(database.listCustomers()) }
            var customerName by remember { mutableStateOf("") }
            var customerCompany by remember { mutableStateOf("") }
            var customerPhone by remember { mutableStateOf("") }
            var customerNotes by remember { mutableStateOf("") }
            var customerError by remember { mutableStateOf<String?>(null) }
            var backupBusy by remember { mutableStateOf(false) }
            var backupStatus by remember { mutableStateOf<String?>(null) }
            val exportBackup = rememberLauncherForActivityResult(
                ActivityResultContracts.CreateDocument("application/zip")
            ) { uri ->
                if (uri != null) {
                    backupBusy = true
                    backupStatus = "正在导出客户资料和录音"
                    Thread {
                        val result = runCatching { BackupManager.export(applicationContext, uri) }
                        runOnUiThread {
                            backupStatus = result.fold(
                                { "已导出 ${it.first} 位客户、${it.second} 段录音" },
                                { "导出失败：${it.message ?: "未知错误"}" })
                            backupBusy = false
                        }
                    }.start()
                }
            }
            val importBackup = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri ->
                if (uri != null) {
                    backupBusy = true
                    backupStatus = "正在校验并恢复备份"
                    Thread {
                        val result = runCatching { BackupManager.import(applicationContext, uri) }
                        runOnUiThread {
                            backupStatus = result.fold(
                                { "已导入 ${it.first} 位客户、${it.second} 条纪要、${it.third} 段录音；原有记录未覆盖" },
                                { "恢复失败：${it.message ?: "未知错误"}" })
                            if (result.isSuccess) {
                                customers = database.listCustomers()
                                fileState.value = recordings()
                            }
                            backupBusy = false
                        }
                    }.start()
                }
            }
            var selectedFile by remember { mutableStateOf<File?>(null) }
            var renameTarget by remember { mutableStateOf<File?>(null) }
            var renameText by remember { mutableStateOf("") }
            var deleteTarget by remember { mutableStateOf<File?>(null) }
            var recordingActionError by remember { mutableStateOf<String?>(null) }
            var meetingTitle by remember { mutableStateOf("") }
            var transcript by remember { mutableStateOf("") }
            var summary by remember { mutableStateOf("") }
            var selectedCustomerId by remember { mutableStateOf<Long?>(null) }
            var meetingError by remember { mutableStateOf<String?>(null) }
            var bailianKey by remember { mutableStateOf(SecretStore.load(applicationContext)) }
            var keyStatus by remember { mutableStateOf<String?>(null) }
            var generating by remember { mutableStateOf(false) }
            var localProgress by remember { mutableStateOf("") }
            var followupDraft by remember { mutableStateOf<FollowupDraft?>(null) }
            var currentTab by remember { mutableIntStateOf(0) }
            val accent = Color(0xFF146B66)
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = accent,
                    onPrimary = Color.White,
                    primaryContainer = Color(0xFFD9EFEB),
                    background = Color(0xFFF4F7F5),
                    surface = Color.White,
                    onSurface = Color(0xFF172A28)
                )
            ) {
                renameTarget?.let { target ->
                    AlertDialog(
                        onDismissRequest = { renameTarget = null },
                        title = { Text("重命名录音") },
                        text = { OutlinedTextField(value = renameText,
                            onValueChange = { renameText = it }, label = { Text("录音名称") },
                            singleLine = true) },
                        confirmButton = { TextButton(onClick = {
                            runCatching { database.renameRecording(target, renameText) }
                                .onSuccess { renamed ->
                                    if (selectedFile?.absolutePath == target.absolutePath) selectedFile = renamed
                                    fileState.value = recordings()
                                    recordingActionError = null
                                    renameTarget = null
                                }.onFailure { recordingActionError = it.message ?: "重命名失败" }
                        }) { Text("保存") } },
                        dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("取消") } }
                    )
                }
                deleteTarget?.let { target ->
                    AlertDialog(
                        onDismissRequest = { deleteTarget = null },
                        title = { Text("删除这段录音？") },
                        text = { Text("将同时删除这段录音关联的转写文本和纪要，无法撤销。") },
                        confirmButton = { TextButton(onClick = {
                            runCatching {
                                player?.release()
                                player = null
                                database.deleteRecording(target)
                            }.onSuccess {
                                if (selectedFile?.absolutePath == target.absolutePath) {
                                    selectedFile = null; transcript = ""; summary = ""
                                }
                                fileState.value = recordings()
                                recordingActionError = null
                                deleteTarget = null
                            }.onFailure { recordingActionError = it.message ?: "删除失败" }
                        }) { Text("删除") } },
                        dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("取消") } }
                    )
                }
                Scaffold(
                    containerColor = MaterialTheme.colorScheme.background,
                    topBar = {
                        Surface(color = Color.White, shadowElevation = 2.dp) {
                            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp)) {
                                Text("工业 AI 助手", style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold)
                                Text("客户会议工作台", style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    },
                    bottomBar = {
                        NavigationBar(containerColor = Color.White) {
                            listOf("录音", "纪要", "客户", "跟进", "资料").forEachIndexed { index, label ->
                                NavigationBarItem(
                                    selected = currentTab == index,
                                    onClick = { currentTab = index },
                                    icon = { Text(listOf("录", "记", "客", "办", "书")[index]) },
                                    label = { Text(label) }
                                )
                            }
                        }
                    }
                ) { inset ->
                    Column(Modifier.padding(inset).fillMaxSize().verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 20.dp)) {
                        if (currentTab == 0) {
                        Text("会议录音", style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(14.dp))
                        Card(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                            Column(Modifier.padding(22.dp)) {
                                Text(if (paused) "录音已暂停" else if (recording) "正在录音" else "准备开始", style = MaterialTheme.typography.titleMedium)
                                Spacer(Modifier.height(8.dp))
                                Text(if (recording) "锁屏后继续录音，可从通知栏停止并保存"
                                     else "与客户面谈时点击下方按钮开始", style = MaterialTheme.typography.bodyMedium)
                                Spacer(Modifier.height(18.dp))
                        Button(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                            if (!recording) { start { recordingState.value = true } }
                            else {
                                startService(Intent(this@MainActivity, RecordingService::class.java).setAction("STOP"))
                                recordingState.value = false
                                fileState.value = recordings()
                            }
                        }) { Text(if (recording) "停止并保存" else "开始录音") }
                                if (recording) OutlinedButton(
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = {
                                        startService(Intent(this@MainActivity, RecordingService::class.java)
                                            .setAction(if (paused) "RESUME" else "PAUSE"))
                                    }
                                ) { Text(if (paused) "继续录音" else "暂停录音") }
                                Text("录音保存在本机应用私有目录",
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        Spacer(Modifier.height(24.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("最近录音", style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold)
                            TextButton(onClick = { fileState.value = recordings() }) { Text("刷新") }
                        }
                        if (files.isEmpty()) {
                            Text("还没有录音", color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 24.dp))
                        }
                        recordingActionError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        Column {
                            files.forEach { file ->
                                Card(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                                    shape = RoundedCornerShape(18.dp),
                                    colors = CardDefaults.cardColors(containerColor = Color.White)
                                ) {
                                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)) {
                                    Text(file.nameWithoutExtension,
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 1)
                                    Text(java.text.DateFormat.getDateTimeInstance(
                                        java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT
                                    ).format(java.util.Date(file.lastModified())),
                                        style = MaterialTheme.typography.bodySmall)
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    TextButton(onClick = {
                                        selectedFile = file
                                        followupDraft = null
                                        val meeting = database.meetingForAudio(file.absolutePath)
                                        meetingTitle = meeting?.title ?: "纪要_" +
                                            java.text.SimpleDateFormat("yyyy-MM-dd_HH:mm", java.util.Locale.CHINA)
                                                .format(java.util.Date(file.lastModified()))
                                        transcript = meeting?.transcript.orEmpty()
                                        summary = meeting?.summary.orEmpty()
                                        selectedCustomerId = meeting?.customerId
                                        meetingError = null
                                        localProgress = ""
                                        currentTab = 1
                                    }) { Text("纪要") }
                                    TextButton(onClick = {
                                        player?.release()
                                        try {
                                            player = MediaPlayer().apply {
                                                setDataSource(file.absolutePath)
                                                setOnCompletionListener { completed ->
                                                    completed.release()
                                                    player = null
                                                }
                                                prepare()
                                                start()
                                            }
                                        } catch (error: Exception) {
                                            player?.release()
                                            player = null
                                        }
                                    }) { Text("播放") }
                                    TextButton(onClick = {
                                        renameTarget = file
                                        renameText = file.nameWithoutExtension
                                        recordingActionError = null
                                    }) { Text("改名") }
                                    TextButton(onClick = { deleteTarget = file }) { Text("删除") }
                                    }
                                }
                                }
                            }
                        }
                        }
                        if (currentTab == 1) {
                        Text("会议纪要", style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(14.dp))
                        if (selectedFile == null) {
                            Card(shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                                Text("先在「录音」页选择一段录音，点击「纪要」。",
                                    modifier = Modifier.padding(20.dp))
                            }
                        }
                        selectedFile?.let { file ->
                            Spacer(Modifier.height(24.dp))
                            Text("当前录音 · ${file.nameWithoutExtension}", style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.primary)
                            OutlinedTextField(
                                value = meetingTitle, onValueChange = { meetingTitle = it },
                                label = { Text("会议标题") }, modifier = Modifier.fillMaxWidth()
                            )
                            Text("关联客户")
                            Row(Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState())) {
                                FilterChip(selected = selectedCustomerId == null,
                                    onClick = { selectedCustomerId = null }, label = { Text("未关联") })
                                customers.forEach { customer ->
                                    Spacer(Modifier.width(8.dp))
                                    FilterChip(selected = selectedCustomerId == customer.id,
                                        onClick = { selectedCustomerId = customer.id },
                                        label = { Text(customer.name) })
                                }
                            }
                            OutlinedTextField(
                                value = transcript, onValueChange = { transcript = it },
                                label = { Text("转写文本（手动录入）") },
                                modifier = Modifier.fillMaxWidth(), minLines = 4
                            )
                            OutlinedTextField(
                                value = summary, onValueChange = { summary = it },
                                label = { Text("会议纪要（手动编辑）") },
                                modifier = Modifier.fillMaxWidth(), minLines = 4
                            )
                            OutlinedTextField(
                                value = bailianKey, onValueChange = { bailianKey = it; keyStatus = null },
                                label = { Text("百炼 API Key") },
                                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row {
                                TextButton(onClick = {
                                    runCatching { SecretStore.save(applicationContext, bailianKey) }
                                        .onSuccess { keyStatus = "API Key 已加密保存在本机" }
                                        .onFailure { keyStatus = it.message ?: "保存失败" }
                                }) { Text("保存 / 修改 Key") }
                                TextButton(onClick = {
                                    runCatching { SecretStore.delete(applicationContext) }
                                        .onSuccess {
                                            bailianKey = ""
                                            keyStatus = "已删除本机保存的 API Key"
                                        }.onFailure { keyStatus = it.message ?: "删除失败" }
                                }) { Text("删除 Key") }
                            }
                            keyStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                            Spacer(Modifier.height(12.dp))
                            Button(
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !generating,
                                onClick = {
                                    generating = true
                                    meetingError = "正在本机转写；首次使用需准备离线模型"
                                    localProgress = "准备模型"
                                    Thread {
                                        val result = runCatching {
                                            LocalTranscriber.transcribe(applicationContext, file) { progress ->
                                                runOnUiThread { localProgress = progress }
                                            }
                                        }
                                        runOnUiThread {
                                            result.onSuccess {
                                                transcript = it
                                                meetingError = "本地转写完成，请校对工业术语和型号并保存"
                                            }.onFailure { meetingError = it.message ?: "本地转写失败" }
                                            localProgress = ""
                                            generating = false
                                        }
                                    }.start()
                                }
                            ) { Text("本机离线转写（测试）") }
                            if (localProgress.isNotBlank()) Text(localProgress)
                            Text("不上传录音。当前为轻量中文模型，英文和产品型号可能识别不准。",
                                style = MaterialTheme.typography.bodySmall)
                            Spacer(Modifier.height(8.dp))
                            if (transcript.isNotBlank() && bailianKey.isBlank())
                                Text("输入百炼 API Key 后可生成 AI 纪要。")
                            Spacer(Modifier.height(8.dp))
                            Button(
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !generating && transcript.isNotBlank() && bailianKey.isNotBlank(),
                                onClick = {
                                    generating = true
                                    meetingError = "正在生成，转写文本会发送到阿里云百炼"
                                    val key = bailianKey
                                    val text = transcript
                                    Thread {
                                        val result = runCatching { BailianClient.summarizeWithFollowup(key, text) }
                                        runOnUiThread {
                                            result.onSuccess {
                                                summary = it.summary
                                                followupDraft = it.followup
                                                meetingError = if (it.followup == null)
                                                    "纪要已生成；未找到有原文依据的待办草稿。请检查并保存纪要"
                                                else "纪要和待办草稿已生成。保存纪要后，到「跟进」确认待办"
                                            }
                                                .onFailure { meetingError = it.message ?: "生成失败" }
                                            generating = false
                                        }
                                    }.start()
                                }
                            ) { Text("生成 AI 纪要和待办草稿") }
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !generating && transcript.isNotBlank() &&
                                    bailianKey.isNotBlank() && selectedCustomerId != null,
                                onClick = {
                                    generating = true
                                    meetingError = "正在从转写文本提取跟进草稿；只发送文字到百炼"
                                    Thread {
                                        val result = runCatching {
                                            BailianClient.extractFollowup(bailianKey, transcript)
                                        }
                                        runOnUiThread {
                                            result.onSuccess {
                                                followupDraft = it
                                                currentTab = 3
                                                meetingError = "请核对草稿后再保存"
                                            }.onFailure { meetingError = it.message ?: "提取失败" }
                                            generating = false
                                        }
                                    }.start()
                                }
                            ) { Text("重新提取跟进草稿") }
                            Text("先关联客户并校对转写文字。生成的待办需在「跟进」页确认后保存。",
                                style = MaterialTheme.typography.bodySmall)
                            Spacer(Modifier.height(10.dp))
                            Button(modifier = Modifier.fillMaxWidth(), onClick = {
                                try {
                                    database.saveMeeting(file.absolutePath, selectedCustomerId,
                                        meetingTitle, transcript, summary)
                                    meetingError = if (followupDraft != null)
                                        "纪要已保存在本机；待办草稿尚未保存，请点下方按钮确认"
                                    else "纪要已保存在本机；当前没有待办草稿"
                                    android.widget.Toast.makeText(this@MainActivity,
                                        "纪要保存成功", android.widget.Toast.LENGTH_SHORT).show()
                                } catch (error: Exception) {
                                    meetingError = error.message ?: "保存失败"
                                }
                            }) { Text("保存纪要") }
                            if (followupDraft != null) Button(
                                modifier = Modifier.fillMaxWidth(),
                                enabled = selectedCustomerId != null,
                                onClick = { currentTab = 3 }
                            ) { Text("前往跟进，确认并保存待办") }
                            if (followupDraft != null && selectedCustomerId == null)
                                Text("请先在上方选择客户，才能保存待办草稿。")
                            meetingError?.let {
                                Text(it, color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(top = 8.dp))
                            }
                        }
                        }
                        if (currentTab == 2) {
                        Text("客户档案", style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold)
                        Text("仅保存在这台设备", style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(14.dp))
                        Card(shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp)) {
                                Text("数据备份", style = MaterialTheme.typography.titleMedium)
                                Text("手动保存客户、纪要和录音到 ZIP 文件；文件由你保管，包含客户隐私。",
                                    style = MaterialTheme.typography.bodySmall)
                                Row {
                                    TextButton(enabled = !backupBusy, onClick = {
                                        exportBackup.launch("CustomerRecorder-backup-${System.currentTimeMillis()}.zip")
                                    }) { Text("导出备份") }
                                    TextButton(enabled = !backupBusy, onClick = {
                                        importBackup.launch(arrayOf("application/zip", "application/octet-stream"))
                                    }) { Text("导入恢复") }
                                }
                                backupStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                            }
                        }
                        Spacer(Modifier.height(18.dp))
                        OutlinedTextField(value = customerName, onValueChange = { customerName = it }, label = { Text("客户姓名 *") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = customerCompany, onValueChange = { customerCompany = it }, label = { Text("公司") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = customerPhone, onValueChange = { customerPhone = it }, label = { Text("联系电话") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = customerNotes, onValueChange = { customerNotes = it }, label = { Text("需求与备注") }, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(10.dp))
                        Button(modifier = Modifier.fillMaxWidth(), onClick = {
                            if (customerName.isBlank()) customerError = "请填写客户姓名"
                            else try {
                                database.addCustomer(customerName, customerCompany, customerPhone, customerNotes)
                                customers = database.listCustomers()
                                customerName = ""; customerCompany = ""; customerPhone = ""; customerNotes = ""
                                customerError = null
                            } catch (e: Exception) { customerError = e.message ?: "保存失败" }
                        }) { Text("保存客户") }
                        customerError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        Spacer(Modifier.height(20.dp))
                        Text("已保存客户", style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold)
                        customers.forEach { customer ->
                            Card(modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                                shape = RoundedCornerShape(18.dp)) {
                                Column(Modifier.padding(16.dp)) {
                                    Text(customer.name + if (customer.company.isNotBlank()) " · " + customer.company else "",
                                        style = MaterialTheme.typography.titleMedium)
                                    if (customer.phone.isNotBlank()) Text(customer.phone)
                                    if (customer.notes.isNotBlank()) Text(customer.notes)
                                    TextButton(onClick = {
                                        selectedCustomerId = customer.id
                                        followupDraft = null
                                        currentTab = 3
                                    }) { Text("查看跟进") }
                                }
                            }
                        }
                        }
                        if (currentTab == 3) {
                            FollowupScreen(database, customers, selectedCustomerId,
                                followupDraft, if (followupDraft != null) selectedFile?.absolutePath else null,
                                clearDraft = { followupDraft = null },
                                onCustomerSelected = { selectedCustomerId = it })
                        }
                        if (currentTab == 4) {
                            KnowledgeScreen(this@MainActivity, knowledgeDatabase,
                                database, selectedCustomerId, bailianKey)
                        }
                    }
                }
            }
        }
    }
    private fun recordings(): List<File> = File(filesDir, "recordings").listFiles { file -> file.isFile && file.extension == "m4a" }?.sortedByDescending { it.lastModified() } ?: emptyList()
}
