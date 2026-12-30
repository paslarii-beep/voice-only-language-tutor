/*
 * WHAT: Runs one live voice session for a lesson (lesson preparation, Live connections,
 * microphone, playback, audio focus and routing) and exposes its UI state: status, lesson title,
 * mute, elapsed time, error message.
 * HOW: Activity-scoped, so the session survives configuration changes; the screen calls start()
 * on entry and stop() on exit. Server callbacks are moved to the main thread, and callbacks from
 * a replaced connection are dropped, so session fields are touched only there; the capture
 * thread reads only the volatile readyClient. Audio runs in communication mode so the platform
 * echo canceler gets the playback reference; the speaker replaces the earpiece unless a headset
 * is connected. Audio focus loss (for example a phone call) pauses the session until focus
 * returns.
 * Lessons: before connecting, the lesson is loaded; on its first opening only, the text model
 * prepares its instruction, which is saved with the lesson. End folds the session transcript into
 * the recap in the background; when the lesson still has a transcript at opening (End failed or was
 * skipped), the text model first turns it and the earlier recap into a new recap, which is
 * saved while the transcript is cleared. The instruction and the recap fill the base template
 * asset into the system instruction; a failure ends the session with an error before any audio
 * starts. Each fresh connection (without a resumption handle) gets a start message: "Resume" when
 * the lesson has a recap, so the tutor welcomes the learner back, otherwise "Start", so the tutor
 * opens the scenario; a resumed connection continues where it was. The input and output
 * transcriptions of each finished turn are appended to the lesson's transcript and saved.
 * New lesson: without a lesson id, the session uses the new-lesson template and offers the
 * create_lesson tool. On a call, the microphone is held and the text model prepares the requested
 * topic; the lesson is saved as created by voice, and the session switches to it (a fresh session
 * of that lesson, whose instruction is now saved). If preparation fails, the error is shown and
 * returned to the tutor, and the new-lesson session goes on.
 * Explicit End captures the current lesson session and starts its separate review, saving
 * accepted corrections to My mistakes; Back/background discard it without generation.
 * Mistake practice: selected pairs fill a local template and reuse Live/audio without tools,
 * REST preparation or persistence. No lesson is attached, so turns and End create no records.
 * Level check: the session uses the level-check template, plays the tutor at speed 1.0 and offers
 * the finish_level_check tool; its transcript is kept in memory only. On the call, or on End once
 * the learner answered at least MIN_LEVEL_CHECK_ANSWERS times, the microphone is held, the tutor's
 * remaining audio plays out, the session closes, and the text model grades the transcript. A graded
 * check is saved in the history and adds its focus lesson (created by voice, without an
 * instruction, so it is prepared on its first opening); a failed grading can be retried.
 * Long sessions: the server limits each connection (about 10 minutes) and announces its end with
 * goAway. The session then swaps to a new connection that resumes from the latest resumption
 * handle, after the tutor's current turn has been generated. An unexpected drop after the first
 * successful setup is retried with backoff; if the server rejects the handle (the session expired
 * or a dead connection still holds it), the session restarts without it. Playback and capture
 * keep running during a swap, so tutor audio already received is not cut off. Quota exhaustion
 * ends the session.
 */
package com.flux.englishtutor.conversation

import com.flux.englishtutor.R
import com.flux.englishtutor.i18n.Texts
import com.flux.englishtutor.usage.resetClock
import android.app.Application
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import com.flux.englishtutor.audio.AudioCapture
import com.flux.englishtutor.audio.AudioPlayer
import com.flux.englishtutor.lesson.PREPARATION_VERSION
import com.flux.englishtutor.lesson.DocStore
import com.flux.englishtutor.lesson.Lesson
import com.flux.englishtutor.lesson.LessonStore
import com.flux.englishtutor.lesson.foldTranscriptIntoRecap
import com.flux.englishtutor.lesson.lessonRequest
import com.flux.englishtutor.lesson.transcriptTurn
import com.flux.englishtutor.levelcheck.LevelCheckRecord
import com.flux.englishtutor.levelcheck.LevelCheckEvaluation
import com.flux.englishtutor.levelcheck.LevelCheckStore
import com.flux.englishtutor.live.CloseCause
import com.flux.englishtutor.live.LiveClient
import com.flux.englishtutor.live.LiveProtocol
import com.flux.englishtutor.live.languageCodeOf
import com.flux.englishtutor.usage.UsageStore
import com.flux.englishtutor.live.ServerEvent
import com.flux.englishtutor.prompt.LevelCheckResult
import com.flux.englishtutor.prompt.Prompts
import com.flux.englishtutor.prompt.TopicPreparer
import com.flux.englishtutor.review.MistakePractice
import com.flux.englishtutor.review.MistakeStore
import com.flux.englishtutor.review.SavedMistake
import com.flux.englishtutor.review.ReviewEndState
import com.flux.englishtutor.review.ReviewGeneration
import com.flux.englishtutor.review.ReviewJson
import com.flux.englishtutor.review.ReviewSource
import com.flux.englishtutor.review.ReviewTurn
import com.flux.englishtutor.review.saveReviewWithMistakes
import com.flux.englishtutor.review.SessionReview
import com.flux.englishtutor.review.SessionReviewStore
import com.flux.englishtutor.review.VocabStore
import com.flux.englishtutor.settings.AppSettings
import com.flux.englishtutor.settings.SettingsRepository
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class SessionStatus { Idle, Preparing, Connecting, Listening, Speaking, Paused, Reconnecting, Evaluating, Evaluated, Error, Ended }

/** One turn of the on-screen transcript; a side is empty until its transcription arrives. */
data class TranscriptTurn(val learner: String = "", val tutor: String = "")

/**
 * WHAT: The transcript with [current] as its last turn.
 * HOW:  While the turn is open, [current] replaces the last turn; otherwise it starts a new one.
 */
internal fun withCurrentTurn(transcript: List<TranscriptTurn>, turnOpen: Boolean, current: TranscriptTurn): List<TranscriptTurn> =
    if (turnOpen && transcript.isNotEmpty()) transcript.dropLast(1) + current else transcript + current

/** The fewest learner answers for which End evaluates a level check; fewer cannot support a level. */
internal const val MIN_LEVEL_CHECK_ANSWERS = 5

/** The learner answered often enough for End to evaluate the level check. */
internal fun enoughAnswersToEvaluate(transcript: List<TranscriptTurn>): Boolean =
    transcript.count { it.learner.isNotBlank() } >= MIN_LEVEL_CHECK_ANSWERS

/**
 * WHAT: Captures only a regular lesson's current-session transcript for an explicit End.
 * HOW: No recap/history is included; null excludes checks and topic-selection sessions.
 * The independent snapshot remains usable after audio release clears the active lesson.
 */
internal fun lessonReviewSource(
    lesson: Lesson?,
    levelCheck: Boolean,
    newLesson: Boolean,
    transcript: List<TranscriptTurn>,
): ReviewSource? = if (lesson == null || levelCheck || newLesson) null else ReviewSource(
    lesson.id, lesson.title, transcript.map { ReviewTurn(it.learner, it.tutor) },
)

/**
 * WHAT: Applies a focus change to the displayed session status.
 * HOW: Connecting and work states remain visible; the independent paused flag governs audio
 * until setup completes. Regaining focus must not hide an ongoing reconnect or preparation.
 */
internal fun statusAfterFocusChange(status: SessionStatus, focused: Boolean): SessionStatus = when {
    focused && status == SessionStatus.Paused -> SessionStatus.Listening
    !focused && (status == SessionStatus.Listening || status == SessionStatus.Speaking) -> SessionStatus.Paused
    else -> status
}

data class ConversationUiState(
    val status: SessionStatus = SessionStatus.Idle,
    val lessonTitle: String? = null,
    val muted: Boolean = false,
    val elapsedSeconds: Long = 0,
    val errorMessage: String? = null,
    /** A recoverable turn-save failure; audio continues and the next successful save clears it. */
    val progressSaveError: String? = null,
    /** The current session's turns, oldest first; the last one may still be in progress. */
    val transcript: List<TranscriptTurn> = emptyList(),
    /** The graded level check, shown while the status is Evaluated. */
    val levelCheckResult: LevelCheckResult? = null,
    /** The level check's grading failed; it can be graded again on the same transcript. */
    val canRetryEvaluation: Boolean = false,
    /** Automatic post-End review; null on Back/background and non-lesson sessions. */
    val reviewEnd: ReviewEndState? = null,
    /** How the session sounds: "car-media", "car-call", "headset" or "speaker"; null when idle. */
    val route: String? = null,
)

