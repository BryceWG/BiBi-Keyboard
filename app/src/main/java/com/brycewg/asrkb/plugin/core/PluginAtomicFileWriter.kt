// Atomic byte replacement helper shared by plugin storage files.
package com.brycewg.asrkb.plugin.core

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * Writes [bytes] to [target] through a same-directory temp file with fsync and atomic replace.
 * Callers are responsible for their own process-level serialization.
 */
internal fun writeBytesAtomically(target: File, bytes: ByteArray) {
    val parent = target.parentFile ?: throw IOException("Atomic write target has no parent directory")
    if (!parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) {
        throw IOException("Failed to create directory for atomic write")
    }
    val parentPath = parent.toPath()
    var tempPath: Path? = null
    try {
        val createdTemp = Files.createTempFile(parentPath, ".${target.name}.", ".tmp")
        tempPath = createdTemp
        FileOutputStream(createdTemp.toFile()).use { stream ->
            stream.write(bytes)
            stream.flush()
            stream.fd.sync()
        }
        Files.move(
            createdTemp,
            target.toPath(),
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING
        )
        tempPath = null
    } catch (t: Throwable) {
        tempPath?.let { path ->
            try {
                Files.deleteIfExists(path)
            } catch (cleanupError: IOException) {
                t.addSuppressed(cleanupError)
            }
        }
        throw t
    }
}
