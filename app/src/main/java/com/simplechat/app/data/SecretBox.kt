package com.simplechat.app.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 小段敏感数据的加密盒（当前只服务 API Key）。
 *
 * **为什么自己写而不用 `androidx.security:security-crypto`**：
 * 那个库（`EncryptedSharedPreferences`）已经停止维护，且它是"把整份
 * SharedPreferences 加密"，而我们只需要保护**一个字符串** ——
 * 用它等于为一行数据引入一套存储层。直接用 Keystore 反而更短、更透明。
 *
 * 方案：Keystore 里生成一个**不可导出**的 AES-256 密钥，用它做 AES-GCM 加密。
 * 密钥永不离开 Keystore（连 root 也导不出），密文里带上 GCM 的随机 IV。
 *
 * ```
 * 存储格式:  base64( IV(12B) || 密文 || GCM Tag(16B) )
 * ```
 *
 * 密钥丢了（用户清除应用数据 / 换机）→ 密文解不开 → [decrypt] 返回空串，
 * 用户重新填一次 Key 即可。**不会崩，也不会把密文当 Key 发出去**。
 */
internal object SecretBox {

    private const val KEYSTORE = "AndroidKeyStore"
    private const val ALIAS = "simplechat.api_key.v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    /** GCM 认证标签长度（位）。 */
    private const val TAG_BITS = 128

    /** GCM 推荐 IV 长度（字节），Android Keystore 默认也是 12。 */
    private const val IV_BYTES = 12

    /** 解密 LRU 上限，覆盖多服务商 API Key、长期记忆、媒体、余额与多 MCP Token 避免抖动。 */
    private const val CACHE_CAPACITY = 32

    private val keyLock = Any()
    private val cacheLock = Any()

    @Volatile
    private var cachedKey: SecretKey? = null

    /**
     * 最近解密结果的同步 LRU 缓存。
     *
     * `SettingsStore.flow`、`MemoryStore` 等会高频读取各自密文，而 Keystore 调用要过 Binder，
     * 比纯内存读贵几个数量级。仅缓存非空明文，绝不缓存解密失败的空串。
     */
    private val decryptionCache = object : java.util.LinkedHashMap<String, String>(CACHE_CAPACITY + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
            size > CACHE_CAPACITY
    }

    /** 加密。失败返回 null（此时调用方**不应**回落成明文存储）。 */
    fun encrypt(plainText: String): String? = runCatching {
        withSecretKey { key ->
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val body = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
            // IV 由 Keystore 每次随机生成，随密文一起存
            Base64.encodeToString(cipher.iv + body, Base64.NO_WRAP)
        }
    }.getOrNull()

    /** 解密。解不开（密钥失效 / 数据损坏）返回空串，绝不抛。 */
    fun decrypt(cipherText: String): String {
        if (cipherText.isEmpty()) return ""
        synchronized(cacheLock) {
            decryptionCache[cipherText]
        }?.let { return it }

        val plain = runCatching {
            val raw = Base64.decode(cipherText, Base64.NO_WRAP)
            if (raw.size <= IV_BYTES) return@runCatching ""

            withSecretKey { key ->
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(
                    Cipher.DECRYPT_MODE,
                    key,
                    GCMParameterSpec(TAG_BITS, raw, 0, IV_BYTES),
                )
                String(cipher.doFinal(raw, IV_BYTES, raw.size - IV_BYTES), Charsets.UTF_8)
            }
        }.getOrDefault("")

        if (plain.isNotEmpty()) {
            synchronized(cacheLock) {
                decryptionCache[cipherText] = plain
            }
        }
        return plain
    }

    /** Binary AES-256-GCM format: IV(12B) || ciphertext || GCM Tag(16B). Returns null on failure (never fallback to plaintext). */
    fun encryptBytes(plainBytes: ByteArray): ByteArray? = runCatching {
        withSecretKey { key ->
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val body = cipher.doFinal(plainBytes)
            cipher.iv + body
        }
    }.getOrNull()

    /** Returns null on decryption/integrity failure (caller MUST fail closed and never overwrite unreadable disk state). */
    fun decryptBytes(cipherBytes: ByteArray): ByteArray? {
        if (cipherBytes.size <= IV_BYTES + (TAG_BITS / 8)) return null
        return runCatching {
            withSecretKey { key ->
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(
                    Cipher.DECRYPT_MODE,
                    key,
                    GCMParameterSpec(TAG_BITS, cipherBytes, 0, IV_BYTES),
                )
                cipher.doFinal(cipherBytes, IV_BYTES, cipherBytes.size - IV_BYTES)
            }
        }.getOrNull()
    }

    /** 复用进程内缓存的 Keystore 句柄；遇到 Keystore 句柄失效异常时清缓存重试一次。 */
    private inline fun <T> withSecretKey(block: (SecretKey) -> T): T {
        val cached = cachedKey
        if (cached != null) {
            try {
                return block(cached)
            } catch (_: Exception) {
                synchronized(keyLock) {
                    if (cachedKey === cached) cachedKey = null
                }
            }
        }
        return block(secretKey())
    }

    /** Keystore 里的密钥，没有就现生成一个（加锁防止冷启动并发双生成覆盖密钥）。 */
    private fun secretKey(): SecretKey {
        cachedKey?.let { return it }
        return synchronized(keyLock) {
            cachedKey?.let { return it }
            val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
            val resolved = (keyStore.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey
                ?: run {
                    val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
                    generator.init(
                        KeyGenParameterSpec.Builder(
                            ALIAS,
                            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                        )
                            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                            .setKeySize(256)
                            // 不要求用户认证：要求的话每次发请求前都得弹指纹，
                            // 对一个"点开就能写"的 App 是灾难
                            .setUserAuthenticationRequired(false)
                            .build(),
                    )
                    generator.generateKey()
                }
            cachedKey = resolved
            resolved
        }
    }
}
