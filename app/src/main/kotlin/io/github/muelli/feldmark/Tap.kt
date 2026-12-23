// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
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

@Composable
fun SmallButton(@StringRes label: Int, onClick: () -> Unit) =
    TextButton(tap(label, onClick), Modifier.heightIn(min = 48.dp)) { Text(stringResource(label)) }
