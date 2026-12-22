// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.muelli.feldmark.engine.EngineService
import io.github.muelli.feldmark.engine.EngineState
import io.github.muelli.feldmark.engine.EngineState.Companion.PROMPT
import kotlinx.coroutines.flow.first

/** All output, also that of the commands behind the buttons. Follows the newest line until the user scrolls away. */
@Composable
fun Console(engine: EngineState, modifier: Modifier) {
    val list = rememberLazyListState()
    var follow by remember { mutableStateOf(true) }
    val dragged by list.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(dragged) {
        if (dragged) {
            follow = false
        } else if (!follow) {
            snapshotFlow { list.isScrollInProgress }.first { !it }
            follow = !list.canScrollForward
        }
    }
    LaunchedEffect(engine.running) { if (engine.running) follow = true }
    LaunchedEffect(engine.console, follow) {
        if (follow && engine.console.isNotEmpty()) list.scrollToItem(engine.console.lastIndex)
    }
    SelectionContainer(modifier) {
        LazyColumn(state = list) {
            items(engine.console) { line ->
                Text(
                    line,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = if (line.startsWith(PROMPT)) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

/** The bar with what fits next, the command line, and Run or Stop. */
@Composable
fun TerminalControls(viewModel: TerminalViewModel, state: TerminalState, engine: EngineState, onStop: () -> Unit) {
    val chips = if (state.line.isBlank()) state.snippets.map { it to it } else state.completions.map { it.label to it.text }
    LazyRow(Modifier.fillMaxWidth().heightIn(min = 48.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(chips) { (label, text) ->
            SuggestionChip({ viewModel.setLine(text) }, { Text(label, fontFamily = FontFamily.Monospace) }, enabled = !engine.running)
        }
    }
    CommandLine(viewModel, state, enabled = !engine.running)
    if (engine.running) {
        StopButton(engine, onStop)
    } else {
        WideButton(R.string.run, { viewModel.run() }, enabled = state.line.isNotBlank())
    }
}

@Composable
private fun CommandLine(viewModel: TerminalViewModel, state: TerminalState, enabled: Boolean) {
    // A line from a button has the cursor at its end, ready for more.
    var field by remember { mutableStateOf(TextFieldValue(state.line, TextRange(state.line.length))) }
    if (field.text != state.line) field = TextFieldValue(state.line, TextRange(state.line.length))
    OutlinedTextField(
        value = field,
        onValueChange = {
            val changed = it.text != field.text
            field = it
            if (changed) viewModel.setLine(it.text)
        },
        modifier = Modifier.fillMaxWidth().onPreviewKeyEvent { event ->
            // For a keyboard with keys.
            val action = when (event.key) {
                Key.DirectionUp -> viewModel::older
                Key.DirectionDown -> viewModel::newer
                Key.Tab -> viewModel::completeFirst
                else -> null
            }
            if (action != null && event.type == KeyEventType.KeyDown) action()
            action != null
        },
        enabled = enabled,
        label = { Text(stringResource(R.string.command)) },
        supportingText = { Text(state.help, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        trailingIcon = {
            Row {
                if (state.line.isNotBlank()) {
                    IconButton(viewModel::toggleSnippet, enabled = enabled) {
                        if (state.isSnippet) {
                            Icon(painterResource(R.drawable.ic_symbol_bookmark_remove), stringResource(R.string.snippet_remove))
                        } else {
                            Icon(painterResource(R.drawable.ic_symbol_bookmark_add), stringResource(R.string.snippet_add))
                        }
                    }
                }
                IconButton({ viewModel.browse(!state.browsing) }, enabled = enabled) {
                    Icon(painterResource(R.drawable.ic_symbol_history), stringResource(R.string.history))
                }
            }
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Ascii,
            imeAction = ImeAction.Go,
        ),
        keyboardActions = KeyboardActions(onGo = { viewModel.run() }),
    )
}

/** The commands from before that contain what is typed. A tap puts one on the command line. */
@Composable
fun History(viewModel: TerminalViewModel, state: TerminalState, modifier: Modifier) {
    LazyColumn(modifier) {
        if (state.history.isEmpty()) item { Text(stringResource(R.string.history_empty)) }
        items(state.history.filter { state.line.trim() in it }) { line ->
            Text(
                line,
                Modifier.fillMaxWidth().clickable { viewModel.setLine(line) }.heightIn(min = 48.dp).wrapContentHeight(Alignment.CenterVertically),
                fontFamily = FontFamily.Monospace,
            )
        }
        if (state.history.isNotEmpty()) item { WideTonalButton(R.string.history_clear, viewModel::clearHistory) }
    }
}

@Composable
fun ConnectionControls(viewModel: ConnectViewModel, engine: EngineState, onSetPasskey: () -> Unit) {
    if (!engine.running && EngineService.bluetoothAddress(engine.address) != null) {
        val open = remember(engine.address) { viewModel.isOpenToAll() }
        if (open) Text(stringResource(R.string.pairing_open), color = MaterialTheme.colorScheme.error)
        WideTonalButton(R.string.pairing_set, onSetPasskey)
    }
    WideTonalButton(R.string.disconnect, viewModel::disconnect)
}

/** The module ships without protection: anyone in range can connect and run commands. */
@Composable
fun PasskeyForm(onCancel: () -> Unit, onPasskey: (String) -> Unit) {
    // Not saveable: Android would write it to storage.
    var passkey by remember { mutableStateOf("") }
    val done = { if (ConnectViewModel.isPasskey(passkey)) onPasskey(passkey) }
    Text(stringResource(R.string.pairing_explanation))
    OutlinedTextField(
        value = passkey,
        onValueChange = { passkey = it.filter { c -> c in '0'..'9' }.take(6) },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.passkey)) },
        supportingText = { Text(stringResource(R.string.passkey_hint)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { done() }),
    )
    WideButton(R.string.pairing_require, done, enabled = ConnectViewModel.isPasskey(passkey))
    WideTonalButton(R.string.cancel, onCancel)
}
