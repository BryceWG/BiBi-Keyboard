// VoxLock model packages and installation via the GitHub download sources.
package com.brycewg.asrkb.asr

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.OutputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal enum class VoxLockModel(
    val id: String,
    val archiveBytes: Long,
    val sha256: String,
    val threads: Int,
    val chunkMillis: Int
) {
    Distilled(
        id = "sherpa-onnx-voxlock-distill-int8",
        archiveBytes = 28673845,
        sha256 = "8907aa1f30069e70d5822967caddc7c51d980abcc797681c36c3a37b034e8cd0",
        threads = 1,
        chunkMillis = 40
    ),
    Official(
        id = "sherpa-onnx-voxlock-int8",
        archiveBytes = 69664326,
        sha256 = "cb63b80b9befe00b1067fa3ff7027d538dc5c6725809c13ca885445ac1cba69f",
        threads = 2,
        chunkMillis = 80
    );

    val url: String
        get() = "https://github.com/BryceWG/BiBi-Keyboard/releases/download/models/$id.zip"

    fun directory(context: Context): File = File(File(context.noBackupFilesDir, "voxlock"), id)

    fun isInstalled(context: Context): Boolean = files.all { File(directory(context), it).isFile }

    suspend fun importArchive(context: Context, uri: Uri) = withContext(Dispatchers.IO) {
        val zip = File.createTempFile("voxlock-import-", ".zip", context.cacheDir)
        try {
            checkNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                zip.outputStream().buffered().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var copied = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        copied += count
                        check(copied <= archiveBytes)
                        output.write(buffer, 0, count)
                    }
                }
            }
            installArchive(context, zip)
        } finally {
            zip.delete()
        }
    }

    suspend fun installArchive(context: Context, zip: File, onProgress: (Int) -> Unit = {}) = withContext(Dispatchers.IO) {
        if (isInstalled(context)) return@withContext
        check(zip.length() == archiveBytes) { "VoxLock archive size mismatch" }
        val digest = MessageDigest.getInstance("SHA-256")
        zip.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        check(digest.digest().joinToString("") { "%02x".format(it) } == sha256) { "VoxLock archive checksum mismatch" }

        val target = directory(context)
        val root = checkNotNull(target.parentFile)
        root.mkdirs()
        val unpacked = Files.createTempDirectory(root.toPath(), "install-").toFile()
        try {
            ZipFile(zip).use { archive ->
                files.forEachIndexed { index, name ->
                    currentCoroutineContext().ensureActive()
                    val entry = requireNotNull(archive.getEntry("$id/$name"))
                    File(unpacked, name).outputStream().buffered().use { output ->
                        archive.getInputStream(entry).use { it.copyTo(output) }
                        if (this@VoxLockModel == Distilled) {
                            appendDistilledMetadata(output, if (name == ENROLL_FILE) "enroll" else "chunk")
                        }
                    }
                    onProgress((index + 1) * 100 / files.size)
                }
            }
            currentCoroutineContext().ensureActive()
            check(unpacked.renameTo(target) || isInstalled(context)) { "Failed to install VoxLock model" }
        } finally {
            unpacked.deleteRecursively()
        }
    }

    companion object {
        const val ENROLL_FILE = "enroll.onnx"
        const val CHUNK_FILE = "chunk_int8.onnx"
        private val files = listOf(ENROLL_FILE, CHUNK_FILE)

        fun fromId(id: String?): VoxLockModel = entries.find { it.id == id } ?: Distilled
    }
}

// ONNX ModelProto.metadata_props (field 14) is repeated. The verified distill
// archive lacks Sherpa's metadata, so append entries without reading the graph.
private fun appendDistilledMetadata(output: OutputStream, role: String) {
    val metadata = mutableMapOf(
        "model_type" to "voxlock",
        "model_role" to role,
        "version" to "2",
        "sample_rate" to "16000",
        "n_fft" to "512",
        "hop_length" to "128",
        "window_length" to "512",
        "window_type" to "hann",
        "voice_sample_seconds" to "3"
    )
    if (role == "chunk") {
        metadata["state_shape"] = "4,32,128"
        metadata["frames_per_chunk"] = "100"
        metadata["output_gain"] = "-0.5"
    }
    metadata.forEach { (key, value) ->
        val keyBytes = key.encodeToByteArray()
        val valueBytes = value.encodeToByteArray()
        output.write((14 shl 3) or 2)
        output.write(keyBytes.size + valueBytes.size + 4)
        output.write(0x0a)
        output.write(keyBytes.size)
        output.write(keyBytes)
        output.write(0x12)
        output.write(valueBytes.size)
        output.write(valueBytes)
    }
}
