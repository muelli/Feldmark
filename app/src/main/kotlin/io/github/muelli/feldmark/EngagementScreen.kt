// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.muelli.feldmark.store.Action
import io.github.muelli.feldmark.store.Engagement
import io.github.muelli.feldmark.store.EngagementFormat
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EngagementScreen(viewModel: EngagementViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsState()
    var format by rememberSaveable { mutableStateOf<EngagementFormat?>(null) }
    var redact by rememberSaveable { mutableStateOf(true) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    // Android can end the app while the file dialog is open, so the format has to survive that.
    var chosen by rememberSaveable { mutableStateOf(EngagementFormat.CSV) }
    val snackbar = remember { SnackbarHostState() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(FILE_TYPE)) { uri ->
        if (uri != null) viewModel.export(uri, chosen, redact)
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
                title = { Text(stringResource(R.string.engagement_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_symbol_arrow_back), stringResource(R.string.back))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(
                    Modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
                    Arrangement.spacedBy(8.dp),
                ) {
                    val any = state.entries.isNotEmpty()
                    val export = { new: EngagementFormat ->
                        redact = true
                        format = new
                    }
                    WideTonalButton(R.string.engagement_delete, { deleting = true }, any)
                    WideTonalButton(R.string.engagement_json, { export(EngagementFormat.JSON) }, any)
                    WideButton(R.string.engagement_csv, { export(EngagementFormat.CSV) }, any)
                }
            }
        },
    ) { insets ->
        LazyColumn(
            Modifier.fillMaxSize().padding(insets),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.entries.isEmpty() && !state.loading) item { Text(stringResource(R.string.engagement_empty)) }
            items(state.entries) { EngagementRow(it) }
        }
    }

    format?.let { new ->
        ExportDialog(
            redact = redact,
            onRedact = { redact = it },
            onDismiss = { format = null },
            onExport = {
                format = null
                chosen = new
                picker.launch("feldmark-engagement.${new.extension}")
            },
            redacted = R.string.engagement_redact_on,
            complete = R.string.engagement_redact_off,
        )
    }
    if (deleting) DeleteDialog(stringResource(R.string.engagement_delete_question), { deleting = false }, viewModel::delete)
}

@Composable
private fun EngagementRow(entry: Engagement) = Column(Modifier.fillMaxWidth()) {
    Text(
        "${ROW_TIME.format(entry.time)} ${stringResource(label(entry.action))}",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (entry.card.isNotEmpty()) Text(listOf(entry.cardName, entry.card).filter { it.isNotEmpty() }.joinToString(": "))
    if (entry.target.isNotEmpty()) Text(stringResource(R.string.engagement_target, entry.target))
    if (entry.command.isNotEmpty()) {
        Text(entry.command, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
    }
    Text(entry.result, style = if (entry.command.isEmpty()) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium)
}

@StringRes
private fun label(action: Action): Int = when (action) {
    Action.CONNECT -> R.string.connect
    Action.COMMAND -> R.string.command
    Action.IDENTIFY -> R.string.identify
    Action.FIND_KEYS -> R.string.deed_find_keys
    Action.DUMP -> R.string.deed_dump
    Action.READER -> R.string.deed_reader
    Action.WRITE -> R.string.deed_write
    Action.EMULATE -> R.string.deed_emulate
    Action.ERASE -> R.string.deed_erase
    Action.SNIFF -> R.string.tab_sniff
    Action.DEVICE -> R.string.tab_device
}

private val ROW_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT).withZone(ZoneId.systemDefault())
