// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings.preferences

import android.content.Intent
import android.database.SQLException
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import helium314.keyboard.latin.R
import helium314.keyboard.latin.database.WordPriorityDatabase
import helium314.keyboard.latin.dictionary.getDictionaryLocales
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.latin.utils.locale
import helium314.keyboard.latin.common.LocaleUtils.localizedDisplayName
import helium314.keyboard.settings.DropDownField
import java.util.Locale
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.latin.utils.ThaiGestureWordPriorities
import helium314.keyboard.settings.Setting
import helium314.keyboard.settings.dialogs.ConfirmationDialog
import helium314.keyboard.settings.dialogs.InfoDialog
import helium314.keyboard.settings.dialogs.ThreeButtonAlertDialog
import helium314.keyboard.settings.filePicker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONException
import java.io.IOException

@Composable
fun WordPrioritiesPreference(setting: Setting) {
    var show by rememberSaveable { mutableStateOf(false) }
    Preference(setting.title, { show = true }, description = setting.description)
    if (show) WordPriorityEditor(setting.title) { show = false }
}

@Composable
fun WordPriorityEditor(title: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val database = remember { WordPriorityDatabase.get(context) }
    var language by rememberSaveable {
        mutableStateOf(SubtypeSettings.getSelectedSubtype(context.prefs()).locale().toLanguageTag())
    }
    var languages by remember { mutableStateOf(listOf(language)) }
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var editedOnly by rememberSaveable { mutableStateOf(false) }
    var offset by rememberSaveable { mutableStateOf(0) }
    var revision by remember { mutableStateOf(0) }
    var page by remember { mutableStateOf<WordPriorityDatabase.Page?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<WordPriorityDatabase.Entry?>(null) }
    var confirmReset by remember { mutableStateOf(false) }
    var pendingRestore by remember { mutableStateOf<String?>(null) }
    var ready by remember { mutableStateOf(false) }
    var addingCustom by remember { mutableStateOf(false) }
    var editingCustom by remember { mutableStateOf<WordPriorityDatabase.Entry?>(null) }
    var deletingCustom by remember { mutableStateOf<WordPriorityDatabase.Entry?>(null) }

    suspend fun perform(action: () -> Unit) {
        busy = true
        try {
            withContext(Dispatchers.IO) { action() }
            revision++
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Log.e("WordPriorityEditor", "File operation failed", e)
            error = e.message ?: e.toString()
        } catch (e: SQLException) {
            Log.e("WordPriorityEditor", "Database operation failed", e)
            error = e.message ?: e.toString()
        } catch (e: IllegalArgumentException) {
            Log.e("WordPriorityEditor", "Invalid dictionary data", e)
            error = e.message ?: e.toString()
        } catch (e: JSONException) {
            Log.e("WordPriorityEditor", "Invalid backup", e)
            error = e.message ?: e.toString()
        } catch (e: SecurityException) {
            Log.e("WordPriorityEditor", "File access denied", e)
            error = e.message ?: e.toString()
        } finally {
            busy = false
        }
    }

    LaunchedEffect(Unit) {
        var available = listOf(language)
        perform {
            database.initialize()
            available = (getDictionaryLocales(context).map { it.toLanguageTag() } + database.languages() + language).distinct().sorted()
        }
        languages = available
        ready = true
    }
    LaunchedEffect(language, ready) {
        if (!ready) return@LaunchedEffect
        page = null
        perform { database.loadInstalledCatalog(context, language = language) }
    }
    LaunchedEffect(query, editedOnly, offset, revision, ready, language) {
        if (!ready) return@LaunchedEffect
        delay(150)
        try {
            page = withContext(Dispatchers.IO) { database.page(query.trim(), editedOnly, offset, language) }
        } catch (e: SQLException) {
            Log.e("WordPriorityEditor", "Search failed", e)
            error = e.message ?: e.toString()
        } catch (e: IllegalArgumentException) {
            Log.e("WordPriorityEditor", "Invalid search", e)
            error = e.message ?: e.toString()
        }
    }

    val backup = filePicker { uri ->
        scope.launch {
            var success = false
            perform {
                val content = database.exportBackup()
                val output = context.contentResolver.openOutputStream(uri, "wt")
                    ?: throw IOException("Cannot open backup destination")
                output.bufferedWriter(Charsets.UTF_8).use { it.write(content) }
                success = true
            }
            if (success) message = context.getString(R.string.thai_words_backup_done)
        }
    }
    val restore = filePicker { uri ->
        scope.launch {
            var restoredText: String? = null
            perform {
                val input = context.contentResolver.openInputStream(uri)
                    ?: throw IOException("Cannot open backup")
                // Keep the bounded document until the user confirms replacing the database.
                restoredText = input.use { WordPriorityDatabase.readBackup(it) }
            }
            pendingRestore = restoredText
        }
    }

    Dialog(onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().imePadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(R.string.thai_words_close)) }
                }
                val current = page
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(stringResource(R.string.thai_words_description), style = MaterialTheme.typography.bodySmall)
                            DropDownField(languages, language, onSelected = {
                                if (!busy) { page = null; selected = null; language = it; query = ""; offset = 0 }
                            }) { Text(Locale.forLanguageTag(it).localizedDisplayName(context.resources)) }
                            if (Locale.forLanguageTag(language).language != "th")
                                Text(stringResource(R.string.word_priorities_non_thai), color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodySmall)
                            Row {
                                TextButton(enabled = !busy, onClick = {
                                    backup.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                                        .setType("application/json").putExtra(Intent.EXTRA_TITLE, WordPriorityDatabase.BACKUP_FILE))
                                }) { Text(stringResource(R.string.button_backup)) }
                                TextButton(enabled = !busy, onClick = {
                                    restore.launch(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"))
                                }) { Text(stringResource(R.string.button_restore)) }
                                TextButton(enabled = !busy, onClick = {
                                    scope.launch { perform { database.loadInstalledCatalog(context, true, language) } }
                                }) { Text(stringResource(R.string.thai_words_refresh)) }
                            }
                            Row {
                                TextButton(enabled = !busy, onClick = { addingCustom = true }) {
                                    Text(stringResource(R.string.custom_word_add))
                                }
                                TextButton(enabled = !busy, onClick = { editedOnly = !editedOnly; offset = 0 }) {
                                    Text(stringResource(if (editedOnly) R.string.thai_words_show_all else R.string.thai_words_show_edited))
                                }
                                TextButton(enabled = !busy, onClick = { confirmReset = true }) {
                                    Text(stringResource(R.string.thai_word_priorities_reset))
                                }
                            }
                            TextField(query, { query = it; offset = 0 }, singleLine = true,
                                modifier = Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.thai_words_search)) })
                            if (busy) CircularProgressIndicator()
                            if (current != null)
                                Text(stringResource(R.string.thai_words_count, current.total, current.catalogSize))
                        }
                    }
                    if (current != null)
                        items(current.entries, key = { it.word }) { entry ->
                            Column(Modifier.fillMaxWidth().clickable(enabled = !busy) { selected = entry }.padding(8.dp)) {
                                Text(entry.word, style = MaterialTheme.typography.titleMedium)
                                if (entry.excluded)
                                    Text(stringResource(R.string.word_excluded), color = MaterialTheme.colorScheme.error,
                                        style = MaterialTheme.typography.bodySmall)
                                if (entry.customFrequency != null)
                                    Text(stringResource(R.string.custom_word_source, entry.customFrequency),
                                        color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                                Text(stringResource(R.string.thai_words_values,
                                    entry.dictionaryFrequency?.toString() ?: stringResource(R.string.thai_words_absent),
                                    entry.priority?.frequency?.toString() ?: "-",
                                    entry.priority?.boost?.toString() ?: "0"),
                                    style = MaterialTheme.typography.bodySmall)
                            }
                            HorizontalDivider()
                        }
                }
                if (current != null) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(enabled = !busy && offset > 0, onClick = { offset = (offset - WordPriorityDatabase.PAGE_SIZE).coerceAtLeast(0) }) {
                            Text(stringResource(R.string.thai_words_previous))
                        }
                        TextButton(enabled = !busy && offset + WordPriorityDatabase.PAGE_SIZE < current.total,
                            onClick = { offset += WordPriorityDatabase.PAGE_SIZE }) {
                            Text(stringResource(R.string.thai_words_next))
                        }
                    }
                }
            }
        }
    }
    selected?.let { entry ->
        EditWordPriority(entry, { selected = null }, onSave = { priority ->
            selected = null
            scope.launch { perform { database.setPriority(entry.word, priority, language) } }
        }, onEditCustom = {
            selected = null
            editingCustom = entry
        }, onToggleExcluded = {
            selected = null
            scope.launch { perform { database.setExcluded(entry.word, !entry.excluded, language) } }
        })
    }
    if (addingCustom || editingCustom != null) {
        val entry = editingCustom
        CustomWordDialog(language, entry, onDismiss = { addingCustom = false; editingCustom = null },
            onDelete = {
                deletingCustom = entry
                editingCustom = null
            },
            onSave = { word, frequency ->
                addingCustom = false
                editingCustom = null
                scope.launch {
                    perform { database.saveCustomWord(word, frequency, language, entry?.word) }
                }
            })
    }
    deletingCustom?.let { entry ->
        ConfirmationDialog(
            onDismissRequest = { deletingCustom = null },
            title = { Text(stringResource(R.string.delete)) },
            content = { Text(stringResource(R.string.custom_word_delete_confirm, entry.word)) },
            onConfirmed = {
                scope.launch { perform { database.deleteCustomWord(entry.word, language) } }
            }
        )
    }
    if (confirmReset) ConfirmationDialog(
        onDismissRequest = { confirmReset = false },
        title = { Text(stringResource(R.string.thai_word_priorities_reset)) },
        content = { Text(stringResource(R.string.thai_words_reset_confirm)) },
        onConfirmed = { scope.launch { perform { database.resetPriorities(language) }; offset = 0 } }
    )
    if (pendingRestore != null) ConfirmationDialog(
        onDismissRequest = { pendingRestore = null },
        title = { Text(stringResource(R.string.button_restore)) },
        content = { Text(stringResource(R.string.thai_words_restore_confirm)) },
        onConfirmed = {
            val text = requireNotNull(pendingRestore)
            pendingRestore = null
            scope.launch {
                var storedLanguages: List<String> = emptyList()
                perform {
                    database.restoreBackup(text)
                    storedLanguages = database.languages()
                }
                languages = (languages + storedLanguages).distinct().sorted()
                offset = 0
            }
        }
    )
    error?.let { text ->
        InfoDialog(stringResource(R.string.thai_words_error, text)) { error = null }
    }
    message?.let { text -> InfoDialog(text) { message = null } }
}

