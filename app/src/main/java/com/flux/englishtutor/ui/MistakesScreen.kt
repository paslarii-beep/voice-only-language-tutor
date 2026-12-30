/*
 * WHAT: Local My mistakes list with independent Delete and selected voice practice.
 * HOW: Existing theme and stacked evidence pairs; IO starts only from button callbacks or list
 * loading. Failed actions retain their content and can be retried without new model calls.
 * Only explicit practice starts microphone/Live.
 */
package com.flux.englishtutor.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.flux.englishtutor.R
import com.flux.englishtutor.i18n.Texts
import com.flux.englishtutor.review.MistakeListing
import com.flux.englishtutor.review.MistakePractice
import com.flux.englishtutor.review.MistakeStore
import com.flux.englishtutor.review.SavedMistake
import java.io.IOException
import kotlinx.coroutines.launch

/**
 * WHAT: Browses/deletes local saved pairs and explicitly selects 1–5 for voice practice.
 * HOW: Browsing needs no key or microphone. Only Review my mistakes invokes the ordinary
 * session permission flow; practice selection is ephemeral and does not change recurrence.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MistakesScreen(
    onBack: () -> Unit,
    onPractice: (List<SavedMistake>) -> Unit,
    hasApiKey: Boolean,
    micPermissionDenied: Boolean,
) {
    val context = LocalContext.current
    val store = remember(context) { MistakeStore(context) }
    val scope = rememberCoroutineScope()
    var version by remember { mutableIntStateOf(0) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var actionError by remember { mutableStateOf<String?>(null) }
    var deletingId by remember { mutableStateOf<String?>(null) }
    var selectedIds by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val listing by produceState<MistakeListing?>(null, version) {
        value = null
        loadError = null
        try { value = store.all() } catch (e: IOException) {
            loadError = Texts.get(R.string.mistakes_load_error, e.message ?: e.javaClass.simpleName)
        }
    }
    val selected = listing?.records.orEmpty().filter { it.id in selectedIds }
    BackHandler(onBack = onBack)
    Scaffold(topBar = {
        TopAppBar(title = { Text(stringResource(R.string.common_my_mistakes)) }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back)) }
        })
    }) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item { Text(stringResource(R.string.mistakes_intro)) }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.mistakes_choose, selected.size))
                    if (!hasApiKey) Text(stringResource(R.string.mistakes_api_key_hint))
                    if (micPermissionDenied) Text(stringResource(R.string.mistakes_mic_needed), color = MaterialTheme.colorScheme.error)
                    Button(
                        enabled = hasApiKey && deletingId == null && MistakePractice.canStart(selected.size),
                        onClick = {
                            if (hasApiKey && deletingId == null && MistakePractice.canStart(selected.size)) onPractice(selected)
                        },
                    ) { Text(stringResource(R.string.mistakes_review_button)) }
                }
            }
            actionError?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error) } }
            val feedback = loadError ?: listing?.warning
            if (feedback != null) item {
                Text(feedback, color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = { version++ }) { Text(stringResource(R.string.common_retry)) }
            }
            if (listing == null && loadError == null) item { CircularProgressIndicator() }
            if (listing?.records?.isEmpty() == true && listing?.warning == null) item {
                Text(stringResource(R.string.mistakes_empty))
            }
            items(listing?.records.orEmpty(), key = { it.id }) { mistake ->
                // Read here: the semantics block below is not composable.
                val selectDescription = stringResource(R.string.mistakes_select_description, mistake.corrected)
                Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.medium) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.common_you_said), style = MaterialTheme.typography.labelLarge)
                        Text(mistake.original, style = MaterialTheme.typography.bodyLarge)
                        Text(stringResource(R.string.common_tutor_correction), style = MaterialTheme.typography.labelLarge)
                        Text(mistake.corrected, style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.mistakes_occurrences, mistake.recurrence), style = MaterialTheme.typography.bodyMedium)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = mistake.id in selectedIds,
                                enabled = deletingId == null && (mistake.id in selectedIds || selected.size < 5),
                                onCheckedChange = { checked ->
                                    selectedIds = if (checked) selectedIds + mistake.id else selectedIds - mistake.id
                                },
                                modifier = Modifier.semantics { contentDescription = selectDescription },
                            )
                            Text(stringResource(R.string.mistakes_select_for_practice))
                        }
                        OutlinedButton(enabled = deletingId == null, onClick = {
                            if (deletingId == null) {
                                deletingId = mistake.id
                                actionError = null
                                scope.launch {
                                    try {
                                        store.delete(mistake.id)
                                        selectedIds = selectedIds - mistake.id
                                        version++
                                    } catch (e: IOException) {
                                        actionError = Texts.get(R.string.mistakes_delete_error, e.message ?: e.javaClass.simpleName)
                                    } finally { deletingId = null }
                                }
                            }
                        }) { Text(stringResource(if (deletingId == mistake.id) R.string.mistakes_deleting else R.string.common_delete)) }
                    }
                }
            }
        }
    }
}
