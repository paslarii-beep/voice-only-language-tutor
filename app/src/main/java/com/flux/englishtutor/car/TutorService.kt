/*
 * WHAT: Hosts the running session outside the activity and shows it to Android Auto: the app
 * appears on the car screen, lessons can be chosen there, and the steering-wheel buttons work.
 * HOW: A media browser service with a media session. Play starts (or resumes) a session, Pause
 * holds it, Stop ends it and keeps its results, Next moves the tutor on, Previous makes it repeat.
 * While a session runs the service is a foreground service with the microphone, so the system
 * keeps it alive with the screen off. When the phone connects to the car and the setting allows
 * it, the tutor asks by itself whether the learner is ready.
 * The system may refuse the microphone to a session started in the background; the engine reports
 * that, and the service then brings the app to the front once and starts recording again.
 */
package com.flux.englishtutor.car

import com.flux.englishtutor.R
import com.flux.englishtutor.i18n.Texts
import android.Manifest
import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.support.v4.media.MediaBrowserCompat.MediaItem
import android.support.v4.media.MediaDescriptionCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.media.MediaBrowserServiceCompat
import androidx.media.session.MediaButtonReceiver
import com.flux.englishtutor.MainActivity
import com.flux.englishtutor.TutorApp
import com.flux.englishtutor.conversation.CarState
import com.flux.englishtutor.conversation.ConversationUiState
import com.flux.englishtutor.conversation.SessionStatus
import com.flux.englishtutor.lesson.Lesson
import com.flux.englishtutor.lesson.LessonStore
import com.flux.englishtutor.review.MistakePractice
import com.flux.englishtutor.review.MistakeStore
import com.flux.englishtutor.review.SessionReview
import com.flux.englishtutor.settings.AppSettings
import com.flux.englishtutor.settings.SettingsRepository
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class TutorService : MediaBrowserServiceCompat() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val engine get() = (application as TutorApp).engine
    private val settingsRepository by lazy { SettingsRepository(this) }
    private val lessonStore by lazy { LessonStore(this) }
    private val mistakeStore by lazy { MistakeStore(this) }
    private lateinit var session: MediaSessionCompat
    private var foreground = false
    /** Waits for Android Auto after the car's Bluetooth connected; non-null while it runs. */
    private var carWait: Job? = null
    /** A start is being prepared (settings are loading), so the service must not stop yet. */
    private var starting = false
    /** A message for the car screen when a session cannot start (no key, no microphone). */
    private var problem: String? = null
    private var broughtToFront = false
    private var settleJob: Job? = null
    private var lastStartId = 0

    override fun onCreate() {
        super.onCreate()
        running = this
        nameChannel()
        session = MediaSessionCompat(this, "EnglishTutor").apply {
            setCallback(callback)
            setSessionActivity(
                PendingIntent.getActivity(
                    this@TutorService, 0, Intent(this@TutorService, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            isActive = true
        }
        sessionToken = session.sessionToken
        engine.onMicBlocked = ::onMicBlocked
        engine.onReviewSaved = ::showReview
        scope.launch {
            // The state changes several times a second (the timer); only what is shown matters here.
            combine(engine.state, engine.busy) { state, busy -> Shown(state.status, state.muted, state.lessonTitle, state.errorMessage, state.reviewEnd?.working == true, busy > 0) }
                .distinctUntilChanged()
                .collect { render(it) }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        // A service started for the foreground must become one at once, whatever happens next.
        promote()
        when (intent?.action) {
            ACTION_CAR -> onCarConnected()
            ACTION_STOP -> {
                // «Закончить» прекращает и ожидание экрана машины, а не только идущий разговор.
                carWait?.cancel()
                carWait = null
                engine.finish()
            }
            Intent.ACTION_MEDIA_BUTTON -> MediaButtonReceiver.handleIntent(session, intent)
        }
        settle()
        return START_NOT_STICKY
    }

    /** The channel's name is shown in the phone's notification settings; creating it again renames it. */
    private fun nameChannel() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, Texts.get(R.string.service_channel), NotificationManager.IMPORTANCE_LOW),
        )
    }

    /** The interface language changed while the service is alive: redraw everything that carries text. */
    private fun retext() {
        nameChannel()
        render(shown())
        listOf(ROOT, TAB_START, TAB_OWN, TAB_MEDICAL, TAB_ALL).forEach { notifyChildrenChanged(it) }
    }

    override fun onDestroy() {
        if (running === this) running = null
        engine.onMicBlocked = null
        engine.onReviewSaved = null
        scope.cancel()
        session.isActive = false
        session.release()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- what the car shows

    private data class Shown(
        val status: SessionStatus, val muted: Boolean, val title: String?, val error: String?,
        val reviewing: Boolean, val busy: Boolean,
    )

    private fun shown(): Shown = engine.state.value.let {
        Shown(it.status, it.muted, it.lessonTitle, it.errorMessage, it.reviewEnd?.working == true, engine.busy.value > 0)
    }

    private fun render(shown: Shown) {
        val playbackState = when (shown.status) {
            SessionStatus.Idle, SessionStatus.Ended, SessionStatus.Evaluated -> PlaybackStateCompat.STATE_STOPPED
            SessionStatus.Preparing, SessionStatus.Connecting, SessionStatus.Reconnecting, SessionStatus.Evaluating -> PlaybackStateCompat.STATE_BUFFERING
            SessionStatus.Listening, SessionStatus.Speaking -> if (shown.muted) PlaybackStateCompat.STATE_PAUSED else PlaybackStateCompat.STATE_PLAYING
            SessionStatus.Paused -> PlaybackStateCompat.STATE_PAUSED
            SessionStatus.Error -> PlaybackStateCompat.STATE_ERROR
        }
        val message = if (shown.status == SessionStatus.Error) shown.error else problem
        val builder = PlaybackStateCompat.Builder()
            .setActions(ACTIONS)
            .setState(playbackState, PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN, 1f, SystemClock.elapsedRealtime())
        if (message != null) {
            builder.setState(PlaybackStateCompat.STATE_ERROR, PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN, 1f, SystemClock.elapsedRealtime())
            builder.setErrorMessage(PlaybackStateCompat.ERROR_CODE_APP_ERROR, message)
        }
        session.setPlaybackState(builder.build())
        session.setMetadata(
            MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, shown.title ?: Texts.get(R.string.app_name))
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, statusLabel(shown))
                .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, -1)
                .build(),
        )
        if (foreground) {
            runCatching { getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification(shown)) }
        }
        if (shown.status == SessionStatus.Idle) broughtToFront = false
        settle()
    }

    private fun statusLabel(shown: Shown): String = when {
        shown.busy || shown.reviewing -> Texts.get(R.string.service_status_saving)
        shown.muted -> Texts.get(R.string.service_status_muted)
        else -> when (shown.status) {
            SessionStatus.Idle -> Texts.get(R.string.service_status_idle)
            SessionStatus.Preparing -> Texts.get(R.string.service_status_preparing)
            SessionStatus.Connecting -> Texts.get(R.string.service_status_connecting)
            SessionStatus.Reconnecting -> Texts.get(R.string.service_status_reconnecting)
            SessionStatus.Listening -> Texts.get(R.string.service_status_listening)
            SessionStatus.Speaking -> Texts.get(R.string.service_status_speaking)
            SessionStatus.Paused -> Texts.get(R.string.service_status_paused)
            SessionStatus.Evaluating -> Texts.get(R.string.service_status_evaluating)
            SessionStatus.Evaluated -> Texts.get(R.string.service_status_evaluated)
            SessionStatus.Error -> shown.error ?: Texts.get(R.string.service_status_error)
            SessionStatus.Ended -> Texts.get(R.string.service_status_ended)
        }
    }

    /** The written summary of a session that had no screen: it waits in the notification shade. */
    private fun showReview(review: SessionReview) {
        val text = buildString {
            append(review.result.summary)
            if (review.result.vocabulary.isNotEmpty()) {
                append("\n\n").append(Texts.get(R.string.service_review_words)).append(" ")
                append(review.result.vocabulary.joinToString("; ") { "${it.english} — ${it.native}" })
            }
            if (review.result.corrections.isNotEmpty()) {
                append("\n\n").append(Texts.get(R.string.service_review_mistakes)).append(" ")
                append(review.result.corrections.joinToString("; ") { "${it.original} → ${it.corrected}" })
            }
            append("\n\n").append(Texts.get(R.string.service_review_next)).append(" ").append(review.result.objective)
        }
        val note = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(Texts.get(R.string.service_review_title, review.source.lessonTitle))
            .setContentText(review.result.summary)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(session.controller.sessionActivity)
            .setAutoCancel(true)
            .build()
        runCatching { getSystemService(NotificationManager::class.java).notify(REVIEW_NOTIFICATION, note) }
    }

    private fun notification(shown: Shown): Notification {
        val stop = PendingIntent.getService(
            this, 1, Intent(this, TutorService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(shown.title ?: Texts.get(R.string.app_name))
            .setContentText(if (carWait?.isActive == true && shown.status == SessionStatus.Idle) Texts.get(R.string.service_waiting_car) else statusLabel(shown))
            .setContentIntent(session.controller.sessionActivity)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, Texts.get(R.string.service_action_end), stop)
            .build()
    }

    // ---------------------------------------------------------------- foreground

    /** Something still needs the process: a session, its saving, a start in preparation, or the wait for the car. */
    private fun needed(shown: Shown): Boolean =
        starting || carWait?.isActive == true || shown.busy || shown.reviewing || shown.status !in RESTING

    private fun promote() {
        val note = notification(shown())
        val wanted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && micGranted()) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        } else {
            0
        }
        try {
            ServiceCompat.startForeground(this, NOTIFICATION, note, wanted)
            foreground = true
        } catch (e: Exception) {
            // Newer systems refuse the microphone type to a start from the background.
            Log.w(TAG, "foreground with microphone refused: ${e.javaClass.simpleName}")
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ServiceCompat.startForeground(this, NOTIFICATION, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
                    foreground = true
                }
            } catch (e2: Exception) {
                Log.w(TAG, "foreground refused: ${e2.javaClass.simpleName}")
            }
        }
    }

    /** Becomes a started foreground service; from a media button or the car this is allowed in the background. */
    private fun hostSelf() {
        if (foreground) return
        try {
            ContextCompat.startForegroundService(this, Intent(this, TutorService::class.java))
        } catch (e: Exception) {
            Log.w(TAG, "cannot start as a foreground service: ${e.javaClass.simpleName}")
        }
    }

    /**
     * WHAT: Leaves the foreground and stops once nothing needs the service any more.
     * HOW: Checked a moment later, so a start that is just arriving is seen. Only the latest start
     * request is closed: if a newer one is still on its way, the system keeps the service and
     * delivers it, instead of faulting it for a start that never reached the foreground.
     */
    private fun settle() {
        if (settleJob?.isActive == true) return
        settleJob = scope.launch {
            delay(SETTLE_MS)
            if (needed(shown()) || !foreground) return@launch
            foreground = false
            ServiceCompat.stopForeground(this@TutorService, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf(lastStartId)
        }
    }

    /** A finished session that still shows its end screen or its error does not count as running. */
    private fun resting(): Boolean = engine.state.value.status in RESTING

    private fun micGranted() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    // ---------------------------------------------------------------- starting sessions

    /**
     * WHAT: Starts a session without a screen. [target] is a browse id; null lets the learner choose by voice.
     * HOW: A running session is ended first and keeps its results. Without a key or the microphone
     * permission the reason is shown on the car screen, since only the phone can fix it.
     */
    private fun startSession(target: String?, greetReady: Boolean = false) {
        if (starting) return
        starting = true
        problem = null
        hostSelf()
        scope.launch {
            try {
                val settings = settingsRepository.settings.first()
                when {
                    !settings.hasApiKey -> fail(Texts.get(R.string.service_need_key))
                    !micGranted() -> fail(Texts.get(R.string.service_need_mic))
                    else -> {
                        if (engine.state.value.status != SessionStatus.Idle) engine.finish()
                        broughtToFront = false
                        open(settings, target, greetReady)
                    }
                }
            } finally {
                starting = false
                settle()
            }
        }
    }

    private suspend fun open(settings: AppSettings, target: String?, greetReady: Boolean) {
        when {
            target == ID_LEVEL -> engine.start(settings, null, true, auto = true)
            target == ID_MISTAKES -> {
                val pairs = try {
                    mistakeStore.all().records.take(MistakePractice.MAX_PAIRS)
                } catch (e: IOException) {
                    emptyList()
                }
                if (pairs.isEmpty()) engine.start(settings, null, false, auto = true) else engine.start(settings, null, false, mistakes = pairs, auto = true)
            }
            target == ID_CONTINUE -> engine.start(settings, lastLesson(settings)?.id, false, auto = true)
            target != null && target.startsWith(LESSON_PREFIX) -> engine.start(settings, target.removePrefix(LESSON_PREFIX), false, auto = true)
            else -> engine.start(settings, null, false, auto = true, greetReady = greetReady)
        }
    }

    private fun fail(message: String) {
        problem = message
        render(shown())
    }

    private suspend fun lastLesson(settings: AppSettings): Lesson? = try {
        lessonStore.all(settings.level).lessons.filter { it.lastOpened != null }.maxByOrNull { it.lastOpened ?: 0 }
    } catch (e: IOException) {
        null
    }

    /**
     * WHAT: The car's Bluetooth or Android Auto connected: once the car screen is up, the tutor asks "Ready?".
     * HOW: Asked at most once in [READY_COOLDOWN_MS], since Bluetooth reconnects during a trip, and
     * only when the setting allows it and nothing is running.
     */
    private fun onCarConnected() {
        if (carWait?.isActive == true || !resting() || (!CarState.connected && CarState.justLeft())) return
        carWait = scope.launch {
            try {
                val settings = settingsRepository.settings.first()
                val prefs = getSharedPreferences("car", Context.MODE_PRIVATE)
                val recently = System.currentTimeMillis() - prefs.getLong(KEY_LAST_READY, 0) < READY_COOLDOWN_MS
                if (!settings.autoReady || !settings.hasApiKey || recently) return@launch
                var waited = 0L
                while (!CarState.connected && waited < CAR_WAIT_MS) {
                    delay(CAR_POLL_MS)
                    waited += CAR_POLL_MS
                }
                if (!CarState.connected) return@launch
                // The car needs a moment to take over the sound; navigation usually speaks first.
                delay(CAR_SETTLE_MS)
                if (!CarState.connected || !resting()) return@launch
                prefs.edit().putLong(KEY_LAST_READY, System.currentTimeMillis()).apply()
                carWait = null
                startSession(null, greetReady = true)
            } finally {
                carWait = null
                settle()
            }
        }
    }

    /**
     * WHAT: The system gave the session a silent microphone, as it does to recording started in the background.
     * HOW: With the "display over other apps" permission the app may open its screen by itself; a
     * visible app gets the microphone. This is tried once; if it does not help, the session ends
     * with an explanation instead of a tutor that never hears the learner.
     */
    private fun onMicBlocked() {
        // With the app on screen the microphone is never withheld: three seconds of digital silence
        // are then just a very quiet room with noise suppression.
        val state = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(state)
        if (state.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) return
        if (broughtToFront) {
            // Not ended here: if it was only a silent start, the session goes on; if the microphone
            // really is withheld, nobody answers and the silence watchdog ends the session.
            fail(Texts.get(R.string.service_mic_hint))
            return
        }
        broughtToFront = true
        runCatching {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                    .putExtra(MainActivity.EXTRA_WAKE, true),
            )
        }
        scope.launch {
            delay(FRONT_DELAY_MS)
            promote()
            engine.restartCapture()
        }
    }

    private val callback = object : MediaSessionCompat.Callback() {
        override fun onPlay() {
            if (resting()) startSession(null) else engine.setMuted(false)
        }

        override fun onPause() = engine.setMuted(true)
        override fun onStop() = engine.finish()
        override fun onSkipToNext() = engine.next()
        override fun onSkipToPrevious() = engine.repeat()
        override fun onPlayFromMediaId(mediaId: String?, extras: Bundle?) = startSession(mediaId)
        override fun onPlayFromSearch(query: String?, extras: Bundle?) = startSession(null)
    }

    // ---------------------------------------------------------------- the list on the car screen

    override fun onGetRoot(clientPackageName: String, clientUid: Int, rootHints: Bundle?): BrowserRoot =
        BrowserRoot(ROOT, null)

    override fun onLoadChildren(parentId: String, result: Result<MutableList<MediaItem>>) {
        result.detach()
        scope.launch {
            val items = try {
                children(parentId)
            } catch (e: IOException) {
                emptyList()
            }
            result.sendResult(items.toMutableList())
        }
    }

    private suspend fun children(parentId: String): List<MediaItem> {
        if (parentId == ROOT) {
            return listOf(
                folder(TAB_START, Texts.get(R.string.car_tab_start)), folder(TAB_OWN, Texts.get(R.string.car_tab_own)),
                folder(TAB_MEDICAL, Texts.get(R.string.car_tab_medical)), folder(TAB_ALL, Texts.get(R.string.car_tab_all)),
            )
        }
        val settings = settingsRepository.settings.first()
        val lessons = lessonStore.all(settings.level).lessons
        return when (parentId) {
            TAB_START -> buildList {
                add(playable(ID_HUB, Texts.get(R.string.car_item_talk), Texts.get(R.string.car_item_talk_hint)))
                lessons.filter { it.lastOpened != null }.maxByOrNull { it.lastOpened ?: 0 }?.let {
                    add(playable(ID_CONTINUE, Texts.get(R.string.car_item_continue, it.title), Texts.get(R.string.car_item_continue_hint)))
                }
                add(playable(ID_LEVEL, Texts.get(R.string.car_item_level), Texts.get(R.string.car_item_level_hint)))
                add(playable(ID_MISTAKES, Texts.get(R.string.car_item_mistakes), Texts.get(R.string.car_item_mistakes_hint)))
                lessons.filter { it.category == "drills" }.forEach { add(playable(LESSON_PREFIX + it.id, it.title, Texts.get(R.string.car_item_drill))) }
            }
            TAB_OWN -> lessons.filter { it.custom }.sortedByDescending { it.id }.map { playable(LESSON_PREFIX + it.id, it.title, if (it.lastOpened != null) Texts.get(R.string.car_item_started) else Texts.get(R.string.car_item_new)) }
            TAB_MEDICAL -> lessons.filter { it.category == "medical" }.map { playable(LESSON_PREFIX + it.id, it.title, null) }
            TAB_ALL -> lessons.filter { !it.custom && it.category != "medical" && it.category != "drills" }.map { playable(LESSON_PREFIX + it.id, it.title, null) }
            else -> emptyList()
        }
    }

    private fun folder(id: String, title: String) = MediaItem(
        MediaDescriptionCompat.Builder().setMediaId(id).setTitle(title).build(), MediaItem.FLAG_BROWSABLE,
    )

    private fun playable(id: String, title: String, subtitle: String?) = MediaItem(
        MediaDescriptionCompat.Builder().setMediaId(id).setTitle(title).setSubtitle(subtitle).build(), MediaItem.FLAG_PLAYABLE,
    )

    companion object {
        /** The live service, if any, so that a change of the interface language reaches its texts. */
        @Volatile
        private var running: TutorService? = null

        /** Called on the main thread after the interface language has changed. */
        fun languageChanged() {
            running?.retext()
        }

        private const val TAG = "TutorService"
        private const val CHANNEL = "session"
        private const val NOTIFICATION = 1
        private const val REVIEW_NOTIFICATION = 2
        private const val ACTION_CAR = "com.flux.englishtutor.CAR_CONNECTED"
        private const val ACTION_STOP = "com.flux.englishtutor.STOP"
        private const val ROOT = "root"
        private const val TAB_START = "tab-start"
        private const val TAB_OWN = "tab-own"
        private const val TAB_MEDICAL = "tab-medical"
        private const val TAB_ALL = "tab-all"
        private const val ID_HUB = "hub"
        private const val ID_CONTINUE = "continue"
        private const val ID_LEVEL = "level"
        private const val ID_MISTAKES = "mistakes"
        private const val LESSON_PREFIX = "lesson:"
        private const val KEY_LAST_READY = "last_ready"
        private const val READY_COOLDOWN_MS = 20 * 60 * 1000L
        private const val CAR_WAIT_MS = 40_000L
        private const val CAR_POLL_MS = 2_000L
        private const val CAR_SETTLE_MS = 8_000L
        private const val FRONT_DELAY_MS = 1_500L
        private const val SETTLE_MS = 1_500L
        private val RESTING = setOf(SessionStatus.Idle, SessionStatus.Ended, SessionStatus.Evaluated, SessionStatus.Error)
        private const val ACTIONS = PlaybackStateCompat.ACTION_PLAY or PlaybackStateCompat.ACTION_PAUSE or
            PlaybackStateCompat.ACTION_PLAY_PAUSE or PlaybackStateCompat.ACTION_STOP or
            PlaybackStateCompat.ACTION_SKIP_TO_NEXT or PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
            PlaybackStateCompat.ACTION_PLAY_FROM_MEDIA_ID or PlaybackStateCompat.ACTION_PLAY_FROM_SEARCH

        /** Keeps a session started from the app's own screen alive with the screen off. */
        fun host(context: Context) {
            runCatching { ContextCompat.startForegroundService(context, Intent(context, TutorService::class.java)) }
        }

        /** The car connected; the system may refuse a start from the background, then the car screen starts it. */
        fun carConnected(context: Context) {
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, TutorService::class.java).setAction(ACTION_CAR))
            }
        }
    }
}
