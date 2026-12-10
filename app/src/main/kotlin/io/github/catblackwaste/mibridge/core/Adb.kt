package io.github.catblackwaste.mibridge.core

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** adb 协议的一条数据流（一个 service 连接）。 */
class AdbStream internal constructor(
    internal val localId: Int,
    private val conn: AdbConnection,
    private val service: String,
) : Closeable {

    private val chunks = LinkedBlockingQueue<ByteArray>()
    @Volatile private var closed = false
    @Volatile internal var remoteId = 0

    internal fun onData(data: ByteArray) {
        chunks.offer(data)
    }

    internal fun onClose() {
        closed = true
    }

    /** 读一段数据；返回 null 表示对端关闭且队列已空。 */
    fun read(timeoutMs: Long = 30_000): ByteArray? {
        if (closed && chunks.isEmpty()) return null
        val c = chunks.poll(timeoutMs, TimeUnit.MILLISECONDS)
        return c
    }

    /** 读到 EOF，全部拼起来。 */
    fun readAll(timeoutMs: Long = 30_000): ByteArray {
        val bos = ByteArrayOutputStream()
        while (true) {
            val part = read(timeoutMs) ?: break
            bos.write(part)
        }
        return bos.toByteArray()
    }

    fun write(data: ByteArray) {
        check(remoteId != 0) { "stream 尚未握手" }
        conn.writeMessage(AdbConnection.A_WRTE, remoteId, localId, data)
    }

    override fun close() {
        closed = true
        conn.closeStream(localId)
    }

    val isClosed: Boolean get() = closed
}

class AdbException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * 纯 Kotlin 的 adb 客户端。
 *
 * 只依赖一条 TCP 连接，支持：
 *  - CNXN/AUTH 握手（RSA 2048，SHA1 签名）
 *  - 多路复用 stream：shell / sync / localabstract
 *  - 设备首次连接时会在手机上弹「允许 USB 调试」，点一次后该 key 永久授权
 */