@Composable
private fun EditWordPriority(
    entry: WordPriorityDatabase.Entry, onDismiss: () -> Unit,
    onSave: (ThaiGestureWordPriorities.Priority?) -> Unit,
    onEditCustom: () -> Unit,
    onToggleExcluded: () -> Unit
) {
    var frequency by rememberSaveable(entry.word) { mutableStateOf(entry.priority?.frequency?.toString() ?: "") }
    var boost by rememberSaveable(entry.word) { mutableStateOf(entry.priority?.boost?.toString() ?: "0") }
    val validFrequency = frequency.isBlank() || frequency.toIntOrNull()?.let { it in 0..255 } == true
    val validBoost = boost.toFloatOrNull()?.let { it.isFinite() && it in -0.8f..0.8f } == true
    ThreeButtonAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(entry.word) },
        checkOk = { validFrequency && validBoost },
        confirmButtonText = stringResource(R.string.save),
        onConfirmed = { onSave(ThaiGestureWordPriorities.Priority(frequency.toIntOrNull(), boost.toFloat())) },
        neutralButtonText = stringResource(R.string.thai_words_restore_default),
        onNeutral = { onSave(null); onDismiss() },
        scrollContent = true,
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.thai_words_original, entry.dictionaryFrequency?.toString()
                    ?: stringResource(R.string.thai_words_absent)))
                TextButton(onClick = onToggleExcluded) {
                    Text(stringResource(if (entry.excluded) R.string.word_allow_swipe else R.string.word_exclude_swipe))
                }
                Text(stringResource(R.string.word_exclude_help))
                if (entry.customFrequency != null) {
                    Text(stringResource(R.string.custom_word_source, entry.customFrequency))
                    TextButton(onClick = onEditCustom) { Text(stringResource(R.string.custom_word_edit)) }
                }
                TextField(frequency, { frequency = it }, singleLine = true, isError = !validFrequency,
                    label = { Text(stringResource(R.string.thai_words_frequency)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                TextField(boost, { boost = it }, singleLine = true, isError = !validBoost,
                    label = { Text(stringResource(R.string.thai_words_boost)) })
                Text(stringResource(R.string.thai_words_edit_help))
            }
        }
    )
}

