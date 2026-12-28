/*
 * WHAT: Проигрывает одну фразу выбранным голосом, чтобы голос репетитора можно было выбрать на слух.
 * HOW: Открывает короткое соединение с Gemini Live тем же способом, что и разговор, просит сказать
 * одну фразу, проигрывает ответ и закрывает соединение. Микрофон не используется.
 */
package com.flux.englishtutor.audio

import android.os.Handler
import android.os.Looper
import com.flux.englishtutor.live.CloseCause
import com.flux.englishtutor.live.LiveClient
import com.flux.englishtutor.live.LiveProtocol
import com.flux.englishtutor.live.ServerEvent

class VoicePreview {
    private val main = Handler(Looper.getMainLooper())
    private var client: LiveClient? = null
    private var player: AudioPlayer? = null

    /** Проигрывает образец; [onDone] вызывается в главном потоке: null — доиграло, иначе текст ошибки. */
    fun play(apiKey: String, model: String, voice: String, speed: Float, onDone: (String?) -> Unit) {
        stop()
        val out = AudioPlayer(speed, media = true).also { it.start() }
        player = out
        lateinit var connection: LiveClient
        connection = LiveClient(object : LiveClient.Listener {
            override fun onEvent(event: ServerEvent) {
                main.post {
                    if (client !== connection) return@post
                    when (event) {
                        ServerEvent.SetupComplete -> connection.send(LiveProtocol.textMessage(SAMPLE))
                        is ServerEvent.Audio -> out.enqueue(event.pcm)
                        ServerEvent.TurnComplete -> {
                            connection.close()
                            client = null
                            waitForSilence(out, onDone)
                        }
                        else -> Unit
                    }
                }
            }

            override fun onClosed(message: String, cause: CloseCause) {
                main.post {
                    if (client !== connection) return@post
                    stop()
                    onDone(message)
                }
            }
        })
        client = connection
        connection.connect(
            apiKey,
            LiveProtocol.setupMessage(model, voice, INSTRUCTION, null, languageHints = listOf("en-US")),
        )
    }

    /** Звук ещё доигрывается после конца ответа: освободить проигрыватель, когда он замолчит. */
    private fun waitForSilence(out: AudioPlayer, onDone: (String?) -> Unit) {
        main.postDelayed({
            if (player !== out) return@postDelayed
            if (out.isSpeaking()) {
                waitForSilence(out, onDone)
            } else {
                out.release()
                player = null
                onDone(null)
            }
        }, 250)
    }

    fun stop() {
        client?.close()
        client = null
        player?.release()
        player = null
    }

    private companion object {
        const val INSTRUCTION = "You are a voice sample. Say exactly the sentence you are given, warmly and naturally, and nothing else."
        const val SAMPLE = "Say exactly: Hi! I'm your English tutor. So, how was your day? Tell me everything."
    }
}
