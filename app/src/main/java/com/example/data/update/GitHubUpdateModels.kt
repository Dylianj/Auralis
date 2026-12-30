package com.example.data.update

/**
 * Parsed metadata from a GitHub Release response.
 */
data class GitHubReleaseInfo(
    val tagName: String,
    val versionName: String,
    val changelog: String,
    val htmlUrl: String,
    val apkDownloadUrl: String?,
    val apkSizeBytes: Long = 0L,
)

/**
 * Pure SemVer comparator supporting optional leading "v" prefixes and multi-digit segments.
 */
object VersionComparator {

    private val corePartRegex = Regex("\\d+")

    fun normalize(raw: String): String =
        raw.trim().removePrefix("v").removePrefix("V").trim()

    fun isNewer(current: String, latest: String): Boolean =
        compare(latest, current) > 0

    fun compare(left: String, right: String): Int {
        val leftClean = normalize(left)
        val rightClean = normalize(right)
        if (leftClean == rightClean) return 0

        val leftMain = leftClean.substringBefore('-').substringBefore('+')
        val rightMain = rightClean.substringBefore('-').substringBefore('+')
        val leftParts = leftMain.split('.').map { seg ->
            corePartRegex.find(seg)?.value?.toIntOrNull() ?: 0
        }
        val rightParts = rightMain.split('.').map { seg ->
            corePartRegex.find(seg)?.value?.toIntOrNull() ?: 0
        }

        val maxLen = maxOf(leftParts.size, rightParts.size)
        for (i in 0 until maxLen) {
            val l = leftParts.getOrElse(i) { 0 }
            val r = rightParts.getOrElse(i) { 0 }
            if (l != r) return l.compareTo(r)
        }

        val leftPre = leftClean.substringAfter('-', missingDelimiterValue = "")
        val rightPre = rightClean.substringAfter('-', missingDelimiterValue = "")
        return when {
            leftPre.isEmpty() && rightPre.isNotEmpty() -> 1
            leftPre.isNotEmpty() && rightPre.isEmpty() -> -1
            else -> leftPre.compareTo(rightPre)
        }
    }
}

/**
 * Determines whether the automatic update prompt should be displayed respecting the 7-day snooze rule.
 * A release strictly newer than the snoozed version always bypasses the active snooze window.
 */
fun shouldShowUpdatePrompt(
    currentVersion: String,
    latestVersion: String,
    snoozedVersion: String?,
    snoozedUntilEpochMs: Long,
    nowEpochMs: Long,
): Boolean {
    if (!VersionComparator.isNewer(currentVersion, latestVersion)) return false
    val snoozed = snoozedVersion?.trim().orEmpty()
    if (snoozed.isEmpty()) return true
    if (VersionComparator.isNewer(snoozed, latestVersion)) return true
    return nowEpochMs >= snoozedUntilEpochMs
}

/**
 * Cleans basic Markdown tokens (bold markers, heading hashes) for readable display in the update dialog.
 */
fun cleanChangelogMarkdown(raw: String): String {
    if (raw.isBlank()) return "Mejoras generales y correcciones de estabilidad."
    return raw
        .replace("\r\n", "\n")
        .lineSequence()
        .map { line ->
            line.trimEnd()
                .replace(Regex("^#{1,6}\\s+"), "")
                .replace("**", "")
                .replace("__", "")
                .replace(Regex("^[-*]\\s+"), "• ")
        }
        .joinToString("\n")
        .trim()
        .ifBlank { "Mejoras generales y correcciones de estabilidad." }
}

sealed interface UpdateDialogState {
    data object Hidden : UpdateDialogState
    data class Available(val release: GitHubReleaseInfo) : UpdateDialogState
    data class Downloading(val release: GitHubReleaseInfo, val progressPercent: Int) : UpdateDialogState
    data class PermissionRequired(val release: GitHubReleaseInfo, val apkPath: String) : UpdateDialogState
    data class Error(val release: GitHubReleaseInfo, val message: String) : UpdateDialogState
}

sealed interface ManualUpdateCheckState {
    data object Idle : ManualUpdateCheckState
    data object Checking : ManualUpdateCheckState
    data class UpToDate(val versionName: String) : ManualUpdateCheckState
    data class Error(val message: String) : ManualUpdateCheckState
}
