// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.muelli.feldmark.log.LogEntry
import io.github.muelli.feldmark.log.LogLevel
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogScreen(viewModel: LogViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsState()
    var asksForExport by rememberSaveable { mutableStateOf(false) }
    var redact by rememberSaveable { mutableStateOf(true) }
    val snackbar = remember { SnackbarHostState() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) viewModel.export(uri, redact)
    }

    LaunchedEffect(Unit) { viewModel.refresh() }
    val exported = stringResource(R.string.log_export_done)
    val failed = stringResource(R.string.log_export_failed)
    LaunchedEffect(state.export) {
        val result = state.export ?: return@LaunchedEffect
        snackbar.showSnackbar(if (result == ExportResult.DONE) exported else failed)
        viewModel.exportShown()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.log_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_symbol_arrow_back), stringResource(R.string.back))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            LogActions(
                state = state,
                onRecordTrace = viewModel::recordTrace,
                onRefresh = viewModel::refresh,
                onExport = {
                    redact = true
                    asksForExport = true
                },
            )
        },
    ) { insets ->
        Column(Modifier.fillMaxSize().padding(insets)) {
            LogFilter(state, viewModel::showFrom, viewModel::search)
            LogList(state, Modifier.weight(1f))
        }
    }

    if (asksForExport) {
        ExportDialog(
            redact = redact,
            onRedact = { redact = it },
            onDismiss = { asksForExport = false },
            onExport = {
                asksForExport = false
                picker.launch("feldmark-log.zip")
            },
        )
    }
}

@Composable
private fun LogFilter(state: LogState, onLevel: (LogLevel) -> Unit, onSearch: (String) -> Unit) {
    OutlinedTextField(
        value = state.query,
        onValueChange = onSearch,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        label = { Text(stringResource(R.string.log_search)) },
        singleLine = true,
    )
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (level in LogLevel.entries) {
            FilterChip(
                selected = level == state.minLevel,
                onClick = { onLevel(level) },
                label = { Text(stringResource(level.label)) },
            )
        }
    }
}

@Composable
private fun LogList(state: LogState, modifier: Modifier) {
    if (state.entries.isEmpty()) {
        Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (!state.loading) Text(stringResource(R.string.log_empty))
        }
        return
    }
    // The newest entry is at the bottom, and the list starts there.
    val newestFirst = remember(state.entries) { state.entries.asReversed() }
    LazyColumn(modifier.fillMaxWidth(), reverseLayout = true) {
        items(newestFirst) { LogLine(it) }
    }
}

@Composable
private fun LogLine(entry: LogEntry) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        val important = entry.level >= LogLevel.WARN
        Text(
            text = "${LINE_TIME.format(entry.time)} ${stringResource(entry.level.label)} ${entry.process} ${entry.tag}",
            style = MaterialTheme.typography.labelMedium,
            color = if (important) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(entry.message, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun LogActions(
    state: LogState,
    onRecordTrace: (Boolean) -> Unit,
    onRefresh: () -> Unit,
    onExport: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .toggleable(state.recordsTrace, role = Role.Switch, onValueChange = onRecordTrace),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.log_record_trace), Modifier.weight(1f))
                Switch(checked = state.recordsTrace, onCheckedChange = null)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onRefresh, Modifier.weight(1f).heightIn(min = 56.dp)) {
                    Text(stringResource(R.string.log_refresh))
                }
                Button(onExport, Modifier.weight(1f).heightIn(min = 56.dp)) {
                    Text(stringResource(R.string.log_export))
                }
            }
        }
    }
}

@Composable
fun ExportDialog(
    redact: Boolean,
    onRedact: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onExport: () -> Unit,
    @StringRes redacted: Int = R.string.log_redact_on,
    @StringRes complete: Int = R.string.log_redact_off,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.log_export_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .toggleable(redact, role = Role.Checkbox, onValueChange = onRedact),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Checkbox(checked = redact, onCheckedChange = null)
                    Text(stringResource(R.string.log_redact))
                }
                Text(stringResource(if (redact) redacted else complete))
            }
        },
        confirmButton = { TextButton(onExport) { Text(stringResource(R.string.log_choose_file)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

private val LINE_TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS", Locale.ROOT).withZone(ZoneId.systemDefault())

private val LogLevel.label: Int
    get() = when (this) {
        LogLevel.TRACE -> R.string.level_trace
        LogLevel.DEBUG -> R.string.level_debug
        LogLevel.INFO -> R.string.level_info
        LogLevel.WARN -> R.string.level_warning
        LogLevel.ERROR -> R.string.level_error
    }
