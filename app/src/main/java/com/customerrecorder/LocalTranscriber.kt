package com.customerrecorder

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.AudioFormat
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File

/** Test implementation: packaged Chinese Vosk model, no network requests. */
object LocalTranscriber {
    private const val MODEL_NAME = "vosk-model-small-cn-0.22"

    fun transcribe(context: Context, audio: File, progress: (String) -> Unit): String {
        require(audio.isFile) { "录音文件不存在" }
        progress("准备离线模型")
        val modelDir = File(context.filesDir, MODEL_NAME)
        val ready = File(modelDir, ".ready")
        if (!ready.isFile) {
            modelDir.deleteRecursively()
            copyAssets(context, MODEL_NAME, modelDir)
            check(ready.createNewFile()) { "离线模型准备失败" }
        }
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(audio.absolutePath)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: error("录音中没有音轨")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: error("无法读取录音格式")
            val decoder = MediaCodec.createDecoderByType(mime)
            try {
                decoder.configure(format, null, null, 0)
                decoder.start()
                Model(modelDir.absolutePath).use { model ->
                    var recognizer: Recognizer? = null
                    var chunker: PcmChunker? = null
                    val result = StringBuilder()
                    fun feed(samples: FloatArray) {
                        if (samples.isEmpty()) return
                        val pcm = ByteArray(samples.size * 2)
                        samples.forEachIndexed { index, sample ->
                            val value = (sample.coerceIn(-1f, 1f) * 32767).toInt()
                            pcm[index * 2] = value.toByte()
                            pcm[index * 2 + 1] = (value shr 8).toByte()
                        }
                        val active = recognizer ?: error("离线识别器未准备好")
                        if (active.acceptWaveForm(pcm, pcm.size)) appendText(result, active.result)
                    }
                    val info = MediaCodec.BufferInfo()
                    var inputDone = false
                    var outputDone = false
                    var lastProgress = -1L
                    val durationUs = format.getLong(MediaFormat.KEY_DURATION).coerceAtLeast(1L)
                    try {
                        while (!outputDone) {
                            if (!inputDone) {
                                val inputIndex = decoder.dequeueInputBuffer(10_000)
                                if (inputIndex >= 0) {
                                    val input = decoder.getInputBuffer(inputIndex) ?: error("无法读取解码缓冲区")
                                    input.clear()
                                    val size = extractor.readSampleData(input, 0)
                                    if (size < 0) {
                                        decoder.queueInputBuffer(inputIndex, 0, 0, 0,
                                            MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                        inputDone = true
                                    } else {
                                        decoder.queueInputBuffer(inputIndex, 0, size,
                                            extractor.sampleTime, 0)
                                        extractor.advance()
                                    }
                                }
                            }
                            val outputIndex = decoder.dequeueOutputBuffer(info, 10_000)
                            if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                                val outputFormat = decoder.outputFormat
                                val sampleRate = outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                                val channels = outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                                require(channels in 1..2) { "暂只支持单声道或双声道录音" }
                                require(!outputFormat.containsKey(MediaFormat.KEY_PCM_ENCODING) ||
                                    outputFormat.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_16BIT) {
                                    "暂不支持此录音的 PCM 格式"
                                }
                                recognizer?.close()
                                recognizer = Recognizer(model, 16000f)
                                chunker = PcmChunker(sampleRate, channels, 1)
                                progress("本机转写中")
                            } else if (outputIndex >= 0) {
                                val buffer = decoder.getOutputBuffer(outputIndex)
                                    ?: error("无法读取语音数据")
                                if (info.size > 0) {
                                    if (recognizer == null) {
                                        val outputFormat = decoder.outputFormat
                                        val sampleRate = outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                                        val channels = outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                                        recognizer = Recognizer(model, 16000f)
                                        chunker = PcmChunker(sampleRate, channels, 1)
                                    }
                                    buffer.position(info.offset)
                                    buffer.limit(info.offset + info.size)
                                    val pcm = ByteArray(info.size)
                                    buffer.get(pcm)
                                    chunker!!.accept(pcm) { feed(it) }
                                    val seconds = info.presentationTimeUs / 1_000_000
                                    if (seconds != lastProgress) {
                                        lastProgress = seconds
                                        progress("本机转写中：${(100 * info.presentationTimeUs / durationUs).coerceIn(0, 100)}%")
                                    }
                                }
                                decoder.releaseOutputBuffer(outputIndex, false)
                                outputDone = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                            }
                        }
                        chunker?.finish { feed(it) }
                        recognizer?.let { appendText(result, it.finalResult) }
                    } finally {
                        recognizer?.close()
                    }
                    return result.toString().trim().ifEmpty { error("没有识别到文字；请检查录音内容") }
                }
            } finally {
                decoder.stop()
                decoder.release()
            }
        } finally {
            extractor.release()
        }
    }

    private fun appendText(builder: StringBuilder, json: String) {
        val text = JSONObject(json).optString("text").trim()
        if (text.isNotEmpty()) {
            if (builder.isNotEmpty()) builder.append('。')
            builder.append(text)
        }
    }

    private fun copyAssets(context: Context, assetPath: String, target: File) {
        val entries = context.assets.list(assetPath).orEmpty()
        if (entries.isEmpty()) {
            target.parentFile?.mkdirs()
            context.assets.open(assetPath).use { source ->
                target.outputStream().use { destination -> source.copyTo(destination) }
            }
        } else {
            check(target.isDirectory || target.mkdirs()) { "无法准备模型目录" }
            entries.forEach { copyAssets(context, "$assetPath/$it", File(target, it)) }
        }
    }
}
