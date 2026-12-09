package io.github.catblackwaste.mibridge.ui

import android.graphics.Point
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.catblackwaste.mibridge.BridgeViewModel
import io.github.catblackwaste.mibridge.LinkState
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun MirrorScreen(vm: BridgeViewModel, padding: PaddingValues) {
    val ctx = LocalContext.current
    var surfaceReady by remember { mutableStateOf(false) }
    val surfaceRef = remember { mutableStateOf<android.view.Surface?>(null) }
    var viewSize by remember { mutableStateOf(Point(1080, 2400)) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(padding),
        contentPadding = PaddingValues(bottom = 16.dp),
    ) {
        item {
            SmallTitle("连接")
        }
        item {
            Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                when (val s = vm.link) {
                    is LinkState.Idle -> BasicComponent(
                        title = "未连接",
                        summary = "在「更多 → 设备」里填好 IP 和端口后点连接",
                        endActions = {
                            TextButton(
                                text = "连接",
                                onClick = { vm.connect(ctx) },
                                colors = ButtonDefaults.textButtonColorsPrimary(),
                            )
                        },
                    )
                    is LinkState.Busy -> BasicComponent(title = "连接中", summary = s.message)
                    is LinkState.Ready -> BasicComponent(
                        title = "已连接",
                        summary = s.info,
                        endActions = {
                            TextButton(text = "断开", onClick = { vm.disconnect() })
                        },
                    )
                    is LinkState.Failed -> BasicComponent(
                        title = "连接失败",
                        summary = s.message,
                        endActions = {
                            TextButton(
                                text = "重试",
                                onClick = { vm.connect(ctx) },
                                colors = ButtonDefaults.textButtonColorsPrimary(),
                            )
                        },
                    )
                }
            }
        }

        item { SmallTitle("画面") }

        item {
            Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(9f / 19.5f)
                        .background(MiuixTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center,
                ) {
                    if (vm.connected) {
                        AndroidView(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(vm.mirrorWidth, vm.mirrorHeight) {
                                    val devW = vm.mirrorWidth.coerceAtLeast(1)
                                    val devH = vm.mirrorHeight.coerceAtLeast(1)
                                    detectTapGestures { offset ->
                                        val sx = offset.x / size.width * devW
                                        val sy = offset.y / size.height * devH
                                        vm.tap(sx, sy)
                                    }
                                }
                                .pointerInput(vm.mirrorWidth, vm.mirrorHeight) {
                                    val devW = vm.mirrorWidth.coerceAtLeast(1)
                                    val devH = vm.mirrorHeight.coerceAtLeast(1)
                                    var start = androidx.compose.ui.geometry.Offset.Zero
                                    var end = androidx.compose.ui.geometry.Offset.Zero
                                    detectDragGestures(
                                        onDragStart = { start = it; end = it },
                                        onDrag = { change, _ -> end = change.position; change.consume() },
                                        onDragEnd = {
                                            val dist = (end - start).getDistance()
                                            if (dist > 24f) {
                                                vm.swipe(
                                                    start.x / size.width * devW,
                                                    start.y / size.height * devH,
                                                    end.x / size.width * devW,
                                                    end.y / size.height * devH,
                                                )
                                            }
                                        },
                                    )
                                },
                            factory = { c ->
                                SurfaceView(c).apply {
                                    holder.addCallback(object : SurfaceHolder.Callback {
                                        override fun surfaceCreated(h: SurfaceHolder) {
                                            surfaceRef.value = h.surface
                                            surfaceReady = true
                                        }

                                        override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, ht: Int) {
                                            viewSize = Point(w, ht)
                                        }

                                        override fun surfaceDestroyed(h: SurfaceHolder) {
                                            surfaceRef.value = null
                                            surfaceReady = false
                                        }
                                    })
                                }
                            },
                        )
                    } else {
                        Text("连接设备后开始投屏", style = MiuixTheme.textStyles.body1)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextButton(
                        text = if (vm.mirror != null) "停止" else "投屏",
                        onClick = {
                            if (vm.mirror != null) {
                                vm.stopMirror()
                            } else {
                                val s = surfaceRef.value
                                if (s != null && surfaceReady) vm.startMirror(ctx, s, 1600, 60)
                                else vm.addLog("画面还没准备好")
                            }
                        },
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        item { SmallTitle("远程按键") }

        item {
            Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                Row(modifier = Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    TextButton(text = "返回", onClick = { vm.key(KeyEvent.KEYCODE_BACK) })
                    TextButton(text = "主页", onClick = { vm.key(KeyEvent.KEYCODE_HOME) })
                    TextButton(text = "多任务", onClick = { vm.key(KeyEvent.KEYCODE_APP_SWITCH) })
                    TextButton(text = "电源", onClick = { vm.key(KeyEvent.KEYCODE_POWER) })
                }
                HorizontalDivider()
                Row(modifier = Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    TextButton(text = "音量+", onClick = { vm.key(KeyEvent.KEYCODE_VOLUME_UP) })
                    TextButton(text = "音量-", onClick = { vm.key(KeyEvent.KEYCODE_VOLUME_DOWN) })
                    TextButton(text = "通知栏", onClick = { vm.sendControl { io.github.catblackwaste.mibridge.mirror.Control.expandNotificationPanel(it) } })
                    TextButton(text = "截屏", onClick = { vm.screenshot(ctx) { f -> vm.addLog("截屏: ${f?.absolutePath ?: "失败"}") } })
                }
            }
        }

        if (vm.mirrorLog.isNotEmpty()) {
            item { SmallTitle("投屏日志") }
            items(vm.mirrorLog.takeLast(12)) { line ->
                Text(
                    line,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                    style = MiuixTheme.textStyles.footnote1,
                )
            }
        }

        item { Spacer(modifier = Modifier.height(24.dp)) }
    }

    DisposableEffect(Unit) {
        onDispose { vm.stopMirror() }
    }
}
