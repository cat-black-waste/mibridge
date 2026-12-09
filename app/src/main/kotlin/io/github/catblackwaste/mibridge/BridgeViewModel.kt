package io.github.catblackwaste.mibridge

import android.app.Application
import android.content.Context
import android.view.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.catblackwaste.mibridge.core.AdbConnection
import io.github.catblackwaste.mibridge.core.AdbException
import io.github.catblackwaste.mibridge.core.DeviceProfile
import io.github.catblackwaste.mibridge.core.FileService
import io.github.catblackwaste.mibridge.core.Prefs
import io.github.catblackwaste.mibridge.core.RemoteFile
import io.github.catblackwaste.mibridge.mirror.Control
import io.github.catblackwaste.mibridge.mirror.MirrorSession
import io.github.catblackwaste.mibridge.mirror.ScrcpyStarter
import io.github.catblackwaste.mibridge.mirror.VideoDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class BridgeApplication : Application()

sealed interface LinkState {
    data object Idle : LinkState
    data class Busy(val message: String) : LinkState
    data class Ready(val info: String) : LinkState
    data class Failed(val message: String) : LinkState
}

class BridgeViewModel : ViewModel() {

    var devices by mutableStateOf<List<DeviceProfile>>(emptyList())
        private set
    var current by mutableStateOf<DeviceProfile?>(null)
        private set
    var link by mutableStateOf<LinkState>(LinkState.Idle)
        private set

    var logLines = mutableStateListOf<String>()
        private set

    private var adb: AdbConnection? = null
    var files: FileService? = null
        private set

    // 文件页状态
    var path by mutableStateOf("/sdcard")
        private set
    var entries = mutableStateListOf<RemoteFile>()
        private set
    var selection = mutableStateListOf<String>()
        private set
    var fileBusy by mutableStateOf(false)
        private set

    // 投屏
    var mirror by mutableStateOf<MirrorSession?>(null)
        private set
    var mirrorLog = mutableStateListOf<String>()
        private set
    var mirrorWidth by mutableStateOf(0)
        private set
    var mirrorHeight by mutableStateOf(0)
        private set

    private var decoder: VideoDecoder? = null

    val connected: Boolean get() = adb?.isAlive == true

    fun init(ctx: Context) {
        if (devices.isEmpty()) devices = Prefs.loadDevices(ctx)
        if (current == null) current = devices.firstOrNull()
    }

    fun addLog(line: String) {
        logLines.add(line)
        if (logLines.size > 200) logLines.removeAt(0)
    }

    fun updateProfile(ctx: Context, profile: DeviceProfile) {
        current = profile
        val list = devices.map { if (it.id == profile.id) profile else it }.toMutableList()
        if (list.none { it.id == profile.id }) list.add(profile)
        devices = list
        Prefs.saveDevices(ctx, list)
    }

    fun addDevice(ctx: Context) {
        val p = DeviceProfile(alias = "新设备", host = "192.168.1.44", port = 5555)
        val list = devices + p
        devices = list
        current = p
        Prefs.saveDevices(ctx, list)
    }

    fun removeDevice(ctx: Context, id: String) {
        val list = devices.filterNot { it.id == id }.ifEmpty { listOf(DeviceProfile()) }
        devices = list
        if (current?.id == id) current = list.first()
        Prefs.saveDevices(ctx, list)
    }

