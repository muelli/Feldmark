// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource

/** A long press or a mouse shows the [label], and TalkBack reads it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SymbolButton(@DrawableRes icon: Int, @StringRes label: Int, onClick: () -> Unit, enabled: Boolean = true) {
    val text = stringResource(label)
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(text) } },
        state = rememberTooltipState(),
    ) {
        IconButton(tap(label, onClick), Modifier.traceIgnored(label, enabled), enabled) { Icon(painterResource(icon), text) }
    }
}

@Composable
fun BackButton(onBack: () -> Unit) = SymbolButton(R.drawable.ic_symbol_arrow_back, R.string.back, onBack)
