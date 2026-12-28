package com.runtempo.android.netease

import android.util.Base64
import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 网易云音乐 WEAPI / EAPI 协议加密与 Cookie 解析工具（与桌面端 netease_crypto.py 1:1 保持一致）。
 */
object NetEaseCrypto {

    const val PRESET_KEY = "0CoJUm6Qyw8W8jud"
    const val IV = "0102030405060708"
    const val RSA_MODULUS =
        "00e0b509f6259df8642dbc35662901477df22677ec152b5ff68ace615bb7b725" +
            "152b3ab17a876aea8a5aa76d2e417629ec4ee341f56135fccf695280104e0312" +
            "ecbda92557c93870114af6c9d05c4f7f0c3685b7a46bee255932575cce10b424" +
            "d813cfe4875d3e82047b97ddef52741d546b8e289dc6935b3ece0462db0a22b8e7"
    const val RSA_EXPONENT = 0x10001
    const val EAPI_KEY = "e82ckenh8dichen8"

    private const val KEY_ALPHABET = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
    private val secureRandom = SecureRandom()

    private fun aesCbcEncrypt(plaintext: ByteArray, key: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key, "AES"),
            IvParameterSpec(IV.toByteArray(Charsets.US_ASCII))
        )
        val encrypted = cipher.doFinal(plaintext)
        return Base64.encode(encrypted, Base64.NO_WRAP)
    }

    fun weapiEncrypt(payloadJson: String): Map<String, String> {
        val text = payloadJson.toByteArray(Charsets.UTF_8)
        val sb = StringBuilder(16)
        repeat(16) {
            sb.append(KEY_ALPHABET[secureRandom.nextInt(KEY_ALPHABET.length)])
        }
        val secretKey = sb.toString()

        val first = aesCbcEncrypt(text, PRESET_KEY.toByteArray(Charsets.US_ASCII))
        val params = aesCbcEncrypt(first, secretKey.toByteArray(Charsets.US_ASCII))

        val reversedBytes = secretKey.reversed().toByteArray(Charsets.US_ASCII)
        val encInt = BigInteger(1, reversedBytes)
            .modPow(BigInteger.valueOf(RSA_EXPONENT.toLong()), BigInteger(RSA_MODULUS, 16))
        val encSecKey = encInt.toString(16).padStart(256, '0')

        return mapOf(
            "params" to String(params, Charsets.US_ASCII),
            "encSecKey" to encSecKey
        )
    }

    fun eapiEncrypt(apiPath: String, payloadJson: String): Map<String, String> {
        val md5Input = "nobody${apiPath}use${payloadJson}md5forencrypt"
        val digest = md5Hex(md5Input)
        val raw = "$apiPath-36cd479b6b5-$payloadJson-36cd479b6b5-$digest"
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(EAPI_KEY.toByteArray(Charsets.US_ASCII), "AES"))
        val encrypted = cipher.doFinal(raw.toByteArray(Charsets.UTF_8))
        val hexUpper = encrypted.joinToString("") { "%02X".format(it) }
        return mapOf("params" to hexUpper)
    }

    private fun md5Hex(input: String): String {
        val md = MessageDigest.getInstance("MD5")
        val bytes = md.digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun parseCookieString(cookieStr: String?): MutableMap<String, String> {
        val map = linkedMapOf<String, String>()
        if (cookieStr.isNullOrBlank()) return map
        for (part in cookieStr.split(";")) {
            val chunk = part.trim()
            val eqIdx = chunk.indexOf('=')
            if (eqIdx <= 0) continue
            val k = chunk.substring(0, eqIdx).trim()
            val v = chunk.substring(eqIdx + 1).trim()
            if (k.isNotEmpty()) map[k] = v
        }
        return map
    }

    fun formatCookieMap(cookies: Map<String, String>): String =
        cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }
}
