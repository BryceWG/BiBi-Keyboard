/**
 * 本地 ASR 模型文件完整性校验工具。
 *
 * 归属模块：asr
 */
package com.brycewg.asrkb.asr

import android.content.Context
import com.brycewg.asrkb.R
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

private const val INTEGRITY_PREFS_NAME = "local_model_integrity_cache"

internal sealed class LocalModelCheck<out T> {
    data class Ready<T>(val value: T) : LocalModelCheck<T>()
    object Missing : LocalModelCheck<Nothing>()
    data class IntegrityError(val fileName: String) : LocalModelCheck<Nothing>()
}

internal data class LocalModelFileSpec(
    val name: String,
    val sizeBytes: Long,
    val sha256: String
)

internal fun localModelErrorMessage(
    context: Context,
    check: LocalModelCheck<*>,
    missingResId: Int
): String = when (check) {
    is LocalModelCheck.IntegrityError -> context.getString(
        R.string.error_local_model_integrity_failed,
        check.fileName
    )
    LocalModelCheck.Missing -> context.getString(missingResId)
    is LocalModelCheck.Ready<*> -> ""
}

internal fun requireModelFiles(vararg files: Pair<File, LocalModelFileSpec>): LocalModelCheck<Unit> = requireModelFilesInternal(context = null, files = files)

internal fun requireModelFilesCached(
    context: Context,
    vararg files: Pair<File, LocalModelFileSpec>
): LocalModelCheck<Unit> = requireModelFilesInternal(context = context.applicationContext, files = files)

private fun requireModelFilesInternal(
    context: Context?,
    files: Array<out Pair<File, LocalModelFileSpec>>
): LocalModelCheck<Unit> {
    for ((file, _) in files) {
        if (!file.exists() || !file.isFile) return LocalModelCheck.Missing
    }
    for ((file, spec) in files) {
        val length = runCatching { file.length() }.getOrElse { error ->
            if (error is IOException || error is SecurityException) {
                return LocalModelCheck.IntegrityError(file.name)
            }
            throw error
        }
        if (length != spec.sizeBytes) {
            return LocalModelCheck.IntegrityError(file.name)
        }
        val digest = runCatching { sha256Hex(context, file, spec) }.getOrElse { error ->
            if (error is IOException || error is SecurityException) {
                return LocalModelCheck.IntegrityError(file.name)
            }
            throw error
        }
        if (digest != spec.sha256) {
            return LocalModelCheck.IntegrityError(file.name)
        }
    }
    return LocalModelCheck.Ready(Unit)
}

private data class HashCacheKey(
    val path: String,
    val length: Long,
    val lastModified: Long
)

private val hashCache = ConcurrentHashMap<HashCacheKey, String>()

private fun sha256Hex(context: Context?, file: File, spec: LocalModelFileSpec): String {
    val key = HashCacheKey(
        path = file.absolutePath,
        length = file.length(),
        lastModified = file.lastModified()
    )
    val persistentKey = buildPersistentKey(key, spec)
    val prefs = context?.getSharedPreferences(INTEGRITY_PREFS_NAME, Context.MODE_PRIVATE)
    if (prefs?.getString(persistentKey, null) == spec.sha256) {
        return spec.sha256
    }
    return hashCache.getOrPut(key) {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }.also { hash ->
            if (hash == spec.sha256) {
                prefs?.edit()?.putString(persistentKey, hash)?.apply()
            }
        }
    }
}

private fun buildPersistentKey(key: HashCacheKey, spec: LocalModelFileSpec): String = listOf("v1", key.path, key.length, key.lastModified, spec.name, spec.sha256).joinToString("|")

internal object LocalModelSpecs {
    object XAsr {
        val tokens = LocalModelFileSpec("tokens.txt", 58_806L, "b818a60878b9aae978cbb8ad594acbd403d76d1af2e31ef4197c84e2dbdba27c")
        val encoder = LocalModelFileSpec("encoder-480ms.onnx", 592_968_361L, "0c3454033d249081df124ddcd7adaf3deca07d0b999b26f2ee5d2475d37abc74")
        val decoder = LocalModelFileSpec("decoder-480ms.onnx", 11_309_084L, "3658368d274a5d5fd39a7ac20c46bed0ad9cfea1f0feddef30d5d89797c1f499")
        val joiner = LocalModelFileSpec("joiner-480ms.onnx", 10_260_467L, "03781c98165a2385024c9cecdd2b6b13310d81db23a62c7da420782c2915cf81")
    }

    object Punctuation {
        val model = LocalModelFileSpec("model.int8.onnx", 75_519_198L, "65a3fb9f5ad7bfb96bf69e0dc4481df97f6ee60513c1d94ce981ba6effd524b1")
        val tokens = LocalModelFileSpec("tokens.json", 4_207_480L, "c960ab87bccea4aa15cf49a59f71973c2c330b46668048cd8da253749ec71ee3")
    }
}
