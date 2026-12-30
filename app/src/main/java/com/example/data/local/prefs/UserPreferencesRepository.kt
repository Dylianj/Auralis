package com.example.data.local.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.model.DownloadQuality
import com.example.domain.model.RepeatModeOption
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.auralisDataStore: DataStore<Preferences> by preferencesDataStore(name = "auralis_prefs")

data class UserPreferences(
    val defaultQuality: DownloadQuality = DownloadQuality.HIGH,
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatModeOption = RepeatModeOption.OFF,
    val darkThemeEnabled: Boolean = true,
    val hasYouTubeSession: Boolean = false,
    val snoozedUpdateVersion: String? = null,
    val snoozedUntilEpochMs: Long = 0L,
)

class UserPreferencesRepository(private val context: Context) {

    private object Keys {
        val DEFAULT_QUALITY = stringPreferencesKey("default_download_quality")
        val SHUFFLE_ENABLED = booleanPreferencesKey("shuffle_enabled")
        val REPEAT_MODE = stringPreferencesKey("repeat_mode")
        val DARK_THEME = booleanPreferencesKey("dark_theme_enabled")
        val YTM_COOKIES_ENCRYPTED = stringPreferencesKey("ytm_cookies_encrypted")
        val LEGACY_ONLINE_SOURCE = stringPreferencesKey("online_source_provider")
        val SNOOZED_UPDATE_VERSION = stringPreferencesKey("snoozed_update_version")
        val SNOOZED_UNTIL_EPOCH_MS = longPreferencesKey("snoozed_until_epoch_ms")
    }

    val preferencesFlow: Flow<UserPreferences> = context.auralisDataStore.data
        .catch { error ->
            if (error is IOException) {
                emit(emptyPreferences())
            } else {
                throw error
            }
        }
        .map { prefs ->
            UserPreferences(
                defaultQuality = DownloadQuality.fromId(prefs[Keys.DEFAULT_QUALITY]),
                shuffleEnabled = prefs[Keys.SHUFFLE_ENABLED] ?: false,
                repeatMode = runCatching {
                    prefs[Keys.REPEAT_MODE]?.let { RepeatModeOption.valueOf(it) }
                }.getOrNull() ?: RepeatModeOption.OFF,
                darkThemeEnabled = prefs[Keys.DARK_THEME] ?: true,
                hasYouTubeSession = !prefs[Keys.YTM_COOKIES_ENCRYPTED].isNullOrBlank(),
                snoozedUpdateVersion = prefs[Keys.SNOOZED_UPDATE_VERSION],
                snoozedUntilEpochMs = prefs[Keys.SNOOZED_UNTIL_EPOCH_MS] ?: 0L,
            )
        }

    suspend fun removeLegacySourcePreference() {
        context.auralisDataStore.edit { prefs ->
            prefs.remove(Keys.LEGACY_ONLINE_SOURCE)
        }
    }

    suspend fun setDefaultQuality(quality: DownloadQuality) {
        context.auralisDataStore.edit { prefs ->
            prefs[Keys.DEFAULT_QUALITY] = quality.id
        }
    }

    suspend fun setShuffleEnabled(enabled: Boolean) {
        context.auralisDataStore.edit { prefs ->
            prefs[Keys.SHUFFLE_ENABLED] = enabled
        }
    }

    suspend fun setRepeatMode(mode: RepeatModeOption) {
        context.auralisDataStore.edit { prefs ->
            prefs[Keys.REPEAT_MODE] = mode.name
        }
    }

    suspend fun setDarkThemeEnabled(enabled: Boolean) {
        context.auralisDataStore.edit { prefs ->
            prefs[Keys.DARK_THEME] = enabled
        }
    }

    suspend fun saveYouTubeCookies(cookieHeader: String): Result<Unit> {
        val clean = cookieHeader.trim()
        if (clean.isEmpty()) {
            return Result.failure(IllegalArgumentException("No se detectaron cookies de sesión."))
        }
        return runCatching {
            val encrypted = SecureCookieCipher.encrypt(clean)
            context.auralisDataStore.edit { prefs ->
                prefs[Keys.YTM_COOKIES_ENCRYPTED] = encrypted
                prefs.remove(Keys.LEGACY_ONLINE_SOURCE)
            }
        }
    }

    suspend fun getDecryptedYouTubeCookies(): String? {
        val prefs = context.auralisDataStore.data
            .catch { error ->
                if (error is IOException) emit(emptyPreferences()) else throw error
            }
            .first()
        val encrypted = prefs[Keys.YTM_COOKIES_ENCRYPTED] ?: return null
        return SecureCookieCipher.decrypt(encrypted)?.takeIf { it.isNotBlank() }
    }

    suspend fun clearYouTubeCookies() {
        context.auralisDataStore.edit { prefs ->
            prefs.remove(Keys.YTM_COOKIES_ENCRYPTED)
        }
    }

    suspend fun snoozeUpdate(version: String, untilEpochMs: Long) {
        context.auralisDataStore.edit { prefs ->
            prefs[Keys.SNOOZED_UPDATE_VERSION] = version
            prefs[Keys.SNOOZED_UNTIL_EPOCH_MS] = untilEpochMs
        }
    }

    suspend fun clearUpdateSnooze() {
        context.auralisDataStore.edit { prefs ->
            prefs.remove(Keys.SNOOZED_UPDATE_VERSION)
            prefs.remove(Keys.SNOOZED_UNTIL_EPOCH_MS)
        }
    }
}
