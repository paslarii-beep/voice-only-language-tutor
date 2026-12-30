package com.flux.englishtutor.settings

import com.flux.englishtutor.i18n.AppLanguage
import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "settings")

/**
 * WHAT: Persists [AppSettings] in DataStore and exposes them as a Flow.
 * HOW:  The API key is stored only as [ApiKeyCipher] ciphertext and is never logged.
 */
class SettingsRepository(context: Context) {

    private val appContext = context.applicationContext
    private val dataStore = appContext.dataStore
    private val cipher = ApiKeyCipher()

    val settings: Flow<AppSettings> = dataStore.data.map { prefs ->
        AppSettings(
            // A ciphertext that no longer decrypts (Keystore key lost) reads as "no key",
            // so the user is asked to enter it again instead of the app failing.
            apiKey = prefs[API_KEY]?.let { runCatching { cipher.decrypt(it) }.getOrNull() }.orEmpty(),
            level = prefs[LEVEL] ?: AppSettings.DEFAULT_LEVEL,
            // Until the learner sets it, the native language is the phone's language.
            nativeLanguage = prefs[NATIVE_LANGUAGE]?.takeIf { it.isNotBlank() }
                ?: AppSettings.phoneLanguage(AppLanguage.systemLocale(appContext)),
            voice = prefs[VOICE] ?: AppSettings.DEFAULT_VOICE,
            liveModel = prefs[LIVE_MODEL] ?: AppSettings.DEFAULT_LIVE_MODEL,
            textModel = prefs[TEXT_MODEL] ?: AppSettings.DEFAULT_TEXT_MODEL,
            speakingSpeed = prefs[SPEAKING_SPEED] ?: AppSettings.DEFAULT_SPEAKING_SPEED,
            persona = prefs[PERSONA] ?: AppSettings.DEFAULT_PERSONA,
            profile = prefs[PROFILE] ?: AppSettings.DEFAULT_PROFILE,
            carAudio = prefs[CAR_AUDIO] ?: AppSettings.CAR_AUDIO_MEDIA,
            autoReady = prefs[AUTO_READY] ?: true,
            patientPauses = prefs[PATIENT_PAUSES] ?: true,
            pauseMs = AppSettings.pauseWithin(prefs[PAUSE_MS] ?: AppSettings.DEFAULT_PAUSE_MS),
            translate = prefs[TRANSLATE] ?: false,
            noiseGuard = prefs[NOISE_GUARD] ?: true,
            corrections = prefs[CORRECTIONS]?.takeIf { it in AppSettings.CORRECTION_LEVELS } ?: AppSettings.CORRECTIONS_NORMAL,
        )
    }

    suspend fun save(settings: AppSettings) {
        dataStore.edit { prefs ->
            if (settings.apiKey.isBlank()) {
                prefs.remove(API_KEY)
            } else {
                prefs[API_KEY] = cipher.encrypt(settings.apiKey)
            }
            prefs[LEVEL] = settings.level
            prefs[NATIVE_LANGUAGE] = settings.nativeLanguage
            prefs[VOICE] = settings.voice
            prefs[LIVE_MODEL] = settings.liveModel
            prefs[TEXT_MODEL] = settings.textModel
            prefs[SPEAKING_SPEED] = settings.speakingSpeed
            prefs[PERSONA] = settings.persona
            prefs[PROFILE] = settings.profile
            prefs[CAR_AUDIO] = settings.carAudio
            prefs[AUTO_READY] = settings.autoReady
            prefs[PATIENT_PAUSES] = settings.patientPauses
            prefs[PAUSE_MS] = settings.pauseMs
            prefs[TRANSLATE] = settings.translate
            prefs[CORRECTIONS] = settings.corrections
            prefs[NOISE_GUARD] = settings.noiseGuard
        }
    }

    private companion object {
        val API_KEY = stringPreferencesKey("api_key_encrypted")
        val LEVEL = stringPreferencesKey("level")
        val NATIVE_LANGUAGE = stringPreferencesKey("native_language")
        val VOICE = stringPreferencesKey("voice")
        val LIVE_MODEL = stringPreferencesKey("live_model")
        val TEXT_MODEL = stringPreferencesKey("text_model")
        val SPEAKING_SPEED = floatPreferencesKey("speaking_speed")
        val PERSONA = stringPreferencesKey("persona")
        val PROFILE = stringPreferencesKey("profile")
        val CAR_AUDIO = stringPreferencesKey("car_audio")
        val AUTO_READY = booleanPreferencesKey("auto_ready")
        val PATIENT_PAUSES = booleanPreferencesKey("patient_pauses_2")
        val PAUSE_MS = intPreferencesKey("pause_ms")
        val TRANSLATE = booleanPreferencesKey("translate")
        val CORRECTIONS = stringPreferencesKey("corrections")
        val NOISE_GUARD = booleanPreferencesKey("noise_guard")
    }
}
