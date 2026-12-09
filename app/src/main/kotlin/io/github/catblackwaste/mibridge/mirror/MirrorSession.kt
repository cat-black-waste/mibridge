package io.github.catblackwaste.mibridge.mirror

import android.content.Context
import io.github.catblackwaste.mibridge.core.AdbConnection
import io.github.catblackwaste.mibridge.core.AdbException
import io.github.catblackwaste.mibridge.core.AdbStream
import java.io.File
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random

/** 一个正在运行的投屏会话。 */
class MirrorSession(
    private val video: AdbStream,
    private val control: AdbStream,
    val deviceWidth: Int,
    val deviceHeight: Int,
) {

    private val running = AtomicBoolean(true)
    @Volatile var currentWidth: Int = deviceWidth
        private set
    @Volatile var currentHeight: Int = deviceHeight
        private set

    val controlOut: OutputStream get() = object : OutputStream() {
        override fun write(b: Int) = control.write(byteArrayOf(b.toByte()))
        override fun write(b: ByteArray) = control.write(b)
        override fun write(b: ByteArray, off: Int, len: Int) = control.write(b.copyOfRange(off, off + len))
        override fun flush() = Unit
    }

    /** 发一条控制消息（直接写 control socket）。 */
    fun control(block: (OutputStream) -> Unit) {
        try {
            validateControl(block)
        } catch (_: Throwable) {
        }
    }

    private fun validateControl(block: (OutputStream) -> Unit) {
        // 用一个收集器算出字节再一次性写出，避免多线程交错
        val collect = java.io.ByteArrayOutputStream()
        block(collect)
        control.write(collect.toByteArray())
    }

    /**
     * 读视频流并回调每一帧。
     *
     * 协议（scrcpy v5）：
     *   4 字节 codec id（大端，h264=0x68323634）
     *   之后是 12 字节包头：
     *     MSB=1 → session packet，byte4..7 宽、byte8..11 高
     *     MSB=0 → media packet，byte0..7 是 PTS+flags，byte8..11 是长度
     */
    fun pump(onFrame: (data: ByteArray, isConfig: Boolean, ptsUs: Long) -> Unit, onSize: (Int, Int) -> Unit) {
        video.read(15_000)?.let { first ->
            if (first.size >= 4) {
                val codecId = ByteBuffer.wrap(first, 0, 4).order(ByteOrder.BIG_ENDIAN).int
                if (codecId != 0x68323634) {
                    throw AdbException("意外的视频编码 0x${Integer.toHexString(codecId)}，只支持 h264")
                }
            }
        } ?: throw AdbException("视频流在握手阶段就关闭了")

        val header = ByteArray(12)
        var filled = 0
        while (running.get()) {
            val chunk = video.read(30_000) ?: break
            var pos = 0
            while (pos < chunk.size) {
                // 先凑满 12 字节包头
                if (filled < 12) {
                    val take = minOf(12 - filled, chunk.size - pos)
                    System.arraycopy(chunk, pos, header, filled, take)
                    filled += take
                    pos += take
                    if (filled < 12) continue
                }
                val b0 = header[0].toInt() and 0xff
                if (b0 and 0x80 != 0) {
                    // session packet
                    val w = ByteBuffer.wrap(header, 4, 4).order(ByteOrder.BIG_ENDIAN).int
                    val h = ByteBuffer.wrap(header, 8, 4).order(ByteOrder.BIG_ENDIAN).int
                    if (w > 0 && h > 0) {
                        currentWidth = w
                        currentHeight = h
                        onSize(w, h)
                    }
                    filled = 0
                    continue
                }
                val rawPts = ByteBuffer.wrap(header, 0, 8).order(ByteOrder.BIG_ENDIAN).long
                val size = ByteBuffer.wrap(header, 8, 4).order(ByteOrder.BIG_ENDIAN).int
                val isConfig = (rawPts and (1L shl 62)) != 0L
                val pts = rawPts and 0x1FFFFFFFFFFFFFFFL
                if (size < 0 || size > 16 * 1024 * 1024) {
                    throw AdbException("非法视频包长 $size")
                }
                val payload = ByteArray(size)
                var got = 0
                // 当前 chunk 里可能已经带了部分 payload
                val fromChunk = minOf(size, chunk.size - pos)
                if (fromChunk > 0) {
                    System.arraycopy(chunk, pos, payload, 0, fromChunk)
                    got = fromChunk
                    pos += fromChunk
                }
                while (got < size) {
                    val part = video.read(30_000) ?: throw AdbException("视频流中断")
                    val take = minOf(part.size, size - got)
                    System.arraycopy(part, 0, payload, got, take)
                    got += take
                    if (take < part.size) {
                        // 多出来的部分留给下一轮（极少见）
                        break
                    }
                }
                onFrame(payload, isConfig, pts)
                filled = 0
            }
        }
    }

    fun stop() {
        running.set(false)
        try {
            video.close()
        } catch (_: Throwable) {
        }
        try {
            control.close()
        } catch (_: Throwable) {
        }
    }
}

