package com.customerrecorder

import android.Manifest
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.os.Build
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.MediaMetadataRetriever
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
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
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
    private var recordingErrorState = mutableStateOf<String?>(null)
    private var recordingSavedState = mutableStateOf<String?>(null)
    private var fileState = mutableStateOf<List<File>>(emptyList())
    private val recordingReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            recordingState.value = RecordingService.startedAt > 0
            pausedState.value = RecordingService.paused
            recordingErrorState.value = RecordingService.lastError
            recordingSavedState.value = RecordingService.lastSavedInfo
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
        recordingErrorState.value = RecordingService.lastError
        recordingSavedState.value = RecordingService.lastSavedInfo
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
    @OptIn(ExperimentalFoundationApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val recording by recordingState
            val paused by pausedState
            val recorderError by recordingErrorState
            val recordedInfo by recordingSavedState
            val files by fileState
            var player by remember { mutableStateOf<MediaPlayer?>(null) }
            var playingFile by remember { mutableStateOf<String?>(null) }
            var playbackPaused by remember { mutableStateOf(false) }
            val database = remember { CustomerDatabase(applicationContext) }
            val knowledgeDatabase = remember { KnowledgeDatabase(applicationContext) }
            var customers by remember { mutableStateOf(database.listCustomers()) }
            var contactsRefresh by remember { mutableIntStateOf(0) }
            val contactsByCompany = remember(customers, contactsRefresh) {
                customers.associate { it.id to database.listContacts(it.id) }
            }
            var customerName by remember { mutableStateOf("") }
            var customerCompany by remember { mutableStateOf("") }
            var showCreateCustomer by remember { mutableStateOf(false) }
            var customerPhone by remember { mutableStateOf("") }
            var officeAddress by remember { mutableStateOf("") }
            var siteAddress by remember { mutableStateOf("") }
            var customerDepartment by remember { mutableStateOf("") }
            var customerTitle by remember { mutableStateOf("") }
            var customerEmail by remember { mutableStateOf("") }
            var customerWechat by remember { mutableStateOf("") }
            var customerSearch by remember { mutableStateOf("") }
            var selectedArchiveCompanyId by remember { mutableStateOf<Long?>(null) }
            var showContactForm by remember { mutableStateOf(false) }
            var meetingCustomerSearch by remember { mutableStateOf("") }
            var extraContactName by remember { mutableStateOf("") }
            var extraContactPhone by remember { mutableStateOf("") }
            var extraContactTitle by remember { mutableStateOf("") }
            var extraContactEmail by remember { mutableStateOf("") }
            var extraContactWechat by remember { mutableStateOf("") }
            var customerNotes by remember { mutableStateOf("") }
            var customerError by remember { mutableStateOf<String?>(null) }
            var editingCompany by remember { mutableStateOf<Customer?>(null) }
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
                                { "已导出 ${it.first} 位客户、${it.second} 段录音" +
                                    (if (it.third > 0) "；${it.third} 处关联录音已缺失，备份中保留文字记录" else "") },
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
            val importAudio = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                if (uri != null) Thread {
                    val result = runCatching {
                        val directory = File(filesDir, "recordings")
                        check(directory.isDirectory || directory.mkdirs()) { "无法创建录音目录" }
                        val target = File(directory, "导入_${System.currentTimeMillis()}.m4a")
                        try {
                            contentResolver.openInputStream(uri).use { source ->
                                requireNotNull(source) { "无法读取所选录音" }
                                target.outputStream().use { destination -> source.copyTo(destination) }
                            }
                            require(target.length() > 0) { "录音文件为空" }
                            target
                        } catch (error: Exception) {
                            target.delete()
                            throw error
                        }
                    }
                    runOnUiThread {
                        result.onSuccess {
                            fileState.value = recordings()
                            recordingActionError = "录音已导入本机，请在最近录音中打开并转写"
                        }.onFailure { recordingActionError = it.message ?: "导入失败" }
                    }
                }.start()
            }
            var meetingTitle by remember { mutableStateOf("") }
            var transcript by remember { mutableStateOf("") }
            var summary by remember { mutableStateOf("") }
            var transcriptExpanded by remember(selectedFile?.absolutePath) { mutableStateOf(false) }
            var summaryExpanded by remember(selectedFile?.absolutePath) { mutableStateOf(false) }
            var selectedCustomerId by remember { mutableStateOf<Long?>(null) }
            var meetingError by remember { mutableStateOf<String?>(null) }
            var bailianKey by remember { mutableStateOf(SecretStore.load(applicationContext)) }
            var keyStatus by remember { mutableStateOf<String?>(null) }
            var generating by remember { mutableStateOf(false) }
            var localProgress by remember { mutableStateOf("") }
            var followupDrafts by remember { mutableStateOf<List<FollowupDraft>>(emptyList()) }
            var draftSourceAudio by remember { mutableStateOf<String?>(null) }
            var currentTab by remember { mutableIntStateOf(0) }
            fun openMeeting(file: File) {
                if (draftSourceAudio != null && draftSourceAudio != file.absolutePath) {
                    followupDrafts = emptyList()
                    draftSourceAudio = null
                }
                selectedFile = file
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
            }
            fun togglePlayback(file: File) {
                try {
                    if (playingFile == file.absolutePath && player != null) {
                        if (playbackPaused) player?.start() else player?.pause()
                        playbackPaused = !playbackPaused
                    } else {
                        player?.release()
                        player = MediaPlayer().apply {
                            setDataSource(file.absolutePath)
                            setOnCompletionListener { completed ->
                                completed.release()
                                player = null
                                playingFile = null
                                playbackPaused = false
                            }
                            prepare()
                            start()
                        }
                        playingFile = file.absolutePath
                        playbackPaused = false
                    }
                    recordingActionError = null
                } catch (error: Exception) {
                    player?.release()
                    player = null
                    playingFile = null
                    playbackPaused = false
                    recordingActionError = "播放失败：${error.message ?: "录音文件无法读取"}"
                }
            }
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
                editingCompany?.let { item ->
                    AlertDialog(onDismissRequest = { editingCompany = null },
                        title = { Text("编辑公司档案") },
                        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                            OutlinedTextField(item.company, { editingCompany = item.copy(company = it) },
                                label = { Text("公司名称 *") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(item.name, { editingCompany = item.copy(name = it) },
                                label = { Text("主要联系人") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(item.title, { editingCompany = item.copy(title = it) },
                                label = { Text("职务") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(item.department,
                                { editingCompany = item.copy(department = it) },
                                label = { Text("部门") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(item.phone, { editingCompany = item.copy(phone = it) },
                                label = { Text("联系电话") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(item.email, { editingCompany = item.copy(email = it) },
                                label = { Text("邮箱") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(item.wechat, { editingCompany = item.copy(wechat = it) },
                                label = { Text("微信") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(item.officeAddress,
                                { editingCompany = item.copy(officeAddress = it) },
                                label = { Text("公司地址") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(item.siteAddress,
                                { editingCompany = item.copy(siteAddress = it) },
                                label = { Text("项目现场地址") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(item.notes, { editingCompany = item.copy(notes = it) },
                                label = { Text("需求与备注") }, modifier = Modifier.fillMaxWidth())
                        } },
                        confirmButton = { TextButton(onClick = {
                            runCatching { database.updateCompany(item) }
                                .onSuccess { customers = database.listCustomers(); contactsRefresh++
                                    editingCompany = null
                                    customerError = "公司档案已更新" }
                                .onFailure { customerError = it.message ?: "更新失败" }
                        }) { Text("保存修改") } },
                        dismissButton = { TextButton(onClick = { editingCompany = null }) {
                            Text("取消") } })
                }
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
                                Text("同源AI助手", style = MaterialTheme.typography.titleLarge,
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
                                    onClick = {
                                        if (index == 1 && currentTab != 1) {
                                            selectedFile = null
                                            meetingTitle = ""
                                            transcript = ""
                                            summary = ""
                                            meetingError = null
                                            localProgress = ""
                                        }
                                        currentTab = index
                                    },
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
                            if (!recording) { start { recordingErrorState.value = null } }
                            else {
                                startService(Intent(this@MainActivity, RecordingService::class.java).setAction("STOP"))
                            }
                        }) { Text(if (recording) "停止并保存" else "开始录音") }
                                if (recording) OutlinedButton(
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = {
                                        startService(Intent(this@MainActivity, RecordingService::class.java)
                                            .setAction(if (paused) "RESUME" else "PAUSE"))
                                    }
                                ) { Text(if (paused) "继续录音" else "暂停录音") }
                                OutlinedButton(onClick = { importAudio.launch(arrayOf("audio/*")) },
                                    modifier = Modifier.fillMaxWidth()) { Text("导入现有 M4A 录音做对比") }
                                Text("录音保存在本机应用私有目录",
                                    style = MaterialTheme.typography.bodySmall)
                                recorderError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                                recordedInfo?.let { Text("最近保存：$it", style = MaterialTheme.typography.bodySmall) }
                            }
                        }
                        Spacer(Modifier.height(24.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("最近录音", style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold)
                            TextButton(onClick = { fileState.value = recordings() }) { Text("刷新") }
                        }
                        Text("点名称打开纪要；长按名称可改名或删除",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (files.isEmpty()) {
                            Text("还没有录音", color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 24.dp))
                        }
                        recordingActionError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        Column {
                            files.forEach { file ->
                                var menuExpanded by remember(file.absolutePath) { mutableStateOf(false) }
                                val duration = remember(file.absolutePath, file.lastModified()) {
                                    recordingDuration(file)
                                }
                                Card(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                                    shape = RoundedCornerShape(18.dp),
                                    colors = CardDefaults.cardColors(containerColor = Color.White)
                                ) {
                                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f).combinedClickable(
                                            onClick = { openMeeting(file) },
                                            onLongClick = { menuExpanded = true })) {
                                            Text(RecordingLabels.displayName(file),
                                                style = MaterialTheme.typography.titleMedium, maxLines = 1)
                                            Text(java.text.DateFormat.getDateTimeInstance(
                                                java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT
                                            ).format(java.util.Date(file.lastModified())) + " · " + duration,
                                                style = MaterialTheme.typography.bodySmall)
                                        }
                                        TextButton(onClick = { togglePlayback(file) }) {
                                            Text(if (playingFile == file.absolutePath)
                                                if (playbackPaused) "继续" else "暂停" else "播放")
                                        }
                                        DropdownMenu(expanded = menuExpanded,
                                            onDismissRequest = { menuExpanded = false }) {
                                            DropdownMenuItem(text = { Text("打开纪要") }, onClick = {
                                                menuExpanded = false; openMeeting(file)
                                            })
                                            if (playingFile == file.absolutePath) DropdownMenuItem(
                                                text = { Text("停止播放") }, onClick = {
                                                    menuExpanded = false
                                                    player?.release(); player = null
                                                    playingFile = null; playbackPaused = false
                                                })
                                            DropdownMenuItem(text = { Text("改名") }, onClick = {
                                                menuExpanded = false
                                                renameTarget = file
                                                renameText = RecordingLabels.displayName(file)
                                                recordingActionError = null
                                            })
                                            DropdownMenuItem(text = { Text("删除") }, onClick = {
                                                menuExpanded = false; deleteTarget = file
                                            })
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
                                Text("请到「录音」页点选录音名称，打开它的转写与纪要。",
                                    modifier = Modifier.padding(20.dp))
                            }
                        }
                        selectedFile?.let { file ->
                            Spacer(Modifier.height(24.dp))
                            Text("当前录音 · ${RecordingLabels.displayName(file)}", style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.primary)
                            OutlinedTextField(
                                value = meetingTitle, onValueChange = { meetingTitle = it },
                                label = { Text("会议标题") }, modifier = Modifier.fillMaxWidth()
                            )
                            Text("关联公司")
                            OutlinedTextField(meetingCustomerSearch,
                                { meetingCustomerSearch = it }, label = { Text("搜索公司或联系人") },
                                modifier = Modifier.fillMaxWidth(), singleLine = true)
                            Row(Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState())) {
                                FilterChip(selected = selectedCustomerId == null,
                                    onClick = { selectedCustomerId = null }, label = { Text("未关联") })
                                customers.filter { customer ->
                                    meetingCustomerSearch.isBlank() ||
                                        customer.company.contains(meetingCustomerSearch, true) ||
                                        customer.name.contains(meetingCustomerSearch, true) ||
                                        contactsByCompany[customer.id].orEmpty().any {
                                            it.name.contains(meetingCustomerSearch, true) }
                                }.forEach { customer ->
                                    Spacer(Modifier.width(8.dp))
                                    FilterChip(selected = selectedCustomerId == customer.id,
                                        onClick = { selectedCustomerId = customer.id },
                                        label = { Text(customer.company) })
                                }
                            }
                            OutlinedTextField(
                                value = transcript, onValueChange = { transcript = it },
                                label = { Text("转写文本（手动录入）") },
                                modifier = Modifier.fillMaxWidth()
                                    .height(if (transcriptExpanded) 360.dp else 176.dp)
                            )
                            TextButton(onClick = { transcriptExpanded = !transcriptExpanded }) {
                                Text(if (transcriptExpanded) "收起转写文本" else "展开转写文本")
                            }
                            OutlinedTextField(
                                value = summary, onValueChange = { summary = it },
                                label = { Text("会议纪要（手动编辑）") },
                                modifier = Modifier.fillMaxWidth()
                                    .height(if (summaryExpanded) 360.dp else 176.dp)
                            )
                            TextButton(onClick = { summaryExpanded = !summaryExpanded }) {
                                Text(if (summaryExpanded) "收起会议纪要" else "展开会议纪要")
                            }
                            Text("长文字可在文本框内上下滑动；展开后也不会拉长整个页面。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                                    meetingError = "正在用 SenseVoice 本机转写；不会上传录音"
                                    localProgress = "准备 SenseVoice 模型"
                                    val started = android.os.SystemClock.elapsedRealtime()
                                    Thread {
                                        val result = runCatching {
                                            SenseVoiceTranscriber.transcribe(applicationContext, file) { progress ->
                                                runOnUiThread { localProgress = progress }
                                            }
                                        }
                                        runOnUiThread {
                                            result.onSuccess {
                                                transcript = it
                                                val seconds = (android.os.SystemClock.elapsedRealtime() - started) / 1000
                                                meetingError = "本机转写完成，耗时 ${seconds} 秒；请校对术语、型号和数字并保存"
                                            }.onFailure { meetingError = it.message ?: "SenseVoice 转写失败" }
                                            localProgress = ""
                                            generating = false
                                        }
                                    }.start()
                                }
                            ) { Text("本机离线转写") }
                            if (localProgress.isNotBlank()) Text(localProgress)
                            if (meetingError != null && localProgress.isBlank())
                                Text(meetingError.orEmpty(), color = MaterialTheme.colorScheme.primary)
                            Text("录音只在本机处理。生成纪要前，请先核对产品型号和数字。",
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
                                                if (it.followups.isNotEmpty()) {
                                                    followupDrafts = it.followups
                                                    draftSourceAudio = file.absolutePath
                                                }
                                                meetingError = if (it.followups.isEmpty())
                                                    "纪要已生成，但本次没有新待办草稿；已有草稿未清除。请检查转写原文"
                                                else "纪要及 ${it.followups.size} 条待办草稿已生成。请到「跟进」确认"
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
                                    bailianKey.isNotBlank(),
                                onClick = {
                                    generating = true
                                    meetingError = "正在从转写文本提取跟进草稿；只发送文字到百炼"
                                    Thread {
                                        val result = runCatching {
                                            BailianClient.extractFollowups(bailianKey, transcript)
                                        }
                                        runOnUiThread {
                                            result.onSuccess {
                                                if (it.isNotEmpty()) {
                                                    followupDrafts = it
                                                    draftSourceAudio = file.absolutePath
                                                    currentTab = 3
                                                    meetingError = "已生成 ${it.size} 条草稿，请核对后保存"
                                                } else meetingError = "本次未提取到待办，已有草稿未清除"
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
                                    meetingError = if (followupDrafts.isNotEmpty())
                                        "纪要已保存在本机；待办草稿尚未保存，请点下方按钮确认"
                                    else "纪要已保存在本机；当前没有待办草稿"
                                    android.widget.Toast.makeText(this@MainActivity,
                                        "纪要保存成功", android.widget.Toast.LENGTH_SHORT).show()
                                } catch (error: Exception) {
                                    meetingError = error.message ?: "保存失败"
                                }
                            }) { Text("保存纪要") }
                            if (followupDrafts.isNotEmpty()) Button(
                                modifier = Modifier.fillMaxWidth(),
                                onClick = { currentTab = 3 }
                            ) { Text("前往跟进，确认并保存待办") }
                            if (followupDrafts.isNotEmpty() && selectedCustomerId == null)
                                Text("进入跟进页后选择公司，草稿会保留。")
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
                                OutlinedButton(onClick = { showCreateCustomer = !showCreateCustomer },
                                    modifier = Modifier.fillMaxWidth()) {
                                    Text(if (showCreateCustomer) "收起创建客户" else "创建客户")
                                }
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
                        if (showCreateCustomer) {
                        Spacer(Modifier.height(18.dp))
                        OutlinedTextField(value = customerCompany, onValueChange = { customerCompany = it }, label = { Text("公司名称 *") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = customerName, onValueChange = { customerName = it }, label = { Text("主要联系人") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = customerTitle, onValueChange = { customerTitle = it }, label = { Text("职务") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = customerDepartment, onValueChange = { customerDepartment = it }, label = { Text("部门") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = customerPhone, onValueChange = { customerPhone = it }, label = { Text("联系电话") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = customerEmail, onValueChange = { customerEmail = it }, label = { Text("邮箱") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = customerWechat, onValueChange = { customerWechat = it }, label = { Text("微信") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = officeAddress, onValueChange = { officeAddress = it }, label = { Text("公司地址") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = siteAddress, onValueChange = { siteAddress = it }, label = { Text("项目现场地址") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = customerNotes, onValueChange = { customerNotes = it }, label = { Text("需求与备注") }, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(10.dp))
                        Button(modifier = Modifier.fillMaxWidth(), onClick = {
                            if (customerCompany.isBlank()) customerError = "请填写公司名称"
                            else try {
                                database.addCustomer(customerName, customerCompany, customerPhone, customerNotes,
                                    officeAddress, siteAddress, customerDepartment, customerTitle,
                                    customerEmail, customerWechat)
                                customers = database.listCustomers()
                                customerName = ""; customerCompany = ""; customerPhone = ""; customerNotes = ""
                                officeAddress = ""; siteAddress = ""; customerDepartment = ""
                                customerTitle = ""; customerEmail = ""; customerWechat = ""
                                customerError = "公司档案已保存"
                                showCreateCustomer = false
                            } catch (e: Exception) { customerError = e.message ?: "保存失败" }
                        }) { Text("保存客户") }
                        }
                        customerError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        Spacer(Modifier.height(20.dp))
                        Text("已保存公司", style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold)
                        OutlinedTextField(customerSearch, { customerSearch = it },
                            label = { Text("搜索公司或联系人") }, modifier = Modifier.fillMaxWidth())
                        customers.filter { customer ->
                            customerSearch.isBlank() || customer.company.contains(customerSearch, true) ||
                                customer.name.contains(customerSearch, true) ||
                                contactsByCompany[customer.id].orEmpty().any { it.name.contains(customerSearch, true) }
                        }.forEach { customer ->
                            Surface(onClick = { selectedArchiveCompanyId = customer.id; showContactForm = false },
                                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                                shape = RoundedCornerShape(12.dp),
                                color = if (selectedArchiveCompanyId == customer.id)
                                    MaterialTheme.colorScheme.primaryContainer else Color.White) {
                                Row(Modifier.fillMaxWidth().padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    RadioButton(selected = selectedArchiveCompanyId == customer.id,
                                        onClick = { selectedArchiveCompanyId = customer.id; showContactForm = false })
                                    Column {
                                        Text(customer.company, style = MaterialTheme.typography.titleMedium)
                                        Text("${contactsByCompany[customer.id].orEmpty().size} 位联系人",
                                            style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                        customers.firstOrNull { it.id == selectedArchiveCompanyId }?.let { selected ->
                            Card(Modifier.fillMaxWidth().padding(top = 14.dp)) {
                                Column(Modifier.padding(16.dp)) {
                                    Text(selected.company, style = MaterialTheme.typography.titleLarge)
                                    if (selected.officeAddress.isNotBlank()) Text("公司地址：${selected.officeAddress}")
                                    if (selected.siteAddress.isNotBlank()) Text("项目现场：${selected.siteAddress}")
                                    contactsByCompany[selected.id].orEmpty().forEach { contact ->
                                        Text("${contact.name} · ${contact.title} · ${contact.phone}")
                                    }
                                    if (selected.notes.isNotBlank()) Text("备注：${selected.notes}")
                                    Row {
                                        Button(onClick = { editingCompany = selected }) { Text("编辑公司") }
                                        Spacer(Modifier.width(8.dp))
                                        OutlinedButton(onClick = {
                                            selectedCustomerId = selected.id
                                            currentTab = 3
                                        }) { Text("查看跟进") }
                                    }
                                    TextButton(onClick = { showContactForm = !showContactForm }) {
                                        Text(if (showContactForm) "收起联系人表单" else "添加联系人")
                                    }
                                    if (showContactForm) {
                                    OutlinedTextField(extraContactName, { extraContactName = it },
                                        label = { Text("联系人姓名") })
                                    OutlinedTextField(extraContactTitle, { extraContactTitle = it },
                                        label = { Text("职务") })
                                    OutlinedTextField(extraContactPhone, { extraContactPhone = it },
                                        label = { Text("联系电话") })
                                    OutlinedTextField(extraContactEmail, { extraContactEmail = it },
                                        label = { Text("邮箱") })
                                    OutlinedTextField(extraContactWechat, { extraContactWechat = it },
                                        label = { Text("微信") })
                                    Button(onClick = {
                                        runCatching { database.addContact(selected.id, extraContactName,
                                            extraContactTitle, extraContactPhone,
                                            extraContactEmail, extraContactWechat) }
                                            .onSuccess {
                                                extraContactName = ""; extraContactTitle = ""
                                                extraContactPhone = ""; extraContactEmail = ""
                                                extraContactWechat = ""; contactsRefresh++
                                                customerError = "联系人已保存"
                                            }.onFailure { customerError = it.message ?: "保存失败" }
                                    }) { Text("保存联系人") }
                                    }
                                }
                            }
                        }
                        }
                        if (currentTab == 3) {
                            FollowupScreen(database, customers, selectedCustomerId,
                                followupDrafts, draftSourceAudio,
                                onTasksSaved = { goal, state, missing, pilot ->
                                    followupDrafts = followupDrafts.withoutSavedTasks(
                                        goal, state, missing, pilot)
                                },
                                onOpportunitySaved = {
                                    followupDrafts = followupDrafts.withoutSavedOpportunity()
                                },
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

    private fun recordingDuration(file: File): String = runCatching {
        val metadata = MediaMetadataRetriever()
        try {
            metadata.setDataSource(file.absolutePath)
            val seconds = (metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L) / 1000
            "%d:%02d".format(java.util.Locale.CHINA, seconds / 60, seconds % 60)
        } finally { metadata.release() }
    }.getOrDefault("时长未知")
}