@Composable
private fun CustomWordDialog(
    language: String, entry: WordPriorityDatabase.Entry?, onDismiss: () -> Unit,
    onDelete: () -> Unit, onSave: (String, Int) -> Unit
) {
    var word by rememberSaveable(entry?.word) { mutableStateOf(entry?.word ?: "") }
    var frequency by rememberSaveable(entry?.word) { mutableStateOf((entry?.customFrequency ?: 170).toString()) }
    val validWord = remember(word, language) {
        try {
            WordPriorityDatabase.validateCustomWord(word, language)
            true
        } catch (_: IllegalArgumentException) {
            false
        }
    }
    val validFrequency = frequency.toIntOrNull()?.let { it in 0..255 } == true
    ThreeButtonAlertDialog(
        onDismissRequest = onDismiss,
        onConfirmed = { onSave(word, frequency.toInt()) },
        checkOk = { validWord && validFrequency },
        title = { Text(stringResource(if (entry == null) R.string.custom_word_add else R.string.custom_word_edit)) },
        confirmButtonText = stringResource(R.string.save),
        neutralButtonText = if (entry != null) stringResource(R.string.delete) else null,
        onNeutral = onDelete,
        scrollContent = true,
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextField(word, { word = it }, singleLine = true,
                    isError = word.isNotEmpty() && !validWord,
                    label = { Text(stringResource(R.string.user_dict_settings_add_word_hint)) })
                TextField(frequency, { frequency = it }, singleLine = true, isError = !validFrequency,
                    label = { Text(stringResource(R.string.custom_word_frequency)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                Text(stringResource(R.string.custom_word_help))
            }
        }
    )
}