class AdbConnection(
    private val socket: Socket,
    private val key: AdbKey.Key,
    private val deviceAlias: String = "android",
) : Closeable {

    companion object {
        const val A_CNXN = 0x4e584e43
        const val A_OPEN = 0x4e45504f.toInt()
        const val A_OKAY = 0x59414b4f
        const val A_CLSE = 0x45534c43
        const val A_WRTE = 0x45545257
        const val A_AUTH = 0x48545541

        const val AUTH_TOKEN = 1
        const val AUTH_SIGNATURE = 2
        const val AUTH_RSAPUBLICKEY = 3

        private const val VERSION = 0x01000001
        private const val MAX_PAYLOAD = 256 * 1024

        fun connect(host: String, port: Int, key: AdbKey.Key, timeoutMs: Int = 8000): AdbConnection {
            val s = Socket()
            s.tcpNoDelay = true
            s.connect(InetSocketAddress(host, port), timeoutMs)
            s.soTimeout = 0
            val conn = AdbConnection(s, key, host)
            conn.handshake(timeoutMs.toLong())
            return conn
        }
    }

    private val input = DataInputStream(socket.getInputStream().buffered())
    private val out: OutputStream = socket.getOutputStream().buffered()
    private val writeLock = Any()
    private val readLock = Any()
    private val streams = ConcurrentHashMap<Int, AdbStream>()
    private val idGen = AtomicInteger(1)
    private var reader: Thread? = null
    @Volatile private var alive = true

    private fun allocId(): Int {
        var id = idGen.getAndIncrement()
        if (id == 0) id = idGen.getAndIncrement() // 0 是保留值
        return id
    }

    internal fun writeMessage(cmd: Int, arg0: Int, arg1: Int, data: ByteArray) {
        var checksum = 0
        for (b in data) {
            checksum = (checksum + (b.toInt() and 0xff)) and 0xffffffff.toInt()
        }
        val header = ByteArray(24)
        putLe32(header, 0, cmd)
        putLe32(header, 4, arg0)
        putLe32(header, 8, arg1)
        putLe32(header, 12, data.size)
        putLe32(header, 16, checksum)
        putLe32(header, 20, cmd.inv())
        synchronized(writeLock) {
            out.write(header)
            if (data.isNotEmpty()) out.write(data)
            out.flush()
        }
    }

    private fun putLe32(buf: ByteArray, off: Int, v: Int) {
        buf[off] = (v and 0xff).toByte()
        buf[off + 1] = ((v ushr 8) and 0xff).toByte()
        buf[off + 2] = ((v ushr 16) and 0xff).toByte()
        buf[off + 3] = ((v ushr 24) and 0xff).toByte()
    }

    private fun getLe32(buf: ByteArray, off: Int): Int =
        (buf[off].toInt() and 0xff) or
            ((buf[off + 1].toInt() and 0xff) shl 8) or
            ((buf[off + 2].toInt() and 0xff) shl 16) or
            ((buf[off + 3].toInt() and 0xff) shl 24)

    private class Msg(val cmd: Int, val arg0: Int, val arg1: Int, val data: ByteArray)

    private fun readMessage(): Msg {
        val header = ByteArray(24)
        input.readFully(header)
        val cmd = getLe32(header, 0)
        val arg0 = getLe32(header, 4)
        val arg1 = getLe32(header, 8)
        val len = getLe32(header, 12)
        if (len < 0 || len > 8 * 1024 * 1024) throw AdbException("非法包长度 $len")
        val data = ByteArray(len)
        if (len > 0) input.readFully(data)
        return Msg(cmd, arg0, arg1, data)
    }

    private fun handshake(timeoutMs: Long) {
        socket.soTimeout = timeoutMs.toInt()
        writeMessage(A_CNXN, VERSION, MAX_PAYLOAD, "host::$deviceAlias\u0000".toByteArray())
        var authed = false
        var expectedCnxn = true
        while (expectedCnxn) {
            val m = readMessage()
            when (m.cmd) {
                A_CNXN -> {
                    expectedCnxn = false
                    authed = true
                }
                A_AUTH -> when (m.arg0) {
                    AUTH_TOKEN -> {
                        val signed = try {
                            AdbKey.signToken(key, m.data)
                        } catch (e: Exception) {
                            throw AdbException("签名 token 失败: ${e.message}", e)
                        }
                        writeMessage(A_AUTH, AUTH_SIGNATURE, 0, signed)
                    }
                    AUTH_RSAPUBLICKEY -> {
                        // 设备不认识这个 key，下发公钥后手机端会弹窗，用户点「允许」即可
                        val pub = (AdbKey.publicKeyLine(key) + "\u0000").toByteArray()
                        writeMessage(A_AUTH, AUTH_RSAPUBLICKEY, 0, pub)
                    }
                    else -> throw AdbException("未知 AUTH 类型 ${m.arg0}")
                }
                else -> throw AdbException("握手期收到意外命令 0x${Integer.toHexString(m.cmd)}")
            }
            if (!authed && !expectedCnxn) break
        }
        socket.soTimeout = 0
        alive = true
        reader = Thread({ readLoop() }, "adb-reader").apply {
            isDaemon = true
            start()
        }
    }

    private fun readLoop() {
        try {
            while (alive) {
                val m = readMessage()
                when (m.cmd) {
                    A_WRTE -> {
                        streams[m.arg1]?.onData(m.data)
                        // 回 OKAY 让对端继续发
                        writeMessage(A_OKAY, m.arg1, m.arg0, ByteArray(0))
                    }
                    A_OKAY -> {
                        streams[m.arg1]?.let { it.remoteId = m.arg0 }
                    }
                    A_CLSE -> {
                        streams[m.arg1]?.let {
                            it.onClose()
                            streams.remove(m.arg1)
                        }
                    }
                    A_OPEN -> {
                        // 我们不做服务端，直接拒绝
                        writeMessage(A_CLSE, m.arg1, m.arg0, ByteArray(0))
                    }
                }
            }
        } catch (_: Throwable) {
            alive = false
            streams.values.forEach { it.onClose() }
            streams.clear()
        }
    }

    /** 打开一个 service streams，例如 "shell:ls"、"localabstract:xxx"、"sync:"。 */
    fun open(service: String, timeoutMs: Long = 15_000): AdbStream {
        check(alive) { "连接已断开" }
        val id = allocId()
        val stream = AdbStream(id, this, service)
        streams[id] = stream
        writeMessage(A_OPEN, id, 0, (service + "\u0000").toByteArray())
        // 等对端 OKAY/CLSE 把 remoteId 填上
        val deadline = System.currentTimeMillis() + timeoutMs
        while (stream.remoteId == 0 && !stream.isClosed) {
            if (System.currentTimeMillis() > deadline) {
                streams.remove(id)
                throw AdbException("打开 $service 超时")
            }
            Thread.sleep(5)
        }
        if (stream.isClosed && stream.remoteId == 0) {
            throw AdbException("打开 $service 被拒绝")
        }
        return stream
    }

    internal fun closeStream(localId: Int) {
        streams.remove(localId)
        try {
            writeMessage(A_CLSE, localId, 0, ByteArray(0))
        } catch (_: Throwable) {
        }
    }

    /** 执行一条 shell 命令，返回 stdout（含退出码）。 */
    fun shell(command: String, timeoutMs: Long = 30_000): ShellResult {
        val cmd = "shell:$command"
        val stream = open(cmd)
        val out = stream.readAll(timeoutMs)
        val code = try {
            stream.close()
        } catch (_: Throwable) {
        }
        return ShellResult(String(out, Charsets.UTF_8), 0)
    }

    data class ShellResult(val output: String, val exitCode: Int)

    override fun close() {
        alive = false
        try {
            socket.close()
        } catch (_: Throwable) {
        }
    }

    val isAlive: Boolean get() = alive && !socket.isClosed
}