/** Where the tutor's voice and the microphone go for one session. */
enum class AudioRoute(val label: String) {
    /** Car speakers through Android Auto as media, phone microphone, one side speaks at a time. */
    CarMedia("car-media"),

    /** Car hands-free as in a phone call: car microphone and speakers. */
    CarCall("car-call"),
    Headset("headset"),
    Speaker("speaker"),
}

/** The car connection as last reported by Android Auto; set by the app, read when a session starts. */
object CarState {
    @Volatile var connected = false
        set(value) {
            if (field && !value) disconnectedAt = SystemClock.elapsedRealtime()
            field = value
        }

    /** Когда экран машины отключился (elapsedRealtime); 0, если в этом запуске приложения не отключался. */
    @Volatile var disconnectedAt = 0L

    /** Только что вышли из машины: её Bluetooth ещё может переподключаться, «Ready?» спрашивать незачем. */
    fun justLeft(): Boolean = disconnectedAt != 0L && SystemClock.elapsedRealtime() - disconnectedAt < 3 * 60 * 1000L
}

class SessionEngine(private val app: Application) {

    /** Lives as long as the process: a session goes on with the screen off and the activity closed. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val audioManager = app.getSystemService(AudioManager::class.java)
    private val wakeLock = app.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "EnglishTutor:session")
    private val reviewLock = app.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "EnglishTutor:review").apply { setReferenceCounted(false) }
    private val _state = MutableStateFlow(ConversationUiState())
    val state: StateFlow<ConversationUiState> = _state.asStateFlow()

    private val topicPreparer = TopicPreparer()
    private val lessonStore = LessonStore(app)
    private val levelCheckStore = LevelCheckStore(app)
    private val evaluation = LevelCheckEvaluation()
    private val reviewStore = SessionReviewStore(app)
    private val mistakeStore = MistakeStore(app)
    private val vocabStore = VocabStore(app)
    private val docStore = DocStore(app)
    private val settingsRepository = SettingsRepository(app)
    private val usageStore = UsageStore(app)

    /** Background work that outlives the session (the review of a session ended by voice). */
    private val _busy = MutableStateFlow(0)
    val busy: StateFlow<Int> = _busy.asStateFlow()

    /** The session has no screen (car, steering wheel): it finishes and tidies up by itself. */
    private var auto = false
    private var route = AudioRoute.Speaker
    /** Half-duplex: the microphone is not sent while the tutor is audible (no echo canceller in the car). */
    @Volatile private var halfDuplex = false
    /** The tutor's audio is dropped until the turn ends (the learner pressed Next or Repeat). */
    private var dropTurnAudio = false
    /** The tutor was cut by another sound (navigation): ask it to repeat when the sound is over. */
    private var repeatAfterPause = false
    /** Index into [AppSettings.LIVE_MODEL_FALLBACKS] of the next model to try; -1 uses the chosen one. */
    private var modelFallback = -1
    /** Репетитор уже пытался закончить занятие сам и получил отказ; сбрасывается, когда ученик заговорил. */
    private var endRefused = false
    /** Подсказки о языках в настройке соединения; выключаются, если сервер их не принял. */
    private var languageHints = true
    private var liveModel = ""
    private var lastActivityAt = 0L
    /** Waits for the tutor's closing words, then ends the session; non-null while it runs. */
    @Volatile private var endJob: Job? = null
    /** What the choosing session must tell the learner first, for example a level-check result. */
    private var announcement: String? = null
    private var greetReady = false
    /** Called when the microphone delivers only digital silence: the system blocks it in the background. */
    var onMicBlocked: (() -> Unit)? = null

    /** Called when the review of a session without a screen is saved, so it can be shown as a notification. */
    var onReviewSaved: ((SessionReview) -> Unit)? = null

    /** The session has no screen of its own. */
    val isAuto: Boolean get() = auto

    /** A session is running and sounds in the car. */
    val inCar: Boolean
        get() = _state.value.status != SessionStatus.Idle && (route == AudioRoute.CarMedia || route == AudioRoute.CarCall)
    private val reviewGeneration = ReviewGeneration()
    private var settings: AppSettings? = null
    private var systemInstruction = ""
    /** The open lesson as last saved; null when no session runs. */
    private var lesson: Lesson? = null
    /** The lesson has a recap, so fresh connections resume it instead of starting it. */
    private var resumeLesson = false
    /** The session is the new-lesson session: the tutor asks what to practice and calls create_lesson. */
    private var newLessonSession = false
    /** Prepares the lesson the tutor asked for; non-null while it runs. */
    private var createJob: Job? = null
    /** The session is a level check: no lesson; the transcript is kept in memory and graded at the end. */
    private var levelCheckSession = false
    /** The level check's transcript lines ([transcriptTurn]), graded at the end. */
    private val checkTranscript = StringBuilder()
    /** Waits for the tutor's last audio, then closes the level check; non-null while it runs. */
    private var finishJob: Job? = null
    /** Transcription chunks of the current turn. */
    private val learnerText = StringBuilder()
    private val tutorText = StringBuilder()
    /** The last transcript turn in the UI state is the current, unfinished turn. */
    private var transcriptTurnOpen = false
    private var prepareJob: Job? = null
    /** Folds the ended lesson's transcript into its recap; separate from prepareJob, which the review uses. */
    private var recapJob: Job? = null
    private var client: LiveClient? = null
    /** The current connection once its setup completed; null while connecting or reconnecting. */
    @Volatile private var readyClient: LiveClient? = null
    private var capture: AudioCapture? = null
    @Volatile private var player: AudioPlayer? = null
    /** Fails a session whose server never confirms the setup; non-null while it waits. */
    private var setupTimeout: Job? = null
    private var heldSince = 0L
    private var ticker: Job? = null
    private var reconnectJob: Job? = null
    private var startedAt = 0L
    @Volatile private var paused = false

    private var resumptionHandle: String? = null
    private var connectedOnce = false
    private var retryAttempt = 0
    private var turnInProgress = false
    private var reconnectAfterTurn = false
    /** The current connection is fresh, so the tutor must be told to open the scenario. */
    private var startPending = false

    private var focusRequest = focusRequestFor(AudioRoute.Speaker)

