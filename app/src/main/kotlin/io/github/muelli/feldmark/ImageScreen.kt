// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.muelli.feldmark.engine.EngineState
import io.github.muelli.feldmark.engine.Link
import io.github.muelli.feldmark.parser.WriteMethod
import io.github.muelli.feldmark.store.AccessBits
import io.github.muelli.feldmark.store.ClassicImage
import io.github.muelli.feldmark.store.ImageProblem
import io.github.muelli.feldmark.store.MifareClassicDump

/** The contents of a MIFARE Classic, block by block. A tap on a block edits it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImageScreen(viewModel: LibraryViewModel, state: LibraryState, open: OpenImage, work: WorkState?, engine: EngineState, onStop: () -> Unit) {
    val snackbar = remember { SnackbarHostState() }
    var discarding by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableIntStateOf(-1) }
    val back = { if (open.changes.isEmpty()) viewModel.closeImage() else discarding = true }
    BackHandler(onBack = back)
    LibraryMessages(viewModel, state, snackbar)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(open.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis) },
                navigationIcon = {
                    BackButton(back)
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = { ImageActions(viewModel, open, work, engine, onStop) },
    ) { insets ->
        LazyColumn(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets).imePadding().padding(horizontal = 16.dp)) {
            item("hint") { Text(stringResource(R.string.image_hint), Modifier.padding(top = 8.dp)) }
            for (sector in 0 until open.image.size.sectors) {
                item("sector $sector") { SectionTitle(stringResource(R.string.image_sector, sector)) }
                val first = ClassicImage.firstBlock(sector)
                items(ClassicImage.firstBlock(sector + 1) - first, { first + it }) { index ->
                    val block = first + index
                    if (block == editing) {
                        BlockEditor(open, block, viewModel) { editing = -1 }
                    } else {
                        BlockRow(open, block, { viewModel.undoBlock(block) }) { editing = block }
                    }
                }
            }
        }
    }
    if (discarding) {
        Question(stringResource(R.string.image_discard_question), R.string.image_discard, { discarding = false }, viewModel::closeImage)
    }
    val target = work?.overwrite
    if (target != null && work.status == WorkStatus.CONFIRM) {
        Question(writeQuestion(target, state, open), R.string.write_confirm, viewModel::cancelWrite) { viewModel.write(target) }
    }
}

/** "Before" the new text of a changed block, so that both are easy to compare. */
@Composable
private fun BlockRow(open: OpenImage, block: Int, onUndo: () -> Unit, onClick: () -> Unit) {
    val changed = block in open.changes
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 48.dp).padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(block.toString().padStart(3), style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace)
        Column {
            Text(
                grouped(open.image.block(block)),
                color = if (changed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
            )
            if (changed) {
                Text(
                    stringResource(R.string.image_was, grouped(open.original.block(block))),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                )
                SmallButton(R.string.image_undo, onUndo)
            }
        }
    }
}

/** Four groups, as single bytes would not fit on a phone. */
private fun grouped(hex: String) = hex.chunked(8).joinToString(" ")

@Composable
private fun BlockEditor(open: OpenImage, block: Int, viewModel: LibraryViewModel, onClose: () -> Unit) {
    var text by rememberSaveable(block) { mutableStateOf(grouped(open.image.block(block))) }
    val hex = text.filterNot { it.isWhitespace() }.uppercase()
    val valid = hex.length == 32 && hex.all { it in "0123456789ABCDEF" }
    val whole = remember { BringIntoViewRequester() }
    val keyboard = WindowInsets.ime.getBottom(LocalDensity.current)
    // When it opens, it is higher than the row was. And the text field scrolls only itself above the keyboard.
    LaunchedEffect(keyboard) {
        // The list gets smaller only with the next frame.
        withFrameNanos { }
        whole.bringIntoView()
    }
    Column(
        Modifier.fillMaxWidth().bringIntoViewRequester(whole).padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            text,
            { text = it },
            Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.image_block, block)) },
            supportingText = if (block == 0) ({ Text(stringResource(R.string.image_check_byte_hint)) }) else null,
            isError = !valid,
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Characters, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
        )
        // While the user types, so that new access bits explain themselves before they are applied.
        if (valid && ClassicImage.isTrailer(block)) Access(open.image.with(block, hex).access(block), block)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                tap(R.string.image_apply) {
                    viewModel.editBlock(block, hex)
                    onClose()
                },
                Modifier.heightIn(min = 48.dp).traceIgnored(R.string.image_apply, valid),
                enabled = valid,
            ) { Text(stringResource(R.string.image_apply)) }
            SmallButton(R.string.cancel, onClose)
        }
    }
}

