package com.customerrecorder

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import java.io.File

/** Offline comparison recognizer. The audio and results stay on this device. */
object SenseVoiceTranscriber {
    fun transcribe(context: Context, audio: File, progress: (String) -> Unit): String {
        require(audio.isFile && audio.length() > 0) { "录音文件不可用" }
        progress("加载 SenseVoice 模型")
        val config = OfflineRecognizerConfig(
            modelConfig = OfflineModelConfig(
                senseVoice = OfflineSenseVoiceModelConfig(
                    model = "sensevoice/model.int8.onnx", language = "zh",
                    useInverseTextNormalization = true),
                tokens = "sensevoice/tokens.txt", numThreads = 2))
        val recognizer = OfflineRecognizer(context.assets, config)
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(audio.absolutePath)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: error("录音中没有音轨")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val decoder = MediaCodec.createDecoderByType(
                format.getString(MediaFormat.KEY_MIME) ?: error("无法读取录音格式"))
            try {
                decoder.configure(format, null, null, 0)
                decoder.start()
                var chunker: PcmChunker? = null
                val text = StringBuilder()
                fun decode(samples: FloatArray) {
                    if (samples.isEmpty()) return
                    val stream = recognizer.createStream()
                    try {
                        stream.acceptWaveform(samples, 16000)
                        recognizer.decode(stream)
                        val segment = recognizer.getResult(stream).text.trim()
                        if (segment.isNotEmpty()) {
                            if (text.isNotEmpty()) text.append('。')
                            text.append(segment)
                        }
                    } finally { stream.release() }
                }
                var inputDone = false
                var outputDone = false
                val info = MediaCodec.BufferInfo()
                val duration = if (format.containsKey(MediaFormat.KEY_DURATION))
                    format.getLong(MediaFormat.KEY_DURATION).coerceAtLeast(1) else 0L
                while (!outputDone) {
                    if (!inputDone) {
                        val index = decoder.dequeueInputBuffer(10_000)
                        if (index >= 0) {
                            val input = decoder.getInputBuffer(index) ?: error("无法读取录音")
                            input.clear()
                            val size = extractor.readSampleData(input, 0)
                            if (size < 0) {
                                decoder.queueInputBuffer(index, 0, 0, 0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                decoder.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                    val index = decoder.dequeueOutputBuffer(info, 10_000)
                    if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val output = decoder.outputFormat
                        require(!output.containsKey(MediaFormat.KEY_PCM_ENCODING) ||
                            output.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_16BIT) {
                            "暂不支持该录音的 PCM 格式" }
                        chunker = PcmChunker(output.getInteger(MediaFormat.KEY_SAMPLE_RATE),
                            output.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
                    } else if (index >= 0) {
                        val output = decoder.getOutputBuffer(index) ?: error("无法读取音频数据")
                        if (info.size > 0) {
                            if (chunker == null) {
                                val actual = decoder.outputFormat
                                chunker = PcmChunker(actual.getInteger(MediaFormat.KEY_SAMPLE_RATE),
                                    actual.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
                            }
                            output.position(info.offset)
                            output.limit(info.offset + info.size)
                            val pcm = ByteArray(info.size)
                            output.get(pcm)
                            chunker!!.accept(pcm) { samples -> decode(samples) }
                            progress(if (duration > 0)
                                "SenseVoice 转写中：${(info.presentationTimeUs * 100 / duration).coerceIn(0, 100)}%"
                                else "SenseVoice 转写中：已处理 ${info.presentationTimeUs / 1_000_000} 秒")
                        }
                        decoder.releaseOutputBuffer(index, false)
                        outputDone = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    }
                }
                chunker?.finish { samples -> decode(samples) }
                return text.toString().trim().ifEmpty { error("没有识别到文字；请检查录音内容") }
            } finally {
                decoder.stop()
                decoder.release()
            }
        } finally {
            extractor.release()
            recognizer.release()
        }
    }
}

/** Streaming downmix and box-filter resampling; bounds memory to one 30-second chunk. */
internal class PcmChunker(private val sourceRate: Int, private val channels: Int,
    chunkSeconds: Int = 30) {
    init {
        require(sourceRate in 8000..192000 && channels in 1..2 && chunkSeconds > 0) {
            "暂不支持该录音的采样率或声道数" }
    }
    private val chunk = FloatArray(16000 * chunkSeconds)
    private var used = 0
    private var phase = 0
    private var sum = 0f
    private var count = 0
    private var sourceFrames = 0L
    private var outputFrames = 0L
    private var previous = 0f

    private fun emit(value: Float, onChunk: (FloatArray) -> Unit) {
        chunk[used++] = value
        if (used == chunk.size) {
            onChunk(chunk.copyOf())
            used = 0
        }
    }

    fun accept(pcm: ByteArray, onChunk: (FloatArray) -> Unit) {
        val frameBytes = channels * 2
        for (base in 0 until pcm.size - frameBytes + 1 step frameBytes) {
            var mono = 0f
            for (channel in 0 until channels) {
                val offset = base + channel * 2
                val value = ((pcm[offset + 1].toInt() shl 8) or
                    (pcm[offset].toInt() and 0xff)).toShort()
                mono += value / 32768f
            }
            mono /= channels
            if (sourceRate < 16000) {
                val current = sourceFrames
                while (outputFrames.toDouble() * sourceRate / 16000.0 <= current) {
                    val position = outputFrames.toDouble() * sourceRate / 16000.0
                    val fraction = (position - (current - 1)).coerceIn(0.0, 1.0).toFloat()
                    emit(if (current == 0L) mono else previous + (mono - previous) * fraction,
                        onChunk)
                    outputFrames++
                }
                previous = mono
                sourceFrames++
                continue
            }
            sum += mono
            count++
            phase += 16000
            if (phase >= sourceRate) {
                emit(sum / count, onChunk)
                phase -= sourceRate
                sum = 0f
                count = 0
            }
        }
    }

    fun finish(onChunk: (FloatArray) -> Unit) {
        if (sourceRate < 16000 && sourceFrames > 0) {
            val expected = (sourceFrames * 16000 + sourceRate - 1) / sourceRate
            while (outputFrames < expected) {
                emit(previous, onChunk)
                outputFrames++
            }
        }
        if (used > 0) onChunk(chunk.copyOf(used))
        used = 0
    }
}