    /** Navigation prompts and calls pause the tutor (it does not talk quietly under them). */
    private fun focusRequestFor(route: AudioRoute): AudioFocusRequest =
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(if (route == AudioRoute.CarMedia) AudioAttributes.USAGE_MEDIA else AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener(::onAudioFocusChange)
            .build()

    /**
     * WHAT: Opens selected mistake practice, a level check, a lesson, or new-lesson discovery.
     * HOW: Modes are exclusive. Selected practice has no lesson/tools/REST preparation; ordinary
     * session startup is unchanged. A running session or its end state survives configuration changes.
     */
    fun start(
        settings: AppSettings,
        lessonId: String?,
        levelCheck: Boolean,
        mistakes: List<SavedMistake>? = null,
        auto: Boolean = false,
        greetReady: Boolean = false,
        announcement: String? = null,
    ) {
        if (_state.value.status != SessionStatus.Idle) return
        begin(settings, lessonId, levelCheck, mistakes, auto, greetReady, announcement)
    }

    /**
     * WHAT: Opens a session whatever the state was; [start] is the guarded entry for a new one.
     * HOW: A switch from one session to the next (by voice, or after a car level check) comes here
     * straight from release(), so the state never shows Idle in between: the service that hosts the
     * session would take Idle for the end and leave the foreground.
     */
    private fun begin(
        settings: AppSettings,
        lessonId: String?,
        levelCheck: Boolean,
        mistakes: List<SavedMistake>? = null,
        auto: Boolean = false,
        greetReady: Boolean = false,
        announcement: String? = null,
    ) {
        this.auto = auto
        this.greetReady = greetReady
        this.announcement = announcement
        modelFallback = -1
        liveModel = settings.liveModel
        require(mistakes == null || (MistakePractice.canStart(mistakes.size) && lessonId == null && !levelCheck))
        val title = when {
            mistakes != null -> Texts.get(R.string.session_title_mistakes)
            levelCheck -> Texts.get(R.string.session_title_level_check)
            lessonId == null -> Texts.get(R.string.session_title_new_lesson)
            else -> null
        }
        _state.value = ConversationUiState(SessionStatus.Preparing, lessonTitle = title)
        this.settings = settings
        levelCheckSession = levelCheck
        newLessonSession = lessonId == null && !levelCheck && mistakes == null
        checkTranscript.clear()
        evaluation.reset()
        reviewGeneration.reset()
        prepareJob = scope.launch {
            when {
                mistakes != null -> prepareTemplateSession(settings, Prompts.MISTAKE_PRACTICE, mistakes)
                levelCheck -> prepareTemplateSession(settings, Prompts.LEVEL_CHECK)
                lessonId == null -> prepareChoosingSession(settings)
                else -> prepare(settings, lessonId)
            }
        }
    }

    /**
     * WHAT: Builds a session without a stored lesson from a local template, then starts audio.
     * HOW: Selected practice inserts only its pairs; neither template path uses REST or persistence.
     */
    private suspend fun prepareTemplateSession(settings: AppSettings, path: String, mistakes: List<SavedMistake>? = null) {
        try {
            val template = Prompts.load(app, path)
            systemInstruction = if (mistakes != null) {
                MistakePractice.instruction(template, settings, mistakes)
            } else {
                Prompts.fill(template, mapOf("level" to settings.level, "native_language" to settings.promptLanguage))
            }
        } catch (e: IOException) {
            fail(Texts.get(R.string.err_prepare_session, e.message ?: e.javaClass.simpleName))
            return
        }
        resumeLesson = false
        beginAudio()
    }

    /**
     * WHAT: Builds the choosing session: the tutor greets, asks what to practise and opens or creates a lesson.
     * HOW: The saved and catalog lessons are listed by id and title, so the tutor can open one by voice.
     * In the car the tutor first asks whether the learner is ready; a learner who never did a level
     * check is offered one first.
     */
    private suspend fun prepareChoosingSession(settings: AppSettings) {
        try {
            val lessons = lessonStore.all(settings.level).lessons
            val recent = lessons.filter { it.lastOpened != null }.sortedByDescending { it.lastOpened }
            val listed = (recent + lessons.filter { it.custom && it.lastOpened == null } + lessons.filter { !it.custom && it.lastOpened == null })
                .take(MAX_LISTED_LESSONS)
            val list = listed.joinToString("\n") { lesson ->
                val mark = when {
                    lesson.lastOpened != null -> " (in progress)"
                    lesson.custom -> " (the learner's own)"
                    else -> ""
                }
                "- ${lesson.id} | ${lesson.title}$mark"
            }
            val neverChecked = levelCheckStore.all().records.isEmpty()
            val greeting = when {
                greetReady -> "Say only one short line that asks whether the learner is ready to practise English now, for example: \"Hi! Ready for some English?\" Then stop and wait. If the learner says no, not now or later (in any language), say one short friendly line and call end_session. If they say yes, go on to step 2."
                else -> "Greet the learner in one short sentence and go on to step 2."
            }
            val firstStep = announcement?.let { "First tell the learner this, in your own words, in two or three short sentences: $it\nThen: " }.orEmpty()
            val levelNote = if (neverChecked && announcement == null) {
                "The learner has never done the level check. Unless they ask for something else, tell them in one sentence that you will start with a short spoken level check of about ten minutes, with no corrections, and call start_level_check."
            } else {
                "If the learner asks to check their level, call start_level_check."
            }
            systemInstruction = Prompts.fill(
                Prompts.load(app, Prompts.NEW_LESSON),
                mapOf(
                    "level" to settings.level,
                    "native_language" to settings.promptLanguage,
                    "persona" to AppSettings.personaText(settings.persona),
                    "profile" to settings.profile,
                    "translation_rule" to AppSettings.translationRule(settings.translate).replace("{{native_language}}", settings.promptLanguage),
                    "correction_rate" to AppSettings.correctionRule(settings.corrections),
                    "greeting" to firstStep + greeting,
                    "level_note" to levelNote,
                    "continue_hint" to (recent.firstOrNull()?.let { "The lesson practised last is \"${it.title}\" (${it.id}): offer to continue it or to do something else." }
                        ?: "Ask what they would like to practise."),
                    "lessons" to list,
                ),
            )
        } catch (e: IOException) {
            fail(Texts.get(R.string.err_prepare_session, e.message ?: e.javaClass.simpleName))
            return
        }
        resumeLesson = false
        beginAudio()
    }

    /**
     * Builds the system instruction for the lesson, saving its preparation and its new recap, then
     * starts the audio. The saved instruction is reused at another level while the lesson is in
     * progress ([Lesson.reusableInstruction]); otherwise it is prepared again.
     */
    private suspend fun prepare(settings: AppSettings, lessonId: String) {
        val app = app
        val values = mapOf("level" to settings.level, "native_language" to settings.promptLanguage)
        try {
            val loaded = lessonStore.load(lessonId)
            _state.update { it.copy(lessonTitle = loaded.title) }
            val reused = loaded.reusableInstruction(settings.level)
            val instruction = reused ?: run {
                // A lesson made from an imported text is prepared from that text.
                val text = docStore.textOf(loaded.id)
                val metaPrompt = if (text != null) {
                    Prompts.fill(Prompts.load(app, Prompts.DOCUMENT_PREPARATION), values + mapOf("title" to loaded.title, "text" to text))
                } else {
                    Prompts.fill(Prompts.load(app, Prompts.TOPIC_PREPARATION), values + ("topic" to loaded.request))
                }
                topicPreparer.prepare(settings.apiKey, settings.textModel, metaPrompt).instruction
            }
            val topicValues = values + ("topic_instruction" to instruction)
            val recap = if (loaded.transcript.isEmpty()) {
                loaded.recap
            } else {
                recapOf(settings, loaded, instruction)
            }
            val opened = loaded.copy(
                instruction = instruction,
                instructionLevel = if (reused != null) loaded.instructionLevel else settings.level,
                instructionVersion = PREPARATION_VERSION,
                recap = recap,
                transcript = "",
                lastOpened = System.currentTimeMillis(),
            )
            lessonStore.save(opened)
            lesson = opened
            resumeLesson = recap != null
            val base = Prompts.load(app, Prompts.TUTOR_BASE)
            systemInstruction = Prompts.fill(
                base,
                topicValues + mapOf(
                    "persona" to AppSettings.personaText(settings.persona),
                    "profile" to settings.profile,
                    "translation_rule" to AppSettings.translationRule(settings.translate).replace("{{native_language}}", settings.promptLanguage),
                    "correction_rate" to AppSettings.correctionRule(settings.corrections),
                    "review_items" to reviewItems(),
                    // Last, so that braces in a recap are never read as placeholders.
                    "recap" to recap.orEmpty(),
                ),
            )
        } catch (e: IOException) {
            fail(Texts.get(R.string.err_prepare_lesson, e.message ?: e.javaClass.simpleName))
            return
        }
        beginAudio()
    }

    /**
     * WHAT: The saved mistakes and words the tutor should bring back in this session.
     * HOW: The most repeated mistakes and the least revisited words; the words are marked as shown.
     * A storage failure only leaves the section empty.
     */
    private suspend fun reviewItems(): String = try {
        val mistakes = mistakeStore.all().records.take(MAX_REVIEW_MISTAKES)
        val words = vocabStore.takeForSession(MAX_REVIEW_WORDS)
        buildString {
            if (mistakes.isNotEmpty()) {
                append("Mistakes from earlier sessions (what the learner said -> the correct form):\n")
                mistakes.forEach { append("- ").append(it.original).append(" -> ").append(it.corrected).append('\n') }
            }
            if (words.isNotEmpty()) {
                append("Words and phrases the learner needed earlier (English - ${settings?.promptLanguage ?: "native language"}):\n")
                words.forEach { append("- ").append(it.english).append(" - ").append(it.native).append('\n') }
            }
            if (isEmpty()) append("none yet")
        }.trim()
    } catch (e: IOException) {
        "none yet"
    }

    /** The text model's new recap of the lesson's earlier recap and transcript, for [instruction]. */
    private suspend fun recapOf(settings: AppSettings, lesson: Lesson, instruction: String): String {
        val metaPrompt = Prompts.fill(
            Prompts.load(app, Prompts.LESSON_RECAP),
            mapOf(
                "level" to settings.level,
                "native_language" to settings.promptLanguage,
                "topic_instruction" to instruction,
                "recap" to lesson.recap.orEmpty(),
                "transcript" to lesson.transcript,
            ),
        )
        return topicPreparer.recap(settings.apiKey, settings.textModel, metaPrompt)
    }

    private fun beginAudio() {
        route = chooseRoute()
        halfDuplex = route == AudioRoute.CarMedia
        focusRequest = focusRequestFor(route)
        if (audioManager.requestAudioFocus(focusRequest) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            fail(Texts.get(R.string.err_audio_busy))
            return
        }
        if (!wakeLock.isHeld) wakeLock.acquire(MAX_SESSION_MS)
        _state.update { it.copy(status = SessionStatus.Connecting, route = route.label) }
        dropTurnAudio = false
        repeatAfterPause = false
        lastActivityAt = SystemClock.elapsedRealtime()
        paused = false
        resumptionHandle = null
        connectedOnce = false
        retryAttempt = 0
        turnInProgress = false
        reconnectAfterTurn = false
        learnerText.clear()
        tutorText.clear()
        transcriptTurnOpen = false
        if (route == AudioRoute.CarMedia) audioManager.mode = AudioManager.MODE_NORMAL else routeToCommunication()
        // The level check measures understanding of natural speech, so it ignores the speed setting.
        val speed = if (levelCheckSession) LEVEL_CHECK_SPEED else checkNotNull(settings).speakingSpeed
        player = AudioPlayer(speed, media = route == AudioRoute.CarMedia).also { it.start() }
        heldSince = 0L
        setupTimeout = scope.launch {
            delay(SETUP_TIMEOUT_MS)
            if (!connectedOnce) fail(Texts.get(R.string.err_server_silent))
        }
        connect()
    }

    /**
     * WHAT: Picks where the session sounds.
     * HOW: In the car the phone is also paired with the car's hands-free, which would look like a
     * headset, so the car is checked first. As media the voice is clear but the car gives no echo
     * cancelling, so only one side is sent at a time; as a call the car cancels the echo itself.
     */
    private fun chooseRoute(): AudioRoute {
        val sco = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            audioManager.availableCommunicationDevices.any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
        if (CarState.connected) {
            return if (settings?.carAudio == AppSettings.CAR_AUDIO_CALL && sco) AudioRoute.CarCall else AudioRoute.CarMedia
        }
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        return if (outputs.any { it.type in HEADSET_TYPES || it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }) AudioRoute.Headset else AudioRoute.Speaker
    }

    /** The steering-wheel Next button: the tutor moves on. */
    fun next() = nudge("[Button: the learner pressed Next. Stop what you were saying and move on to the next question or sub-topic.]")

    /** The steering-wheel Previous button: the tutor repeats. */
    fun repeat() = nudge("[Button: the learner pressed Repeat. Say your last sentence again, a little more slowly.]")

    private fun nudge(text: String) {
        val ready = readyClient ?: return
        if (_state.value.status != SessionStatus.Listening && _state.value.status != SessionStatus.Speaking) return
        if (turnInProgress) dropTurnAudio = true
        player?.interrupt()
        lastActivityAt = SystemClock.elapsedRealtime()
        ready.send(LiveProtocol.textMessage(text))
    }

    /** Pause and Play from the car or the notification: the tutor stops talking and listening, then goes on. */
    fun setMuted(muted: Boolean) {
        if (_state.value.muted == muted) return
        toggleMute()
        if (muted) {
            if (turnInProgress) dropTurnAudio = true
            player?.interrupt()
        } else {
            lastActivityAt = SystemClock.elapsedRealtime()
            readyClient?.send(LiveProtocol.textMessage("[The learner is back after a pause. Say one short line and go on from where you stopped.]"))
        }
    }

    /**
     * WHAT: Ends the session without a screen: the car disconnected, Stop was pressed, or nobody speaks.
     * HOW: A lesson's transcript is reviewed in the background, so mistakes and words are kept.
     */
    fun finish() {
        if (_state.value.status == SessionStatus.Idle) return
        reviewDetached()
        stop()
    }

    /** The microphone was blocked and the app is now visible: capture starts again. */
    fun restartCapture() {
        if (capture == null) return
        capture?.stop()
        capture = newCapture().also { it.start() }
    }

    fun toggleMute() {
        val muted = !_state.value.muted
        _state.update { it.copy(muted = muted) }
        if (muted) readyClient?.send(LiveProtocol.audioStreamEndMessage())
    }

    /** Ends the session and returns to the idle state. */
    fun stop() {
        auto = false
        announcement = null
        release()
        evaluation.reset()
        reviewGeneration.reset()
        _state.value = ConversationUiState()
    }

    /**
     * WHAT: Stops regular-lesson audio and immediately starts the session review.
     * HOW: Snapshot the current session before release clears its lesson; blank learner evidence
     * still gets an explanatory End screen and makes no text-model call.
     */
    fun endLessonForReview(): Boolean {
        val source = lessonReviewSource(lesson, levelCheckSession, newLessonSession, _state.value.transcript)
            ?: return false
        val ended = lesson
        release()
        val current = settings
        val instruction = ended?.instruction
        if (ended != null && instruction != null && current != null) {
            // A failure leaves the transcript saved; the next opening recaps it.
            recapJob = scope.launch {
                try {
                    foldTranscriptIntoRecap(ended, { recapOf(current, it, instruction) }, lessonStore::save)
                } catch (_: IOException) {
                }
            }
        }
        reviewGeneration.reset()
        _state.update { it.copy(status = SessionStatus.Ended, reviewEnd = ReviewEndState(source)) }
        requestSessionReview()
        return true
    }

    /**
     * WHAT: Generates the review, then saves it and its accepted corrections; failures stay retryable.
     * HOW: A successful model result and identity survive a storage failure. stop()/background
     * cancels prepareJob through release(), exactly as with other pending REST work.
     */
    fun requestSessionReview() {
        val settings = settings ?: return
        val end = _state.value.reviewEnd ?: return
        if (end.working || end.record != null || !end.source.hasLearnerSpeech) return
        _state.update { it.copy(reviewEnd = end.copy(working = true, errorMessage = null)) }
        // Not one of the session's jobs: leaving the screen, a new session or the car disconnecting
        // must not throw away the mistakes and words of the session just ended.
        _busy.update { it + 1 }
        holdForReview()
        scope.launch {
            // The result is shown only while this review's end screen is still the current state.
            fun show(change: (ReviewEndState) -> ReviewEndState) =
                _state.update { state -> if (state.reviewEnd?.source === end.source) state.copy(reviewEnd = change(end)) else state }
            try {
                val record = reviewGeneration.run(
                    generate = {
                        val prompt = Prompts.fill(
                            Prompts.load(app, Prompts.SESSION_REVIEW),
                            mapOf(
                                "level" to settings.level, "native_language" to settings.promptLanguage,
                                "source" to ReviewJson.source(end.source).toString(),
                            ),
                        )
                        val result = topicPreparer.review(settings.apiKey, settings.textModel, prompt, end.source)
                        SessionReview("review-${UUID.randomUUID()}", System.currentTimeMillis(), end.source, result)
                    },
                    save = { record ->
                        saveReviewWithMistakes(record, reviewStore::save) { review, correction ->
                            mistakeStore.save(review, correction)
                        }
                    },
                )
                runCatching { vocabStore.add(record.result.vocabulary) }
                show { it.copy(record = record) }
            } catch (e: IOException) {
                val text = if (reviewGeneration.hasGenerated) R.string.err_save_review else R.string.err_make_review
                show { it.copy(errorMessage = Texts.get(text, e.message ?: e.javaClass.simpleName)) }
            } finally {
                _busy.update { it - 1 }
            }
        }
    }

    /**
     * WHAT: The End button of a level check: evaluates it when the interview is running and the
     *       learner answered at least [MIN_LEVEL_CHECK_ANSWERS] times.
     * HOW:  Returns false when the caller must leave instead (not a level check, too few answers, or
     *       the interview is not running), which cancels the check.
     */
    fun endLevelCheck(): Boolean {
        val state = _state.value
        if (!levelCheckSession || state.status !in INTERVIEW_STATUSES || !enoughAnswersToEvaluate(state.transcript)) {
            return false
        }
        // The learner ended it: the tutor's current sentence is cut and nothing more is received.
        readyClient = null
        client?.close()
        client = null
        player?.interrupt()
        finishLevelCheck()
        return true
    }

    /** Grades the level check's transcript again after a failed grading. */
    fun retryEvaluation() {
        val settings = settings ?: return
        if (!_state.value.canRetryEvaluation) return
        _state.update { it.copy(status = SessionStatus.Evaluating, errorMessage = null, canRetryEvaluation = false) }
        prepareJob = scope.launch { evaluate(settings) }
    }

    /** Opens a connection that resumes from the latest handle, or starts fresh without one. */
    private fun connect() {
        val settings = settings ?: return
        lateinit var connection: LiveClient
        connection = LiveClient(object : LiveClient.Listener {
            override fun onEvent(event: ServerEvent) {
                scope.launch { if (client === connection) onServerEvent(event) }
            }

            override fun onClosed(message: String, cause: CloseCause) {
                scope.launch { if (client === connection) onConnectionLost(message, cause) }
            }
        })
        client = connection
        startPending = resumptionHandle == null
        val extraTools = when {
            newLessonSession -> listOf(
                LiveProtocol.OPEN_LESSON, LiveProtocol.START_LEVEL_CHECK, LiveProtocol.REVIEW_MISTAKES,
                LiveProtocol.END_SESSION, LiveProtocol.SET_PERSONA, LiveProtocol.SET_PAUSE,
                LiveProtocol.SET_TRANSLATION, LiveProtocol.SET_SPEED, LiveProtocol.SET_CORRECTIONS,
            )
            levelCheckSession -> listOf(LiveProtocol.END_SESSION)
            lesson != null -> listOf(
                LiveProtocol.END_SESSION, LiveProtocol.CHANGE_TOPIC, LiveProtocol.SET_PERSONA, LiveProtocol.SET_PAUSE,
                LiveProtocol.SET_TRANSLATION, LiveProtocol.SET_SPEED, LiveProtocol.SET_CORRECTIONS,
            )
            else -> listOf(LiveProtocol.END_SESSION)
        }
        val setup = LiveProtocol.setupMessage(
            liveModel, settings.voice, systemInstruction, resumptionHandle,
            createLessonTool = newLessonSession, finishLevelCheckTool = levelCheckSession,
            extraTools = extraTools, patientPauses = settings.patientPauses, pauseMs = settings.pauseMs,
            noiseGuard = settings.noiseGuard,
            languageHints = if (languageHints) listOfNotNull("en-US", languageCodeOf(settings.nativeLanguage)) else emptyList(),
        )
        connection.connect(settings.apiKey, setup)
    }

    private fun onServerEvent(event: ServerEvent) {
        when (event) {
            ServerEvent.SetupComplete -> onReady()
            ServerEvent.Interrupted -> {
                turnInProgress = false
                dropTurnAudio = false
                player?.interrupt()
            }
            is ServerEvent.Audio -> {
                turnInProgress = true
                if (paused) repeatAfterPause = true
                if (!paused && !dropTurnAudio) player?.enqueue(event.pcm)
            }
            ServerEvent.TurnComplete -> {
                turnInProgress = false
                dropTurnAudio = false
                saveTurn()
                if (reconnectAfterTurn) reconnect(0)
            }
            is ServerEvent.InputTranscript -> {
                lastActivityAt = SystemClock.elapsedRealtime()
                learnerText.append(event.text)
                endRefused = false
                showCurrentTurn()
            }
            is ServerEvent.ToolCall -> onToolCall(event)
            is ServerEvent.OutputTranscript -> {
                tutorText.append(event.text)
                showCurrentTurn()
            }
            is ServerEvent.CreateLesson -> if (newLessonSession) createLesson(event)
            ServerEvent.FinishLevelCheck -> if (levelCheckSession) finishLevelCheck()
            is ServerEvent.ResumptionHandle -> resumptionHandle = event.handle
            // Swapping mid-turn would lose the rest of the tutor's reply; wait for its end.
            ServerEvent.GoAway -> if (turnInProgress) reconnectAfterTurn = true else reconnect(0)
        }
    }

    private fun onConnectionLost(message: String, cause: CloseCause) {
        if (cause == CloseCause.QuotaExhausted) {
            scope.launch { runCatching { usageStore.markQuotaHit() } }
            fail(Texts.get(R.string.err_quota, resetClock(System.currentTimeMillis())))
            return
        }
        // A first connection that never completed setup points to a configuration problem. Model
        // names change: before giving up, the other known Live models are tried in turn.
        if (!connectedOnce) {
            val refusedModel = MODEL_REFUSAL.containsMatchIn(message)
            // Сначала та же модель без подсказок о языках: отказать могли из-за них.
            if (refusedModel && languageHints) {
                languageHints = false
                client?.close()
                client = null
                connect()
                return
            }
            val candidates = AppSettings.LIVE_MODEL_FALLBACKS.filter { it != settings?.liveModel }
            if (refusedModel && modelFallback + 1 < candidates.size) {
                modelFallback++
                liveModel = candidates[modelFallback]
                client?.close()
                client = null
                connect()
                return
            }
            fail(message)
            return
        }
        // The server rejects the handle while a dead connection still holds the session (after a
        // network loss) or once the session expired (about 8 minutes without audio input, e.g.
        // muted); a fresh conversation without the earlier context beats retrying or failing.
        if (cause == CloseCause.ResumeRejected && resumptionHandle != null) {
            resumptionHandle = null
            reconnect(0)
            return
        }
        if (retryAttempt >= RETRY_DELAYS_MS.size) {
            fail(message)
            return
        }
        reconnect(RETRY_DELAYS_MS[retryAttempt++])
    }

    /** Replaces the connection; playback and capture keep running. */
    private fun reconnect(delayMs: Long) {
        readyClient = null
        turnInProgress = false
        reconnectAfterTurn = false
        // The cut turn never completes on the new connection; its flag must not mute the next one.
        dropTurnAudio = false
        client?.close()
        client = null
        _state.update { it.copy(status = SessionStatus.Reconnecting) }
        reconnectJob = scope.launch {
            delay(delayMs)
            connect()
        }
    }

    /** A fresh session must not speak its opening while audio focus is held by another app. */
    private fun sendStartIfReady() {
        if (!startPending || paused) return
        val ready = readyClient ?: return
        startPending = false
        ready.send(LiveProtocol.startMessage(resumeLesson))
    }

    private fun onReady() {
        readyClient = client
        retryAttempt = 0
        sendStartIfReady()
        val status = when {
            finishJob != null -> SessionStatus.Evaluating
            createJob != null -> SessionStatus.Preparing
            paused -> SessionStatus.Paused
            else -> SessionStatus.Listening
        }
        _state.update { it.copy(status = status) }
        if (connectedOnce) return
        connectedOnce = true
        setupTimeout?.cancel()
        setupTimeout = null
        startedAt = SystemClock.elapsedRealtime()
        lastActivityAt = startedAt
        scope.launch { runCatching { usageStore.addSession() } }
        rememberWorkingModel()
        capture = newCapture().also { it.start() }
        ticker = scope.launch {
            while (isActive) {
                tick()
                delay(TICK_MS)
            }
        }
    }

    private fun newCapture() = AudioCapture(
        processed = route != AudioRoute.CarMedia,
        onBlocked = { scope.launch { onMicBlocked?.invoke() } },
    ) { pcm ->
        // While a requested lesson is being prepared, or a session is closing, the learner is not heard.
        val state = _state.value
        val tutorAudible = halfDuplex && player?.audibleWithin(HALF_DUPLEX_TAIL_MS) == true
        if (!state.muted && !paused && !tutorAudible && endJob == null &&
            state.status != SessionStatus.Preparing && state.status != SessionStatus.Evaluating
        ) {
            readyClient?.send(LiveProtocol.audioMessage(pcm))
        }
    }

    /** A fallback model that worked becomes the saved choice, so the next session connects at once. */
    private fun rememberWorkingModel() {
        val current = settings ?: return
        if (liveModel == current.liveModel) return
        val updated = current.copy(liveModel = liveModel)
        settings = updated
        scope.launch { runCatching { settingsRepository.save(updated) } }
    }

    private fun onToolCall(call: ServerEvent.ToolCall) {
        when (call.name) {
            LiveProtocol.END_SESSION -> endIfAsked(call)
            LiveProtocol.CHANGE_TOPIC -> if (lesson != null) switchSession { current -> begin(current, null, false, auto = auto) }
            LiveProtocol.START_LEVEL_CHECK -> if (newLessonSession) switchSession { current -> begin(current, null, true, auto = auto) }
            LiveProtocol.REVIEW_MISTAKES -> if (newLessonSession) reviewMistakesByVoice(call)
            LiveProtocol.OPEN_LESSON -> if (newLessonSession) openLessonByVoice(call)
            LiveProtocol.SET_PERSONA -> setPersona(call)
            LiveProtocol.SET_PAUSE -> setPause(call)
            LiveProtocol.SET_TRANSLATION -> setTranslation(call)
            LiveProtocol.SET_SPEED -> setSpeed(call)
            LiveProtocol.SET_CORRECTIONS -> setCorrections(call)
        }
    }

    /**
     * WHAT: Репетитор хочет закончить занятие; заканчиваем, только если об этом просил ученик.
     * HOW: Модель склонна подводить итог сама, когда материал занятия кончился. В обычном занятии
     * первый такой вызов без слов «хватит», «stop» и подобных отклоняется, и репетитор получает
     * указание продолжать. Второй вызов подряд принимается: распознавание речи могло не узнать просьбу.
     * На любом другом языке просьбу узнаём по словам ученика, которые репетитор передаёт в вызове:
     * они должны найтись в том, что ученик действительно сказал (см. [askedToStop]).
     */
    private fun endIfAsked(call: ServerEvent.ToolCall) {
        if (lesson == null || endRefused || learnerAskedToStop(call.args["learner_words"].orEmpty())) {
            endByVoice()
            return
        }
        endRefused = true
        readyClient?.send(
            LiveProtocol.toolResultMessage(
                call.callId, call.name,
                "error: the app did not find a request to stop in what the learner said. If the learner did ask to stop, " +
                    "in English or in their own language, call end_session again with their exact words. " +
                    "Otherwise the session goes on: do not sum up and do not say goodbye. " +
                    "Say in one short line that this part is done, then go straight on: a new round with new " +
                    "situations of the same kind, or the same ones made harder, or free talk on the same topic.",
            ),
        )
    }

    private fun learnerAskedToStop(quoted: String): Boolean {
        val recent = _state.value.transcript.takeLast(2).joinToString(" ") { it.learner } + " " + learnerText
        return askedToStop(recent, quoted)
    }

    /** Leaves the running session, keeps what a lesson taught, and opens another session in the same mode. */
    private fun switchSession(open: (AppSettings) -> Unit) {
        val current = settings ?: return
        val wasAuto = auto
        reviewDetached()
        release()
        auto = wasAuto
        open(current)
    }

    private fun openLessonByVoice(call: ServerEvent.ToolCall) {
        val id = call.args["lesson_id"].orEmpty()
        val asked = client
        scope.launch {
            val known = try {
                lessonStore.load(id)
                true
            } catch (e: IOException) {
                false
            }
            // The session may have ended or changed while the file was read.
            if (client !== asked) return@launch
            if (known) {
                switchSession { current -> begin(current, id, false, auto = auto) }
            } else {
                readyClient?.send(LiveProtocol.toolResultMessage(call.callId, call.name, "error: there is no lesson with this id; use an id from the list or call create_lesson"))
            }
        }
    }

    private fun reviewMistakesByVoice(call: ServerEvent.ToolCall) {
        val asked = client
        scope.launch {
            val pairs = try {
                mistakeStore.all().records.take(MistakePractice.MAX_PAIRS)
            } catch (e: IOException) {
                emptyList()
            }
            if (client !== asked) return@launch
            if (pairs.isEmpty()) {
                readyClient?.send(LiveProtocol.toolResultMessage(call.callId, call.name, "error: no mistakes are saved yet; offer a lesson instead"))
            } else {
                switchSession { current -> begin(current, null, false, mistakes = pairs, auto = auto) }
            }
        }
    }

    /** The new character is saved for later sessions and described to the tutor for this one. */
    /**
     * Ученик попросил ждать дольше или отвечать быстрее. Длина паузы задаётся при подключении,
     * поэтому после подтверждения репетитора соединение заменяется; разговор продолжается с того же места.
     */
    private fun setPause(call: ServerEvent.ToolCall) {
        val current = settings ?: return
        val asked = call.args["change"].orEmpty().trim().lowercase()
        val target = when {
            asked.startsWith("long") -> current.pauseMs + 1000
            asked.startsWith("short") -> current.pauseMs - 500
            else -> asked.replace(',', '.').toFloatOrNull()?.let { (it * 1000).toInt() }
        }
        if (target == null) {
            readyClient?.send(LiveProtocol.toolResultMessage(call.callId, call.name, "error: use longer, shorter or a number of seconds from 1 to 5"))
            return
        }
        val pauseMs = AppSettings.pauseWithin(target)
        val updated = current.copy(patientPauses = true, pauseMs = pauseMs)
        settings = updated
        scope.launch { runCatching { settingsRepository.save(updated) } }
        if (pauseMs != current.pauseMs) {
            // Подтверждение репетитора приходит отдельным ходом после ответа на вызов: дать ему
            // начаться и договорить, и только потом заменить соединение.
            val asked = client
            scope.launch {
                delay(PAUSE_CONFIRM_MS)
                while (turnInProgress || player?.isSpeaking() == true) delay(TICK_MS)
                if (client === asked && endJob == null && finishJob == null) reconnect(0)
            }
        }
        readyClient?.send(
            LiveProtocol.toolResultMessage(
                call.callId, call.name,
                "ok. You now wait ${pauseMs / 1000f} seconds of silence before answering. Tell the learner this in one short line and continue.",
            ),
        )
    }

    /** Ученик попросил повторять реплики на родном языке или перестать; запоминается на следующие занятия. */
    private fun setTranslation(call: ServerEvent.ToolCall) {
        val current = settings ?: return
        val on = call.args["mode"].orEmpty().trim().lowercase() != "off"
        val updated = current.copy(translate = on)
        settings = updated
        scope.launch { runCatching { settingsRepository.save(updated) } }
        val rule = if (on) {
            "ok. From now on, in every turn say it in English first, then say the same in ${current.promptLanguage}, in the informal, friendly form of address; keep both short. Start now: repeat your last question in both languages."
        } else {
            "ok. From now on speak only English again. Say so in one short line and continue."
        }
        readyClient?.send(LiveProtocol.toolResultMessage(call.callId, call.name, rule))
    }

    /** Ученик попросил поправлять чаще или реже: новое правило действует сразу и запоминается. */
    private fun setCorrections(call: ServerEvent.ToolCall) {
        val current = settings ?: return
        val levels = AppSettings.CORRECTION_LEVELS
        val step = if (call.args["change"].orEmpty().trim().lowercase().startsWith("less")) -1 else 1
        val level = levels[(levels.indexOf(current.corrections).coerceAtLeast(0) + step).coerceIn(0, levels.lastIndex)]
        val updated = current.copy(corrections = level)
        settings = updated
        scope.launch { runCatching { settingsRepository.save(updated) } }
        readyClient?.send(
            LiveProtocol.toolResultMessage(
                call.callId, call.name,
                "ok. Your correction frequency from now on: ${AppSettings.correctionRule(level)} Tell the learner in one short line how often you will correct them now, and continue.",
            ),
        )
    }

    /** Ученик попросил говорить медленнее или быстрее: скорость меняется сразу и запоминается. */
    private fun setSpeed(call: ServerEvent.ToolCall) {
        val current = settings ?: return
        val step = if (call.args["change"].orEmpty().trim().lowercase().startsWith("fast")) 0.1f else -0.1f
        val speed = AppSettings.roundSpeed(current.speakingSpeed + step)
        val updated = current.copy(speakingSpeed = speed)
        settings = updated
        scope.launch { runCatching { settingsRepository.save(updated) } }
        if (!levelCheckSession) player?.setSpeed(speed)
        val note = when {
            speed == current.speakingSpeed && step < 0 -> "ok. Your voice is already at its slowest. Say so in one short line, use shorter and simpler sentences from now on, and continue."
            speed == current.speakingSpeed -> "ok. Your voice is already at its fastest. Say so in one short line and continue."
            step < 0 -> "ok. Your voice is now played slower. Say so in one short line, also use shorter sentences, and continue."
            else -> "ok. Your voice is now played faster. Say so in one short line and continue."
        }
        readyClient?.send(LiveProtocol.toolResultMessage(call.callId, call.name, note))
    }

    private fun setPersona(call: ServerEvent.ToolCall) {
        val key = call.args["persona"].orEmpty().lowercase()
        val current = settings ?: return
        if (key !in AppSettings.PERSONAS) {
            readyClient?.send(LiveProtocol.toolResultMessage(call.callId, call.name, "error: unknown persona; use friend, strict, playful or calm"))
            return
        }
        val updated = current.copy(persona = key)
        settings = updated
        scope.launch { runCatching { settingsRepository.save(updated) } }
        readyClient?.send(
            LiveProtocol.toolResultMessage(call.callId, call.name, "ok. From now on your character is: ${AppSettings.personaText(key)} Confirm in one short line, in character, and go on."),
        )
    }

    /**
     * WHAT: The learner asked to stop: the tutor's closing words play out, then the session ends.
     * HOW: The microphone is held meanwhile. A lesson with a screen shows its review; without a
     * screen the review is made in the background. A level check with enough answers is graded.
     */
    private fun endByVoice() {
        if (endJob != null || finishJob != null) return
        endJob = scope.launch {
            delay(CLOSING_GRACE_MS)
            while (player?.isSpeaking() == true) delay(TICK_MS)
            saveTurn()
            // Cleared first, so release() does not cancel this coroutine.
            endJob = null
            when {
                levelCheckSession && enoughAnswersToEvaluate(_state.value.transcript) -> finishLevelCheck()
                auto || lesson == null -> finish()
                else -> if (!endLessonForReview()) stop()
            }
        }
    }

    /** Keeps the processor awake for the review's network call: the trip is over and the phone may be unplugged. */
    private fun holdForReview() {
        runCatching { reviewLock.acquire(REVIEW_HOLD_MS) }
    }

    /**
     * WHAT: Reviews the running lesson's session in the background and saves its mistakes and words.
     * HOW: Independent of the session's jobs, so it survives release(); [busy] keeps the service alive.
     * The lesson's transcript stays saved, so its recap is written at the next opening.
     */
    private fun reviewDetached() {
        val current = settings ?: return
        val source = lessonReviewSource(lesson, levelCheckSession, newLessonSession, _state.value.transcript) ?: return
        if (!source.hasLearnerSpeech) return
        _busy.update { it + 1 }
        holdForReview()
        scope.launch {
            try {
                val prompt = Prompts.fill(
                    Prompts.load(app, Prompts.SESSION_REVIEW),
                    mapOf("level" to current.level, "native_language" to current.promptLanguage, "source" to ReviewJson.source(source).toString()),
                )
                val result = topicPreparer.review(current.apiKey, current.textModel, prompt, source)
                val record = SessionReview("review-${UUID.randomUUID()}", System.currentTimeMillis(), source, result)
                saveReviewWithMistakes(record, reviewStore::save) { review, correction -> mistakeStore.save(review, correction) }
                vocabStore.add(result.vocabulary)
                onReviewSaved?.invoke(record)
            } catch (_: IOException) {
                // No network at the end of a trip: the transcript is kept with the lesson.
            } finally {
                _busy.update { it - 1 }
            }
        }
    }

    /**
     * Prepares and saves the lesson the tutor asked for, then switches the session to it. On failure
     * the error is shown and returned to the tutor, and the new-lesson session goes on.
     */
    private fun createLesson(call: ServerEvent.CreateLesson) {
        val settings = settings ?: return
        if (createJob != null) return
        _state.update { it.copy(status = SessionStatus.Preparing, errorMessage = null) }
        createJob = scope.launch {
            val request = lessonRequest(call.topic, call.details)
            val created = try {
                val metaPrompt = Prompts.fill(
                    Prompts.load(app, Prompts.TOPIC_PREPARATION),
                    mapOf("level" to settings.level, "native_language" to settings.promptLanguage, "topic" to request),
                )
                val topic = topicPreparer.prepare(settings.apiKey, settings.textModel, metaPrompt)
                // Ids sort by creation, which orders the lessons created by voice on Home.
                Lesson(
                    id = "custom-${System.currentTimeMillis()}",
                    title = topic.title,
                    request = request,
                    custom = true,
                    instruction = topic.instruction,
                    instructionLevel = settings.level,
                    instructionVersion = PREPARATION_VERSION,
                ).also { lessonStore.save(it) }
            } catch (e: IOException) {
                createJob = null
                val message = e.message ?: e.javaClass.simpleName
                readyClient?.send(LiveProtocol.createLessonErrorMessage(call.callId, message))
                _state.update {
                    it.copy(
                        status = if (paused) SessionStatus.Paused else SessionStatus.Listening,
                        errorMessage = Texts.get(R.string.err_create_lesson, message),
                    )
                }
                return@launch
            }
            // Cleared first, so release() does not cancel this coroutine.
            createJob = null
            release()
            newLessonSession = false
            _state.value = ConversationUiState(SessionStatus.Preparing, lessonTitle = created.title)
            prepareJob = scope.launch { prepare(settings, created.id) }
        }
    }

    /**
     * Closes the level check once the tutor's remaining audio has played, with the microphone held
     * meanwhile, then grades the transcript.
     */
    private fun finishLevelCheck() {
        val settings = settings ?: return
        if (finishJob != null) return
        _state.update { it.copy(status = SessionStatus.Evaluating, errorMessage = null) }
        finishJob = scope.launch {
            while (player?.isSpeaking() == true) delay(TICK_MS)
            // The call can come before the turn's end, so the last answer may still be in the open turn.
            saveTurn()
            // Cleared first, so release() does not cancel this coroutine.
            finishJob = null
            release()
            // A reconnection while the audio played out (goAway or a drop) may have changed the status.
            _state.update { it.copy(status = SessionStatus.Evaluating) }
            prepareJob = scope.launch { evaluate(settings) }
        }
    }

    /**
     * Grades the level check's transcript; on success saves the history record, adds the focus
     * lesson and shows the result, otherwise shows the error with a retry.
     */
    private suspend fun evaluate(settings: AppSettings) {
        val transcript = checkTranscript.toString()
        try {
            val result = evaluation.run(
                grade = {
                    val prompt = Prompts.fill(
                        Prompts.load(app, Prompts.LEVEL_CHECK_EVALUATION),
                        mapOf("level" to settings.level, "native_language" to settings.promptLanguage, "transcript" to transcript),
                    )
                    val assessed = topicPreparer.assess(settings.apiKey, settings.textModel, prompt)
                    LevelCheckRecord(System.currentTimeMillis(), settings.level, assessed, transcript)
                },
                saveHistory = levelCheckStore::save,
                saveFocus = { record ->
                    lessonStore.save(
                        Lesson(
                            id = "custom-${record.time}", title = record.result.focusTitle,
                            request = record.result.focusRequest, custom = true,
                        ),
                    )
                },
            )
            if (auto) {
                // Nobody can press Apply in the car: the level is applied and the tutor says the result.
                val updated = settings.copy(level = result.level)
                runCatching { settingsRepository.save(updated) }
                begin(
                    updated, null, false, auto = true,
                    announcement = "The level check is finished. Their level is ${result.level}. ${result.summary} " +
                        "A lesson for their weak points was added: \"${result.focusTitle}\".",
                )
                return
            }
            _state.update { it.copy(status = SessionStatus.Evaluated, levelCheckResult = result) }
        } catch (e: IOException) {
            if (auto) {
                fail(Texts.get(R.string.err_check_level, e.message ?: e.javaClass.simpleName))
                return
            }
            _state.update {
                it.copy(
                    status = SessionStatus.Error,
                    errorMessage = Texts.get(R.string.err_check_level, e.message ?: e.javaClass.simpleName),
                    canRetryEvaluation = true,
                )
            }
        }
    }

    /** Shows the current turn's transcription so far as the transcript's last turn. */
    private fun showCurrentTurn() {
        val current = TranscriptTurn(learnerText.toString(), tutorText.toString())
        val open = transcriptTurnOpen
        transcriptTurnOpen = true
        _state.update { it.copy(transcript = withCurrentTurn(it.transcript, open, current)) }
    }

    /** Appends the finished turn to the lesson's transcript and saves it; the next opening recaps it. */
    private fun saveTurn() {
        val turn = transcriptTurn(learnerText.toString(), tutorText.toString())
        learnerText.clear()
        tutorText.clear()
        transcriptTurnOpen = false
        if (levelCheckSession) {
            checkTranscript.append(turn)
            return
        }
        val current = lesson ?: return
        if (turn.isEmpty()) return
        val updated = current.copy(transcript = current.transcript + turn)
        lesson = updated
        scope.launch {
            try {
                lessonStore.save(updated)
                if (lesson?.id == updated.id) _state.update { it.copy(progressSaveError = null) }
            } catch (e: IOException) {
                if (lesson?.id == updated.id) {
                    _state.update {
                        it.copy(progressSaveError = Texts.get(R.string.err_save_progress, e.message ?: e.javaClass.simpleName))
                    }
                }
            }
        }
    }

    private fun tick() {
        val speaking = player?.isSpeaking() == true
        _state.update { s ->
            val status = when (s.status) {
                SessionStatus.Listening, SessionStatus.Speaking ->
                    if (speaking) SessionStatus.Speaking else SessionStatus.Listening
                else -> s.status
            }
            s.copy(status = status, elapsedSeconds = (SystemClock.elapsedRealtime() - startedAt) / 1000)
        }
        watchSilence(speaking)
    }

    /**
     * WHAT: Ends a session nobody takes part in, so an unanswered "Ready?" or a forgotten session
     * does not keep the microphone and the quota busy.
     * HOW: Time counts from the learner's last words or the end of the tutor's; a pause by the
     * learner (mute) or by another sound does not count.
     */
    private fun watchSilence(speaking: Boolean) {
        val now = SystemClock.elapsedRealtime()
        val status = _state.value.status
        // A pause that never ends (music took the sound for good, a forgotten mute) also ends the session.
        if (paused || _state.value.muted) {
            if (heldSince == 0L) heldSince = now
            if (now - heldSince > HELD_MS) {
                finish()
                return
            }
        } else {
            heldSince = 0L
        }
        if (speaking || paused || _state.value.muted || status != SessionStatus.Listening) {
            lastActivityAt = now
            return
        }
        val limit = if (newLessonSession && greetReady && _state.value.transcript.none { it.learner.isNotBlank() }) READY_SILENCE_MS else SILENCE_MS
        if (now - lastActivityAt > limit) finish()
    }

    private fun onAudioFocusChange(change: Int) {
        when (change) {
            // Another player took over for good (music, radio app): the session ends and keeps its results.
            AudioManager.AUDIOFOCUS_LOSS -> if (auto || route == AudioRoute.CarMedia) finish() else pause()
            // A call, or a navigation prompt: the tutor waits and then repeats what was cut.
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> pause()
            AudioManager.AUDIOFOCUS_GAIN -> resume()
        }
    }

    private fun pause() {
        if (player == null && client == null) return
        paused = true
        if (player?.isSpeaking() == true || turnInProgress) repeatAfterPause = true
        player?.interrupt()
        readyClient?.send(LiveProtocol.audioStreamEndMessage())
        _state.update { it.copy(status = statusAfterFocusChange(it.status, focused = false)) }
    }

    private fun resume() {
        if (player == null && client == null) return
        paused = false
        lastActivityAt = SystemClock.elapsedRealtime()
        sendStartIfReady()
        if (repeatAfterPause) {
            repeatAfterPause = false
            dropTurnAudio = turnInProgress
            readyClient?.send(LiveProtocol.textMessage("[Another sound (navigation or a call) cut you off. Repeat your last sentence briefly and go on.]"))
        }
        _state.update { it.copy(status = statusAfterFocusChange(it.status, focused = true)) }
    }

    private fun fail(raw: String) {
        val message = plainError(raw)
        val title = _state.value.lessonTitle
        // The transcript stays readable on the error screen.
        val transcript = _state.value.transcript
        val unattended = auto
        release()
        _state.value = ConversationUiState(SessionStatus.Error, lessonTitle = title, errorMessage = message, transcript = transcript)
        // Nobody is there to press Back: after the message was shown on the car screen, the error
        // must not block the next start.
        if (unattended) {
            scope.launch {
                delay(ERROR_SHOWN_MS)
                if (_state.value.status == SessionStatus.Error && _state.value.errorMessage == message) stop()
            }
        }
    }

    private fun release() {
        // Время разговора идёт в дневной счётчик расхода.
        if (connectedOnce && startedAt > 0) {
            val seconds = (SystemClock.elapsedRealtime() - startedAt) / 1000
            startedAt = 0
            scope.launch { runCatching { usageStore.addSeconds(seconds) } }
        }
        prepareJob?.cancel()
        prepareJob = null
        recapJob?.cancel()
        recapJob = null
        createJob?.cancel()
        createJob = null
        finishJob?.cancel()
        finishJob = null
        endJob?.cancel()
        endJob = null
        setupTimeout?.cancel()
        setupTimeout = null
        if (wakeLock.isHeld) wakeLock.release()
        lesson = null
        ticker?.cancel()
        ticker = null
        reconnectJob?.cancel()
        reconnectJob = null
        readyClient = null
        client?.close()
        client = null
        capture?.stop()
        capture = null
        player?.release()
        player = null
        audioManager.abandonAudioFocusRequest(focusRequest)
        restoreRouting()
    }

    private fun routeToCommunication() {
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // Communication mode defaults to the earpiece and does not activate Bluetooth SCO/BLE by itself:
            // select a connected headset explicitly, otherwise the speaker.
            val devices = audioManager.availableCommunicationDevices
            val target = devices.firstOrNull { route == AudioRoute.CarCall && it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
                ?: devices.firstOrNull { it.type in HEADSET_TYPES }
                ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            target?.let { audioManager.setCommunicationDevice(it) }
        } else {
            val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            @Suppress("DEPRECATION")
            if (outputs.any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }) {
                audioManager.startBluetoothSco()
                audioManager.isBluetoothScoOn = true
                audioManager.isSpeakerphoneOn = false
            } else {
                audioManager.isSpeakerphoneOn = outputs.none { it.type in HEADSET_TYPES }
            }
        }
    }

