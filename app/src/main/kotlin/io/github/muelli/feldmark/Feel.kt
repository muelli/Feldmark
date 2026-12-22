// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import io.github.muelli.feldmark.engine.EngineState

enum class Feel { GOOD, BAD }

/** Vibrates when [value] changes to something that the user should notice without looking. The first value never does. */
@Composable
fun <T> FeelChange(value: T, feel: (before: T, now: T) -> Feel?) {
    val haptics = LocalHapticFeedback.current
    var before by remember { mutableStateOf(value) }
    LaunchedEffect(value) {
        when (feel(before, value)) {
            Feel.GOOD -> haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            Feel.BAD -> haptics.performHapticFeedback(HapticFeedbackType.Reject)
            null -> Unit
        }
        before = value
    }
}

/** A tag is found, or the search came to nothing. */
fun feel(before: IdentifyState, now: IdentifyState): Feel? = when {
    now.tags.size > before.tags.size -> Feel.GOOD
    now.status == before.status -> null
    now.status == IdentifyStatus.INCOMPLETE || now.status == IdentifyStatus.DONE && now.tags.isEmpty() -> Feel.BAD
    else -> null
}

/** [WorkProgressed.known]: how many keys of the card are known. */
data class WorkProgressed(val kind: WorkKind?, val status: WorkStatus?, val known: Int)

fun feel(before: WorkProgressed, now: WorkProgressed): Feel? = when {
    now.status == null -> null
    now.known > before.known && now.status == WorkStatus.RUNNING -> Feel.GOOD
    now.status == before.status && now.kind == before.kind -> null
    now.status in SILENT -> null
    now.status in GOOD -> Feel.GOOD
    else -> Feel.BAD
}

private val SILENT = setOf(WorkStatus.CHECKING, WorkStatus.RUNNING, WorkStatus.STOPPED)
private val GOOD = setOf(WorkStatus.DONE, WorkStatus.CONFIRM, WorkStatus.LOCKED_PAGES, WorkStatus.NO_PASSWORD)

fun feel(before: SniffState, now: SniffState): Feel? = when {
    now.status == before.status -> null
    now.status == SniffStatus.DONE -> Feel.GOOD
    now.status == SniffStatus.NOTHING || now.status == SniffStatus.FAILED -> Feel.BAD
    else -> null
}

/** For a command from the command line. */
fun feel(before: EngineState, now: EngineState): Feel? = if (before.running && !now.running && now.failed) Feel.BAD else null
