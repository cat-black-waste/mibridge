package io.github.catblackwaste.mibridge.ui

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
import io.github.catblackwaste.mibridge.core.DeviceProfile
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun MoreScreen(
    vm: BridgeViewModel,
    padding: PaddingValues,
    mode: ColorSchemeMode,
    onModeChange: (ColorSchemeMode) -> Unit,
) {
    val ctx = LocalContext.current
    var showDevice by remember { mutableStateOf(false) }
    var showApps by remember { mutableStateOf(false) }
    var apps by remember { mutableStateOf<List<String>>(emptyList()) }
    var showShell by remember { mutableStateOf(false) }
    var shellOut by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(padding),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item { SmallTitle("设备") }
        item {
            Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                BasicComponent(
                    title = vm.current?.alias ?: "未选择",
                    summary = vm.current?.let { "${it.host}:${it.port}" } ?: "点这里配置",
                    endActions = { TextButton(text = "编辑", onClick = { showDevice = true }) },
                )
                HorizontalDivider(modifier = Modifier.padding(start = 16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().padding(8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    TextButton(
                        text = if (vm.connected) "断开" else "连接",
                        onClick = { if (vm.connected) vm.disconnect() else vm.connect(ctx) },
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                    )
                    TextButton(text = "截图", onClick = { vm.screenshot(ctx) { f -> vm.addLog("截图: ${f?.name ?: "失败"}") } })
                    TextButton(text = "重启设备", onClick = { vm.shell("reboot") { _ -> } })
                    TextButton(text = "无线调试端口", onClick = { vm.shell("setprop service.adb.tcp.port 5555; stop adbd; start adbd") { o -> vm.addLog(o) } })
                }
            }
        }

        item { SmallTitle("工具") }
        item {
            Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                BasicComponent(
                    title = "应用管理",
                    summary = "列出 / 卸载第三方应用",
                    endActions = {
                        TextButton(text = "打开", onClick = {
                            vm.packages { list -> apps = list; showApps = true }
                        })
                    },
                )
                HorizontalDivider(modifier = Modifier.padding(start = 16.dp))
                BasicComponent(
                    title = "命令终端",
                    summary = "在设备上执行 shell",
                    endActions = { TextButton(text = "打开", onClick = { showShell = true }) },
                )
                HorizontalDivider(modifier = Modifier.padding(start = 16.dp))
                BasicComponent(
                    title = "设备信息",
                    summary = "型号 / 版本 / 分辨率 / 电量",
                    endActions = {
                        TextButton(text = "读取", onClick = {
                            vm.shell(
                                "echo 型号: \$(getprop ro.product.model); " +
                                    "echo 版本: \$(getprop ro.build.version.release); " +
                                    "echo 分辨率: \$(wm size | tail -1); " +
                                    "echo 电量: \$(dumpsys battery | grep level); " +
                                    "echo 存储: \$(df -h /sdcard | tail -1)",
                            ) { o -> shellOut = o; showShell = true }
                        })
                    },
                )
            }
        }

        item { SmallTitle("外观") }
        item {
            Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    TextButton(
                        text = "跟随系统",
                        onClick = { onModeChange(ColorSchemeMode.System) },
                        colors = if (mode == ColorSchemeMode.System) ButtonDefaults.textButtonColorsPrimary()
                        else ButtonDefaults.textButtonColors(),
                    )
                    TextButton(
                        text = "浅色",
                        onClick = { onModeChange(ColorSchemeMode.Light) },
                        colors = if (mode == ColorSchemeMode.Light) ButtonDefaults.textButtonColorsPrimary()
                        else ButtonDefaults.textButtonColors(),
                    )
                    TextButton(
                        text = "深色",
                        onClick = { onModeChange(ColorSchemeMode.Dark) },
                        colors = if (mode == ColorSchemeMode.Dark) ButtonDefaults.textButtonColorsPrimary()
                        else ButtonDefaults.textButtonColors(),
                    )
                }
            }
        }

        if (vm.logLines.isNotEmpty()) {
            item { SmallTitle("运行日志") }
            items(vm.logLines.takeLast(30)) { line ->
                Text(
                    line,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                    style = MiuixTheme.textStyles.footnote1,
                )
            }
        }

        item { Spacer(modifier = Modifier.height(24.dp)) }
    }

    // 设备编辑
    val aliasState = rememberTextFieldState(vm.current?.alias ?: "")
    val hostState = rememberTextFieldState(vm.current?.host ?: "")
    val portState = rememberTextFieldState((vm.current?.port ?: 5555).toString())
    OverlayDialog(
        show = showDevice,
        title = "设备连接",
        summary = "填红米/小米手机的 IP 与 adb 端口（无线调试端口，常见 5555）",
        onDismissRequest = { showDevice = false },
    ) {
        Column {
            TextField(state = aliasState, label = "名称", lineLimits = TextFieldLineLimits.SingleLine)
            Spacer(Modifier.height(8.dp))
            TextField(state = hostState, label = "IP 地址", lineLimits = TextFieldLineLimits.SingleLine)
            Spacer(Modifier.height(8.dp))
            TextField(state = portState, label = "端口", lineLimits = TextFieldLineLimits.SingleLine)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(
                    text = "取消",
                    onClick = { showDevice = false },
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = "保存",
                    onClick = {
                        val p = vm.current ?: DeviceProfile()
                        vm.updateProfile(
                            ctx,
                            p.copy(
                                alias = aliasState.text.toString().ifBlank { "小米设备" },
                                host = hostState.text.toString().trim(),
                                port = portState.text.toString().toIntOrNull() ?: 5555,
                            ),
                        )
                        showDevice = false
                    },
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    // 应用列表
    OverlayDialog(
        show = showApps,
        title = "第三方应用",
        summary = "共 ${apps.size} 个",
        onDismissRequest = { showApps = false },
    ) {
        Column {
            LazyColumn(modifier = Modifier.height(360.dp)) {
                items(apps) { pkg ->
                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Text(pkg, style = MiuixTheme.textStyles.footnote1, modifier = Modifier.weight(1f))
                        TextButton(text = "停止", onClick = { vm.shell("am force-stop $pkg") { _ -> } })
                        TextButton(text = "卸载", onClick = {
                            vm.shell("pm uninstall $pkg") { o -> vm.addLog(o) }
                        })
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            TextButton(
                text = "关闭",
                onClick = { showApps = false },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    // 终端
    val shellInput = rememberTextFieldState()
    OverlayDialog(
        show = showShell,
        title = "命令终端",
        summary = "在设备上以 shell 身份执行",
        onDismissRequest = { showShell = false },
    ) {
        Column {
            TextField(state = shellInput, label = "命令", lineLimits = TextFieldLineLimits.SingleLine)
            Spacer(Modifier.height(8.dp))
            LazyColumn(modifier = Modifier.height(260.dp)) {
                items(shellOut.lines()) { l ->
                    Text(l, style = MiuixTheme.textStyles.footnote1)
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(
                    text = "执行",
                    onClick = {
                        val cmd = shellInput.text.toString().trim()
                        if (cmd.isNotEmpty()) vm.shell(cmd) { o -> shellOut = o }
                    },
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = "关闭",
                    onClick = { showShell = false },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