    private fun restoreRouting() {
        if (audioManager.mode == AudioManager.MODE_NORMAL && route == AudioRoute.CarMedia) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            audioManager.clearCommunicationDevice()
        } else {
            @Suppress("DEPRECATION")
            run {
                audioManager.stopBluetoothSco()
                audioManager.isBluetoothScoOn = false
                audioManager.isSpeakerphoneOn = false
            }
        }
        audioManager.mode = AudioManager.MODE_NORMAL
    }

    private companion object {
        const val TICK_MS = 200L

        /** In the car the tutor's last words still sound in the cabin after the phone has sent them. */
        const val HALF_DUPLEX_TAIL_MS = 900L
        /** Сколько ждать начала подтверждения после смены паузы голосом. */
        const val PAUSE_CONFIRM_MS = 3_000L

        /** The tutor's goodbye starts arriving a moment after the tool call. */
        const val CLOSING_GRACE_MS = 1_500L

        /** An unanswered "Ready?" ends the session quietly. */
        const val READY_SILENCE_MS = 45_000L
        const val SILENCE_MS = 240_000L

        /** A session held by mute or by another app's sound for this long is over. */
        const val HELD_MS = 15 * 60 * 1000L
        const val SETUP_TIMEOUT_MS = 40_000L
        const val ERROR_SHOWN_MS = 8_000L
        const val REVIEW_HOLD_MS = 120_000L
        const val MAX_SESSION_MS = 3 * 60 * 60 * 1000L
        const val MAX_LISTED_LESSONS = 60
        const val MAX_REVIEW_MISTAKES = 6
        const val MAX_REVIEW_WORDS = 8

        /** The server's ways of saying that it does not serve this model. */
        val MODEL_REFUSAL = Regex("model|not found|not supported|unsupported|invalid|unknown name|cannot find field|1007|1008", RegexOption.IGNORE_CASE)

        /** Delay before each consecutive retry of a dropped connection; the first is immediate. */
        val RETRY_DELAYS_MS = listOf(0L, 1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 30_000L, 30_000L)

        /** The level check plays the tutor at normal speed. */
        const val LEVEL_CHECK_SPEED = 1f

        /** The level-check interview is running, so End can evaluate it. */
        val INTERVIEW_STATUSES = setOf(SessionStatus.Listening, SessionStatus.Speaking, SessionStatus.Paused, SessionStatus.Reconnecting)

        val HEADSET_TYPES = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
        )
    }
}

