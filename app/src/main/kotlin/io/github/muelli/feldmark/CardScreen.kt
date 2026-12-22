// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.muelli.feldmark.engine.EngineState
import io.github.muelli.feldmark.engine.Link
import io.github.muelli.feldmark.parser.AttackStep
import io.github.muelli.feldmark.parser.ClassicSize
import io.github.muelli.feldmark.parser.Family
import io.github.muelli.feldmark.store.SectorKeys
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
        bottomBar = { if (card.family == Family.MIFARE_CLASSIC) ClassicActions(viewModel, open, work, engine, onStop) },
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
            WideTonalButton(R.string.dump_import, { source.launch(arrayOf("*/*")) })
            if (open.keys.isNotEmpty()) Keys(open.keys, viewModel::deleteKeys)
            // Not while the client works on it: that would bring new files.
            if (work?.running != true) WideTonalButton(R.string.card_delete, { deleting = true })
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
        if (work != null) {
            Text(workText(work), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.work_keys, known, maxOf(total, known)))
        }
        when {
            work?.running == true -> {
                if (work.kind == WorkKind.FIND_KEYS && work.status == WorkStatus.RUNNING) {
                    LinearProgressIndicator({ (known.toFloat() / total).coerceAtMost(1f) }, Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                // The attack can take long, and the reader needs both hands.
                StopButton(engine, onStop)
                Spacer(Modifier.keepScreenOn())
            }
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
private fun workText(work: WorkState): String = when (work.status) {
    WorkStatus.CHECKING -> stringResource(if (work.kind == WorkKind.READER) R.string.work_preparing else R.string.work_checking)
    WorkStatus.RUNNING -> when (work.kind) {
        WorkKind.READER -> stringResource(R.string.work_reader_hint)
        WorkKind.DUMP -> stringResource(R.string.step_dump)
        WorkKind.FIND_KEYS -> {
            val step = stringResource(work.step?.let(::label) ?: R.string.step_dictionary)
            work.target?.let { (sector, type) -> stringResource(R.string.step_target, step, sector, type.name) } ?: step
        }
    }
    WorkStatus.DONE -> stringResource(if (work.kind == WorkKind.READER) R.string.work_reader_done else R.string.work_done)
    WorkStatus.STOPPED -> stringResource(R.string.work_stopped)
    WorkStatus.NO_CARD -> stringResource(R.string.work_no_card)
    WorkStatus.OTHER_CARD -> stringResource(R.string.work_other_card)
    WorkStatus.ENDED -> stringResource(R.string.work_ended)
    WorkStatus.FAILED -> stringResource(R.string.work_failed)
}

@StringRes
private fun label(step: AttackStep): Int = when (step) {
    AttackStep.DICTIONARY -> R.string.step_dictionary
    AttackStep.DARKSIDE -> R.string.step_darkside
    AttackStep.NESTED -> R.string.step_nested
    AttackStep.HARDNESTED -> R.string.step_hardnested
    AttackStep.STATIC_NESTED -> R.string.step_static_nested
    AttackStep.STATIC_ENCRYPTED -> R.string.step_static_encrypted
    AttackStep.READ_B -> R.string.step_read_b
    AttackStep.DUMP -> R.string.step_dump
}

@Composable
private fun Keys(keys: List<SectorKeys>, onDelete: () -> Unit) {
    var deleting by rememberSaveable { mutableStateOf(false) }
    SectionTitle(stringResource(R.string.card_keys))
    keys.forEach { (sector, a, b) ->
        Text(
            stringResource(R.string.sector_keys, sector, a ?: UNKNOWN_KEY, b ?: UNKNOWN_KEY),
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = FontFamily.Monospace,
        )
    }
    TextButton({ deleting = true }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.keys_delete)) }
    if (deleting) DeleteDialog(stringResource(R.string.keys_delete_question), { deleting = false }, onDelete)
}

/** As in the client's output. */
private const val UNKNOWN_KEY = "------------"

private val TIME = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withZone(ZoneId.systemDefault())
