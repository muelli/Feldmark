// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.muelli.feldmark.engine.EngineState
import io.github.muelli.feldmark.engine.Link
import io.github.muelli.feldmark.parser.Family
import io.github.muelli.feldmark.parser.Field
import io.github.muelli.feldmark.store.Card

private data class Action(@StringRes val label: Int, val kind: WorkKind, val possible: Boolean = true)

/** What the Proxmark can do with a card that is not a MIFARE Classic. The most useful one comes first. */
private fun actions(open: OpenCard): List<Action> {
    val dumped = open.dumps.isNotEmpty()
    val write = Action(R.string.action_write, WorkKind.WRITE, dumped)
    val emulate = Action(R.string.action_emulate, WorkKind.EMULATE, dumped)
    val erase = Action(R.string.action_erase, WorkKind.ERASE)
    return when (open.card.family) {
        Family.T55XX -> listOf(
            Action(R.string.action_read, WorkKind.DUMP),
            Action(R.string.action_find_password, WorkKind.FIND_KEYS),
            write,
            erase,
        )
        Family.ICLASS -> listOf(
            Action(R.string.action_find_key, WorkKind.FIND_KEYS),
            Action(R.string.action_read_key, WorkKind.DUMP, open.key != null),
            Action(R.string.action_reader_key, WorkKind.READER),
            write,
            emulate,
        )
        Family.ISO15693, Family.ULTRALIGHT -> listOf(Action(R.string.action_read, WorkKind.DUMP), write, emulate)
        else -> if (open.card.badge() == null) emptyList() else listOf(
            Action(R.string.action_t5577, WorkKind.WRITE),
            Action(R.string.action_emulate, WorkKind.EMULATE),
            erase,
        )
    }
}

/** The first action, how far the work is, and how it ended. */
@Composable
fun OtherActions(viewModel: LibraryViewModel, open: OpenCard, work: WorkState?, engine: EngineState, onStop: () -> Unit) {
    val first = actions(open).firstOrNull() ?: return
    Column(
        Modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        BatteryWarning(engine)
        if (work != null) WorkProgress(work, engine, onStop)
        when {
            work?.running == true -> Unit
            engine.link != Link.CONNECTED -> Text(stringResource(R.string.actions_connect))
            engine.running -> Busy(engine, onStop)
            else -> WideButton(first.label, { viewModel.start(first.kind) }, enabled = first.possible)
        }
    }
}

/** The others, in the page itself, as they would fill a small screen. */
@Composable
fun MoreActions(viewModel: LibraryViewModel, open: OpenCard, engine: EngineState) {
    if (open.card.family == Family.MIFARE_CLASSIC || engine.link != Link.CONNECTED) return
    actions(open).drop(1).forEach { (label, kind, possible) ->
        WideTonalButton(label, { viewModel.start(kind) }, enabled = !engine.running && possible)
    }
}

/** What the user has to know before the work goes on. */
@Composable
fun question(card: Card, kind: WorkKind, target: WriteTarget): String {
    val tag = target.tag
    return when {
        kind == WorkKind.FIND_KEYS -> stringResource(R.string.question_password)
        card.family == Family.T55XX ->
            target.dump?.let { stringResource(R.string.question_chip_write, it) } ?: stringResource(R.string.question_chip_erase)
        target.dump == null -> {
            val number = tag.id ?: tag.details.firstOrNull { it.field == Field.RAW }?.value
            val now = if (tag.family == Family.T55XX) stringResource(R.string.question_nothing) else listOfNotNull(tag.name, number).joinToString(" ")
            stringResource(if (kind == WorkKind.ERASE) R.string.question_erase else R.string.question_badge, now)
        }
        else -> listOfNotNull(
            stringResource(R.string.question_card, tag.id.orEmpty(), tag.magic.firstOrNull() ?: tag.name, target.dump),
            if (card.family == Family.ICLASS) stringResource(R.string.question_iclass) else null,
            if (target.finalise) stringResource(R.string.question_finalise) else null,
            if (target.complete) null else stringResource(R.string.question_incomplete),
        ).joinToString("\n\n")
    }
}

@StringRes
fun confirmation(kind: WorkKind): Int = when (kind) {
    WorkKind.FIND_KEYS -> R.string.question_password_go
    WorkKind.ERASE -> R.string.question_erase_go
    else -> R.string.write_confirm
}
