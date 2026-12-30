/*
 * WHAT: Automatic post-End review progress and local read-only saved-review browsing.
 * HOW: Accepted corrections are saved to My mistakes by the review flow, not here; these views
 * reuse the brand theme and never start audio or model work on entry.
 */
package com.flux.englishtutor.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.flux.englishtutor.R
import com.flux.englishtutor.review.ReviewEndState
import com.flux.englishtutor.review.ReviewListing
import com.flux.englishtutor.review.SessionReview
import java.text.DateFormat
import java.util.Date

/**
 * WHAT: Shows the automatic review started by End, its result, and retry after failures.
 * HOW: Empty learner evidence makes no call; the button appears only after an error.
 */
@Composable
fun LessonReviewEnd(state: ReviewEndState, onGenerate: () -> Unit, onLeave: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(stringResource(R.string.review_end_title), style = MaterialTheme.typography.headlineMedium)
        Text(state.source.lessonTitle, style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.review_end_intro),
            style = MaterialTheme.typography.bodyLarge)
        if (!state.source.hasLearnerSpeech) {
            Text(stringResource(R.string.review_no_speech))
        }
        state.errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (state.working) {
            CircularProgressIndicator()
            Text(stringResource(R.string.review_working))
        }
        val record = state.record
        if (record != null) {
            Text(stringResource(R.string.review_saved), style = MaterialTheme.typography.titleMedium)
            val count = record.result.corrections.size
            Text(pluralStringResource(R.plurals.review_corrections_saved, count, count))
            SessionReviewContent(record)
        } else if (state.errorMessage != null) {
            Button(
                onClick = onGenerate,
                enabled = !state.working,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.review_try_again)) }
        }
        OutlinedButton(onClick = onLeave, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.review_back_home)) }
    }
}

/**
 * WHAT: Shows accepted feedback without inferring pronunciation quality from transcriptions.
 * HOW: Evidence pairs stack vertically; original speech-recognition wording is not struck out.
 */
@Composable
internal fun SessionReviewContent(record: SessionReview) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(reviewDate(record.time), style = MaterialTheme.typography.labelLarge)
        Text(stringResource(R.string.review_transcript_note),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(record.result.summary, style = MaterialTheme.typography.bodyLarge)
        Text(stringResource(R.string.review_next_goal), style = MaterialTheme.typography.titleMedium)
        Text(record.result.objective, style = MaterialTheme.typography.bodyLarge)
        if (record.result.vocabulary.isNotEmpty()) {
            Text(stringResource(R.string.review_new_words), style = MaterialTheme.typography.titleMedium)
            record.result.vocabulary.forEach { word ->
                Text("${word.english} — ${word.native}", style = MaterialTheme.typography.bodyLarge)
            }
        }
        if (record.result.corrections.isEmpty()) Text(stringResource(R.string.review_no_corrections))
        record.result.corrections.forEach { correction ->
            Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.medium) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.review_you_said_turn, correction.learnerTurn), style = MaterialTheme.typography.labelLarge)
                    Text(correction.original, style = MaterialTheme.typography.bodyLarge)
                    Text(stringResource(R.string.review_tutor_correction_turn, correction.tutorTurn), style = MaterialTheme.typography.labelLarge)
                    Text(correction.corrected, style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

/**
 * WHAT: Lists saved reviews without model calls; detail is read-only.
 * HOW: Selection is saved by record identity. Back returns detail -> list -> Home.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SavedReviewsScreen(
    listing: ReviewListing?,
    errorMessage: String?,
    onRetry: () -> Unit,
    onBack: () -> Unit,
) {
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = listing?.records?.firstOrNull { it.id == selectedId }
    val back = { if (selected != null) selectedId = null else onBack() }
    BackHandler(onBack = back)
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(if (selected == null) R.string.common_session_reviews else R.string.review_title_single)) },
            navigationIcon = {
                IconButton(onClick = back) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back))
                }
            },
        )
    }) { padding ->
        if (selected != null) {
            Column(
                Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(selected.source.lessonTitle, style = MaterialTheme.typography.titleLarge)
                SessionReviewContent(selected)
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                val feedback = errorMessage ?: listing?.warning
                if (feedback != null) item {
                    Text(feedback, color = MaterialTheme.colorScheme.error)
                    OutlinedButton(onClick = onRetry) { Text(stringResource(R.string.common_retry)) }
                }
                if (listing == null && errorMessage == null) item { CircularProgressIndicator() }
                if (listing != null && listing.records.isEmpty() && listing.warning == null) item {
                    Text(stringResource(R.string.review_empty))
                }
                items(listing?.records.orEmpty(), key = { it.id }) { record ->
                    ElevatedCard(onClick = { selectedId = record.id }, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(reviewDate(record.time), style = MaterialTheme.typography.titleMedium)
                            Text(record.source.lessonTitle, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                            Text(record.result.summary, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
        }
    }
}

private fun reviewDate(time: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(time))
