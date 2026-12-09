package io.github.catblackwaste.mibridge.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.catblackwaste.mibridge.BridgeViewModel
import io.github.catblackwaste.mibridge.core.RemoteFile
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.text.DecimalFormat

private val sizeFmt = DecimalFormat("0.##")

private fun humanSize(n: Long): String = when {
    n < 1024 -> "$n B"
    n < 1024 * 1024 -> "${sizeFmt.format(n / 1024.0)} KB"
    n < 1024L * 1024 * 1024 -> "${sizeFmt.format(n / 1024.0 / 1024)} MB"
    else -> "${sizeFmt.format(n / 1024.0 / 1024 / 1024)} GB"
}

@Composable
fun FilesScreen(vm: BridgeViewModel, padding: PaddingValues) {
    val ctx = LocalContext.current
    var showMkdir by remember { mutableStateOf(false) }
    var showRename by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<RemoteFile?>(null) }
    var pendingDownload by remember { mutableStateOf<RemoteFile?>(null) }

    val uploadLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) vm.upload(ctx, uri) }

    val downloadLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        val target = pendingDownload
        pendingDownload = null
        if (uri != null && target != null) vm.download(ctx, target, uri)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(padding),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item { SmallTitle("当前位置") }
        item {
            Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                BasicComponent(
                    title = vm.path,
                    summary = if (vm.selection.isEmpty()) "${vm.entries.size} 项" else "已选 ${vm.selection.size} 项",
                    endActions = {
                        TextButton(text = "上一级", onClick = { vm.up() })
                    },
                )
                HorizontalDivider(modifier = Modifier.padding(start = 16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().padding(8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    TextButton(text = "刷新", onClick = { vm.refreshFiles() })
                    TextButton(text = "上传", onClick = { uploadLauncher.launch(arrayOf("*/*")) })
                    TextButton(text = "新建文件夹", onClick = { showMkdir = true })
                    TextButton(text = "删除", onClick = { vm.deleteSelected() })
                }
                if (vm.selection.isNotEmpty()) {
                    HorizontalDivider(modifier = Modifier.padding(start = 16.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(8.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                    ) {
                        TextButton(text = "取消选择", onClick = { vm.clearSelection() })
                        TextButton(
                            text = "下载选中项",
                            onClick = {
                                val first = vm.entries.firstOrNull { it.path in vm.selection }
                                if (first != null) {
                                    pendingDownload = first
                                    downloadLauncher.launch(first.name)
                                }
                            },
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                        )
                    }
                }
            }
        }

        item { SmallTitle("文件") }
        if (!vm.connected) {
            item {
                Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                    BasicComponent(title = "未连接设备", summary = "先到「投屏」或「更多 → 设备」里连接")
                }
            }
        } else if (vm.entries.isEmpty() && !vm.fileBusy) {
            item {
                Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                    BasicComponent(title = "空目录", summary = "点「上传」把文件传进去")
                }
            }
        } else {
            items(vm.entries, key = { it.path }) { f ->
                Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp)) {
                    androidx.compose.foundation.layout.Box(
                        modifier = Modifier.clickable {
                            if (f.isDir) vm.enter(f.path) else {
                                pendingDownload = f
                                downloadLauncher.launch(f.name)
                            }
                        },
                    ) {
                        BasicComponent(
                            title = (if (f.isDir) "📁 " else "📄 ") + f.name,
                            summary = if (f.isDir) "目录" else humanSize(f.size),
                            endActions = {
                                Row {
                                    TextButton(
                                        text = if (f.path in vm.selection) "已选" else "选择",
                                        onClick = { vm.toggleSelect(f) },
                                        colors = if (f.path in vm.selection) ButtonDefaults.textButtonColorsPrimary()
                                        else ButtonDefaults.textButtonColors(),
                                    )
                                    TextButton(
                                        text = "重命名",
                                        onClick = { renameTarget = f; showRename = true },
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(24.dp)) }
    }

    // 新建文件夹
    val mkdirState = rememberTextFieldState()
    OverlayDialog(
        show = showMkdir,
        title = "新建文件夹",
        summary = "将在 ${vm.path} 下创建",
        onDismissRequest = { showMkdir = false },
    ) {
        Column {
            TextField(state = mkdirState, label = "文件夹名", lineLimits = TextFieldLineLimits.SingleLine)
            Spacer(modifier = Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(text = "取消", onClick = { showMkdir = false }, modifier = Modifier.weight(1f))
                TextButton(
                    text = "创建",
                    onClick = {
                        val name = mkdirState.text.toString().trim()
                        if (name.isNotEmpty()) {
                            vm.mkdir(name) { ok -> vm.addLog(if (ok) "已创建 $name" else "创建失败") }
                        }
                        showMkdir = false
                    },
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    // 重命名
    val renameState = rememberTextFieldState(renameTarget?.name ?: "")
    OverlayDialog(
        show = showRename,
        title = "重命名",
        summary = renameTarget?.path,
        onDismissRequest = { showRename = false },
    ) {
        Column {
            TextField(state = renameState, label = "新名称", lineLimits = TextFieldLineLimits.SingleLine)
            Spacer(modifier = Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(text = "取消", onClick = { showRename = false }, modifier = Modifier.weight(1f))
                TextButton(
                    text = "确定",
                    onClick = {
                        val t = renameTarget
                        val name = renameState.text.toString().trim()
                        if (t != null && name.isNotEmpty()) {
                            vm.rename(t, name) { ok -> vm.addLog(if (ok) "已重命名" else "重命名失败") }
                        }
                        showRename = false
                    },
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
