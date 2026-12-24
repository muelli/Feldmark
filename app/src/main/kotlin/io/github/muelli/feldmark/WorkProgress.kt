// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.text.format.DateUtils
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import io.github.muelli.feldmark.engine.EngineState
import io.github.muelli.feldmark.engine.Link
import io.github.muelli.feldmark.parser.AttackStep
import io.github.muelli.feldmark.parser.Family
import io.github.muelli.feldmark.parser.MifareClassic
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay

/** Without a warning, the only sign of an empty battery is a lost connection. Long work while charging makes it hot. */
@Composable
fun BatteryWarning(engine: EngineState) {
    if (engine.link != Link.CONNECTED) return
    val warning = engine.lowBattery?.let { stringResource(R.string.battery_low, it) }
        ?: engine.hotBattery?.let { stringResource(R.string.battery_hot, it) }
    if (warning != null) Text(warning, color = MaterialTheme.colorScheme.error)
}

/** How far the work is, and how it ended. [known] of [total] keys of a MIFARE Classic are known. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun WorkProgress(work: WorkState, engine: EngineState, onStop: () -> Unit, known: Int = 0, total: Int = 0) {
    Text(workText(work), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.titleMedium)
    FeelChange(WorkProgressed(work.kind, work.status, known)) { before, now -> feel(before, now) }
    val (done, all) = when (work.kind) {
        WorkKind.FIND_KEYS, WorkKind.DUMP, WorkKind.READER -> maxOf(known, work.found) to total
        WorkKind.WRITE -> work.written.size to work.blocks
        WorkKind.EMULATE, WorkKind.ERASE -> 0 to 0
    }
    // Some commands name no block until all are written.
    val silent = work.kind == WorkKind.WRITE && work.running && done == 0
    if (all > 0 && !silent) Text(stringResource(if (work.kind == WorkKind.WRITE) R.string.work_blocks else R.string.work_keys, done, maxOf(all, done)))
    if (!work.running) return
    val trying = work.status == WorkStatus.RUNNING && work.step == AttackStep.DICTIONARY && work.keys > 0
    if (trying) {
        val round = ((work.tried - 1).coerceAtLeast(0) / work.keys).coerceAtMost(MifareClassic.ROUNDS - 1)
        val now = (work.tried - round * work.keys).coerceAtMost(work.keys)
        Text(stringResource(R.string.work_tried, round + 1, MifareClassic.ROUNDS, now, work.keys))
        val silence = secondsSince(work.moved)
        if (work.missed >= MISSED) {
            Text(stringResource(R.string.work_out_of_reach), color = MaterialTheme.colorScheme.error)
        } else if (silence >= SILENCE_S) {
            Text(stringResource(R.string.work_silent, DateUtils.formatElapsedTime(silence)), color = MaterialTheme.colorScheme.error)
        }
    }
    Text(stringResource(R.string.work_time, DateUtils.formatElapsedTime(secondsSince(work.start))))
    val part = when {
        work.status != WorkStatus.RUNNING -> 0f
        trying -> work.tried.toFloat() / (work.keys * MifareClassic.ROUNDS)
        work.kind == WorkKind.WRITE && all > 0 -> done.toFloat() / all
        else -> 0f
    }
    // An empty bar would not move. How long an attack takes, nobody knows.
    if (part > 0) LinearWavyProgressIndicator({ part.coerceAtMost(1f) }, Modifier.fillMaxWidth()) else LinearWavyProgressIndicator(Modifier.fillMaxWidth())
    // An attack can take long, and a reader needs both hands.
    StopButton(engine, onStop)
    Spacer(Modifier.keepScreenOn())
}

/** So many keys that could not be tried are no accident. */
private const val MISSED = 20

/** The client asks again after 15 s (`keys.c`), so a single lost message is no news. */
private const val SILENCE_S = 20L

/** Changes every second, also while the client is silent for minutes. */
@Composable
private fun secondsSince(start: Long): Long {
    fun seconds() = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - start)
    val now by produceState(seconds(), start) {
        while (true) {
            value = seconds()
            delay(1000)
        }
    }
    return now
}

