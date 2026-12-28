/*
 * WHAT: Calls the text model over REST generateContent: topic preparation, lesson recaps,
 * level-check evaluations, and session reviews.
 * HOW: The API key travels only in the x-goog-api-key header, so it never appears in URLs or
 * error messages; it is never logged. Cancellation cancels the asynchronous HTTP call.
 */
package com.flux.englishtutor.prompt

import com.flux.englishtutor.review.ReviewProtocol
import com.flux.englishtutor.review.ReviewResult
import com.flux.englishtutor.review.ReviewSource
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

class TopicPreparer {

    /** Throws IOException when the request fails, the server returns an error, or the topic is invalid. */
    suspend fun prepare(apiKey: String, model: String, prompt: String): PreparedTopic =
        TopicProtocol.parseTopic(generate(apiKey, model, TopicProtocol.requestBody(prompt)))
            ?: throw IOException("The text model returned an invalid topic.")

    /** Throws IOException when the request fails, the server returns an error, or the recap is empty. */
    suspend fun recap(apiKey: String, model: String, prompt: String): String =
        TopicProtocol.parseText(generate(apiKey, model, TopicProtocol.textRequestBody(prompt)))
            ?: throw IOException("The text model returned an empty recap.")

    /** Throws IOException when the request fails, the server returns an error, or the evaluation is invalid. */
    suspend fun assess(apiKey: String, model: String, prompt: String): LevelCheckResult =
        TopicProtocol.parseLevelCheck(generate(apiKey, model, TopicProtocol.levelCheckRequestBody(prompt)))
            ?: throw IOException("The text model returned an invalid evaluation.")

    /**
     * WHAT: Returns session feedback with only corrections supported by captured speaker evidence.
     * HOW: Uses the same cancellable, header-authenticated REST boundary as other text work.
     */
    suspend fun review(apiKey: String, model: String, prompt: String, source: ReviewSource): ReviewResult =
        ReviewProtocol.parseResponse(generate(apiKey, model, ReviewProtocol.requestBody(prompt)), source)
            ?: throw IOException("The text model returned an invalid session review.")

    /**
     * WHAT: The plain text of a PDF, read by the text model.
     * HOW: The file travels inline in the request; a long document takes minutes, hence the slow client.
     * Throws IOException when the request fails or no text comes back.
     */
    suspend fun extractPdf(apiKey: String, model: String, pdf: ByteArray): String {
        val request = Request.Builder()
            .url(TopicProtocol.url(model))
            .header("x-goog-api-key", apiKey)
            .post(TopicProtocol.pdfRequestBody(pdf).toRequestBody(JSON))
            .build()
        val body = slowHttp.newCall(request).awaitBody()
        if (TopicProtocol.cutShort(body)) {
            throw IOException("PDF слишком длинный: Gemini не успевает выдать весь текст. Разделите файл на части по 20–30 страниц или сохраните его как Word или EPUB.")
        }
        return TopicProtocol.parseText(body) ?: throw IOException("Из PDF не удалось получить текст.")
    }

    /** The successful response body; cancellation also ends the underlying request. */
    private suspend fun generate(apiKey: String, model: String, body: String): String {
        val request = Request.Builder()
            .url(TopicProtocol.url(model))
            .header("x-goog-api-key", apiKey)
            .post(body.toRequestBody(JSON))
            .build()
        // Сеть на телефоне часто «моргает» (VPN ещё подключается, смена Wi-Fi на мобильную связь):
        // адрес не найден или соединение не установилось — подождать и попробовать ещё, до трёх раз.
        var attempt = 0
        while (true) {
            try {
                return http.newCall(request).awaitBody()
            } catch (e: IOException) {
                val blink = e is java.net.UnknownHostException || e is java.net.ConnectException
                if (!blink || ++attempt >= NETWORK_TRIES) throw e
                kotlinx.coroutines.delay(RETRY_PAUSE_MS)
            }
        }
    }

    private companion object {
        const val NETWORK_TRIES = 3
        const val RETRY_PAUSE_MS = 2_000L
        val JSON = "application/json".toMediaType()
        // The text model sometimes takes over 30 s to answer (measured 21–34 s for a topic), and
        // sends nothing until then, so the default 10 s read timeout must be raised too.
        val http: OkHttpClient = OkHttpClient.Builder()
            .callTimeout(90, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .build()
        val slowHttp: OkHttpClient = http.newBuilder()
            .callTimeout(6, TimeUnit.MINUTES)
            .readTimeout(6, TimeUnit.MINUTES)
            .writeTimeout(2, TimeUnit.MINUTES)
            .build()
    }
}
