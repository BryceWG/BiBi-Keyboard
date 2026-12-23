// Generic local_sherpa model directory resolution, integrity validation, and cleanup.
package com.brycewg.asrkb.plugin.local

import android.content.Context
import android.util.Log
import com.brycewg.asrkb.asr.LocalModelCheck
import com.brycewg.asrkb.asr.LocalModelFileSpec
import com.brycewg.asrkb.asr.plugin.LocalModelVariantSpec
import com.brycewg.asrkb.asr.plugin.LocalSherpaSpec
import com.brycewg.asrkb.asr.requireModelFilesCached
import java.io.File
import java.io.IOException
import java.security.MessageDigest

internal data class ResolvedLocalModel(
    val spec: LocalSherpaSpec,
    val variant: LocalModelVariantSpec,
    val modelDir: File,
    val files: Map<String, File>
) {
    fun fileFor(slot: String): File? = files[slot]

    fun resolveDir(relativePath: String?, slot: String?): File? {
        val base = if (slot != null) {
            fileFor(slot)?.parentFile ?: return null
        } else {
            modelDir
        }
        val cleaned = relativePath?.trim().orEmpty()
        if (cleaned.isEmpty() || cleaned == ".") return base
        return File(base, cleaned)
    }
}

internal object GenericLocalModelResolver {
    private const val TAG = "GenericLocalModelResolver"
    private const val MAX_SEARCH_DEPTH = 6
    private const val MAX_NESTED_FILE_DEPTH = 6

    fun baseDir(context: Context): File = try {
        context.applicationContext.getExternalFilesDir(null) ?: context.filesDir
    } catch (t: Throwable) {
        Log.w(TAG, "Failed to get external files dir, falling back to filesDir", t)
        context.filesDir
    }

    fun storageRoot(context: Context, spec: LocalSherpaSpec): File = File(baseDir(context), spec.storageRoot)

    fun targetDir(
        context: Context,
        spec: LocalSherpaSpec,
        variant: LocalModelVariantSpec
    ): File {
        val root = storageRoot(context, spec)
        return if (variant.subDir == ".") root else File(root, variant.subDir)
    }

    fun legacyCleanupDirs(context: Context, spec: LocalSherpaSpec): List<File> {
        val base = baseDir(context)
        return spec.legacyCleanupPaths.map { relative -> File(base, relative) }
    }

    fun resolve(
        context: Context,
        spec: LocalSherpaSpec,
        variant: LocalModelVariantSpec
    ): LocalModelCheck<ResolvedLocalModel> = resolveInSearchRoots(context, spec, variant, variantSearchRoots(context, spec, variant))

    fun verifyVariantInDir(
        context: Context,
        spec: LocalSherpaSpec,
        variant: LocalModelVariantSpec,
        root: File
    ): LocalModelCheck<ResolvedLocalModel> = resolveInSearchRoots(context, spec, variant, listOf(root))

    private fun variantSearchRoots(
        context: Context,
        spec: LocalSherpaSpec,
        variant: LocalModelVariantSpec
    ): List<File> {
        val root = storageRoot(context, spec)
        val candidates = ArrayList<File>()
        candidates += targetDir(context, spec, variant)
        variant.legacySubDirs.forEach { legacy ->
            val dir = if (legacy == ".") root else File(root, legacy)
            if (candidates.none { it.absolutePath == dir.absolutePath }) {
                candidates += dir
            }
        }
        return candidates
    }

    private fun resolveInSearchRoots(
        context: Context,
        spec: LocalSherpaSpec,
        variant: LocalModelVariantSpec,
        searchRoots: List<File>
    ): LocalModelCheck<ResolvedLocalModel> {
        for (root in searchRoots) {
            if (!root.isDirectory) continue
            val layout = findLayout(root, spec, variant) ?: continue
            return validateResolved(context, spec, variant, layout)
        }
        return LocalModelCheck.Missing
    }

    private data class Layout(val modelDir: File, val files: Map<String, File>)

    private fun findLayout(
        root: File,
        spec: LocalSherpaSpec,
        variant: LocalModelVariantSpec
    ): Layout? = searchModelDir(root, MAX_SEARCH_DEPTH, spec, variant)