/** 负责把 scrcpy-server 推上去并拉起，返回可用的会话。 */
object ScrcpyStarter {

    const val SERVER_VERSION = "5.0.1"
    private const val REMOTE_PATH = "/data/local/tmp/mibridge-scrcpy.jar"

    private fun ensureServerAsset(ctx: Context): File {
        val out = File(ctx.cacheDir, "scrcpy-server.jar")
        if (out.exists() && out.length() > 0) return out
        ctx.assets.open("scrcpy-server").use { input ->
            out.outputStream().use { input.copyTo(it) }
        }
        return out
    }

    fun start(
        ctx: Context,
        conn: AdbConnection,
        maxSize: Int = 1600,
        maxFps: Int = 60,
        onLog: (String) -> Unit = {},
    ): MirrorSession {
        val sizeOut = conn.shell("wm size").output
        val (devW, devH) = parseWmSize(sizeOut)
        onLog("设备分辨率 ${devW}x${devH}")

        // 1) 推送 server
        val local = ensureServerAsset(ctx)
        val fs = io.github.catblackwaste.mibridge.core.FileService(conn)
        local.inputStream().use { ins ->
            fs.push(ins, REMOTE_PATH, local.length())
        }
        conn.shell("chmod 644 $REMOTE_PATH")
        onLog("server 已推送")

        // 2) 生成 scid 并启动
        val scid = Random.nextInt(1, Int.MAX_VALUE)
        val scidHex = "%08x".format(scid)
        val args = buildString {
            append("CLASSPATH=$REMOTE_PATH app_process / com.genymobile.scrcpy.Server ")
            append(SERVER_VERSION)
            append(" log_level=info")
            append(" audio=false")
            append(" video=true")
            append(" control=true")
            append(" video_codec=h264")
            append(" video_source=display")
            append(" max_size=$maxSize")
            append(" max_fps=$maxFps")
            append(" tunnel_forward=true")
            append(" send_dummy_byte=true")
            append(" send_frame_meta=true")
            append(" scid=$scidHex")
            append(" cleanup=false")
        }
        // 后台起，输出丢弃，避免 shell 流一直占着
        conn.shell("nohup sh -c '$args' >/dev/null 2>&1 &")
        onLog("server 已启动 scid=$scidHex")

        val socketName = "localabstract:scrcpy_$scidHex"

        // 3) 连 video socket（server 起来需要几百毫秒，重试）
        var video: AdbStream? = null
        var lastErr: Throwable? = null
        for (i in 0 until 40) {
            try {
                video = conn.open(socketName, timeoutMs = 3000)
                break
            } catch (t: Throwable) {
                lastErr = t
                Thread.sleep(250)
            }
        }
        if (video == null) {
            throw AdbException("连不上 scrcpy video socket：${lastErr?.message}")
        }
        // 握手 dummy 字节：server 会先把它读掉再开始推流
        video.write(byteArrayOf(0))
        onLog("video socket 已连接")

        // 4) 连 control socket
        var control: AdbStream? = null
        for (i in 0 until 20) {
            try {
                control = conn.open(socketName, timeoutMs = 3000)
                break
            } catch (t: Throwable) {
                lastErr = t
                Thread.sleep(200)
            }
        }
        if (control == null) {
            video.close()
            throw AdbException("连不上 scrcpy control socket：${lastErr?.message}")
        }
        onLog("control socket 已连接")

        return MirrorSession(video, control, devW, devH)
    }

    private fun parseWmSize(out: String): Pair<Int, Int> {
        val m = Regex("(\\d+)x(\\d+)").find(out)
        if (m != null) {
            val a = m.groupValues[1].toIntOrNull() ?: 1080
            val b = m.groupValues[2].toIntOrNull() ?: 2400
            return a to b
        }
        return 1080 to 2400
    }
}