/**
 * WHAT: Просил ли ученик закончить: [recent] — его последние реплики, [quoted] — его слова, как их передал репетитор.
 * HOW: Английские и русские просьбы узнаются по известным словам. Для любого другого языка списка слов
 * нет, поэтому верим цитате репетитора, если хотя бы половина её слов есть в распознанной речи ученика:
 * придуманную просьбу так не подтвердить, а настоящая подтверждается на любом языке.
 */
internal fun askedToStop(recent: String, quoted: String): Boolean {
    if (STOP_WORDS.containsMatchIn(recent)) return true
    val heard = wordsOf(recent).toSet()
    val said = wordsOf(quoted)
    return said.isNotEmpty() && said.count { it in heard } * 2 >= said.size
}

/** Слова, которыми ученик просит закончить (английские и русские); для остальных языков — см. [askedToStop]. */
private val STOP_WORDS = Regex(
    "\\b(stop|enough|finish|that'?s all|good ?bye|bye|see you|have to go|gotta go|got to go|let'?s end|end the (lesson|session))\\b" +
        "|хватит|стоп|законч|заверш|до свидания|на сегодня|пока\\b",
    RegexOption.IGNORE_CASE,
)

private val NOT_A_WORD = Regex("[^\\p{L}\\p{N}]+")

private fun wordsOf(text: String): List<String> = text.lowercase().split(NOT_A_WORD).filter { it.length >= 2 }

/**
 * Понятный текст для ошибок, причину которых человек может устранить сам.
 * Google отвечает "User location is not supported", когда видит телефон из страны без доступа к Gemini.
 */
internal fun plainError(raw: String): String = when {
    raw.contains("location is not supported", ignoreCase = true) ->
        Texts.get(R.string.err_location)
    NO_ADDRESS.containsMatchIn(raw) ->
        Texts.get(R.string.err_no_address)
    NO_CONNECTION.containsMatchIn(raw) ->
        Texts.get(R.string.err_no_connection)
    else -> raw
}

private val NO_ADDRESS = Regex("unable to resolve host|no address associated|unknownhost", RegexOption.IGNORE_CASE)
private val NO_CONNECTION = Regex(
    "failed to connect|connection (refused|reset|abort)|timed? ?out|network is unreachable|software caused connection abort",
    RegexOption.IGNORE_CASE,
)