@Composable
private fun Access(access: AccessBits?, trailer: Int) {
    if (access == null) {
        Text(stringResource(R.string.image_access_wrong, trailer), color = MaterialTheme.colorScheme.error)
        return
    }
    val first = ClassicImage.firstBlock(ClassicImage.sector(trailer))
    val group = (trailer - first) / access.data.size
    access.data.forEachIndexed { index, condition ->
        val start = first + index * group
        val blocks = if (group == 1) "$start" else "$start-${start + group - 1}"
        Text(stringResource(R.string.access_block, blocks, stringResource(DATA_ACCESS[condition])))
    }
    Text(stringResource(R.string.access_block, "$trailer", stringResource(TRAILER_ACCESS[access.trailer])))
}

private val DATA_ACCESS = listOf(
    R.string.access_data_0, R.string.access_data_1, R.string.access_data_2, R.string.access_data_3,
    R.string.access_data_4, R.string.access_data_5, R.string.access_data_6, R.string.access_data_7,
)

/** The last two mean the same. */
private val TRAILER_ACCESS = listOf(
    R.string.access_trailer_0, R.string.access_trailer_1, R.string.access_trailer_2, R.string.access_trailer_3,
    R.string.access_trailer_4, R.string.access_trailer_5, R.string.access_trailer_6, R.string.access_trailer_6,
)

@Composable
private fun ImageActions(viewModel: LibraryViewModel, open: OpenImage, work: WorkState?, engine: EngineState, onStop: () -> Unit) = Column(
    Modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
) {
    if (work != null && (work.running || work.kind == WorkKind.WRITE || work.kind == WorkKind.EMULATE)) {
        WorkProgress(work, engine, onStop)
    }
    if (work?.running == true) return@Column
    open.problems.firstOrNull()?.let { problem ->
        val text = when (problem) {
            is ImageProblem.CheckByte -> stringResource(R.string.image_check_byte, "%02X".format(problem.expected))
            is ImageProblem.AccessBits -> stringResource(R.string.image_access_wrong, problem.block)
        }
        Text(text, color = MaterialTheme.colorScheme.error)
    }
    if (open.changes.isNotEmpty()) {
        Text(pluralStringResource(R.plurals.image_changes, open.changes.size, open.changes.size))
        WideTonalButton(R.string.image_save, viewModel::saveImage)
    }
    when {
        engine.link != Link.CONNECTED -> Text(stringResource(R.string.image_connect))
        engine.running -> Busy(engine, onStop)
        else -> {
            val ready = open.problems.isEmpty()
            WideButton(R.string.image_write, viewModel::prepareWrite, enabled = ready)
            WideButton(R.string.image_emulate, viewModel::emulate, enabled = ready)
        }
    }
}

/** What the user has to know before a card changes for good. */
@Composable
private fun writeQuestion(target: WriteTarget, state: LibraryState, open: OpenImage): String {
    val known = state.open?.keys.orEmpty().associateBy { it.sector }
    // The client writes this key into a dump if it does not know the real one.
    val unknown = MifareClassicDump.keys(open.image.content()).sumOf { (sector, a, b) ->
        listOf(a to known[sector]?.a, b to known[sector]?.b).count { (key, sure) -> key == "FFFFFFFFFFFF" && sure == null }
    }
    return listOfNotNull(
        stringResource(R.string.write_question, target.tag.id.orEmpty(), target.tag.magic.firstOrNull() ?: target.tag.name),
        if (target.method == WriteMethod.WRITE_ONCE) stringResource(R.string.write_once) else null,
        if (target.method == WriteMethod.ORDINARY) stringResource(R.string.write_ordinary) else null,
        if (unknown > 0) pluralStringResource(R.plurals.write_unknown_keys, unknown, unknown) else null,
    ).joinToString("\n\n")
}
