package io.github.matan1212345.wavtosheet.ui.song

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.matan1212345.wavtosheet.R
import io.github.matan1212345.wavtosheet.core.model.SectionEdit
import io.github.matan1212345.wavtosheet.core.notate.SectionLayout
import io.github.matan1212345.wavtosheet.ui.components.AppIcon
import io.github.matan1212345.wavtosheet.ui.components.Format
import io.github.matan1212345.wavtosheet.ui.theme.tabular

/** Fix what the analysis got wrong in one section: label, meter, tempo (×2, ÷2) and downbeat (F-07). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SectionSheet(
    layout: SectionLayout,
    endSec: Double,
    edit: SectionEdit,
    updating: Boolean,
    onChange: (SectionEdit) -> Unit,
    onDismiss: () -> Unit,
) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    // The edit changes at once; the layout catches up when the parts are rewritten.
    val beats = edit.beatsPerBar ?: layout.beatsPerBar
    val unitNow = edit.beatUnit ?: layout.beatUnit
    var label by rememberSaveable(layout.index) { mutableStateOf(edit.label ?: layout.label) }
    fun commitLabel() {
        val l = label.trim()
        val current = edit.label ?: ""
        if (l != current) onChange(edit.copy(label = l.ifEmpty { null }))
    }
    ModalBottomSheet(
        onDismissRequest = { commitLabel(); onDismiss() },
        sheetState = state,
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = 24.dp, end = 24.dp, bottom = 16.dp),
        ) {
            Text(
                stringResource(R.string.section_sheet_title, layout.mark, Format.duration(layout.startSec), Format.duration(endSec)),
                style = MaterialTheme.typography.titleLarge.tabular(),
            )
            OutlinedTextField(
                value = label,
                onValueChange = { label = it },
                label = { Text(stringResource(R.string.section_label)) },
                placeholder = { Text(stringResource(R.string.section_label_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Text(stringResource(R.string.meter), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilledTonalIconButton(
                    onClick = { onChange(edit.copy(beatsPerBar = (beats - 1).coerceAtLeast(1))) },
                    enabled = beats > 1,
                ) { AppIcon(R.drawable.ic_remove, stringResource(R.string.fewer_beats), tint = MaterialTheme.colorScheme.onSecondaryContainer) }
                Text(
                    "$beats/$unitNow",
                    style = MaterialTheme.typography.headlineSmall.tabular(),
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                FilledTonalIconButton(
                    onClick = { onChange(edit.copy(beatsPerBar = (beats + 1).coerceAtMost(32))) },
                    enabled = beats < 32,
                ) { AppIcon(R.drawable.ic_add, stringResource(R.string.more_beats), tint = MaterialTheme.colorScheme.onSecondaryContainer) }
                Spacer(Modifier.weight(1f))
                SingleChoiceSegmentedButtonRow {
                    listOf(4, 8).forEachIndexed { i, unit ->
                        SegmentedButton(
                            selected = unitNow == unit,
                            onClick = { onChange(edit.copy(beatUnit = unit)) },
                            shape = SegmentedButtonDefaults.itemShape(i, 2),
                            label = { Text(if (unit == 4) "♩" else "♪") },
                        )
                    }
                }
            }

            Text(stringResource(R.string.tempo), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.bpm, Math.round(layout.bpm).toInt()),
                    style = MaterialTheme.typography.titleMedium.tabular(),
                    modifier = Modifier.weight(1f),
                )
                FilledTonalButton(onClick = { onChange(edit.copy(tempoFactor = (edit.tempoFactor * 0.5).coerceAtLeast(0.25))) }) {
                    Text(stringResource(R.string.tempo_half))
                }
                Spacer(Modifier.width(8.dp))
                FilledTonalButton(onClick = { onChange(edit.copy(tempoFactor = (edit.tempoFactor * 2).coerceAtMost(4.0))) }) {
                    Text(stringResource(R.string.tempo_double))
                }
            }

            Text(stringResource(R.string.downbeat), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            Text(
                stringResource(R.string.downbeat_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row {
                FilledTonalButton(onClick = { onChange(edit.copy(downbeatShift = edit.downbeatShift - 1)) }) {
                    Text(stringResource(R.string.downbeat_earlier))
                }
                Spacer(Modifier.width(8.dp))
                FilledTonalButton(onClick = { onChange(edit.copy(downbeatShift = edit.downbeatShift + 1)) }) {
                    Text(stringResource(R.string.downbeat_later))
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { label = ""; onChange(SectionEdit()) }, enabled = edit != SectionEdit()) {
                    Text(stringResource(R.string.action_reset))
                }
                Spacer(Modifier.weight(1f))
                Text(
                    stringResource(if (updating) R.string.updating else R.string.updated),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(end = 12.dp),
                )
                Button(onClick = { commitLabel(); onDismiss() }) { Text(stringResource(R.string.action_done)) }
            }
        }
    }
}
