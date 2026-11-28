package com.customerrecorder

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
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
    private var onRecordingStarted: (() -> Unit)? = null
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
            var recording by remember { mutableStateOf(false) }
            var files by remember { mutableStateOf(recordings()) }
            var player by remember { mutableStateOf<MediaPlayer?>(null) }
            MaterialTheme {
                Scaffold(topBar = { Text("工业自动化 AI 助手 · 本地录音", modifier = Modifier.padding(20.dp)) }) { inset ->
                    Column(Modifier.padding(inset).padding(20.dp)) {
                        Text("第一阶段：面对面会议录音", style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = {
                            if (!recording) { start { recording = true } }
                            else {
                                startService(Intent(this@MainActivity, RecordingService::class.java).setAction("STOP"))
                                recording = false
                                files = recordings()
                            }
                        }) { Text(if (recording) "停止并保存" else "开始录音") }
                        Text("文件仅存储在本机应用私有目录。")
                        Spacer(Modifier.height(18.dp))
                        Text("录音文件", style = MaterialTheme.typography.titleMedium)
                        Button(onClick = { files = recordings() }) { Text("刷新列表") }
                        LazyColumn {
                            items(files) { file ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(file.name, modifier = Modifier.weight(1f))
                                    TextButton(onClick = {
                                        player?.release()
                                        player = MediaPlayer().apply {
                                            setDataSource(file.absolutePath)
                                            prepare()
                                            start()
                                        }
                                    }) { Text("播放") }
                                }
                                HorizontalDivider()
                            }
                        }
                    }
                }
            }
        }
    }
    private fun recordings(): List<File> = File(filesDir, "recordings").listFiles()?.sortedByDescending { it.lastModified() } ?: emptyList()
}
