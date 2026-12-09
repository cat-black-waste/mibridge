package io.github.catblackwaste.mibridge.core

import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.security.spec.RSAPrivateKeySpec
import java.security.spec.RSAPublicKeySpec
import java.util.Base64

/**
 * Android 的 adb 公钥是自定义结构（system/core/libcrypto_utils/android_pubkey.c）：
 *
 *   struct RSAPublicKey {
 *       uint32_t modulus_size_words;   // 64
 *       uint32_t n0inv;                // -1/n[0] mod 2^32
 *       uint8_t  modulus[256];         // 小端
 *       uint8_t  rr[256];              // 2^4096 mod n，小端
 *       uint32_t exponent;
 *   };  // 共 524 字节
 *
 * Base64 之后接 " user@host"，和 ~/.android/adbkey.pub 一致。
 */
object AdbKey {

    const val KEY_NAME = "adbkey"

    private const val MODULUS_BYTES = 256
    private const val ENCODED_SIZE = 524

    data class Key(
        val privateExponent: BigInteger,
        val modulus: BigInteger,
        val publicExponent: BigInteger,
        val publicKeyB64: String,
    )

    fun generate(): Key {
        val gen = KeyPairGenerator.getInstance("RSA")
        gen.initialize(2048)
        return fromPair(gen.generateKeyPair())
    }

    fun fromPair(pair: KeyPair): Key {
        val pub = pair.public as RSAPublicKey
        return Key(
            privateExponent = (pair.private as java.security.interfaces.RSAPrivateKey).privateExponent,
            modulus = pub.modulus,
            publicExponent = pub.publicExponent,
            publicKeyB64 = Base64.getEncoder().encodeToString(androidEncoded(pub)),
        )
    }

    /** 从已保存的私钥指数 + 模数还原（Android Keystore 之外，纯内存使用）。 */
    fun restore(privExp: String, mod: String, pubExp: String, pubB64: String): Key = Key(
        privateExponent = BigInteger(privExp, 16),
        modulus = BigInteger(mod, 16),
        publicExponent = BigInteger(pubExp, 16),
        publicKeyB64 = pubB64,
    )

    fun privateKeySpec(key: Key): RSAPrivateKeySpec =
        RSAPrivateKeySpec(key.modulus, key.privateExponent)

    fun publicKeySpec(key: Key): RSAPublicKeySpec =
        RSAPublicKeySpec(key.modulus, key.publicExponent)

    /** 用 SHA1withRSA (PKCS#1 v1.5) 对设备给的 token 签名。 */
    fun signToken(key: Key, token: ByteArray): ByteArray {
        val kf = KeyFactory.getInstance("RSA")
        val priv = kf.generatePrivate(privateKeySpec(key))
        val sig = Signature.getInstance("SHA1withRSA")
        sig.initSign(priv)
        sig.update(token)
        return sig.sign()
    }

    fun androidEncoded(pub: RSAPublicKey): ByteArray {
        val n = pub.modulus
        val e = pub.publicExponent
        val nBytes = fixedLittleEndian(n, MODULUS_BYTES)
        val rr = BigInteger.ONE.shiftLeft(4096).mod(n)
        val rrBytes = fixedLittleEndian(rr, MODULUS_BYTES)

        // n0inv = -n[0]^-1 mod 2^32
        val n0 = (nBytes[0].toInt() and 0xff).toLong() or
            ((nBytes[1].toInt() and 0xff).toLong() shl 8) or
            ((nBytes[2].toInt() and 0xff).toLong() shl 16) or
            ((nBytes[3].toInt() and 0xff).toLong() shl 24)
        val big32 = BigInteger.ONE.shiftLeft(32)
        val inv = BigInteger.valueOf(n0 and 0xffffffffL).modInverse(big32)
        val n0inv = big32.subtract(inv).toLong()

        val buf = ByteBuffer.allocate(ENCODED_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(64)
        buf.putInt(n0inv.toInt())
        buf.put(nBytes)
        buf.put(rrBytes)
        buf.putInt(e.toInt())
        return buf.array()
    }

    /** BigInteger 转固定长度小端字节数组（adb 结构要求）。 */
    private fun fixedLittleEndian(value: BigInteger, size: Int): ByteArray {
        var be = value.toByteArray()
        if (be.size > size) be = be.copyOfRange(be.size - size, be.size)
        val le = ByteArray(size)
        for (i in be.indices) {
            le[i] = be[be.size - 1 - i]
        }
        return le
    }

    /** adb 认的公钥行：<base64> <user>@<host> */
    fun publicKeyLine(key: Key): String = "${key.publicKeyB64} mibridge@android"
}
