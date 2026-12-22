// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.muelli.feldmark.store.Card as StoredCard
import io.github.muelli.feldmark.store.Dictionary

/** The saved cards and the key dictionaries. */
@Composable
fun Library(viewModel: LibraryViewModel, state: LibraryState, modifier: Modifier) {
    var exporting by rememberSaveable { mutableStateOf("") }
    val target = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(FILE_TYPE)) { uri ->
        if (uri != null) viewModel.exportDictionary(exporting, uri)
    }
    LazyColumn(modifier, contentPadding = PaddingValues(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle(stringResource(R.string.library_cards)) }
        if (state.cards.isEmpty()) item { Text(stringResource(R.string.library_no_cards)) }
        items(state.cards, key = { "card ${it.id}" }) { SavedCard(it) { viewModel.open(it.id) } }
        item { SectionTitle(stringResource(R.string.library_dictionaries)) }
        items(state.dictionaries, key = { "own ${it.name}" }) { dictionary ->
            FileRow(
                dictionary.name,
                keyCount(dictionary),
                onExport = {
                    exporting = dictionary.name
                    target.launch(dictionary.name)
                },
                onDelete = { viewModel.deleteDictionary(dictionary.name) },
            )
        }
        item { Text(stringResource(R.string.library_client_dictionaries), style = MaterialTheme.typography.titleSmall) }
        items(state.clientDictionaries, key = { "client ${it.name}" }) { FileText(it.name, keyCount(it)) }
    }
}

@Composable
fun ImportDictionaryButton(viewModel: LibraryViewModel) {
    // No filter: file managers know no type for .dic files.
    val source = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importDictionary(uri)
    }
    WideButton(R.string.dictionary_import, { source.launch(arrayOf("*/*")) }, enabled = true)
}

@Composable
private fun keyCount(dictionary: Dictionary) = pluralStringResource(R.plurals.key_count, dictionary.keys, dictionary.keys)

@Composable
private fun SavedCard(card: StoredCard, onOpen: () -> Unit) = Card(onOpen, Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(card.name.ifEmpty { card.type }, style = MaterialTheme.typography.titleLarge)
        if (card.name.isNotEmpty()) Text(card.type)
        card.uid?.let { Text(it, fontFamily = FontFamily.Monospace) }
        if (card.location.isNotEmpty()) Text(card.location)
    }
}

@Composable
fun SectionTitle(text: String) = Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)

@Composable
private fun FileText(name: String, about: String, modifier: Modifier = Modifier) = Column(modifier) {
    Text(name, style = MaterialTheme.typography.bodyMedium)
    Text(about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** A file of the user, with its actions. Deleting asks first, because nothing brings the file back. */
@Composable
fun FileRow(name: String, about: String, onExport: () -> Unit, onDelete: () -> Unit, onOpen: (() -> Unit)? = null) {
    var deleting by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        FileText(name, about)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (onOpen != null) TextButton(onOpen, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.open)) }
            TextButton(onExport, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.export)) }
            TextButton({ deleting = true }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.delete)) }
        }
    }
    if (deleting) DeleteDialog(stringResource(R.string.delete_file, name), { deleting = false }, onDelete)
}

@Composable
fun DeleteDialog(question: String, onDismiss: () -> Unit, onDelete: () -> Unit) = Question(question, R.string.delete_confirm, onDismiss, onDelete)

/** [onDismiss] also comes before [onConfirm]. */
@Composable
fun Question(text: String, @StringRes confirm: Int, onDismiss: () -> Unit, onConfirm: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    text = { Text(text) },
    confirmButton = {
        TextButton({
            onDismiss()
            onConfirm()
        }) { Text(stringResource(confirm)) }
    },
    dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
)

/** Shows the outcome of file actions. */
@Composable
fun LibraryMessages(viewModel: LibraryViewModel, state: LibraryState, snackbar: SnackbarHostState) {
    val text = when (state.message) {
        LibraryMessage.EXPORTED -> stringResource(R.string.file_exported)
        LibraryMessage.FAILED -> stringResource(R.string.file_failed)
        LibraryMessage.NO_KEYS -> stringResource(R.string.dictionary_no_keys)
        LibraryMessage.NO_IMAGE -> stringResource(R.string.dump_unknown)
        LibraryMessage.SAVED -> stringResource(R.string.dump_saved)
        null -> return
    }
    LaunchedEffect(state.message) {
        snackbar.showSnackbar(text)
        viewModel.messageShown()
    }
}

/** Not text/plain: Android would add .txt to the name. */
const val FILE_TYPE = "application/octet-stream"
