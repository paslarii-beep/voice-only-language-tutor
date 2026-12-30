package com.flux.englishtutor

import android.app.Activity
import android.content.Context
import com.flux.englishtutor.car.TutorService
import com.flux.englishtutor.i18n.AppLanguage
import com.flux.englishtutor.i18n.Texts
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.flux.englishtutor.usage.UsageStore
import com.flux.englishtutor.usage.usageLine
import com.flux.englishtutor.conversation.ConversationViewModel
import com.flux.englishtutor.conversation.SessionStatus
import com.flux.englishtutor.lesson.DocStore
import com.flux.englishtutor.lesson.LessonListing
import com.flux.englishtutor.lesson.LessonStore
import com.flux.englishtutor.lesson.TextLessonCreator
import com.flux.englishtutor.levelcheck.LevelCheckListing
import com.flux.englishtutor.levelcheck.LevelCheckStore
import com.flux.englishtutor.prompt.Prompts
import com.flux.englishtutor.prompt.TopicPreparer
import com.flux.englishtutor.review.MistakeJson
import com.flux.englishtutor.review.MistakePractice
import com.flux.englishtutor.review.ReviewListing
import com.flux.englishtutor.review.SavedMistake
import com.flux.englishtutor.review.SessionReviewStore
import com.flux.englishtutor.settings.SettingsViewModel
import com.flux.englishtutor.ui.ConversationScreen
import com.flux.englishtutor.ui.HomeScreen
import com.flux.englishtutor.ui.ImportRequest
import com.flux.englishtutor.ui.ImportScreen
import com.flux.englishtutor.ui.SetupScreen
import com.flux.englishtutor.ui.WordsScreen
import com.flux.englishtutor.ui.LevelHistoryScreen
import com.flux.englishtutor.ui.MistakesScreen
import com.flux.englishtutor.ui.SavedReviewsScreen
import com.flux.englishtutor.ui.SettingsScreen
import com.flux.englishtutor.ui.TextLessonScreen
import com.flux.englishtutor.ui.theme.EnglishTutorTheme
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** A session that went idle for this long has ended, not just switched to another lesson. */
private const val SESSION_GONE_MS = 600L

class MainActivity : ComponentActivity() {
    /** A file or text handed over by "Share" or "Open with", until the import screen takes it. */
    private val incoming = mutableStateOf<ImportRequest?>(null)

    /** Screens are drawn in the interface language chosen in Settings (the phone's by default). */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) accept(intent)
        setContent {
            EnglishTutorTheme {
                EnglishTutorApp(incoming = incoming.value, onIncomingTaken = { incoming.value = null })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        accept(intent)
    }

    /**
     * WHAT: Takes a shared file or text, or wakes the screen for a session started in the car.
     * HOW: A session that began in the background may get a silent microphone; a visible app gets
     * a working one, so the service opens this activity over the lock screen for that case.
     */
    private fun accept(intent: Intent?) {
        intent ?: return
        if (intent.getBooleanExtra(EXTRA_WAKE, false)) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        when (intent.action) {
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                val stream = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                val text = intent.getStringExtra(Intent.EXTRA_TEXT)
                if (stream != null) incoming.value = ImportRequest(uri = stream)
                else if (!text.isNullOrBlank()) incoming.value = ImportRequest(text = text, title = intent.getStringExtra(Intent.EXTRA_SUBJECT))
            }
            Intent.ACTION_VIEW -> intent.data?.let { incoming.value = ImportRequest(uri = it) }
        }
    }

    companion object {
        const val EXTRA_WAKE = "wake"
    }
}

private enum class Screen { Home, Settings, Conversation, LevelHistory, TextLesson, SavedReviews, Mistakes, Import, Words, Setup }

