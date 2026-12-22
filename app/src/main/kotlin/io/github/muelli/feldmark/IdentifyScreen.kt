// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.muelli.feldmark.parser.Field
import io.github.muelli.feldmark.parser.Tag

/**
 * The result cards. [enabled] is false while a command runs. [onCommand] shows the output of a command.
 * [onSave] opens the saved card of a tag, or saves a new one.
 */
@Composable
fun IdentifyResults(
    state: IdentifyState,
    enabled: Boolean,
    modifier: Modifier,
    isSaved: (Tag) -> Boolean,
    onSave: (Tag) -> Unit,
    onCommand: (String) -> Unit,
) {
    LazyColumn(
        modifier,
        // Room for the button that floats above the list.
        contentPadding = PaddingValues(top = 8.dp, bottom = 128.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(
                stringResource(statusText(state)),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.titleMedium,
            )
        }
        items(state.tags) { TagCard(it, enabled, isSaved(it), { onSave(it) }, onCommand) }
    }
}

@StringRes
private fun statusText(state: IdentifyState): Int = when (state.status) {
    IdentifyStatus.NOT_STARTED -> R.string.identify_hint
    IdentifyStatus.HIGH_FREQUENCY -> R.string.identify_hf
    IdentifyStatus.DETAILS -> R.string.identify_details
    IdentifyStatus.LOW_FREQUENCY -> R.string.identify_lf
    IdentifyStatus.DONE -> if (state.tags.isEmpty()) R.string.identify_nothing else R.string.identify_done
    IdentifyStatus.STOPPED -> R.string.identify_stopped
    IdentifyStatus.INCOMPLETE -> R.string.identify_incomplete
}

@Composable
private fun TagCard(tag: Tag, enabled: Boolean, saved: Boolean, onSave: () -> Unit, onCommand: (String) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tag.name, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
            if (tag.family.label != tag.name) Text(tag.family.label, style = MaterialTheme.typography.labelLarge)
            tag.id?.let { Text(it, style = MaterialTheme.typography.titleLarge, fontFamily = FontFamily.Monospace) }
            tag.magic.forEach { Text(stringResource(R.string.magic_card, it)) }
            tag.details.forEach { (field, value) ->
                val label = label(field)
                if (label == null) {
                    Text(value, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                } else {
                    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, Arrangement.spacedBy(16.dp)) {
                        Text(stringResource(label), Modifier.weight(2f), style = MaterialTheme.typography.bodyMedium)
                        Text(value, Modifier.weight(3f), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            Button(onSave, Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                Text(stringResource(if (saved) R.string.card_open else R.string.card_save))
            }
            tag.family.infoCommand?.let {
                FilledTonalButton({ onCommand(it) }, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled) {
                    Text(stringResource(R.string.read_info))
                }
            }
        }
    }
}

/** Null for the client's own words, which need no label. */
@StringRes
internal fun label(field: Field): Int? = when (field) {
    Field.TYPE -> R.string.field_type
    Field.MANUFACTURER -> R.string.field_manufacturer
    Field.ATQA -> R.string.field_atqa
    Field.SAK -> R.string.field_sak
    Field.ATS -> R.string.field_ats
    Field.NONCE -> R.string.field_nonce
    Field.DSFID -> R.string.field_dsfid
    Field.AFI -> R.string.field_afi
    Field.IC_REFERENCE -> R.string.field_ic_reference
    Field.MEMORY -> R.string.field_memory
    Field.CREDENTIAL -> R.string.field_credential
    Field.CSN_RANGE -> R.string.field_csn_range
    Field.CHIP -> R.string.field_chip
    Field.CONFIGURATION -> R.string.field_configuration
    Field.FORMAT -> R.string.field_format
    Field.FACILITY_CODE -> R.string.field_facility_code
    Field.CARD_NUMBER -> R.string.field_card_number
    Field.RAW -> R.string.field_raw
    Field.MODE -> R.string.field_mode
    Field.UID_LENGTH -> R.string.field_uid_length
    Field.GTU_MODE -> R.string.field_gtu_mode
    Field.OUTPUT -> null
}
