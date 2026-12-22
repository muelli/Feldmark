// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.muelli.feldmark.store.SectorKeys
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** The workspace of one card: what it is, the user's notes, its dumps and keys. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CardScreen(viewModel: LibraryViewModel) {
    val state by viewModel.state.collectAsState()
    val open = state.open ?: return
    val card = open.card
    val snackbar = remember { SnackbarHostState() }
    var deleting by rememberSaveable { mutableStateOf(false) }
    var exporting by rememberSaveable { mutableStateOf("") }
    val source = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importDump(uri)
    }
    val target = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(FILE_TYPE)) { uri ->
        if (uri != null) viewModel.exportDump(exporting, uri)
    }
    BackHandler(onBack = viewModel::close)
    LibraryMessages(viewModel, state, snackbar)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(card.type) },
                navigationIcon = {
                    IconButton(viewModel::close) {
                        Icon(painterResource(R.drawable.ic_symbol_arrow_back), stringResource(R.string.back))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            Column(
                Modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                WideButton(R.string.dump_import, { source.launch(arrayOf("*/*")) }, enabled = true)
                WideTonalButton(R.string.card_delete, { deleting = true })
            }
        },
    ) { insets ->
        Column(
            Modifier.fillMaxSize().padding(insets).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (card.family.label != card.type) Text(card.family.label, style = MaterialTheme.typography.labelLarge)
            card.uid?.let { Text(it, style = MaterialTheme.typography.titleLarge, fontFamily = FontFamily.Monospace) }
            card.magic.forEach { Text(stringResource(R.string.magic_card, it)) }
            OutlinedTextField(
                card.name,
                { text -> viewModel.edit { it.copy(name = text) } },
                Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.card_name)) },
                singleLine = true,
            )
            OutlinedTextField(
                card.location,
                { text -> viewModel.edit { it.copy(location = text) } },
                Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.card_location)) },
                singleLine = true,
            )
            OutlinedTextField(
                card.notes,
                { text -> viewModel.edit { it.copy(notes = text) } },
                Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.card_notes)) },
                minLines = 3,
            )
            SectionTitle(stringResource(R.string.card_dumps))
            if (open.dumps.isEmpty()) Text(stringResource(R.string.card_no_dumps))
            val context = LocalContext.current
            open.dumps.forEach { dump ->
                FileRow(
                    dump.name,
                    "${Formatter.formatFileSize(context, dump.size)}, ${TIME.format(dump.time)}",
                    onExport = {
                        exporting = dump.name
                        target.launch(dump.name)
                    },
                    onDelete = { viewModel.deleteDump(dump.name) },
                )
            }
            if (open.keys.isNotEmpty()) Keys(open.keys)
        }
    }
    if (deleting) DeleteDialog(stringResource(R.string.card_delete_question), { deleting = false }, viewModel::deleteCard)
}

@Composable
private fun Keys(keys: List<SectorKeys>) {
    SectionTitle(stringResource(R.string.card_keys))
    Text(stringResource(R.string.card_keys_hint), style = MaterialTheme.typography.bodySmall)
    keys.forEach { (sector, a, b) ->
        Text(
            stringResource(R.string.sector_keys, sector, a, b),
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = FontFamily.Monospace,
        )
    }
}

private val TIME = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withZone(ZoneId.systemDefault())