    fun connect(ctx: Context) {
        val p = current ?: return
        if (link is LinkState.Busy) return
        viewModelScope.launch {
            link = LinkState.Busy("正在连接 ${p.host}:${p.port}")
            addLog("连接 ${p.host}:${p.port}")
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val key = Prefs.adbKey(ctx)
                    val conn = AdbConnection.connect(p.host, p.port, key)
                    val model = conn.shell("getprop ro.product.model").output.trim()
                    val sdk = conn.shell("getprop ro.build.version.sdk").output.trim()
                    conn to "设备 $model · API $sdk"
                }
            }
            result.onSuccess { (conn, info) ->
                adb?.close()
                adb = conn
                files = FileService(conn)
                link = LinkState.Ready(info)
                addLog("已连接：$info")
                refreshFiles()
            }.onFailure { e ->
                link = LinkState.Failed(describe(e))
                addLog("连接失败：${describe(e)}")
            }
        }
    }

    fun disconnect() {
        stopMirror()
        adb?.close()
        adb = null
        files = null
        entries.clear()
        selection.clear()
        link = LinkState.Idle
    }

    private fun describe(e: Throwable): String = when (e) {
        is AdbException -> e.message ?: "adb 协议错误"
        is java.net.SocketTimeoutException -> "连接超时，检查 IP/端口与同一网络"
        is java.net.ConnectException -> "无法连接，设备没开无线调试或端口不对"
        else -> e.message ?: e.javaClass.simpleName
    }

    // ---------------- 文件 ----------------

    fun refreshFiles() {
        val fs = files ?: return
        val target = path
        viewModelScope.launch {
            fileBusy = true
            val res = withContext(Dispatchers.IO) { runCatching { fs.list(target) } }
            fileBusy = false
            res.onSuccess {
                entries.clear()
                entries.addAll(it)
                selection.clear()
            }.onFailure { e ->
                addLog("列目录失败：${describe(e)}")
                if (target != "/sdcard") path = "/sdcard"
            }
        }
    }

    fun enter(dir: String) {
        path = dir
        refreshFiles()
    }

    fun up() {
        if (path == "/" || path.isEmpty()) return
        val parent = path.substringBeforeLast('/', "/")
        path = parent.ifEmpty { "/" }
        refreshFiles()
    }

    fun toggleSelect(file: RemoteFile) {
        if (selection.remove(file.path)) return
        selection.add(file.path)
    }

    fun clearSelection() = selection.clear()

    fun deleteSelected() {
        val fs = files ?: return
        val targets = selection.toList()
        if (targets.isEmpty()) return
        viewModelScope.launch {
            fileBusy = true
            withContext(Dispatchers.IO) {
                targets.forEach { runCatching { fs.delete(it) } }
            }
            fileBusy = false
            addLog("已删除 ${targets.size} 项")
            refreshFiles()
        }
    }

    fun rename(target: RemoteFile, newName: String, done: (Boolean) -> Unit) {
        val fs = files ?: return
        val dir = target.path.substringBeforeLast('/', "/")
        val newPath = "$dir/$newName"
        viewModelScope.launch {
            fileBusy = true
            val ok = withContext(Dispatchers.IO) {
                runCatching { fs.rename(target.path, newPath); true }.getOrDefault(false)
            }
            fileBusy = false
            done(ok)
            refreshFiles()
        }
    }

    fun mkdir(name: String, done: (Boolean) -> Unit) {
        val fs = files ?: return
        val target = "$path/$name"
        viewModelScope.launch {
            fileBusy = true
            val ok = withContext(Dispatchers.IO) {
                runCatching { fs.mkdir(target); true }.getOrDefault(false)
            }
            fileBusy = false
            done(ok)
            refreshFiles()
        }
    }

    fun upload(ctx: Context, uri: android.net.Uri) {
        val fs = files ?: return
        val name = queryName(ctx, uri) ?: "upload.bin"
        val target = "$path/$name"
        viewModelScope.launch {
            fileBusy = true
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    ctx.contentResolver.openInputStream(uri)!!.use { ins ->
                        val len = querySize(ctx, uri)
                        fs.push(ins, target, len)
                    }
                }
            }
            fileBusy = false
            res.onSuccess { addLog("已上传到 $target") }
                .onFailure { addLog("上传失败：${describe(it)}") }
            refreshFiles()
        }
    }

    fun download(ctx: Context, target: RemoteFile, dest: android.net.Uri) {
        val fs = files ?: return
        viewModelScope.launch {
            fileBusy = true
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    ctx.contentResolver.openOutputStream(dest)?.use { os ->
                        fs.pull(target.path, os)
                    } ?: error("无法写入目标文件")
                }
            }
            fileBusy = false
            res.onSuccess { addLog("已下载 ${target.name}") }
                .onFailure { addLog("下载失败：${describe(it)}") }
        }
    }

    /** 把单个远端文件拉到 App 私有目录，返回本地 File（用于分享）。 */
    fun pullToCache(ctx: Context, target: RemoteFile): File? {
        val fs = files ?: return null
        val dir = File(ctx.cacheDir, "pulled").apply { mkdirs() }
        val out = File(dir, target.name)
        return runCatching {
            out.outputStream().use { os -> fs.pull(target.path, os) }
            out
        }.getOrNull()
    }

    private fun queryName(ctx: Context, uri: android.net.Uri): String? {
        var name: String? = null
        ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) name = c.getString(idx)
        }
        return name
    }

    private fun querySize(ctx: Context, uri: android.net.Uri): Long {
        ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(android.provider.OpenableColumns.SIZE)
            if (idx >= 0 && c.moveToFirst()) return c.getLong(idx)
        }
        return 0L
    }

    // ---------------- 投屏 ----------------

    fun startMirror(ctx: Context, surface: Surface, maxSize: Int, maxFps: Int) {
        val conn = adb ?: return
        if (mirror != null) return
        viewModelScope.launch {
            mirrorLog.clear()
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val session = ScrcpyStarter.start(ctx, conn, maxSize, maxFps) { mirrorLog.add(it) }
                    mirror = session
                    mirrorWidth = session.currentWidth
                    mirrorHeight = session.currentHeight
                    val dec = VideoDecoder(surface, session.currentWidth, session.currentHeight)
                    dec.start()
                    decoder = dec
                    Thread({
                        runCatching {
                            session.pump({ data, isConfig, pts ->
                                dec.feed(data, isConfig, pts)
                            }, { w, h ->
                                mirrorWidth = w
                                mirrorHeight = h
                            })
                        }.onFailure { mirrorLog.add("视频流结束：${it.message}") }
                    }, "mirror-pump").apply { isDaemon = true; start() }
                    Unit
                }
            }
            res.onFailure {
                mirrorLog.add("投屏失败：${describe(it)}")
                mirror = null
            }
        }
    }

    fun stopMirror() {
        mirror?.stop()
        mirror = null
        decoder?.release()
        decoder = null
    }

    fun sendControl(action: (java.io.OutputStream) -> Unit) {
        val m = mirror ?: return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { m.control(action) }
        }
    }

    fun tap(x: Float, y: Float) {
        val m = mirror ?: return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val w = m.currentWidth
                val h = m.currentHeight
                m.control { out ->
                    Control.touch(out, Control.ACTION_DOWN, x.toInt(), y.toInt(), w, h, 1f)
                    Control.touch(out, Control.ACTION_UP, x.toInt(), y.toInt(), w, h, 0f)
                }
            }
        }
    }

    fun swipe(fromX: Float, fromY: Float, toX: Float, toY: Float, steps: Int = 12) {
        val m = mirror ?: return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val w = m.currentWidth
                val h = m.currentHeight
                m.control { out -> Control.touch(out, Control.ACTION_DOWN, fromX.toInt(), fromY.toInt(), w, h, 1f) }
                for (i in 1..steps) {
                    val t = i.toFloat() / steps
                    val x = fromX + (toX - fromX) * t
                    val y = fromY + (toY - fromY) * t
                    m.control { out -> Control.touch(out, Control.ACTION_MOVE, x.toInt(), y.toInt(), w, h, 1f) }
                }
                m.control { out -> Control.touch(out, Control.ACTION_UP, toX.toInt(), toY.toInt(), w, h, 0f) }
            }
        }
    }

    fun key(code: Int) {
        sendControl { out ->
            Control.keycode(out, Control.ACTION_DOWN, code)
            Control.keycode(out, Control.ACTION_UP, code)
        }
    }

    fun scroll(x: Float, y: Float, v: Float) {
        val m = mirror ?: return
        sendControl { out ->
            Control.scroll(out, x.toInt(), y.toInt(), m.currentWidth, m.currentHeight, 0f, v)
        }
    }

    // ---------------- 其它实用功能 ----------------

    fun shell(cmd: String, onResult: (String) -> Unit) {
        val conn = adb ?: return
        viewModelScope.launch {
            val out = withContext(Dispatchers.IO) {
                runCatching { conn.shell(cmd).output }.getOrElse { "错误：${describe(it)}" }
            }
            onResult(out)
        }
    }

    fun packages(onResult: (List<String>) -> Unit) {
        shell("pm list packages -3 | sed 's/^package://'") { out ->
            onResult(out.lines().map { it.trim() }.filter { it.isNotBlank() }.sorted())
        }
    }

    fun screenshot(ctx: Context, onSaved: (File?) -> Unit) {
        val conn = adb ?: return
        viewModelScope.launch {
            val file = withContext(Dispatchers.IO) {
                runCatching {
                    val remote = "/sdcard/Pictures/mibridge-${System.currentTimeMillis()}.png"
                    conn.shell("screencap -p $remote")
                    val dir = File(ctx.cacheDir, "shots").apply { mkdirs() }
                    val local = File(dir, remote.substringAfterLast('/'))
                    local.outputStream().use { os ->
                        FileService(conn).pull(remote, os)
                    }
                    conn.shell("rm -f $remote")
                    local
                }.getOrNull()
            }
            onSaved(file)
        }
    }
}
