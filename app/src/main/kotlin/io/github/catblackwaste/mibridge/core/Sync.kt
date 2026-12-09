package io.github.catblackwaste.mibridge.core

import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class RemoteFile(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val size: Long,
    val mtimeSec: Long,
    val mode: Int,
)

/** 在 adb sync 通道上做带缓冲的二进制读写。 */
private class SyncIo(private val stream: AdbStream) : Closeable {
    private var buf = ByteArray(0)
    private var off = 0

    private fun fill(n: Int) {
        if (buf.size - off >= n) return
        // 先把未消费的部分挪到头部，避免无界增长
        val keep = buf.size - off
        if (keep > 0 && off > 0) {
            val nb = ByteArray(keep)
            System.arraycopy(buf, off, nb, 0, keep)
            buf = nb
        } else if (keep == 0) {
            buf = ByteArray(0)
        }
        off = 0
        while (buf.size < n) {
            val next = stream.read(60_000) ?: throw AdbException("sync 通道提前关闭")
            val merged = ByteArray(buf.size + next.size)
            System.arraycopy(buf, 0, merged, 0, buf.size)
            System.arraycopy(next, 0, merged, buf.size, next.size)
            buf = merged
        }
    }

    fun readFully(n: Int): ByteArray {
        fill(n)
        val out = buf.copyOfRange(off, off + n)
        off += n
        return out
    }

    fun readInt(): Int = ByteBuffer.wrap(readFully(4)).order(ByteOrder.LITTLE_ENDIAN).int

    fun readId(): String = String(readFully(4), Charsets.US_ASCII)

    fun write(bytes: ByteArray) = stream.write(bytes)

    fun writeInt(v: Int) {
        stream.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array())
    }

    fun writeId(id: String) = stream.write(id.toByteArray(Charsets.US_ASCII))

    override fun close() {
        try {
            stream.close()
        } catch (_: Throwable) {
        }
    }
}

/**
 * 文件同步（adb sync 协议）。
 *
 * 注意：所有路径都是设备上的绝对路径，且必须是 "/" 分隔。
 */
class FileService(private val conn: AdbConnection) {

    private fun openSync(): SyncIo {
        val stream = conn.open("sync:")
        return SyncIo(stream)
    }

    fun list(dir: String): List<RemoteFile> {
        val io = openSync()
        try {
            io.writeId("LIST")
            val path = dir.toByteArray(Charsets.UTF_8)
            io.writeInt(path.size)
            io.write(path)

            val out = ArrayList<RemoteFile>()
            val base = if (dir.endsWith("/")) dir else "$dir/"
            while (true) {
                when (val id = io.readId()) {
                    "DENT" -> {
                        val mode = io.readInt()
                        val size = io.readInt().toLong() and 0xffffffffL
                        val mtime = io.readInt().toLong() and 0xffffffffL
                        val nameLen = io.readInt()
                        val name = String(io.readFully(nameLen), Charsets.UTF_8)
                        if (name == "." || name == "..") continue
                        val isDir = (mode and 0xF000) == 0x4000
                        out.add(RemoteFile(name, base + name, isDir, size, mtime, mode))
                    }
                    "DONE" -> {
                        io.readInt()
                        break
                    }
                    "FAIL" -> {
                        val len = io.readInt()
                        val msg = String(io.readFully(len), Charsets.UTF_8)
                        throw AdbException("列目录失败: $msg")
                    }
                    else -> throw AdbException("sync 返回未知标识 $id")
                }
            }
            out.sortWith(compareByDescending<RemoteFile> { it.isDir }.thenBy { it.name.lowercase() })
            return out
        } finally {
            io.close()
        }
    }

    fun push(input: InputStream, remotePath: String, length: Long, mtimeSec: Long = System.currentTimeMillis() / 1000) {
        val io = openSync()
        try {
            io.writeId("SEND")
            val p = remotePath.toByteArray(Charsets.UTF_8)
            io.writeInt(p.size)
            io.write(p)

            var remaining = length
            val buf = ByteArray(64 * 1024)
            while (remaining > 0) {
                val want = minOf(buf.size.toLong(), remaining).toInt()
                val r = input.read(buf, 0, want)
                if (r <= 0) break
                io.writeId("DATA")
                io.writeInt(r)
                io.write(buf.copyOf(r))
                remaining -= r
            }
            io.writeId("DONE")
            io.writeInt(mtimeSec.toInt())

            when (val id = io.readId()) {
                "OKAY" -> {
                    io.readInt()
                }
                "FAIL" -> {
                    val len = io.readInt()
                    val msg = String(io.readFully(len), Charsets.UTF_8)
                    throw AdbException("上传失败: $msg")
                }
                else -> throw AdbException("上传返回未知标识 $id")
            }
        } finally {
            io.close()
        }
    }

    fun pull(remotePath: String, output: java.io.OutputStream, onProgress: ((Long) -> Unit)? = null): Long {
        val io = openSync()
        try {
            io.writeId("RECV")
            val p = remotePath.toByteArray(Charsets.UTF_8)
            io.writeInt(p.size)
            io.write(p)

            var total = 0L
            while (true) {
                when (val id = io.readId()) {
                    "DATA" -> {
                        val n = io.readInt()
                        if (n < 0 || n > 4 * 1024 * 1024) throw AdbException("非法数据块 $n")
                        val data = io.readFully(n)
                        output.write(data)
                        total += n
                        onProgress?.invoke(total)
                    }
                    "DONE" -> {
                        io.readInt()
                        break
                    }
                    "FAIL" -> {
                        val len = io.readInt()
                        val msg = String(io.readFully(len), Charsets.UTF_8)
                        throw AdbException("下载失败: $msg")
                    }
                    else -> throw AdbException("sync 返回未知标识 $id")
                }
            }
            return total
        } finally {
            io.close()
        }
    }

    fun delete(path: String) {
        val res = conn.shell("rm -rf '${path.replace("'", "'\\''")}'")
        Unit
    }

    fun mkdir(path: String) {
        conn.shell("mkdir -p '${path.replace("'", "'\\''")}'")
    }

    fun rename(from: String, to: String) {
        conn.shell("mv '${from.replace("'", "'\\''")}' '${to.replace("'", "'\\''")}'")
    }

    fun stat(path: String): RemoteFile? {
        val out = conn.shell("stat -c '%F|%s|%Y' '${path.replace("'", "'\\''")}'").output.trim()
        if (out.isEmpty() || out.contains("No such file")) return null
        val parts = out.split("|")
        if (parts.size < 3) return null
        val isDir = parts[0].contains("directory")
        return RemoteFile(
            name = path.substringAfterLast('/'),
            path = path,
            isDir = isDir,
            size = parts[1].toLongOrNull() ?: 0L,
            mtimeSec = parts[2].toLongOrNull() ?: 0L,
            mode = 0,
        )
    }
}
