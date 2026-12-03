package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.AppThemeMode
import com.example.model.AssistantLanguage
import com.example.model.GeminiModelOption
import com.example.model.UserSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "abid_ai_settings"
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val SELECTED_MODEL_ID = stringPreferencesKey("selected_model_id")
        val VOICE_RESPONSES_ENABLED = booleanPreferencesKey("voice_responses_enabled")
        val SPEECH_SPEED = floatPreferencesKey("speech_speed")
        val LANGUAGE_PREFERENCE = stringPreferencesKey("language_preference")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val IS_MUTED = booleanPreferencesKey("is_muted")
    }

    val settingsFlow: Flow<UserSettings> = context.settingsDataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            UserSettings(
                selectedModelId = prefs[Keys.SELECTED_MODEL_ID] ?: GeminiModelOption.HYDROGEN.modelId,
                voiceResponsesEnabled = prefs[Keys.VOICE_RESPONSES_ENABLED] ?: true,
                speechSpeed = (prefs[Keys.SPEECH_SPEED] ?: 1.0f).coerceIn(0.6f, 1.8f),
                languagePreference = AssistantLanguage.fromCode(prefs[Keys.LANGUAGE_PREFERENCE]),
                themeMode = AppThemeMode.fromName(prefs[Keys.THEME_MODE]),
                isMuted = prefs[Keys.IS_MUTED] ?: false
            )
        }

    suspend fun setSelectedModelId(modelId: String) {
        context.settingsDataStore.edit { it[Keys.SELECTED_MODEL_ID] = modelId }
    }

    suspend fun setVoiceResponsesEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.VOICE_RESPONSES_ENABLED] = enabled }
    }

    suspend fun setSpeechSpeed(speed: Float) {
        context.settingsDataStore.edit { it[Keys.SPEECH_SPEED] = speed.coerceIn(0.6f, 1.8f) }
    }

    suspend fun setLanguagePreference(language: AssistantLanguage) {
        context.settingsDataStore.edit { it[Keys.LANGUAGE_PREFERENCE] = language.code }
    }

    suspend fun setThemeMode(mode: AppThemeMode) {
        context.settingsDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setMuted(muted: Boolean) {
        context.settingsDataStore.edit { it[Keys.IS_MUTED] = muted }
    }
}