@Composable
private fun EnglishTutorApp(
    incoming: ImportRequest? = null,
    onIncomingTaken: () -> Unit = {},
    viewModel: SettingsViewModel = viewModel(),
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val saveState by viewModel.saveState.collectAsStateWithLifecycle()
    var screen by rememberSaveable { mutableStateOf(Screen.Home) }
    var micDenied by rememberSaveable { mutableStateOf(false) }
    // The lesson to open; null opens the new-lesson session.
    var lessonId by rememberSaveable { mutableStateOf<String?>(null) }
    // The session to open is the level check (lessonId is then unused).
    var levelCheck by rememberSaveable { mutableStateOf(false) }
    // Keep the selected payload through recreation without writing a practice record.
    var practiceMistakes by rememberSaveable(
        stateSaver = listSaver<List<SavedMistake>, String>(
            save = { it.map(MistakeJson::encode) },
            restore = { it.map(MistakeJson::decode) },
        ),
    ) { mutableStateOf(emptyList<SavedMistake>()) }
    var reviewLessonId by rememberSaveable { mutableStateOf("") }
    val context = LocalContext.current
    val lessonStore = remember { LessonStore(context) }
    // Bumped after a lesson is restarted or deleted on Home, so the list reloads.
    var lessonsVersion by remember { mutableIntStateOf(0) }
    var lessonLoadError by remember { mutableStateOf<String?>(null) }
    var lessonActionError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micDenied = !granted
        if (granted) screen = Screen.Conversation
    }
    // A file to import: handed over by another app, or picked with "Add text".
    var importRequest by remember { mutableStateOf<ImportRequest?>(null) }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            importRequest = ImportRequest(uri = uri)
            screen = Screen.Import
        }
    }
    LaunchedEffect(incoming) {
        if (incoming != null) {
            importRequest = incoming
            onIncomingTaken()
            screen = Screen.Import
        }
    }
    // A session started in the car (or still running in the background) is shown instead of Home;
    // when such a session ends by itself, the conversation screen gives way to Home again.
    val engine = remember { (context.applicationContext as TutorApp).engine }
    val initialStatus = remember { engine.state.value.status }
    val sessionStatus by remember { engine.state.map { it.status }.distinctUntilChanged() }
        .collectAsStateWithLifecycle(initialStatus)
    LaunchedEffect(sessionStatus, screen) {
        if (sessionStatus != SessionStatus.Idle) {
            if (screen == Screen.Home) screen = Screen.Conversation
        } else if (screen == Screen.Conversation) {
            // On entering, the screen starts its session within this time; idle after it means "over".
            delay(SESSION_GONE_MS)
            if (engine.state.value.status == SessionStatus.Idle) screen = Screen.Home
        }
    }
    // Draw nothing until DataStore has emitted, so screens never show placeholder values.
    val current = settings ?: return
    fun openSession(id: String?, check: Boolean, mistakes: List<SavedMistake> = emptyList()) {
        viewModel.clearSaveError()
        lessonId = id
        levelCheck = check
        practiceMistakes = mistakes
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) screen = Screen.Conversation else micPermission.launch(Manifest.permission.RECORD_AUDIO)
    }

    when (screen) {
        Screen.Home -> {
            // Reloaded each time Home is shown, so a lesson practiced meanwhile shows its new state.
            val listing by produceState<LessonListing?>(null, lessonsVersion, current.level) {
                value = null
                lessonLoadError = null
                try {
                    value = lessonStore.all(current.level)
                } catch (e: IOException) {
                    lessonLoadError = Texts.get(R.string.err_load_lessons, e.message ?: e.javaClass.simpleName)
                }
            }
            // Расход дневного лимита: перечитывается при каждом возврате на главный экран.
            val usageText by produceState<String?>(null, lessonsVersion) {
                value = runCatching { usageLine(UsageStore(context).today()) }.getOrNull()
            }
            HomeScreen(
                usageLine = usageText,
                settings = current,
                lessons = listing?.lessons,
                micPermissionDenied = micDenied,
                errorMessage = lessonActionError ?: lessonLoadError ?: listing?.warning,
                onRetryLessons = {
                    lessonActionError = null
                    lessonsVersion++
                },
                onOpenLesson = { openSession(it, false) },
                onRestartLesson = { lesson ->
                    scope.launch {
                        lessonActionError = null
                        try {
                            lessonStore.save(lesson.restarted())
                            lessonsVersion++
                        } catch (e: IOException) {
                            lessonActionError = Texts.get(R.string.err_restart_lesson, e.message ?: e.javaClass.simpleName)
                        }
                    }
                },
                onDeleteLesson = { lesson ->
                    scope.launch {
                        lessonActionError = null
                        try {
                            lessonStore.delete(lesson.id)
                            DocStore(context).delete(lesson.id)
                            lessonsVersion++
                        } catch (e: IOException) {
                            lessonActionError = Texts.get(R.string.err_delete_lesson, e.message ?: e.javaClass.simpleName)
                        }
                    }
                },
                onNewLessonByVoice = { openSession(null, false) },
                onNewLessonByText = { screen = Screen.TextLesson },
                onCheckLevel = { openSession(null, true) },
                onOpenLevelHistory = { screen = Screen.LevelHistory },
                onOpenMistakes = { screen = Screen.Mistakes },
                onOpenReviews = { id -> reviewLessonId = id; screen = Screen.SavedReviews },
                onOpenSettings = {
                    viewModel.clearSaveError()
                    screen = Screen.Settings
                },
                onAddText = { pickFile.launch("*/*") },
                onOpenWords = { screen = Screen.Words },
                onOpenSetup = { screen = Screen.Setup },
                onOpenAllReviews = { reviewLessonId = SessionReviewStore.ALL_LESSONS; screen = Screen.SavedReviews },
            )
        }
        Screen.Import -> {
            val request = importRequest
            if (request == null) {
                screen = Screen.Home
            } else {
                ImportScreen(
                    request = request,
                    settings = current,
                    onOpenLesson = { id ->
                        importRequest = null
                        screen = Screen.Home
                        openSession(id, false)
                    },
                    onBack = {
                        importRequest = null
                        screen = Screen.Home
                    },
                )
            }
        }
        Screen.Words -> WordsScreen(onBack = { screen = Screen.Home })
        Screen.Setup -> SetupScreen(
            settings = current,
            onOpenSettings = {
                viewModel.clearSaveError()
                screen = Screen.Settings
            },
            onBack = { screen = Screen.Home },
        )
        Screen.TextLesson -> {
            val creator = remember {
                val preparer = TopicPreparer()
                TextLessonCreator(
                    prepare = { request, selectedSettings ->
                        val prompt = Prompts.fill(
                            Prompts.load(context, Prompts.TOPIC_PREPARATION),
                            mapOf(
                                "level" to selectedSettings.level,
                                "native_language" to selectedSettings.promptLanguage,
                                "topic" to request,
                            ),
                        )
                        preparer.prepare(selectedSettings.apiKey, selectedSettings.textModel, prompt)
                    },
                    save = { lessonStore.save(it) },
                )
            }
            TextLessonScreen(
                settings = current,
                creator = creator,
                onCreated = { id ->
                    // Home remains visible if the ordinary microphone request is denied.
                    screen = Screen.Home
                    openSession(id, false)
                },
                onBack = { screen = Screen.Home },
            )
        }
        Screen.LevelHistory -> {
            val historyStore = remember { LevelCheckStore(context) }
            var historyVersion by remember { mutableIntStateOf(0) }
            var historyError by remember { mutableStateOf<String?>(null) }
            val history by produceState<LevelCheckListing?>(null, historyVersion) {
                value = null
                historyError = null
                try {
                    value = historyStore.all()
                } catch (e: IOException) {
                    historyError = Texts.get(R.string.err_load_level_history, e.message ?: e.javaClass.simpleName)
                }
            }
            LevelHistoryScreen(
                listing = history,
                errorMessage = historyError,
                onRetry = { historyVersion++ },
                onBack = { screen = Screen.Home },
            )
        }
        Screen.SavedReviews -> {
            val store = remember { SessionReviewStore(context) }
            var version by remember { mutableIntStateOf(0) }
            var error by remember { mutableStateOf<String?>(null) }
            val listing by produceState<ReviewListing?>(null, reviewLessonId, version) {
                value = null
                error = null
                try {
                    value = store.all(reviewLessonId)
                } catch (e: IOException) {
                    error = Texts.get(R.string.err_load_reviews, e.message ?: e.javaClass.simpleName)
                }
            }
            SavedReviewsScreen(
                listing = listing, errorMessage = error,
                onRetry = { version++ }, onBack = { screen = Screen.Home },
            )
        }
        Screen.Mistakes -> MistakesScreen(
            onBack = { screen = Screen.Home },
            onPractice = { selected ->
                if (current.apiKey.isNotBlank() && MistakePractice.canStart(selected.size)) {
                    openSession(null, false, selected)
                }
            },
            hasApiKey = current.apiKey.isNotBlank(),
            micPermissionDenied = micDenied,
        )
        Screen.Settings -> {
            BackHandler { if (!saveState.saving) screen = Screen.Home }
            SettingsScreen(
                initial = current,
                saving = saveState.saving,
                errorMessage = saveState.errorMessage,
                onSave = { changed, language ->
                    viewModel.save(changed) {
                        screen = Screen.Home
                        // A new interface language shows after the screens are built again.
                        if (AppLanguage.choose(context, language)) {
                            TutorService.languageChanged()
                            (context as? Activity)?.recreate()
                        }
                    }
                },
                onBack = { if (!saveState.saving) screen = Screen.Home },
            )
        }
        Screen.Conversation -> {
            val conversation: ConversationViewModel = viewModel()
            val leave = {
                conversation.stop()
                screen = Screen.Home
            }
            BackHandler { if (!saveState.saving) leave() }
            ConversationScreen(
                viewModel = conversation,
                settings = current,
                settingsErrorMessage = saveState.errorMessage,
                savingSettings = saveState.saving,
                lessonId = lessonId,
                levelCheck = levelCheck,
                mistakes = practiceMistakes.takeIf { it.isNotEmpty() },
                onLeave = leave,
                onApplyLevel = { level ->
                    viewModel.save(current.copy(level = level), onSaved = leave)
                },
            )
        }
    }
}
