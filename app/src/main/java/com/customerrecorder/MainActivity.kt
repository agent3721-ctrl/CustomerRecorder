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
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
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
    private var fileState = mutableStateOf<List<File>>(emptyList())
    private val recordingReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            recordingState.value = RecordingService.startedAt > 0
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
        fileState.value = recordings()
    }

    @Suppress("UnspecifiedRegisterReceiverFlag")
    private fun registerLegacyReceiver() {
        registerReceiver(recordingReceiver, IntentFilter(RecordingService.CHANGED),
            RecordingService.STATUS_PERMISSION, null)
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
            val files by fileState
            var player by remember { mutableStateOf<MediaPlayer?>(null) }
            val database = remember { CustomerDatabase(applicationContext) }
            var customers by remember { mutableStateOf(database.listCustomers()) }
            var customerName by remember { mutableStateOf("") }
            var customerCompany by remember { mutableStateOf("") }
            var customerPhone by remember { mutableStateOf("") }
            var customerNotes by remember { mutableStateOf("") }
            var customerError by remember { mutableStateOf<String?>(null) }
            var selectedFile by remember { mutableStateOf<File?>(null) }
            var meetingTitle by remember { mutableStateOf("") }
            var transcript by remember { mutableStateOf("") }
            var summary by remember { mutableStateOf("") }
            var selectedCustomerId by remember { mutableStateOf<Long?>(null) }
            var meetingError by remember { mutableStateOf<String?>(null) }
            var bailianKey by remember { mutableStateOf("") }
            var generating by remember { mutableStateOf(false) }
            MaterialTheme {
                Scaffold(topBar = { Text("工业自动化 AI 助手 · 本地录音", modifier = Modifier.padding(20.dp)) }) { inset ->
                    Column(Modifier.padding(inset).padding(20.dp).verticalScroll(rememberScrollState())) {
                        Text("会议录音与本地纪要", style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = {
                            if (!recording) { start { recordingState.value = true } }
                            else {
                                startService(Intent(this@MainActivity, RecordingService::class.java).setAction("STOP"))
                                recordingState.value = false
                                fileState.value = recordings()
                            }
                        }) { Text(if (recording) "停止并保存" else "开始录音") }
                        Text("文件仅存储在本机应用私有目录。")
                        Spacer(Modifier.height(18.dp))
                        Text("录音文件", style = MaterialTheme.typography.titleMedium)
                        Button(onClick = { fileState.value = recordings() }) { Text("刷新列表") }
                        Column {
                            files.forEach { file ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(file.name, modifier = Modifier.weight(1f))
                                    TextButton(onClick = {
                                        selectedFile = file
                                        val meeting = database.meetingForAudio(file.absolutePath)
                                        meetingTitle = meeting?.title ?: file.nameWithoutExtension
                                        transcript = meeting?.transcript.orEmpty()
                                        summary = meeting?.summary.orEmpty()
                                        selectedCustomerId = meeting?.customerId
                                        meetingError = null
                                        bailianKey = ""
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
                                }
                                HorizontalDivider()
                            }
                        }
                        selectedFile?.let { file ->
                            Spacer(Modifier.height(24.dp))
                            Text("会议纪要 · ${file.name}", style = MaterialTheme.typography.titleMedium)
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
                                value = bailianKey, onValueChange = { bailianKey = it },
                                label = { Text("百炼 API Key（仅本次使用）") },
                                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Button(
                                enabled = !generating && bailianKey.isNotBlank(),
                                onClick = {
                                    generating = true
                                    meetingError = "正在上传录音并转写，请保持网络连接"
                                    val key = bailianKey
                                    Thread {
                                        val result = runCatching { BailianClient.transcribe(key, file) }
                                        runOnUiThread {
                                            result.onSuccess { transcript = it; meetingError = "转写完成，请检查文本后生成或保存纪要" }
                                                .onFailure { meetingError = it.message ?: "转写失败" }
                                            generating = false
                                        }
                                    }.start()
                                }
                            ) { Text("上传此录音并开始云端转写") }
                            if (transcript.isNotBlank() && bailianKey.isBlank()) {
                                Text("转写完成。输入百炼 API Key 后可生成 AI 纪要。")
                            }
                            Button(
                                enabled = !generating && transcript.isNotBlank() && bailianKey.isNotBlank(),
                                onClick = {
                                    generating = true
                                    meetingError = "正在生成，转写文本会发送到阿里云百炼"
                                    val key = bailianKey
                                    val text = transcript
                                    Thread {
                                        val result = runCatching { BailianClient.summarize(key, text) }
                                        runOnUiThread {
                                            result.onSuccess { summary = it; meetingError = "请检查并保存纪要" }
                                                .onFailure { meetingError = it.message ?: "生成失败" }
                                            generating = false
                                            bailianKey = ""
                                        }
                                    }.start()
                                }
                            ) { Text("发送转写文本并生成 AI 纪要") }
                            Button(onClick = {
                                try {
                                    database.saveMeeting(file.absolutePath, selectedCustomerId,
                                        meetingTitle, transcript, summary)
                                    meetingError = "已保存在本机"
                                } catch (error: Exception) {
                                    meetingError = error.message ?: "保存失败"
                                }
                            }) { Text("保存纪要") }
                            meetingError?.let { Text(it) }
                        }
                        Spacer(Modifier.height(24.dp))
                        Text("客户档案（本地保存）", style = MaterialTheme.typography.titleLarge)
                        OutlinedTextField(value = customerName, onValueChange = { customerName = it }, label = { Text("客户姓名 *") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = customerCompany, onValueChange = { customerCompany = it }, label = { Text("公司") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = customerPhone, onValueChange = { customerPhone = it }, label = { Text("联系电话") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = customerNotes, onValueChange = { customerNotes = it }, label = { Text("需求与备注") }, modifier = Modifier.fillMaxWidth())
                        Button(onClick = {
                            if (customerName.isBlank()) customerError = "请填写客户姓名"
                            else try {
                                database.addCustomer(customerName, customerCompany, customerPhone, customerNotes)
                                customers = database.listCustomers()
                                customerName = ""; customerCompany = ""; customerPhone = ""; customerNotes = ""
                                customerError = null
                            } catch (e: Exception) { customerError = e.message ?: "保存失败" }
                        }) { Text("保存客户") }
                        customerError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        customers.forEach { customer ->
                            Text(customer.name + if (customer.company.isNotBlank()) " · " + customer.company else "", style = MaterialTheme.typography.titleMedium)
                            if (customer.phone.isNotBlank()) Text(customer.phone)
                            if (customer.notes.isNotBlank()) Text(customer.notes)
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
    }
    private fun recordings(): List<File> = File(filesDir, "recordings").listFiles { file -> file.isFile && file.extension == "m4a" }?.sortedByDescending { it.lastModified() } ?: emptyList()
}
