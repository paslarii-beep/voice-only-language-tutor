/*
 * WHAT: Three small screens in Russian: adding a text as lessons, the learner's saved words, and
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
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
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
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад") }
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
    LaunchedEffect(request) {
        val importer = DocImporter(context.applicationContext, LessonStore(context))
        try {
            lessons = when {
                request.uri != null -> importer.importFile(request.uri, settings)
                else -> importer.importText(request.title ?: "Shared text", request.text.orEmpty())
            }
        } catch (e: IOException) {
            error = e.message ?: "Не получилось прочитать файл."
        }
    }
    SimpleScreen("Новый текст", onBack) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val made = lessons
            when {
                error != null -> {
                    Text(error.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyLarge)
                    OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("Назад") }
                }
                made == null -> {
                    CircularProgressIndicator()
                    Text("Читаю файл… PDF читается через Gemini, это может занять до пары минут.", style = MaterialTheme.typography.bodyLarge)
                }
                else -> {
                    Text(
                        if (made.size == 1) "Готово. Текст добавлен как занятие «${made[0].title}»."
                        else "Готово. Текст длинный, поэтому разбит на ${made.size} частей. Они лежат в списке занятий по порядку.",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        "В машине занятие найдётся на вкладке «Мои тексты и темы», или просто скажите репетитору его название.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(onClick = { onOpenLesson(made[0].id) }, enabled = settings.hasApiKey, modifier = Modifier.fillMaxWidth()) {
                        Text(if (made.size == 1) "Обсудить сейчас" else "Начать с первой части")
                    }
                    OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("К списку занятий") }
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
    SimpleScreen("Мои слова", onBack) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(
                    "Слова и выражения, которых не хватило в разговоре. Репетитор сам возвращается к ним в следующих занятиях, к каждому до четырёх раз.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (words == null) item { CircularProgressIndicator() }
            if (words?.isEmpty() == true) item { Text("Пока пусто. Слова появятся после первого занятия.") }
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
                        }) { Text("Убрать") }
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

    SimpleScreen("Подготовка к машине", onBack) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                "Сделайте это один раз. Тогда в машине приложение появится на экране Android Auto, а репетитор сам спросит «Ready?» после подключения телефона.",
                style = MaterialTheme.typography.bodyMedium,
            )
            SetupRow("1. Ключ Gemini", settings.hasApiKey, "Без ключа разговор не начнётся.", "Открыть настройки", onOpenSettings)
            SetupRow("2. Микрофон", mic, "Чтобы репетитор вас слышал.", "Разрешить") { ask.launch(arrayOf(Manifest.permission.RECORD_AUDIO)) }
            SetupRow("3. Уведомления", notifications, "Значок идущего разговора с кнопкой «Закончить».", "Разрешить") {
                if (Build.VERSION.SDK_INT >= 33) ask.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
            }
            SetupRow("4. Устройства поблизости (Bluetooth)", bluetooth, "По подключению к машине репетитор понимает, что пора спросить «Ready?».", "Разрешить") {
                if (Build.VERSION.SDK_INT >= 31) ask.launch(arrayOf(Manifest.permission.BLUETOOTH_CONNECT))
            }
            SetupRow("5. Поверх других приложений", overlay, "Позволяет приложению самому открыться, если телефон не даёт микрофон в фоне.", "Открыть настройку") {
                open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
            }
            SetupRow("6. Не усыплять приложение", battery, "Иначе телефон может оборвать разговор при выключенном экране.", "Разрешить") {
                open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")))
            }
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("7. Huawei: запуск приложений", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Настройки телефона → Приложения → Запуск приложений → Voice Tutor → «Управление вручную» и включить все три переключателя: автозапуск, косвенный запуск, работа в фоне. Этого приложение проверить само не может.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedButton(onClick = { open(appDetails(context)) }) { Text("Открыть сведения о приложении") }
                }
            }
            Text(
                "В машине: телефон по проводу, VPN включён. Кнопки руля: ▶/пауза, «вперёд» — дальше, «назад» — повторить. Закончить можно словами «хватит» или «stop».",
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
                Text("Готово", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
            } else {
                Button(onClick = onClick) { Text(action) }
            }
        }
    }
}
