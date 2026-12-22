// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import io.github.muelli.feldmark.engine.EngineState
import io.github.muelli.feldmark.parser.AttackStep

/** How far the work is, and how it ended. [known] of [total] keys of the card are known. */
@Composable
fun WorkProgress(work: WorkState, known: Int, total: Int, engine: EngineState, onStop: () -> Unit) {
    Text(workText(work), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.titleMedium)
    val (done, all) = when (work.kind) {
        WorkKind.FIND_KEYS, WorkKind.DUMP, WorkKind.READER -> known to total
        WorkKind.WRITE -> work.written.size to work.blocks
        WorkKind.EMULATE -> 0 to 0
    }
    // Some commands name no block until all are written.
    val silent = work.kind == WorkKind.WRITE && work.running && done == 0
    if (all > 0 && !silent) Text(stringResource(if (work.kind == WorkKind.WRITE) R.string.work_blocks else R.string.work_keys, done, maxOf(all, done)))
    if (!work.running) return
    if (work.status == WorkStatus.RUNNING && all > 0 && (work.kind == WorkKind.FIND_KEYS || work.kind == WorkKind.WRITE && done > 0)) {
        LinearProgressIndicator({ (done.toFloat() / all).coerceAtMost(1f) }, Modifier.fillMaxWidth())
    } else {
        LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    // An attack can take long, and a reader needs both hands.
    StopButton(engine, onStop)
    Spacer(Modifier.keepScreenOn())
}

@Composable
private fun workText(work: WorkState): String = when (work.status) {
    WorkStatus.CHECKING -> stringResource(
        if (work.kind == WorkKind.READER || work.kind == WorkKind.EMULATE) R.string.work_preparing else R.string.work_checking,
    )
    WorkStatus.RUNNING -> when (work.kind) {
        WorkKind.READER -> stringResource(R.string.work_reader_hint)
        WorkKind.DUMP -> stringResource(R.string.step_dump)
        WorkKind.WRITE -> stringResource(R.string.work_writing)
        WorkKind.EMULATE -> stringResource(R.string.work_emulating)
        WorkKind.FIND_KEYS -> {
            val step = stringResource(work.step?.let(::label) ?: R.string.step_dictionary)
            work.target?.let { (sector, type) -> stringResource(R.string.step_target, step, sector, type.name) } ?: step
        }
    }
    WorkStatus.DONE -> stringResource(
        when (work.kind) {
            WorkKind.FIND_KEYS, WorkKind.DUMP -> R.string.work_done
            WorkKind.READER -> R.string.work_reader_done
            WorkKind.WRITE -> R.string.work_written
            WorkKind.EMULATE -> R.string.work_emulated
        },
    )
    WorkStatus.STOPPED -> stringResource(
        when (work.kind) {
            WorkKind.WRITE -> R.string.work_write_stopped
            WorkKind.EMULATE -> R.string.work_emulated
            else -> R.string.work_stopped
        },
    )
    WorkStatus.NO_CARD -> stringResource(R.string.work_no_card)
    WorkStatus.OTHER_CARD -> stringResource(if (work.kind == WorkKind.WRITE) R.string.work_card_changed else R.string.work_other_card)
    WorkStatus.ENDED -> stringResource(R.string.work_ended)
    WorkStatus.FAILED -> stringResource(R.string.work_failed)
    WorkStatus.CONFIRM -> stringResource(R.string.work_card_found)
    WorkStatus.NOT_WRITABLE -> stringResource(R.string.work_not_writable)
    WorkStatus.TOO_SMALL -> stringResource(R.string.work_too_small)
    WorkStatus.PARTLY -> stringResource(R.string.work_partly)
    WorkStatus.UID_STAYED -> stringResource(R.string.work_uid_stayed)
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
