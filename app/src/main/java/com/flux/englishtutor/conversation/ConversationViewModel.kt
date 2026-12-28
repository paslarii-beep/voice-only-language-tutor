/*
 * WHAT: Gives the conversation screen the running session.
 * HOW: The session itself lives in the process-wide SessionEngine, hosted by TutorService, so it
 * goes on with the screen off, in the car and after the activity is closed.
 */
package com.flux.englishtutor.conversation

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.flux.englishtutor.TutorApp
import com.flux.englishtutor.car.TutorService
import com.flux.englishtutor.review.SavedMistake
import com.flux.englishtutor.settings.AppSettings
import kotlinx.coroutines.flow.StateFlow

class ConversationViewModel(application: Application) : AndroidViewModel(application) {

    private val engine = (application as TutorApp).engine
    val state: StateFlow<ConversationUiState> = engine.state

    /** Opens the requested session unless one is already running (for example started in the car). */
    fun start(settings: AppSettings, lessonId: String?, levelCheck: Boolean, mistakes: List<SavedMistake>? = null) {
        if (engine.state.value.status != SessionStatus.Idle) return
        TutorService.host(getApplication())
        engine.start(settings, lessonId, levelCheck, mistakes)
    }

    fun toggleMute() = engine.toggleMute()
    fun stop() = engine.stop()
    fun endLessonForReview(): Boolean = engine.endLessonForReview()
    fun requestSessionReview() = engine.requestSessionReview()
    fun endLevelCheck(): Boolean = engine.endLevelCheck()
    fun retryEvaluation() = engine.retryEvaluation()
}
