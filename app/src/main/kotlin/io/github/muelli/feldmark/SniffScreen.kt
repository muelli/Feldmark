// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.muelli.feldmark.engine.EngineState
import io.github.muelli.feldmark.parser.ChipCommand
import io.github.muelli.feldmark.parser.SniffKind
import io.github.muelli.feldmark.parser.SniffedFrame
import io.github.muelli.feldmark.parser.Tag

/** The choice, and below it the record. [onSave] opens the saved card of a tag, or saves a new one. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Sniff(viewModel: SniffViewModel, state: SniffState, enabled: Boolean, modifier: Modifier, onSave: (Tag) -> Unit) {
    LazyColumn(modifier, contentPadding = PaddingValues(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (kind in SniffKind.entries) {
                    FilterChip(kind == state.kind, tap(label(kind)) { viewModel.choose(kind) }, { Text(stringResource(label(kind))) }, Modifier.traceIgnored(label(kind), enabled), enabled)
                }
            }
        }
        item {
            Text(
                stringResource(text(state)),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.titleMedium,
            )
            if (state.running) Spacer(Modifier.keepScreenOn())
        }
        items(state.keys) { Labelled(R.string.sniff_key, it) }
        state.password?.let { item { Labelled(R.string.sniff_password, it) } }
        items(state.tags) { tag ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tag.name, style = MaterialTheme.typography.titleLarge)
                tag.details.forEach { (field, value) -> label(field)?.let { Labelled(it, value) } ?: Text(value) }
                WideTonalButton(R.string.card_save, { onSave(tag) })
            }
        }
        items(state.chip) { ChipRow(it) }
        items(state.frames) { FrameRow(it) }
    }
}

@Composable
fun Labelled(@StringRes label: Int, value: String) = Column(Modifier.fillMaxWidth()) {
    Text(stringResource(label), style = MaterialTheme.typography.labelLarge)
    Text(value, style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Monospace)
}

@Composable
private fun FrameRow(frame: SniffedFrame) = Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
    val source = stringResource(if (frame.fromReader) R.string.sniff_reader else R.string.sniff_card)
    Text(
        if (frame.note.isEmpty()) source else "$source: ${frame.note}",
        style = MaterialTheme.typography.labelLarge,
        color = if (frame.fromReader) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
    )
    if (frame.plain != null) Text(stringResource(R.string.sniff_plain, frame.plain.orEmpty()), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
    Text(frame.data, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
}

@Composable
private fun ChipRow(command: ChipCommand) = Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
    Text(stringResource(R.string.sniff_block, command.mode, command.block, command.page), style = MaterialTheme.typography.labelLarge)
    val values = listOfNotNull(command.data, command.password?.let { stringResource(R.string.sniff_with_password, it) })
    if (values.isNotEmpty()) Text(values.joinToString("  "), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
}

/** Below the record: start, stop and export. */
@Composable
fun SniffControls(viewModel: SniffViewModel, state: SniffState, engine: EngineState, onStop: () -> Unit) {
    val target = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(FILE_TYPE)) { uri ->
        if (uri != null) viewModel.export(uri)
    }
    val listening = state.status == SniffStatus.LISTENING
    when {
        // Stop would do nothing until someone presses the button of the Proxmark.
        listening && !state.kind.stops -> Unit
        engine.running -> StopButton(engine, onStop)
        else -> {
            if (state.trace != null) WideTonalButton(R.string.sniff_export, { target.launch("feldmark-sniff.trace") })
            WideButton(R.string.sniff_start, viewModel::start, enabled = !state.running)
        }
    }
}

@Composable
fun SniffMessages(viewModel: SniffViewModel, state: SniffState, snackbar: SnackbarHostState) {
    val text = stringResource(if (state.export == ExportResult.DONE) R.string.file_exported else R.string.file_failed)
    LaunchedEffect(state.export) {
        if (state.export == null) return@LaunchedEffect
        snackbar.showSnackbar(text)
        viewModel.exportShown()
    }
}

@StringRes
private fun label(kind: SniffKind): Int = when (kind) {
    SniffKind.MIFARE_CLASSIC -> R.string.sniff_mifare_classic
    SniffKind.ISO14443A -> R.string.sniff_iso14443a
    SniffKind.ICLASS -> R.string.sniff_iclass
    SniffKind.ISO15693 -> R.string.sniff_iso15693
    SniffKind.BADGE -> R.string.sniff_badge
    SniffKind.T5577 -> R.string.sniff_t5577
}

@StringRes
private fun text(state: SniffState): Int = when (state.status) {
    SniffStatus.NOT_STARTED -> when {
        state.kind == SniffKind.T5577 -> R.string.sniff_hint_writer
        state.kind.timed -> R.string.sniff_hint_timed
        else -> R.string.sniff_hint
    }
    SniffStatus.LISTENING -> when {
        state.kind.stops -> R.string.sniff_listening
        state.kind.timed -> R.string.sniff_listening_timed
        else -> R.string.sniff_listening_button
    }
    SniffStatus.READING -> R.string.sniff_reading
    SniffStatus.DONE -> R.string.sniff_done
    SniffStatus.NOTHING -> R.string.sniff_nothing
    SniffStatus.FAILED -> R.string.work_failed
}
