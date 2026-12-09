package io.github.catblackwaste.mibridge.mirror

import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * scrcpy 控制消息编码（对齐 scrcpy v5 的 control_msg.c）。
 *
 * 直接发送「[type(1)][payload]」，没有外层长度前缀。
 */
object Control {

    const val TYPE_INJECT_KEYCODE = 0
    const val TYPE_INJECT_TEXT = 1
    const val TYPE_INJECT_TOUCH_EVENT = 2
    const val TYPE_INJECT_SCROLL_EVENT = 3
    const val TYPE_BACK_OR_SCREEN_ON = 4
    const val TYPE_EXPAND_NOTIFICATION_PANEL = 5
    const val TYPE_EXPAND_SETTINGS_PANEL = 6
    const val TYPE_COLLAPSE_PANELS = 7
    const val TYPE_GET_CLIPBOARD = 8
    const val TYPE_SET_CLIPBOARD = 9
    const val TYPE_SET_DISPLAY_POWER = 10
    const val TYPE_ROTATE_DEVICE = 11

    const val ACTION_DOWN = 0
    const val ACTION_UP = 1
    const val ACTION_MOVE = 2

    private const val POINTER_FINGER = -2L

    fun touch(
        out: OutputStream,
        action: Int,
        x: Int,
        y: Int,
        screenWidth: Int,
        screenHeight: Int,
        pressure: Float = if (action == ACTION_UP) 0f else 1f,
        actionButton: Int = 0,
        buttons: Int = 0,
        pointerId: Long = POINTER_FINGER,
    ) {
        val buf = ByteBuffer.allocate(32).order(ByteOrder.BIG_ENDIAN)
        buf.put(TYPE_INJECT_TOUCH_EVENT.toByte())
        buf.put(action.toByte())
        buf.putLong(pointerId)
        buf.putInt(x)
        buf.putInt(y)
        buf.putShort(screenWidth.toShort())
        buf.putShort(screenHeight.toShort())
        buf.putShort((pressure.coerceIn(0f, 1f) * 65535f).toInt().toShort())
        buf.putInt(actionButton)
        buf.putInt(buttons)
        send(out, buf.array())
    }

    fun keycode(out: OutputStream, action: Int, keycode: Int, repeat: Int = 0, metaState: Int = 0) {
        val buf = ByteBuffer.allocate(14).order(ByteOrder.BIG_ENDIAN)
        buf.put(TYPE_INJECT_KEYCODE.toByte())
        buf.put(action.toByte())
        buf.putInt(keycode)
        buf.putInt(repeat)
        buf.putInt(metaState)
        send(out, buf.array())
    }

    fun text(out: OutputStream, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        val buf = ByteBuffer.allocate(1 + 4 + bytes.size).order(ByteOrder.BIG_ENDIAN)
        buf.put(TYPE_INJECT_TEXT.toByte())
        buf.putInt(bytes.size)
        buf.put(bytes)
        send(out, buf.array())
    }

    fun scroll(
        out: OutputStream,
        x: Int,
        y: Int,
        screenWidth: Int,
        screenHeight: Int,
        hScroll: Float,
        vScroll: Float,
        buttons: Int = 0,
    ) {
        val buf = ByteBuffer.allocate(21).order(ByteOrder.BIG_ENDIAN)
        buf.put(TYPE_INJECT_SCROLL_EVENT.toByte())
        buf.putInt(x)
        buf.putInt(y)
        buf.putShort(screenWidth.toShort())
        buf.putShort(screenHeight.toShort())
        buf.putShort(normScroll(hScroll))
        buf.putShort(normScroll(vScroll))
        buf.putInt(buttons)
        send(out, buf.array())
    }

    fun backOrScreenOn(out: OutputStream, action: Int) {
        send(out, byteArrayOf(TYPE_BACK_OR_SCREEN_ON.toByte(), action.toByte()))
    }

    fun expandNotificationPanel(out: OutputStream) = send(out, byteArrayOf(TYPE_EXPAND_NOTIFICATION_PANEL.toByte()))

    fun expandSettingsPanel(out: OutputStream) = send(out, byteArrayOf(TYPE_EXPAND_SETTINGS_PANEL.toByte()))

    fun collapsePanels(out: OutputStream) = send(out, byteArrayOf(TYPE_COLLAPSE_PANELS.toByte()))

    fun setDisplayPower(out: OutputStream, on: Boolean) {
        send(out, byteArrayOf(TYPE_SET_DISPLAY_POWER.toByte(), if (on) 1 else 0))
    }

    fun rotateDevice(out: OutputStream) = send(out, byteArrayOf(TYPE_ROTATE_DEVICE.toByte()))

    fun setClipboard(out: OutputStream, text: String, paste: Boolean = false) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        val buf = ByteBuffer.allocate(1 + 8 + 1 + 4 + bytes.size).order(ByteOrder.BIG_ENDIAN)
        buf.put(TYPE_SET_CLIPBOARD.toByte())
        buf.putLong(System.nanoTime())
        buf.put(if (paste) 1 else 0)
        buf.putInt(bytes.size)
        buf.put(bytes)
        send(out, buf.array())
    }

    /** scrcpy 把 [-16,16] 映射成 i16 定点数（-1..1 * 32767）。 */
    private fun normScroll(v: Float): Short {
        val n = (v / 16f).coerceIn(-1f, 1f)
        return (n * 32767f).toInt().toShort()
    }

    private fun send(out: OutputStream, data: ByteArray) {
        out.write(data)
        out.flush()
    }
}
