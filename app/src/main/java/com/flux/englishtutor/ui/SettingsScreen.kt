package com.flux.englishtutor.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.flux.englishtutor.audio.VoicePreview
import com.flux.englishtutor.conversation.plainError
import com.flux.englishtutor.settings.AppSettings

import java.util.Locale

/**
 * WHAT: Edits all settings and returns them via [onSave].
 * HOW:  Form state uses `remember`, not `rememberSaveable`, so the plaintext API key is
 *       never written to the saved-instance-state bundle.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    initial: AppSettings,
    onSave: (AppSettings) -> Unit,
    onBack: () -> Unit,
    saving: Boolean = false,
    errorMessage: String? = null,
) {
    var apiKey by remember { mutableStateOf(initial.apiKey) }
    var keyVisible by remember { mutableStateOf(false) }
    var level by remember { mutableStateOf(initial.level) }
    var nativeLanguage by remember { mutableStateOf(initial.nativeLanguage) }
    var voice by remember { mutableStateOf(initial.voice) }
    var speakingSpeed by remember { mutableFloatStateOf(initial.speakingSpeed) }
    var liveModel by remember { mutableStateOf(initial.liveModel) }
    var textModel by remember { mutableStateOf(initial.textModel) }
    var persona by remember { mutableStateOf(initial.persona) }
    var profile by remember { mutableStateOf(initial.profile) }
    var carAudio by remember { mutableStateOf(initial.carAudio) }
    var autoReady by remember { mutableStateOf(initial.autoReady) }
    var pauseMs by remember { mutableStateOf(initial.pauseMs) }
    var translate by remember { mutableStateOf(initial.translate) }
    var corrections by remember { mutableStateOf(initial.corrections) }
    var noiseGuard by remember { mutableStateOf(initial.noiseGuard) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack, enabled = !saving) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Button(
                    onClick = {
                        onSave(
                            AppSettings(
                                apiKey = apiKey.trim(),
                                level = level,
                                nativeLanguage = nativeLanguage.trim().ifEmpty { AppSettings.DEFAULT_NATIVE_LANGUAGE },
                                voice = voice,
                                speakingSpeed = speakingSpeed,
                                liveModel = liveModel.trim().ifEmpty { AppSettings.DEFAULT_LIVE_MODEL },
                                textModel = textModel.trim().ifEmpty { AppSettings.DEFAULT_TEXT_MODEL },
                                persona = persona,
                                profile = profile.trim().ifEmpty { AppSettings.DEFAULT_PROFILE },
                                carAudio = carAudio,
                                autoReady = autoReady,
                                patientPauses = true,
                                pauseMs = pauseMs,
                                translate = translate,
                                corrections = corrections,
                                noiseGuard = noiseGuard,
                            ),
                        )
                    },
                    enabled = !saving,
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(16.dp)
                        .height(56.dp),
                ) {
                    Text(if (saving) "Saving…" else "Save")
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            if (errorMessage != null) {
                Text(errorMessage, color = MaterialTheme.colorScheme.error)
            }
            Section("Gemini API key") {
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    enabled = !saving,
                    placeholder = { Text("Paste your key") },
                    visualTransformation = if (keyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    trailingIcon = {
                        IconButton(onClick = { keyVisible = !keyVisible }, enabled = !saving) {
                            Icon(
                                imageVector = if (keyVisible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = if (keyVisible) "Hide key" else "Show key",
                            )
                        }
                    },
                    supportingText = { Text("Stored encrypted on this device.") },
                )
            }
            Section("Характер репетитора") {
                AppSettings.PERSONAS.forEach { (key, value) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = persona == key, onClick = { persona = key }, enabled = !saving)
                        Text(value.first, style = MaterialTheme.typography.bodyLarge)
                    }
                }
                Text(
                    "Можно сменить и голосом прямо в разговоре: «be more strict», «be funnier».",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Section("В машине") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = autoReady, onCheckedChange = { autoReady = it }, enabled = !saving)
                    Text("  Спрашивать «Ready?» при подключении к машине", style = MaterialTheme.typography.bodyLarge)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = carAudio == AppSettings.CAR_AUDIO_MEDIA, onClick = { carAudio = AppSettings.CAR_AUDIO_MEDIA }, enabled = !saving)
                    Text("Звук как музыка: голос чище, микрофон телефона, говорим по очереди", style = MaterialTheme.typography.bodyMedium)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = carAudio == AppSettings.CAR_AUDIO_CALL, onClick = { carAudio = AppSettings.CAR_AUDIO_CALL }, enabled = !saving)
                    Text("Звук как звонок: микрофон машины, можно перебивать, голос как по телефону", style = MaterialTheme.typography.bodyMedium)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = noiseGuard, onCheckedChange = { noiseGuard = it }, enabled = !saving)
                    Text("  Меньше реагировать на посторонний шум", style = MaterialTheme.typography.bodyLarge)
                }
                Text(
                    "Шум машины и разговоры рядом реже принимаются за ваш ответ. Если репетитор перестал слышать тихую речь, выключите.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text("Как часто поправлять меня вслух", style = MaterialTheme.typography.bodyLarge)
                listOf(
                    AppSettings.CORRECTIONS_RARE to "Редко: только важное, разговор почти не прерывается",
                    AppSettings.CORRECTIONS_NORMAL to "Обычно: примерно каждую вторую фразу с ошибкой",
                    AppSettings.CORRECTIONS_OFTEN to "Часто: каждую фразу с ошибкой, включая мелочи",
                ).forEach { (key, label) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = corrections == key, onClick = { corrections = key }, enabled = !saving)
                        Text(label, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Text(
                    "Можно голосом: «поправляй меня чаще», «поправляй реже».",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = translate, onCheckedChange = { translate = it }, enabled = !saving)
                    Text("  Повторять каждую фразу репетитора по-русски", style = MaterialTheme.typography.bodyLarge)
                }
                Text(
                    "Для начала, пока трудно понимать на слух. Можно включать и выключать голосом: «переводи свои фразы», «хватит переводить».",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "Сколько ждать, пока я думаю над фразой: ${"%.1f".format(pauseMs / 1000f)} с",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Slider(
                    value = pauseMs.toFloat(),
                    onValueChange = { pauseMs = AppSettings.pauseWithin(it.toInt()) },
                    valueRange = AppSettings.MIN_PAUSE_MS.toFloat()..AppSettings.MAX_PAUSE_MS.toFloat(),
                    steps = (AppSettings.MAX_PAUSE_MS - AppSettings.MIN_PAUSE_MS) / 500 - 1,
                    enabled = !saving,
                )
                Text(
                    "Меньше — отвечает быстрее, но может перебить. Больше — даёт додумать. Можно менять и голосом: «жди дольше», «отвечай быстрее».",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Section("О себе (репетитор учитывает это в темах)") {
                OutlinedTextField(
                    value = profile,
                    onValueChange = { profile = it },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !saving,
                    minLines = 2,
                    supportingText = { Text("Отправляется в Gemini вместе с разговором. Без фамилии и без данных пациентов.") },
                )
            }
            Section("English level") {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    AppSettings.LEVELS.forEachIndexed { index, option ->
                        SegmentedButton(
                            selected = level == option,
                            enabled = !saving,
                            onClick = { level = option },
                            shape = SegmentedButtonDefaults.itemShape(index, AppSettings.LEVELS.size),
                        ) {
                            Text(option)
                        }
                    }
                }
            }
            Section("Native language") {
                OutlinedTextField(
                    value = nativeLanguage,
                    onValueChange = { nativeLanguage = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    enabled = !saving,
                    supportingText = { Text("Used for topic requests and single-expression translations.") },
                )
            }
            Section("Tutor voice") {
                VoicePicker(selected = voice, onSelect = { voice = it }, enabled = !saving)
                // Образец голоса: одна фраза через Gemini, чтобы выбрать на слух.
                val preview = remember { VoicePreview() }
                var previewing by remember { mutableStateOf(false) }
                var previewError by remember { mutableStateOf<String?>(null) }
                DisposableEffect(Unit) { onDispose { preview.stop() } }
                OutlinedButton(
                    onClick = {
                        previewing = true
                        previewError = null
                        preview.play(
                            apiKey.trim(), liveModel.trim().ifEmpty { AppSettings.DEFAULT_LIVE_MODEL }, voice, speakingSpeed,
                        ) { error ->
                            previewing = false
                            previewError = error?.let { plainError(it) }
                        }
                    },
                    enabled = !saving && !previewing && apiKey.isNotBlank(),
                ) { Text(if (previewing) "Говорит…" else "Послушать этот голос") }
                previewError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                Text(
                    "Выбери голос в списке и нажми «Послушать». Нужен интернет и VPN. Чтобы голос остался, нажми Save.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Section("Tutor speaking speed") {
                Text(String.format(Locale.US, "%.2f×", speakingSpeed), style = MaterialTheme.typography.bodyLarge)
                Slider(
                    value = speakingSpeed,
                    enabled = !saving,
                    onValueChange = { speakingSpeed = AppSettings.roundSpeed(it) },
                    valueRange = AppSettings.MIN_SPEAKING_SPEED..AppSettings.MAX_SPEAKING_SPEED,
                    steps = 5,
                )
                Text(
                    "Applies from the next session.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Section("Models") {
                OutlinedTextField(
                    value = liveModel,
                    onValueChange = { liveModel = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    enabled = !saving,
                    label = { Text("Conversation (Live API)") },
                )
                OutlinedTextField(
                    value = textModel,
                    onValueChange = { textModel = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    enabled = !saving,
                    label = { Text("Text tasks") },
                )
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        content()
    }
}

@Composable
private fun VoicePicker(selected: String, onSelect: (String) -> Unit, enabled: Boolean) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(
            onClick = { expanded = true },
            enabled = enabled,
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp),
        ) {
            Text(selected, modifier = Modifier.weight(1f))
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            AppSettings.VOICES.forEach { name ->
                DropdownMenuItem(
                    text = { Text(AppSettings.VOICE_STYLES[name]?.let { "$name — $it" } ?: name) },
                    onClick = {
                        onSelect(name)
                        expanded = false
                    },
                )
            }
        }
    }
}
