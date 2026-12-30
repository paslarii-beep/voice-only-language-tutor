/*
 * WHAT: Home lists catalog and custom lessons with settings, history and creation access.
 * HOW: Existing lesson tiles/actions are reused; New lesson offers voice or text creation.
 * Sessions and creation need an API key; local Level history and My mistakes need no key or microphone.
 * Saved reviews open from lesson menus without starting a session.
 */
package com.flux.englishtutor.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.flux.englishtutor.R
import com.flux.englishtutor.i18n.Texts
import com.flux.englishtutor.lesson.Lesson
import com.flux.englishtutor.settings.AppSettings

/**
 * WHAT: Lists available lessons and exposes settings, level checks, saved level history and saved mistakes.
 * HOW: Session actions require an API key; local history/mistakes callbacks are independent of sessions.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    settings: AppSettings,
    lessons: List<Lesson>?,
    micPermissionDenied: Boolean,
    errorMessage: String?,
    onRetryLessons: () -> Unit,
    onOpenLesson: (id: String) -> Unit,
    onRestartLesson: (Lesson) -> Unit,
    onDeleteLesson: (Lesson) -> Unit,
    onNewLessonByVoice: () -> Unit,
    onNewLessonByText: () -> Unit,
    onCheckLevel: () -> Unit,
    onOpenLevelHistory: () -> Unit,
    onOpenMistakes: () -> Unit,
    onOpenReviews: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onAddText: () -> Unit = {},
    onOpenWords: () -> Unit = {},
    onOpenSetup: () -> Unit = {},
    onOpenAllReviews: () -> Unit = {},
    usageLine: String? = null,
) {
    var chooseCreation by rememberSaveable { mutableStateOf(false) }
    if (chooseCreation) {
        AlertDialog(
            onDismissRequest = { chooseCreation = false },
            title = { Text(stringResource(R.string.home_new_lesson)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.home_new_lesson_prompt))
                    Button(
                        onClick = { chooseCreation = false; onNewLessonByVoice() },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.home_by_voice)) }
                    OutlinedButton(
                        onClick = { chooseCreation = false; onNewLessonByText() },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.home_by_text)) }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { chooseCreation = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name), fontWeight = FontWeight.SemiBold) },
                actions = {
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Outlined.Settings, contentDescription = stringResource(R.string.home_settings))
                    }
                },
            )
        },
        floatingActionButton = {
            if (settings.hasApiKey) {
                ExtendedFloatingActionButton(
                    onClick = { chooseCreation = true },
                    icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                    text = { Text(stringResource(R.string.home_new_lesson)) },
                )
            }
        },
    ) { padding ->
        val now = System.currentTimeMillis()
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            // The bottom space keeps the last card clear of the New lesson button.
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.home_level_line, settings.level, settings.nativeLanguage),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(onClick = onCheckLevel, enabled = settings.hasApiKey) { Text(stringResource(R.string.home_check_level)) }
                }
            }
            if (usageLine != null) {
                item {
                    Text(
                        text = usageLine,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item {
                // Кнопки переносятся на следующую строку, если не помещаются по ширине.
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    OutlinedButton(onClick = onOpenLevelHistory) { Text(stringResource(R.string.common_level_history)) }
                    OutlinedButton(onClick = onOpenMistakes) { Text(stringResource(R.string.common_my_mistakes)) }
                    OutlinedButton(onClick = onOpenWords) { Text(stringResource(R.string.home_my_words)) }
                    OutlinedButton(onClick = onOpenAllReviews) { Text(stringResource(R.string.home_reviews)) }
                }
            }
            item {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Button(onClick = onAddText) { Text(stringResource(R.string.home_add_text)) }
                    OutlinedButton(onClick = onOpenSetup) { Text(stringResource(R.string.home_car_setup)) }
                }
            }
            if (!settings.hasApiKey) {
                item { ApiKeyMissingCard(onOpenSettings) }
            }
            if (micPermissionDenied) {
                item {
                    Text(
                        text = stringResource(R.string.home_mic_required),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            if (errorMessage != null) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(errorMessage, color = MaterialTheme.colorScheme.error)
                        OutlinedButton(onClick = onRetryLessons) { Text(stringResource(R.string.home_reload_lessons)) }
                    }
                }
            } else if (lessons == null) {
                item { CircularProgressIndicator() }
            }
            item {
                Text(
                    text = stringResource(R.string.home_lessons),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            items(lessons.orEmpty(), key = { it.id }) { lesson ->
                LessonCard(
                    lesson = lesson,
                    now = now,
                    enabled = settings.hasApiKey,
                    onClick = { onOpenLesson(lesson.id) },
                    onRestart = { onRestartLesson(lesson) },
                    onDelete = { onDeleteLesson(lesson) },
                    onOpenReviews = { onOpenReviews(lesson.id) },
                )
            }
        }
    }
}

@Composable
private fun LessonCard(
    lesson: Lesson,
    now: Long,
    enabled: Boolean,
    onClick: () -> Unit,
    onRestart: () -> Unit,
    onDelete: () -> Unit,
    onOpenReviews: () -> Unit,
) {
    val lastOpened = lesson.lastOpened
    ElevatedCard(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 16.dp, bottom = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LessonTile(lesson)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(lesson.title, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = if (lastOpened == null) {
                        stringResource(R.string.home_lesson_new)
                    } else {
                        stringResource(R.string.home_lesson_in_progress, lastPracticed(lastOpened, now))
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (lastOpened == null) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                )
            }
            Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            // Reviews stay available after Restart, including on an otherwise unopened card.
            LessonMenu(
                canRestart = lastOpened != null, canDelete = lesson.custom,
                onRestart = onRestart, onDelete = onDelete, onOpenReviews = onOpenReviews,
            )
        }
    }
}

@Composable
private fun LessonMenu(
    canRestart: Boolean,
    canDelete: Boolean,
    onRestart: () -> Unit,
    onDelete: () -> Unit,
    onOpenReviews: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.home_lesson_options))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.common_session_reviews)) },
                onClick = { expanded = false; onOpenReviews() },
            )
            if (canRestart) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.home_restart)) },
                    onClick = {
                        expanded = false
                        onRestart()
                    },
                )
            }
            if (canDelete) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.common_delete)) },
                    onClick = {
                        expanded = false
                        onDelete()
                    },
                )
            }
        }
    }
}

@Composable
private fun ApiKeyMissingCard(onOpenSettings: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = stringResource(R.string.home_api_key_required),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Text(
                text = stringResource(R.string.home_api_key_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Button(onClick = onOpenSettings) { Text(stringResource(R.string.home_open_settings)) }
        }
    }
}

/** How long ago a lesson was last practiced, in the interface language (plain code, so through Texts). */
internal fun lastPracticed(lastOpened: Long, now: Long): String {
    val hours = (now - lastOpened) / 3_600_000
    val days = hours / 24
    return when {
        hours < 1 -> Texts.get(R.string.home_practiced_just_now)
        days < 1 -> Texts.get(R.string.home_practiced_hours_ago, hours.toInt())
        days == 1L -> Texts.get(R.string.home_practiced_yesterday)
        else -> Texts.plural(R.plurals.home_practiced_days_ago, days.toInt())
    }
}
