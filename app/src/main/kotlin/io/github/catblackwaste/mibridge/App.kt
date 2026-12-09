package io.github.catblackwaste.mibridge

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.basic.Sidebar
import top.yukonga.miuix.kmp.icon.extended.Home
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import io.github.catblackwaste.mibridge.ui.FilesScreen
import io.github.catblackwaste.mibridge.ui.MirrorScreen
import io.github.catblackwaste.mibridge.ui.MoreScreen

private val titles = listOf("投屏控制", "文件管理", "更多")

@Composable
fun BridgeApp(
    mode: ColorSchemeMode,
    onModeChange: (ColorSchemeMode) -> Unit,
) {
    val vm: BridgeViewModel = viewModel()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    remember(vm) { vm.init(ctx); vm }

    var tab by rememberSaveable { mutableIntStateOf(0) }

    Scaffold(
        topBar = { TopAppBar(title = titles[tab], expandable = false) },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    icon = MiuixIcons.Home,
                    label = "投屏",
                )
                NavigationBarItem(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    icon = MiuixIcons.Basic.Sidebar,
                    label = "文件",
                )
                NavigationBarItem(
                    selected = tab == 2,
                    onClick = { tab = 2 },
                    icon = MiuixIcons.Info,
                    label = "更多",
                )
            }
        },
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize()) {
            when (tab) {
                0 -> MirrorScreen(vm, innerPadding)
                1 -> FilesScreen(vm, innerPadding)
                else -> MoreScreen(vm, innerPadding, mode, onModeChange)
            }
        }
    }
}
