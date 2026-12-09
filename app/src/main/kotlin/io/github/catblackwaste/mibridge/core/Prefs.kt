package io.github.catblackwaste.mibridge.core

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID

@Serializable
data class DeviceProfile(
    val id: String = UUID.randomUUID().toString(),
    val alias: String = "小米设备",
    val host: String = "192.168.1.44",
    val port: Int = 5555,
)

@Serializable
private data class DeviceBook(val devices: List<DeviceProfile> = emptyList())

private val json = Json { ignoreUnknownKeys = true; prettyPrint = false }

/** 连接配置与 adb 密钥的本地持久化。 */
object Prefs {

    private const val SP = "mibridge.prefs"
    private const val K_DEVICES = "devices"
    private const val K_PRIV = "key.priv"
    private const val K_MOD = "key.mod"
    private const val K_PUBEXP = "key.pubexp"
    private const val K_PUBB64 = "key.pubb64"

    private fun sp(ctx: Context) = ctx.getSharedPreferences(SP, Context.MODE_PRIVATE)

    fun loadDevices(ctx: Context): List<DeviceProfile> {
        val raw = sp(ctx).getString(K_DEVICES, null) ?: return listOf(DeviceProfile())
        return runCatching { json.decodeFromString<DeviceBook>(raw).devices }
            .getOrDefault(listOf(DeviceProfile()))
            .ifEmpty { listOf(DeviceProfile()) }
    }

    fun saveDevices(ctx: Context, devices: List<DeviceProfile>) {
        sp(ctx).edit().putString(K_DEVICES, json.encodeToString(DeviceBook.serializer(), DeviceBook(devices)))
            .apply()
    }

    /** 首次调用生成 RSA 2048 并保存；之后复用，保证设备侧授权一次长期有效。 */
    fun adbKey(ctx: Context): AdbKey.Key {
        val p = sp(ctx)
        val priv = p.getString(K_PRIV, null)
        val mod = p.getString(K_MOD, null)
        val pubExp = p.getString(K_PUBEXP, null)
        val pubB64 = p.getString(K_PUBB64, null)
        if (priv != null && mod != null && pubExp != null && pubB64 != null) {
            return AdbKey.restore(priv, mod, pubExp, pubB64)
        }
        val key = AdbKey.generate()
        p.edit()
            .putString(K_PRIV, key.privateExponent.toString(16))
            .putString(K_MOD, key.modulus.toString(16))
            .putString(K_PUBEXP, key.publicExponent.toString(16))
            .putString(K_PUBB64, key.publicKeyB64)
            .apply()
        return key
    }

    fun resetKey(ctx: Context) {
        sp(ctx).edit().remove(K_PRIV).remove(K_MOD).remove(K_PUBEXP).remove(K_PUBB64).apply()
    }
}
