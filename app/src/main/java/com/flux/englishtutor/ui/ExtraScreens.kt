/*
 * WHAT: Three small screens: adding a text as lessons, the learner's saved words, and
 * the one-time preparation of the phone for sessions in the car.
 * HOW: Plain lists and buttons in the app theme. The preparation screen only opens the system's
 * own permission dialogs and settings pages; it changes nothing by itself.
 */
package com.flux.englishtutor.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.flux.englishtutor.R
import com.flux.englishtutor.lesson.DocImporter
import com.flux.englishtutor.lesson.Lesson
import com.flux.englishtutor.lesson.LessonStore
import com.flux.englishtutor.review.SavedWord
import com.flux.englishtutor.review.VocabStore
import com.flux.englishtutor.settings.AppSettings
import java.io.IOException
import kotlinx.coroutines.launch

/** What to import: a file, or text shared from another app. */
data class ImportRequest(val uri: Uri? = null, val text: String? = null, val title: String? = null)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SimpleScreen(title: String, onBack: () -> Unit, content: @Composable (PaddingValues) -> Unit) {
    BackHandler(onBack = onBack)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back)) }
                },
            )
        },
        content = content,
    )
}

/**
 * WHAT: Imports [request] and offers to open the first lesson made from it.
 * HOW: The import runs once per request; an error stays on screen with its explanation.
 */
@Composable
fun ImportScreen(request: ImportRequest, settings: AppSettings, onOpenLesson: (String) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    var lessons by remember(request) { mutableStateOf<List<Lesson>?>(null) }
    var error by remember(request) { mutableStateOf<String?>(null) }
    val sharedTitle = stringResource(R.string.add_text_shared_title)
    val readError = stringResource(R.string.add_text_read_error)
    LaunchedEffect(request) {
        val importer = DocImporter(context.applicationContext, LessonStore(context))
        try {
            lessons = when {
                request.uri != null -> importer.importFile(request.uri, settings)
                else -> importer.importText(request.title ?: sharedTitle, request.text.orEmpty())
            }
        } catch (e: IOException) {
            error = e.message ?: readError
        }
    }
    SimpleScreen(stringResource(R.string.add_text_title), onBack) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val made = lessons
            when {
                error != null -> {
                    Text(error.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyLarge)
                    OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.common_back)) }
                }
                made == null -> {
                    CircularProgressIndicator()
                    Text(stringResource(R.string.add_text_reading), style = MaterialTheme.typography.bodyLarge)
                }
                else -> {
                    Text(
                        if (made.size == 1) stringResource(R.string.add_text_done_single, made[0].title)
                        else pluralStringResource(R.plurals.add_text_done_parts, made.size, made.size),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        stringResource(R.string.add_text_car_hint),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(onClick = { onOpenLesson(made[0].id) }, enabled = settings.hasApiKey, modifier = Modifier.fillMaxWidth()) {
                        Text(if (made.size == 1) stringResource(R.string.add_text_discuss_now) else stringResource(R.string.add_text_start_first_part))
                    }
                    OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.add_text_to_lessons)) }
                }
            }
        }
    }
}

/** The words and phrases collected from session reviews, newest first; each can be removed. */
@Composable
fun WordsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val store = remember { VocabStore(context) }
    val scope = rememberCoroutineScope()
    var version by remember { mutableIntStateOf(0) }
    val words by produceState<List<SavedWord>?>(null, version) {
        value = try {
            store.all()
        } catch (e: IOException) {
            emptyList()
        }
    }
    SimpleScreen(stringResource(R.string.words_title), onBack) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(
                    stringResource(R.string.words_intro),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (words == null) item { CircularProgressIndicator() }
            if (words?.isEmpty() == true) item { Text(stringResource(R.string.words_empty)) }
            items(words.orEmpty(), key = { it.english }) { word ->
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(word.english, style = MaterialTheme.typography.titleMedium)
                            Text(word.native, style = MaterialTheme.typography.bodyMedium)
                        }
                        TextButton(onClick = {
                            scope.launch {
                                runCatching { store.delete(word.english) }
                                version++
                            }
                        }) { Text(stringResource(R.string.words_remove)) }
                    }
                }
            }
        }
    }
}

/**
 * WHAT: The one-time checklist for hands-free sessions in the car, with the state of each item.
 * HOW: Each button opens the system's own dialog or settings page; the states are read again
 * whenever the screen comes back to the front.
 */
@SuppressLint("BatteryLife")
@Composable
fun SetupScreen(settings: AppSettings, onOpenSettings: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh++ }
    fun granted(permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    fun open(intent: Intent) {
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { runCatching { context.startActivity(appDetails(context)) } }
    }
    // Read on every recomposition that follows a refresh.
    @Suppress("UNUSED_EXPRESSION") refresh
    val mic = granted(Manifest.permission.RECORD_AUDIO)
    val notifications = Build.VERSION.SDK_INT < 33 || granted(Manifest.permission.POST_NOTIFICATIONS)
    val bluetooth = Build.VERSION.SDK_INT < 31 || granted(Manifest.permission.BLUETOOTH_CONNECT)
    val overlay = Settings.canDrawOverlays(context)
    val battery = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

    SimpleScreen(stringResource(R.string.car_setup_title), onBack) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.car_setup_intro),
                style = MaterialTheme.typography.bodyMedium,
            )
            SetupRow(stringResource(R.string.car_setup_key_title), settings.hasApiKey, stringResource(R.string.car_setup_key_why), stringResource(R.string.car_setup_open_settings), onOpenSettings)
            SetupRow(stringResource(R.string.car_setup_mic_title), mic, stringResource(R.string.car_setup_mic_why), stringResource(R.string.car_setup_allow)) { ask.launch(arrayOf(Manifest.permission.RECORD_AUDIO)) }
            SetupRow(stringResource(R.string.car_setup_notifications_title), notifications, stringResource(R.string.car_setup_notifications_why), stringResource(R.string.car_setup_allow)) {
                if (Build.VERSION.SDK_INT >= 33) ask.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
            }
            SetupRow(stringResource(R.string.car_setup_bluetooth_title), bluetooth, stringResource(R.string.car_setup_bluetooth_why), stringResource(R.string.car_setup_allow)) {
                if (Build.VERSION.SDK_INT >= 31) ask.launch(arrayOf(Manifest.permission.BLUETOOTH_CONNECT))
            }
            SetupRow(stringResource(R.string.car_setup_overlay_title), overlay, stringResource(R.string.car_setup_overlay_why), stringResource(R.string.car_setup_open_setting)) {
                open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
            }
            SetupRow(stringResource(R.string.car_setup_battery_title), battery, stringResource(R.string.car_setup_battery_why), stringResource(R.string.car_setup_allow)) {
                open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")))
            }
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.car_setup_huawei_title), style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(R.string.car_setup_huawei_steps),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedButton(onClick = { open(appDetails(context)) }) { Text(stringResource(R.string.car_setup_open_app_info)) }
                }
            }
            Text(
                stringResource(R.string.car_setup_in_car_hint),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun appDetails(context: Context) =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

@Composable
private fun SetupRow(title: String, done: Boolean, why: String, action: String, onClick: () -> Unit) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (done) "✓ $title" else title, style = MaterialTheme.typography.titleMedium)
            Text(why, style = MaterialTheme.typography.bodyMedium)
            if (done) {
                Text(stringResource(R.string.car_setup_done), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
            } else {
                Button(onClick = onClick) { Text(action) }
            }
        }
    }
}
