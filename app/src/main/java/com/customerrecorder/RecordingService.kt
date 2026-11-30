package com.customerrecorder

import android.app.*
import android.content.Intent
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import java.io.File

class RecordingService : Service() {
    companion object {
        const val CHANGED = "com.customerrecorder.RECORDING_CHANGED"
        @Volatile var startedAt = 0L
            private set
        @Volatile var paused = false
            private set
    }

    private var recorder: MediaRecorder? = null
    private var pendingFile: File? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            "START" -> startRecording()
            "PAUSE" -> pauseRecording()
            "RESUME" -> resumeRecording()
            "STOP" -> { stopRecording(); stopSelf() }
        }
        return START_NOT_STICKY
    }

    private fun startRecording() {
        if (recorder != null) return
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("recording", "会议录音", NotificationManager.IMPORTANCE_LOW))
        try {
            startForeground(1, notification())
            val directory = File(filesDir, "recordings")
            check(directory.isDirectory || directory.mkdirs()) { "无法创建录音目录" }
            val file = File.createTempFile("meeting_${System.currentTimeMillis()}_", ".part", directory)
            pendingFile = file
            @Suppress("DEPRECATION")
            val activeRecorder = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else MediaRecorder()
            recorder = activeRecorder
            activeRecorder.setAudioSource(MediaRecorder.AudioSource.MIC)
            activeRecorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            activeRecorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            activeRecorder.setOutputFile(file.absolutePath)
            activeRecorder.setOnErrorListener { _, _, _ -> stopRecording(); stopSelf() }
            activeRecorder.prepare()
            @Suppress("WakelockTimeout")
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CustomerRecorder:microphone").apply { acquire() }
            activeRecorder.start()
            startedAt = SystemClock.elapsedRealtime()
            paused = false
            publish()
        } catch (error: Exception) {
            android.util.Log.e("CustomerRecorder", "Recording could not start", error)
            release()
            pendingFile?.delete()
            pendingFile = null
            publish()
            stopSelf()
        }
    }

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, RecordingService::class.java).setAction("STOP"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val toggle = PendingIntent.getService(
            this, 2, Intent(this, RecordingService::class.java)
                .setAction(if (paused) "RESUME" else "PAUSE"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notification.Builder(this, "recording")
            .setContentTitle(if (paused) "录音已暂停" else "正在录制会议")
            .setContentText("录音保存在本机")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, if (paused) "继续录音" else "暂停录音", toggle).build())
            .addAction(Notification.Action.Builder(null, "停止并保存", stop).build())
            .build()
    }

    private fun pauseRecording() {
        if (recorder == null || paused) return
        try {
            recorder?.pause()
            paused = true
            publish()
        } catch (error: RuntimeException) {
            android.util.Log.e("CustomerRecorder", "Recording could not pause", error)
        }
    }

    private fun resumeRecording() {
        if (recorder == null || !paused) return
        try {
            recorder?.resume()
            paused = false
            publish()
        } catch (error: RuntimeException) {
            android.util.Log.e("CustomerRecorder", "Recording could not resume", error)
        }
    }

    private fun stopRecording() {
        val activeRecorder = recorder ?: return
        var completed = false
        try {
            activeRecorder.stop()
            completed = true
        } catch (error: RuntimeException) {
            android.util.Log.e("CustomerRecorder", "Recording could not finish", error)
        } finally {
            release()
        }
        val file = pendingFile
        if (file != null) {
            val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.CHINA)
                .format(java.util.Date(file.lastModified()))
            var destination = File(file.parentFile, "录音_$stamp.m4a")
            var suffix = 2
            while (destination.exists()) destination = File(file.parentFile, "录音_${stamp}_${suffix++}.m4a")
            val saved = completed && file.length() > 0 &&
                file.renameTo(destination)
            if (!saved) file.delete()
        }
        pendingFile = null
        startedAt = 0
        paused = false
        publish()
    }

    private fun release() {
        recorder?.release()
        recorder = null
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    private fun publish() {
        if (recorder != null) getSystemService(NotificationManager::class.java).notify(1, notification())
        sendBroadcast(Intent(CHANGED).setPackage(packageName), "$packageName.RECORDING_STATUS")
    }

    override fun onDestroy() {
        stopRecording()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