    private fun searchModelDir(
        dir: File,
        remainingDepth: Int,
        spec: LocalSherpaSpec,
        variant: LocalModelVariantSpec
    ): Layout? {
        if (remainingDepth < 0 || !dir.isDirectory) return null
        matchRulesInDir(dir, spec, variant)?.let { return Layout(modelDir = dir, files = it) }
        if (remainingDepth <= 0) return null
        val children = dir.listFiles()
            ?.asSequence()
            ?.filter {
                it.isDirectory &&
                    !isSkippedDir(it.name) &&
                    !isSiblingVariantDir(it.name, spec, variant)
            }
            ?.sortedBy { it.name }
            ?.toList()
            .orEmpty()
        for (child in children) {
            searchModelDir(child, remainingDepth - 1, spec, variant)?.let { return it }
        }
        return null
    }

    /**
     * Legacy roots such as "." are shared by all variants. Never descend into a directory that is
     * the storage target of another variant, otherwise a missing variant can resolve a sibling's
     * files and report an integrity error instead of Missing.
     */
    private fun isSiblingVariantDir(
        dirName: String,
        spec: LocalSherpaSpec,
        current: LocalModelVariantSpec
    ): Boolean {
        if (spec.variants.size <= 1) return false
        val normalized = dirName.trim()
        return spec.variants.any { other ->
            if (other.id == current.id) return@any false
            val subDir = other.subDir.trim()
            val subDirMatches = subDir.isNotEmpty() && subDir != "." && subDir == normalized
            subDirMatches || other.id == normalized
        }
    }

    private fun matchRulesInDir(
        dir: File,
        spec: LocalSherpaSpec,
        variant: LocalModelVariantSpec
    ): Map<String, File>? {
        val matched = LinkedHashMap<String, File>(variant.files.size)
        for (rule in variant.files) {
            val names = listOf(rule.fileName) + rule.altFileNames
            val file = findRuleFile(dir, names, MAX_NESTED_FILE_DEPTH, spec, variant) ?: return null
            matched[rule.slot] = file
        }
        return matched
    }

    private fun findRuleFile(
        root: File,
        names: List<String>,
        remainingDepth: Int,
        spec: LocalSherpaSpec,
        variant: LocalModelVariantSpec
    ): File? {
        if (!root.isDirectory) return null
        for (name in names) {
            val direct = File(root, name)
            if (direct.isFile) return direct
        }
        if (remainingDepth <= 0) return null
        val children = root.listFiles()
            ?.asSequence()
            ?.filter {
                it.isDirectory &&
                    !isSkippedDir(it.name) &&
                    !isSiblingVariantDir(it.name, spec, variant)
            }
            ?.sortedBy { it.name }
            ?.toList()
            .orEmpty()
        for (child in children) {
            findRuleFile(child, names, remainingDepth - 1, spec, variant)?.let { return it }
        }
        return null
    }

    private fun isSkippedDir(name: String): Boolean = name.startsWith(".tmp_") || name == "__MACOSX"

