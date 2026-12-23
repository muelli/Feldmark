// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import androidx.annotation.StringRes
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.muelli.feldmark.log.Log

/** [onClick] with an entry in the log, which has the [label] as the user sees it. For every button. */
@Composable
fun tap(@StringRes label: Int, onClick: () -> Unit): () -> Unit {
    val text = stringResource(label)
    return {
        Log.trace("Tap") { text }
        onClick()
    }
}

/** An entry in the log for a tap that has no effect, because the button is not [enabled]. */
@Composable
fun Modifier.traceIgnored(@StringRes label: Int, enabled: Boolean): Modifier {
    if (enabled) return this
    val text = stringResource(label)
    return pointerInput(text) {
        // Consumes nothing, so everything around the button works as before.
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            // The button itself consumes the tap, but only in the main pass.
            if (waitForUpOrCancellation(PointerEventPass.Initial) != null) Log.trace("Tap") { "$text (ignored, not enabled)" }
        }
    }
}

@Composable
fun SmallButton(@StringRes label: Int, onClick: () -> Unit) =
    TextButton(tap(label, onClick), Modifier.heightIn(min = 48.dp)) { Text(stringResource(label)) }
