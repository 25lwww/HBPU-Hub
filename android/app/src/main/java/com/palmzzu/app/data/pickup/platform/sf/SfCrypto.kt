package com.palmzzu.app.data.pickup.platform.sf

import com.palmzzu.app.data.pickup.platform.sha1Bytes
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/** 顺丰 kv 信封解密：key=SHA1("iYsM5rKhgq2NNoMX"+k) 前 16 字节，AES/ECB/PKCS5Padding。 */
internal object SfCrypto {
    private const val K_PREFIX = "iYsM5rKhgq2NNoMX"

    fun decryptKv(k: String, v: String): String {
        val key = sha1Bytes(K_PREFIX + k).copyOf(16)
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"))
        val plain = cipher.doFinal(java.util.Base64.getDecoder().decode(v))
        return String(plain, Charsets.UTF_8)
    }
}