    private fun validateResolved(
        context: Context,
        spec: LocalSherpaSpec,
        variant: LocalModelVariantSpec,
        layout: Layout
    ): LocalModelCheck<ResolvedLocalModel> {
        for (rule in variant.files) {
            val file = layout.files[rule.slot] ?: return LocalModelCheck.Missing
            if (!file.isFile) return LocalModelCheck.Missing
            when {
                rule.sizeBytes != null && rule.sha256 != null -> {
                    val specFile = LocalModelFileSpec(
                        name = rule.fileName,
                        sizeBytes = rule.sizeBytes,
                        sha256 = rule.sha256
                    )
                    when (val check = requireModelFilesCached(context, file to specFile)) {
                        is LocalModelCheck.IntegrityError -> return LocalModelCheck.IntegrityError(check.fileName)
                        LocalModelCheck.Missing -> return LocalModelCheck.Missing
                        is LocalModelCheck.Ready -> {
                            if (rule.minBytes != null) {
                                val length = runCatching { file.length() }.getOrElse { error ->
                                    if (error is IOException || error is SecurityException) {
                                        return LocalModelCheck.IntegrityError(file.name)
                                    }
                                    throw error
                                }
                                if (length < rule.minBytes) {
                                    return LocalModelCheck.IntegrityError(file.name)
                                }
                            }
                        }
                    }
                }
                else -> {
                    val length = runCatching { file.length() }.getOrElse { error ->
                        if (error is IOException || error is SecurityException) {
                            return LocalModelCheck.IntegrityError(file.name)
                        }
                        throw error
                    }
                    if (rule.sizeBytes != null && length != rule.sizeBytes) {
                        return LocalModelCheck.IntegrityError(file.name)
                    }
                    if (rule.minBytes != null && length < rule.minBytes) {
                        return LocalModelCheck.IntegrityError(file.name)
                    }
                    if (rule.sha256 != null) {
                        val digest = runCatching { sha256Hex(file) }.getOrElse { error ->
                            if (error is IOException || error is SecurityException) {
                                return LocalModelCheck.IntegrityError(file.name)
                            }
                            throw error
                        }
                        if (digest != rule.sha256) {
                            return LocalModelCheck.IntegrityError(file.name)
                        }
                    }
                }
            }
        }
        return LocalModelCheck.Ready(
            ResolvedLocalModel(
                spec = spec,
                variant = variant,
                modelDir = layout.modelDir,
                files = layout.files
            )
        )
    }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    fun clearInstalled(
        context: Context,
        spec: LocalSherpaSpec,
        variant: LocalModelVariantSpec
    ): Boolean {
        var changed = false
        val root = storageRoot(context, spec)
        val target = targetDir(context, spec, variant)
        val resolved = (resolve(context, spec, variant) as? LocalModelCheck.Ready)?.value
        if (target.exists()) {
            if (target.absolutePath == root.absolutePath && spec.variants.size > 1) {
                val targetLayout = findLayout(target, spec, variant)
                if (targetLayout != null) {
                    targetLayout.files.values.distinct().forEach { file ->
                        if (file.exists()) {
                            changed = file.delete() || changed
                        }
                    }
                }
            } else {
                changed = target.deleteRecursively() || changed
            }
        }
        val legacyResolvedDir = resolved?.modelDir
        if (legacyResolvedDir != null &&
            legacyResolvedDir.absolutePath != target.absolutePath &&
            legacyResolvedDir.exists()
        ) {
            if (legacyResolvedDir.absolutePath == root.absolutePath && spec.variants.size > 1) {
                resolved.files.values.distinct().forEach { file ->
                    if (file.exists()) {
                        changed = file.delete() || changed
                    }
                }
            } else {
                changed = legacyResolvedDir.deleteRecursively() || changed
            }
        }
        for (legacyDirName in variant.legacySubDirs) {
            if (legacyDirName == ".") continue
            val legacyDir = File(root, legacyDirName)
            if (legacyDir.exists()) {
                changed = legacyDir.deleteRecursively() || changed
            }
        }
        if (variant.legacySubDirs.any { it == "." } && root.isDirectory) {
            if (spec.variants.size <= 1) {
                if (root.exists()) {
                    changed = root.deleteRecursively() || changed
                }
            } else {
                val rootLayout = findLayout(root, spec, variant)
                if (rootLayout != null) {
                    rootLayout.files.values.distinct().forEach { file ->
                        if (file.exists()) {
                            changed = file.delete() || changed
                        }
                    }
                }
            }
        }
        for (legacyPath in legacyCleanupDirs(context, spec)) {
            if (legacyPath.exists()) {
                changed = legacyPath.deleteRecursively() || changed
            }
        }
        return changed
    }

    fun clearAllInstalled(context: Context, spec: LocalSherpaSpec): Boolean {
        var changed = false
        val root = storageRoot(context, spec)
        for (variant in spec.variants) {
            val target = targetDir(context, spec, variant)
            if (target.exists()) {
                changed = target.deleteRecursively() || changed
            }
        }
        if (root.exists()) {
            changed = root.deleteRecursively() || changed
        }
        for (legacyPath in legacyCleanupDirs(context, spec)) {
            if (legacyPath.exists()) {
                changed = legacyPath.deleteRecursively() || changed
            }
        }
        return changed
    }

    fun deleteModelDir(dir: File): Boolean = if (dir.exists()) dir.deleteRecursively() else false
}
