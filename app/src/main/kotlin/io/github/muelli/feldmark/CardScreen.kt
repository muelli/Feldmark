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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material3.TextButton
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
import io.github.muelli.feldmark.engine.EngineState
import io.github.muelli.feldmark.engine.Link
import io.github.muelli.feldmark.parser.ClassicSize
import io.github.muelli.feldmark.parser.Family
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** The workspace of one card: what it is, the user's notes, its dumps and keys. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CardScreen(viewModel: LibraryViewModel, engine: EngineState, onStop: () -> Unit) {
    val state by viewModel.state.collectAsState()
    val open = state.open ?: return
    val work = viewModel.workState.collectAsState().value?.takeIf { it.cardId == open.card.id }
    val card = open.card
    state.image?.let {
        ImageScreen(viewModel, state, it, work, engine, onStop)
        return
    }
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
            if (card.family == Family.MIFARE_CLASSIC) ClassicActions(viewModel, open, work, engine, onStop)
            else OtherActions(viewModel, open, work, engine, onStop)
        },
    ) { insets ->
        Column(
            Modifier.fillMaxSize().padding(insets).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (card.family.label != card.type) Text(card.family.label, style = MaterialTheme.typography.labelLarge)
            card.uid?.let { Text(it, style = MaterialTheme.typography.titleLarge, fontFamily = FontFamily.Monospace) }
            card.details.forEach { (field, value) ->
                label(field)?.let { Text("${stringResource(it)}: $value", style = MaterialTheme.typography.bodyMedium) }
            }
            card.magic.forEach { Text(stringResource(R.string.magic_card, it)) }
            MoreActions(viewModel, open, engine)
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
                    onOpen = if (card.family == Family.MIFARE_CLASSIC) ({ viewModel.openImage(dump.name) }) else null,
                )
            }
            WideTonalButton(R.string.dump_import, { source.launch(arrayOf("*/*")) })
            if (open.keys.isNotEmpty() || open.key != null) Keys(open, viewModel::deleteKeys)
            // Not while the client works on it: that would bring new files.
            if (work?.running != true) WideTonalButton(R.string.card_delete, { deleting = true })
        }
    }
    val asked = work?.overwrite?.takeIf { work.status == WorkStatus.CONFIRM && card.family != Family.MIFARE_CLASSIC }
    if (work != null && asked != null) {
        Question(question(card, work.kind, asked), confirmation(work.kind), viewModel::cancelWrite) {
            viewModel.confirm(work.kind, asked)
        }
    }
    if (deleting) DeleteDialog(stringResource(R.string.card_delete_question), { deleting = false }, viewModel::deleteCard)
}

/** What the Proxmark can do with this card, how far it is, and how it ended. */
@Composable
private fun ClassicActions(viewModel: LibraryViewModel, open: OpenCard, work: WorkState?, engine: EngineState, onStop: () -> Unit) {
    val total = ClassicSize.of(open.card.type).sectors * 2
    val known = open.keys.sumOf { listOfNotNull(it.a, it.b).size }
    Column(
        Modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (work != null) WorkProgress(work, engine, onStop, known, total)
        when {
            work?.running == true -> Unit
            engine.link != Link.CONNECTED -> Text(stringResource(R.string.work_connect))
            else -> {
                WideButton(R.string.work_find_keys, { viewModel.start(WorkKind.FIND_KEYS) }, enabled = !engine.running)
                WideButton(R.string.work_dump, { viewModel.start(WorkKind.DUMP) }, enabled = !engine.running && known > 0)
                WideButton(R.string.work_reader, { viewModel.start(WorkKind.READER) }, enabled = !engine.running)
            }
        }
    }
}

@Composable
private fun Keys(open: OpenCard, onDelete: () -> Unit) {
    var deleting by rememberSaveable { mutableStateOf(false) }
    SectionTitle(stringResource(R.string.card_keys))
    val sectors = open.keys.map { (sector, a, b) -> stringResource(R.string.sector_keys, sector, a ?: UNKNOWN_KEY, b ?: UNKNOWN_KEY) }
    val one = open.key?.let { if (it.elite) stringResource(R.string.key_elite, it.value) else it.value }
    (sectors + listOfNotNull(one)).forEach {
        Text(it, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
    }
    TextButton({ deleting = true }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.keys_delete)) }
    if (deleting) DeleteDialog(stringResource(R.string.keys_delete_question), { deleting = false }, onDelete)
}

/** As in the client's output. */
private const val UNKNOWN_KEY = "------------"

private val TIME = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withZone(ZoneId.systemDefault())