/** Instead of buttons that would do nothing. */
@Composable
fun Busy(engine: EngineState, onStop: () -> Unit) {
    Text(stringResource(R.string.work_busy))
    StopButton(engine, onStop)
}

@Composable
private fun workText(work: WorkState): String {
    val step = work.step?.let(::label)
    val target = work.target
    return when {
        work.status != WorkStatus.RUNNING || work.kind != WorkKind.FIND_KEYS || step == null -> stringResource(text(work))
        target == null -> stringResource(step)
        else -> stringResource(R.string.step_target, stringResource(step), target.first, target.second.name)
    }
}

@StringRes
private fun text(work: WorkState): Int {
    // A MIFARE Classic has many keys, and a wrong one hides a part of the card only.
    val classic = work.family == Family.MIFARE_CLASSIC
    // The T5577 is the chip that all copies of badges go on.
    val chip = work.family in LOW_FREQUENCY
    return when (work.status) {
        WorkStatus.CHECKING -> if (work.kind == WorkKind.READER || work.kind == WorkKind.EMULATE) R.string.work_preparing else R.string.work_checking
        WorkStatus.RUNNING -> when (work.kind) {
            WorkKind.FIND_KEYS -> R.string.step_dictionary
            WorkKind.READER -> R.string.work_reader_hint
            WorkKind.DUMP -> R.string.step_dump
            WorkKind.WRITE, WorkKind.ERASE -> R.string.work_writing
            WorkKind.EMULATE -> R.string.work_emulating
        }
        WorkStatus.DONE -> when (work.kind) {
            WorkKind.FIND_KEYS, WorkKind.DUMP -> R.string.work_done
            WorkKind.READER -> if (classic) R.string.work_reader_done else R.string.work_reader_key
            WorkKind.WRITE -> R.string.work_written
            WorkKind.EMULATE -> R.string.work_emulated
            WorkKind.ERASE -> R.string.work_erased
        }
        WorkStatus.STOPPED -> when (work.kind) {
            WorkKind.WRITE, WorkKind.ERASE -> R.string.work_write_stopped
            WorkKind.EMULATE -> R.string.work_emulated
            else -> if (classic) R.string.work_stopped else R.string.work_only_stopped
        }
        WorkStatus.NO_CARD -> if (work.family == Family.T55XX) R.string.work_no_chip else R.string.work_no_card
        WorkStatus.OTHER_CARD ->
            if (work.kind == WorkKind.WRITE || work.kind == WorkKind.ERASE) R.string.work_card_changed else R.string.work_other_card
        WorkStatus.ENDED -> R.string.work_ended
        WorkStatus.FAILED -> R.string.work_failed
        WorkStatus.LOCKED_PAGES -> R.string.work_locked_pages
        WorkStatus.NO_KEY -> when {
            work.family == Family.T55XX -> R.string.work_no_password_found
            work.kind == WorkKind.READER -> R.string.work_reader_no_key
            else -> R.string.work_no_key
        }
        WorkStatus.NO_PASSWORD -> R.string.work_no_password
        WorkStatus.NO_DUMP -> R.string.work_no_dump
        WorkStatus.UNCLEAR -> R.string.work_unclear
        WorkStatus.CONFIRM -> R.string.work_card_found
        WorkStatus.NOT_WRITABLE -> when {
            chip -> R.string.work_no_t5577
            work.family == Family.ICLASS -> R.string.work_no_iclass
            else -> R.string.work_not_writable
        }
        WorkStatus.TOO_SMALL -> R.string.work_too_small
        WorkStatus.PARTLY -> when {
            work.kind == WorkKind.FIND_KEYS || work.kind == WorkKind.DUMP -> R.string.work_partly_read
            classic -> R.string.work_partly
            else -> R.string.work_partly_other
        }
        WorkStatus.UID_STAYED -> if (chip) R.string.work_badge_stayed else R.string.work_uid_stayed
    }
}

private val LOW_FREQUENCY = setOf(Family.EM410X, Family.HID_PROX, Family.T55XX, Family.LF_OTHER)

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
