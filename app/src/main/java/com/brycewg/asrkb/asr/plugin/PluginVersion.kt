// Compares the SemVer values already validated by the manifest reader.
package com.brycewg.asrkb.asr.plugin

private val SEMVER_REGEX = Regex(
    "^(0|[1-9]\\d*)\\.(0|[1-9]\\d*)\\.(0|[1-9]\\d*)" +
        "(?:-(?:0|[1-9]\\d*|\\d*[A-Za-z-][0-9A-Za-z-]*)" +
        "(?:\\.(?:0|[1-9]\\d*|\\d*[A-Za-z-][0-9A-Za-z-]*))*" +
        ")?" +
        "(?:\\+(?:[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*))?$"
)

internal fun isValidPluginVersion(version: String): Boolean = SEMVER_REGEX.matches(version)

internal fun isNewerPluginVersion(candidate: String, installed: String): Boolean {
    val next = candidate.substringBefore('+').split('-', limit = 2)
    val current = installed.substringBefore('+').split('-', limit = 2)
    val nextCore = next[0].split('.')
    val currentCore = current[0].split('.')
    for (index in nextCore.indices) {
        val difference = compareNumericIdentifiers(nextCore[index], currentCore[index])
        if (difference != 0) return difference > 0
    }

    val nextPre = next.getOrNull(1)?.split('.')
    val currentPre = current.getOrNull(1)?.split('.')
    if (currentPre == null) return false
    if (nextPre == null) return true
    for (index in 0 until minOf(nextPre.size, currentPre.size)) {
        val left = nextPre[index]
        val right = currentPre[index]
        if (left == right) continue
        val leftNumeric = left.all(Char::isDigit)
        val rightNumeric = right.all(Char::isDigit)
        return when {
            leftNumeric && rightNumeric -> compareNumericIdentifiers(left, right) > 0
            leftNumeric != rightNumeric -> rightNumeric
            else -> left > right
        }
    }
    return nextPre.size > currentPre.size
}

private fun compareNumericIdentifiers(first: String, second: String): Int = first.length.compareTo(second.length).takeIf { it != 0 }
    ?: first.compareTo(second)
