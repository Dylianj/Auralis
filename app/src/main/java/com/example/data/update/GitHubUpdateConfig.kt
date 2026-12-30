package com.example.data.update

/**
 * Centralized configuration for GitHub Releases update checks.
 */
object GitHubUpdateConfig {
    const val OWNER = "Dylianj"
    const val REPO = "Auralis"
    const val LATEST_RELEASE_URL = "https://api.github.com/repos/$OWNER/$REPO/releases/latest"
    const val ACCEPT_HEADER = "application/vnd.github+json"
    const val USER_AGENT = "Auralis-Android"
    const val SNOOZE_DURATION_MS = 604_800_000L // 7 days in milliseconds
    const val UPDATES_CACHE_DIR = "updates"
    const val APK_FILE_NAME = "auralis-update.apk"
}
