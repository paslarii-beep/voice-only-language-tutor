/*
 * WHAT: Owns the process-wide session engine and follows the Android Auto connection.
 * HOW: The engine outlives activities, so a session started in the car or continued with the
 * screen off keeps running. When the car disconnects, a session that sounds in the car ends and
 * keeps its results.
 */
package com.flux.englishtutor

import com.flux.englishtutor.i18n.AppLanguage
import com.flux.englishtutor.i18n.Texts
import android.app.Application
import androidx.car.app.connection.CarConnection
import com.flux.englishtutor.car.TutorService
import com.flux.englishtutor.conversation.CarState
import com.flux.englishtutor.conversation.SessionEngine

class TutorApp : Application() {

    lateinit var engine: SessionEngine
        private set

    override fun onCreate() {
        super.onCreate()
        // Notifications, the car screen and error messages take their texts in the interface language.
        Texts.use(AppLanguage.wrap(this))
        engine = SessionEngine(this)
        // A phone without Android Auto simply never reports a car.
        runCatching {
            CarConnection(this).type.observeForever { type ->
                val connected = type == CarConnection.CONNECTION_TYPE_PROJECTION
                val changed = connected != CarState.connected
                CarState.connected = connected
                if (!changed) return@observeForever
                if (connected) TutorService.carConnected(this) else if (engine.inCar) engine.finish()
            }
        }
    }
}
