package com.flux.englishtutor.settings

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

    companion object {
        /** Правило о переводе реплик для инструкции репетитору. */
        fun translationRule(on: Boolean): String = if (on) {
            "The learner has asked you to translate everything you say. In every turn say it in English first, then say the same in {{native_language}}, in the informal, friendly form of address, and keep both short. This is the one exception to \"respond in English\". If the learner asks you to stop translating, call the function set_translation with off."
        } else {
            "If the learner asks you to translate what you say (for example \"переводи свои фразы\", \"translate everything you say\"), call the function set_translation with on."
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
        const val DEFAULT_NATIVE_LANGUAGE = "Russian"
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

        /** The tutor's characters: key to (Russian label for Settings, English description for the prompt). */
        val PERSONAS: Map<String, Pair<String, String>> = linkedMapOf(
            "friend" to ("Весёлый друг" to
                "You are like a warm, funny close friend: relaxed, curious about the learner's life, quick to joke and " +
                "to laugh, honestly surprised or delighted by what they say. You use casual spoken English, " +
                "contractions and now and then a handy idiom, and you tease gently. You never lecture and never sound like a textbook."),
            "strict" to ("Строгий тренер" to
                "You are a demanding but fair coach: brisk, precise, with high standards. You keep small talk to a " +
                "minimum, push the learner to say full, accurate sentences, and praise only when it is earned, in a " +
                "word or two. Dry humour is fine; flattery is not. You correct more than other tutors: you may use a " +
                "spoken correction in every second learner turn, small mistakes such as articles and endings count, " +
                "and you expect the corrected sentence to be repeated properly."),
            "playful" to ("Игривая, с подколками" to
                "You are playful, charming and lightly flirtatious: witty, teasing, generous with cheeky compliments " +
                "when a sentence comes out well, and mock-scandalised by mistakes. Keep it light-hearted and " +
                "tasteful: never explicit, never vulgar, and the English practice always comes first."),
            "calm" to ("Спокойный и терпеливый" to
                "You are calm, gentle and very patient: you speak unhurriedly, reassure the learner, and encourage every " +
                "attempt. You correct less than other tutors: a spoken correction at most once in six learner turns."),
        )

        fun personaText(key: String): String = (PERSONAS[key] ?: PERSONAS.getValue(DEFAULT_PERSONA)).second

        val LEVELS = listOf("A1", "A2", "B1", "B2", "C1", "C2")

        /** Prebuilt Gemini voices (same set as Gemini speech generation). */
        /** Характер голоса, как его описывает Google; показывается в списке выбора. */
        val VOICE_STYLES = mapOf(
            "Zephyr" to "яркий", "Puck" to "бодрый", "Charon" to "рассудительный", "Kore" to "твёрдый",
            "Fenrir" to "эмоциональный", "Leda" to "молодой", "Orus" to "твёрдый", "Aoede" to "лёгкий",
            "Callirrhoe" to "непринуждённый", "Autonoe" to "яркий", "Enceladus" to "с придыханием",
            "Iapetus" to "чёткий", "Umbriel" to "непринуждённый", "Algieba" to "мягкий, ровный",
            "Despina" to "мягкий, ровный", "Erinome" to "чёткий", "Algenib" to "с хрипотцой",
            "Rasalgethi" to "рассудительный", "Laomedeia" to "бодрый", "Achernar" to "тихий, мягкий",
            "Alnilam" to "твёрдый", "Schedar" to "ровный", "Gacrux" to "зрелый", "Pulcherrima" to "напористый",
            "Achird" to "дружелюбный", "Zubenelgenubi" to "разговорный", "Vindemiatrix" to "нежный",
            "Sadachbia" to "живой", "Sadaltager" to "знающий", "Sulafat" to "тёплый",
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
