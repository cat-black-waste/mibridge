package io.github.catblackwaste.mibridge.mirror

import android.media.MediaCodec
import android.media.MediaFormat
import android.view.Surface
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * H.264 硬解到 Surface。
 *
 * scrcpy 的 config 包（带 SPS/PPS 的 Annex-B）要作为 CODEC_CONFIG 喂给 MediaCodec，
 * 这样解码器才能确定真实分辨率；宽高只是提示值。
 */
class VideoDecoder(
    private val surface: Surface,
    private val hintWidth: Int,
    private val hintHeight: Int,
) {

    private var codec: MediaCodec? = null
    private val running = AtomicBoolean(false)
    private var drainThread: Thread? = null
    @Volatile var width: Int = hintWidth
        private set
    @Volatile var height: Int = hintHeight
        private set
    @Volatile var lastError: String? = null
        private set

    fun start() {
        val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, hintWidth, hintHeight)
        fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 4 * 1024 * 1024)
        val c = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        c.configure(fmt, surface, null, 0)
        c.start()
        codec = c
        running.set(true)
        drainThread = Thread({ drainLoop(c) }, "video-drain").apply {
            priority = Thread.MAX_PRIORITY
            isDaemon = true
            start()
        }
    }

    private fun drainLoop(c: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        while (running.get()) {
            try {
                val idx = c.dequeueOutputBuffer(info, 10_000)
                when {
                    idx >= 0 -> {
                        c.releaseOutputBuffer(idx, true)
                    }
                    idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = c.outputFormat
                        val w = f.getInteger(MediaFormat.KEY_WIDTH)
                        val h = f.getInteger(MediaFormat.KEY_HEIGHT)
                        // 部分设备会交换宽高（旋转），保留较大的作为长边
                        if (w > 0 && h > 0) {
                            width = w
                            height = h
                        }
                    }
                    else -> Unit
                }
            } catch (t: Throwable) {
                if (running.get()) lastError = t.message
                break
            }
        }
    }

    fun feed(data: ByteArray, isConfig: Boolean, ptsUs: Long) {
        val c = codec ?: return
        try {
            val idx = c.dequeueInputBuffer(20_000)
            if (idx < 0) return
            val buf: ByteBuffer = c.getInputBuffer(idx) ?: return
            buf.clear()
            buf.put(data)
            val flags = if (isConfig) MediaCodec.BUFFER_FLAG_CODEC_CONFIG else 0
            c.queueInputBuffer(idx, 0, data.size, ptsUs, flags)
        } catch (t: Throwable) {
            lastError = t.message
        }
    }

    fun release() {
        running.set(false)
        try {
            drainThread?.join(500)
        } catch (_: Throwable) {
        }
        try {
            codec?.stop()
        } catch (_: Throwable) {
        }
        try {
            codec?.release()
        } catch (_: Throwable) {
        }
        codec = null
    }
}
