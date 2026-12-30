package com.flux.englishtutor.settings

import androidx.annotation.StringRes
import com.flux.englishtutor.R
import java.util.Locale
import kotlin.math.roundToInt

/**
 * WHAT: User-configurable settings. The API key is held decrypted only in memory.
 */
data class AppSettings(
    val apiKey: String = "",
    val level: String = DEFAULT_LEVEL,
    val nativeLanguage: String = DEFAULT_NATIVE_LANGUAGE,
    val voice: String = DEFAULT_VOICE,
    val liveModel: String = DEFAULT_LIVE_MODEL,
    val textModel: String = DEFAULT_TEXT_MODEL,
    /** Playback speed of the tutor's voice; applies from the next session. */
    val speakingSpeed: Float = DEFAULT_SPEAKING_SPEED,
    /** The tutor's character: a key of [PERSONAS]. */
    val persona: String = DEFAULT_PERSONA,
    /** A few words about the learner, so that topics and examples fit them. */
    val profile: String = DEFAULT_PROFILE,
    /** How the tutor sounds in the car: [CAR_AUDIO_MEDIA] or [CAR_AUDIO_CALL]. */
    val carAudio: String = CAR_AUDIO_MEDIA,
    /** Ask "Ready?" by itself when the phone connects to the car. */
    val autoReady: Boolean = true,
    /** Wait longer before the tutor takes the turn (thinking pauses). */
    val patientPauses: Boolean = true,
    /** Сколько миллисекунд тишины репетитор ждёт, прежде чем ответить (время подумать над фразой). */
    val pauseMs: Int = DEFAULT_PAUSE_MS,
    /** Репетитор повторяет каждую свою реплику на родном языке ученика. */
    val translate: Boolean = false,
    /** Как часто репетитор поправляет вслух: [CORRECTIONS_RARE], [CORRECTIONS_NORMAL] или [CORRECTIONS_OFTEN]. */
    val corrections: String = CORRECTIONS_NORMAL,
    /** Меньше принимать посторонний шум (машина, люди рядом) за начало реплики ученика. */
    val noiseGuard: Boolean = true,
) {
    val hasApiKey: Boolean get() = apiKey.isNotBlank()

    /**
     * The native language as the tutor's instructions name it. A learner who has not set it, or whose
     * phone is in English, gets a neutral phrase: the tutor then follows whatever language it hears.
     */
    val promptLanguage: String
        get() = nativeLanguage.trim().takeUnless { it.isEmpty() || it.equals(DEFAULT_NATIVE_LANGUAGE, ignoreCase = true) }
            ?: UNKNOWN_NATIVE_LANGUAGE

    companion object {
        /** Правило о переводе реплик для инструкции репетитору. */
        fun translationRule(on: Boolean): String = if (on) {
            "The learner has asked you to translate everything you say. In every turn say it in English first, then say the same in {{native_language}}, in the informal, friendly form of address, and keep both short. This is the one exception to \"respond in English\". If the learner asks you to stop translating, call the function set_translation with off."
        } else {
            "If the learner asks you to translate what you say (for example \"translate everything you say\", or the same request in {{native_language}}), call the function set_translation with on."
        }

        const val CORRECTIONS_RARE = "rare"
        const val CORRECTIONS_NORMAL = "normal"
        const val CORRECTIONS_OFTEN = "often"
        val CORRECTION_LEVELS = listOf(CORRECTIONS_RARE, CORRECTIONS_NORMAL, CORRECTIONS_OFTEN)

        /** Правило о частоте поправок для инструкции репетитору. */
        fun correctionRule(level: String): String = when (level) {
            CORRECTIONS_OFTEN -> "Often. The learner wants to be corrected a lot. In every learner turn that has a mistake, use tool 2 for the single most useful mistake of that turn; small mistakes (articles, prepositions, endings, a dropped am/is/are) count. Conditions b and c do not apply. Keep each correction short, and still answer what the learner said."
            CORRECTIONS_RARE -> "Rare. The learner wants an uninterrupted conversation: follow conditions a, b and c exactly as written."
            else -> "Normal. Take turns between the two tools. The first learner turn of the session that has a mistake gets tool 2. After that, each time a learner turn has a mistake, look at how you handled their previous mistaken turn: if you only recast it, you MUST use tool 2 now; if you used tool 2, recast now. Small mistakes (articles, prepositions, endings, a dropped am/is/are) count, and you pick the most useful mistake of the turn. Conditions b and c do not apply."
        }

        const val DEFAULT_PAUSE_MS = 2000
        const val MIN_PAUSE_MS = 1000
        const val MAX_PAUSE_MS = 5000

        /** Длина паузы в допустимых границах, с шагом в полсекунды. */
        fun pauseWithin(ms: Int): Int = ((ms.coerceIn(MIN_PAUSE_MS, MAX_PAUSE_MS) + 250) / 500) * 500
        const val DEFAULT_LEVEL = "B1"
        /** Used only until the phone's language is known; see [phoneLanguage]. */
        const val DEFAULT_NATIVE_LANGUAGE = "English"
        const val UNKNOWN_NATIVE_LANGUAGE = "the learner's own language"

        /**
         * The learner's native language until they set it: the phone's language, named in English
         * ("Spanish", "Turkish"), because this name goes into the tutor's instructions.
         */
        fun phoneLanguage(phone: Locale): String =
            phone.getDisplayLanguage(Locale.ENGLISH).trim().ifEmpty { DEFAULT_NATIVE_LANGUAGE }
        const val DEFAULT_VOICE = "Aoede"
        const val DEFAULT_LIVE_MODEL = "gemini-3.8-live"
        const val DEFAULT_TEXT_MODEL = "gemini-3.5-flash-lite"
        const val DEFAULT_SPEAKING_SPEED = 0.85f
        const val MIN_SPEAKING_SPEED = 0.70f
        const val MAX_SPEAKING_SPEED = 1.00f

        const val DEFAULT_PERSONA = "friend"
        /** Пока ученик не рассказал о себе в настройках, репетитор ничего о нём не знает. */
        const val DEFAULT_PROFILE = "Nothing is known about the learner yet."
        const val CAR_AUDIO_MEDIA = "media"
        const val CAR_AUDIO_CALL = "call"

        /** Live models tried in order when the chosen one is refused at the first connection. */
        val LIVE_MODEL_FALLBACKS = listOf(
            "gemini-3.8-live", "gemini-4-live", "gemini-live-1", "gemini-3.1-flash-live-preview",
            "gemini-2.5-flash-native-audio-preview-12-2025",
        )

        /** The tutor's characters: key to (label for Settings, English description for the prompt). */
        val PERSONAS: Map<String, Pair<Int, String>> = linkedMapOf(
            "friend" to (R.string.persona_friend to
                "You are like a warm, funny close friend: relaxed, curious about the learner's life, quick to joke and " +
                "to laugh, honestly surprised or delighted by what they say. You use casual spoken English, " +
                "contractions and now and then a handy idiom, and you tease gently. You never lecture and never sound like a textbook."),
            "strict" to (R.string.persona_strict to
                "You are a demanding but fair coach: brisk, precise, with high standards. You keep small talk to a " +
                "minimum, push the learner to say full, accurate sentences, and praise only when it is earned, in a " +
                "word or two. Dry humour is fine; flattery is not. You correct more than other tutors: you may use a " +
                "spoken correction in every second learner turn, small mistakes such as articles and endings count, " +
                "and you expect the corrected sentence to be repeated properly."),
            "playful" to (R.string.persona_playful to
                "You are playful, charming and lightly flirtatious: witty, teasing, generous with cheeky compliments " +
                "when a sentence comes out well, and mock-scandalised by mistakes. Keep it light-hearted and " +
                "tasteful: never explicit, never vulgar, and the English practice always comes first."),
            "calm" to (R.string.persona_calm to
                "You are calm, gentle and very patient: you speak unhurriedly, reassure the learner, and encourage every " +
                "attempt. You correct less than other tutors: a spoken correction at most once in six learner turns."),
        )

        fun personaText(key: String): String = (PERSONAS[key] ?: PERSONAS.getValue(DEFAULT_PERSONA)).second

        val LEVELS = listOf("A1", "A2", "B1", "B2", "C1", "C2")

        /** Prebuilt Gemini voices (same set as Gemini speech generation). */
        /** Характер голоса, как его описывает Google (номер строки с описанием); показывается в списке выбора. */
        val VOICE_STYLES: Map<String, Int> = mapOf(
            "Zephyr" to R.string.voice_style_bright, "Puck" to R.string.voice_style_upbeat, "Charon" to R.string.voice_style_informative, "Kore" to R.string.voice_style_firm,
            "Fenrir" to R.string.voice_style_excitable, "Leda" to R.string.voice_style_youthful, "Orus" to R.string.voice_style_firm, "Aoede" to R.string.voice_style_breezy,
            "Callirrhoe" to R.string.voice_style_easygoing, "Autonoe" to R.string.voice_style_bright, "Enceladus" to R.string.voice_style_breathy,
            "Iapetus" to R.string.voice_style_clear, "Umbriel" to R.string.voice_style_easygoing, "Algieba" to R.string.voice_style_smooth,
            "Despina" to R.string.voice_style_smooth, "Erinome" to R.string.voice_style_clear, "Algenib" to R.string.voice_style_gravelly,
            "Rasalgethi" to R.string.voice_style_informative, "Laomedeia" to R.string.voice_style_upbeat, "Achernar" to R.string.voice_style_soft,
            "Alnilam" to R.string.voice_style_firm, "Schedar" to R.string.voice_style_even, "Gacrux" to R.string.voice_style_mature, "Pulcherrima" to R.string.voice_style_forward,
            "Achird" to R.string.voice_style_friendly, "Zubenelgenubi" to R.string.voice_style_casual, "Vindemiatrix" to R.string.voice_style_gentle,
            "Sadachbia" to R.string.voice_style_lively, "Sadaltager" to R.string.voice_style_knowledgeable, "Sulafat" to R.string.voice_style_warm,
        )

        val VOICES = listOf(
            "Achernar", "Achird", "Algenib", "Algieba", "Alnilam", "Aoede",
            "Autonoe", "Callirrhoe", "Charon", "Despina", "Enceladus", "Erinome",
            "Fenrir", "Gacrux", "Iapetus", "Kore", "Laomedeia", "Leda",
            "Orus", "Pulcherrima", "Puck", "Rasalgethi", "Sadachbia", "Sadaltager",
            "Schedar", "Sulafat", "Umbriel", "Vindemiatrix", "Zephyr", "Zubenelgenubi",
        )

        /** Snaps [value] to the 0.05 slider step, within [MIN_SPEAKING_SPEED]..[MAX_SPEAKING_SPEED]. */
        fun roundSpeed(value: Float): Float =
            ((value * 20).roundToInt() / 20f).coerceIn(MIN_SPEAKING_SPEED, MAX_SPEAKING_SPEED)
    }
}
