package com.customerrecorder

import org.junit.Assert.*
import org.junit.Test

class PcmChunkerTest {
    @Test fun upsamplesLegacy8kRecording() {
        val chunks = mutableListOf<FloatArray>()
        val pcm = ByteArray(8000 * 2)
        for (i in 0 until 8000) {
            pcm[i * 2] = 0
            pcm[i * 2 + 1] = 64
        }
        val converter = PcmChunker(8000, 1)
        converter.accept(pcm) { chunks.add(it) }
        converter.finish { chunks.add(it) }
        assertEquals(16000, chunks.sumOf { it.size })
        assertTrue(chunks.flatMap { it.asIterable() }.all { kotlin.math.abs(it - 0.5f) < 0.001f })
    }
    @Test fun downmixesStereoAndResamplesTo16k() {
        val chunks = mutableListOf<FloatArray>()
        val pcm = ByteArray(48000 * 2 * 2)
        for (frame in 0 until 48000) {
            val offset = frame * 4
            // Left +0.5, right -0.5, so mono should be near zero.
            pcm[offset] = 0
            pcm[offset + 1] = 64
            pcm[offset + 2] = 0
            pcm[offset + 3] = -64
        }
        val converter = PcmChunker(48000, 2)
        converter.accept(pcm) { chunks.add(it) }
        converter.finish { chunks.add(it) }
        assertEquals(1, chunks.size)
        assertEquals(16000, chunks.single().size)
        assertTrue(chunks.single().all { kotlin.math.abs(it) < 0.001f })
    }
}
