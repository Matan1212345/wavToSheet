package io.github.matan1212345.wavtosheet.ui.settings

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.matan1212345.wavtosheet.BuildConfig
import io.github.matan1212345.wavtosheet.R
import io.github.matan1212345.wavtosheet.WavToSheetApp
import io.github.matan1212345.wavtosheet.crash.CrashReporter
import io.github.matan1212345.wavtosheet.data.Settings
import io.github.matan1212345.wavtosheet.data.SongStatus
import io.github.matan1212345.wavtosheet.data.ThemeMode
import io.github.matan1212345.wavtosheet.ui.components.AppIcon
import io.github.matan1212345.wavtosheet.ui.components.Format
import io.github.matan1212345.wavtosheet.ui.components.GroupLabel
import io.github.matan1212345.wavtosheet.ui.components.Share
import io.github.matan1212345.wavtosheet.ui.components.groupShape
import io.github.matan1212345.wavtosheet.ui.theme.tabular
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(app: WavToSheetApp, onBack: () -> Unit) {
    val s by app.settings.state.collectAsStateWithLifecycle()
    val songs by app.songs.songs.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var used by remember { mutableLongStateOf(0L) }
    var stems by remember { mutableLongStateOf(0L) }
    var refresh by remember { mutableStateOf(0) }
    var confirmStems by remember { mutableStateOf(false) }
    LaunchedEffect(songs, refresh) {
        withContext(Dispatchers.IO) {
            used = app.songs.totalBytes()
            stems = app.songs.allStemsBytes()
        }
    }
    fun update(t: (Settings) -> Settings) = app.settings.update(t)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { AppIcon(R.drawable.ic_back, stringResource(R.string.action_back), tint = MaterialTheme.colorScheme.onSurface) }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(top = padding.calculateTopPadding())
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(bottom = 32.dp),
        ) {
            // 1. Colors
            GroupLabel(stringResource(R.string.group_colors))
            Rows(4) { i, shape ->
                when (i) {
                    0 -> SettingRow(shape) {
                        Column(Modifier.padding(bottom = 12.dp)) {
                            Text(stringResource(R.string.theme), style = MaterialTheme.typography.bodyLarge)
                            Spacer(Modifier.height(8.dp))
                            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                                val modes = listOf(ThemeMode.SYSTEM to R.string.theme_system, ThemeMode.LIGHT to R.string.theme_light, ThemeMode.DARK to R.string.theme_dark)
                                modes.forEachIndexed { k, (mode, label) ->
                                    SegmentedButton(
                                        selected = s.themeMode == mode,
                                        onClick = { update { it.copy(themeMode = mode) } },
                                        shape = SegmentedButtonDefaults.itemShape(k, modes.size),
                                        label = { Text(stringResource(label), maxLines = 1) },
                                    )
                                }
                            }
                        }
                    }
                    1 -> SwitchRow(shape, stringResource(R.string.pure_black), stringResource(R.string.pure_black_summary), s.pureBlack) { v ->
                        update { it.copy(pureBlack = v) }
                    }
                    2 -> SwitchRow(shape, stringResource(R.string.dynamic_color), stringResource(R.string.dynamic_color_summary), s.dynamicColor) { v ->
                        update { it.copy(dynamicColor = v) }
                    }
                    else -> SettingRow(shape) {
                        Column(Modifier.padding(bottom = 12.dp)) {
                            Text(stringResource(R.string.accent), style = MaterialTheme.typography.bodyLarge)
                            Text(
                                stringResource(if (s.dynamicColor) R.string.accent_summary_dynamic else R.string.accent_summary),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(12.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                            ) {
                                Settings.ACCENTS.forEachIndexed { k, color ->
                                    val selected = !s.dynamicColor && s.accent == color
                                    val name = stringResource(R.string.accent_n, k + 1)
                                    Box(
                                        Modifier
                                            .size(48.dp)
                                            .clip(CircleShape)
                                            .background(Color(color))
                                            .then(if (selected) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier)
                                            .semantics { contentDescription = name; this.selected = selected }
                                            .clickable { update { it.copy(accent = color, dynamicColor = false) } },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 2. Interface
            GroupLabel(stringResource(R.string.group_interface))
            Rows(1) { _, shape ->
                SwitchRow(shape, stringResource(R.string.animations), stringResource(R.string.animations_summary), s.animations) { v ->
                    update { it.copy(animations = v) }
                }
            }

            // 3. Processing
            GroupLabel(stringResource(R.string.group_processing))
            Rows(3) { i, shape ->
                when (i) {
                    0 -> ChoiceRow(shape, stringResource(R.string.speed_balanced), stringResource(R.string.speed_balanced_summary), !s.fastProcessing) {
                        update { it.copy(fastProcessing = false) }
                    }
                    1 -> ChoiceRow(shape, stringResource(R.string.speed_fast), stringResource(R.string.speed_fast_summary), s.fastProcessing) {
                        update { it.copy(fastProcessing = true) }
                    }
                    else -> SwitchRow(shape, stringResource(R.string.keep_stems), stringResource(R.string.keep_stems_summary), s.keepStems) { v ->
                        update { it.copy(keepStems = v) }
                    }
                }
            }

            // 4. Storage
            GroupLabel(stringResource(R.string.group_storage))
            Rows(2) { i, shape ->
                when (i) {
                    0 -> TextRow(shape, stringResource(R.string.space_used), stringResource(R.string.space_used_summary, Format.size(context, used)))
                    else -> TextRow(
                        shape, stringResource(R.string.delete_all_stems),
                        stringResource(R.string.delete_all_stems_summary, Format.size(context, stems)),
                        onClick = if (stems > 0) ({ confirmStems = true }) else null,
                    )
                }
            }

            // 5. Performance
            GroupLabel(stringResource(R.string.group_performance))
            val last = songs.filter { it.status == SongStatus.READY && it.timings.isNotEmpty() }.maxByOrNull { it.createdAt }
            Rows(1) { _, shape ->
                if (last == null) {
                    TextRow(shape, stringResource(R.string.performance_none), stringResource(R.string.performance_none_summary))
                } else {
                    val t = last.timings
                    val line = listOfNotNull(
                        t["decode"]?.let { stringResource(R.string.timing_decode, Format.elapsed(it)) },
                        t["separate"]?.let { stringResource(R.string.timing_separate, Format.elapsed(it)) },
                        t["analyze"]?.let { stringResource(R.string.timing_analyze, Format.elapsed(it)) },
                        t["notate"]?.let { stringResource(R.string.timing_notate, Format.elapsed(it)) },
                    ).joinToString("\n")
                    TextRow(shape, stringResource(R.string.performance_last, last.title, Format.duration(last.durationSec)), line)
                }
            }

            // 6. About
            GroupLabel(stringResource(R.string.group_about))
            Rows(5) { i, shape ->
                when (i) {
                    0 -> TextRow(shape, stringResource(R.string.app_name), stringResource(R.string.version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE))
                    1 -> TextRow(shape, stringResource(R.string.source_code), stringResource(R.string.source_code_summary)) {
                        Share.openUrl(context, Uri.parse(CrashReporter.REPO))
                    }
                    2 -> TextRow(shape, stringResource(R.string.report_problem), stringResource(R.string.report_problem_summary)) {
                        Share.openUrl(context, Uri.parse(CrashReporter.REPO + "/issues/new"))
                    }
                    3 -> TextRow(shape, stringResource(R.string.credits), stringResource(R.string.credits_summary))
                    else -> TextRow(shape, stringResource(R.string.disclaimer_title), stringResource(R.string.disclaimer))
                }
            }
        }
    }

    if (confirmStems) {
        AlertDialog(
            onDismissRequest = { confirmStems = false },
            title = { Text(stringResource(R.string.delete_all_stems_title)) },
            text = { Text(stringResource(R.string.delete_all_stems_text, Format.size(context, stems))) },
            confirmButton = {
                TextButton(onClick = {
                    confirmStems = false
                    scope.launch(Dispatchers.IO) { app.songs.deleteAllStems(); refresh++ }
                }) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmStems = false }) { Text(stringResource(R.string.action_keep)) } },
        )
    }
}

@Composable
private fun Rows(count: Int, row: @Composable (Int, Shape) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for (i in 0 until count) row(i, groupShape(i, count))
    }
}

@Composable
private fun SettingRow(shape: Shape, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .then(modifier)
            .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 4.dp),
    ) { content() }
}

@Composable
private fun TextRow(shape: Shape, title: String, summary: String, onClick: (() -> Unit)? = null) {
    SettingRow(shape, if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier) {
        Column(Modifier.padding(bottom = 12.dp).semantics(mergeDescendants = true) { }) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(summary, style = MaterialTheme.typography.bodyMedium.tabular(), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SwitchRow(shape: Shape, title: String, summary: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    SettingRow(shape, Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = onChange)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                Text(summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = checked, onCheckedChange = null, modifier = Modifier.padding(start = 16.dp))
        }
    }
}

@Composable
private fun ChoiceRow(shape: Shape, title: String, summary: String, selected: Boolean, onSelect: () -> Unit) {
    SettingRow(shape, Modifier.selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 12.dp)) {
            RadioButton(selected = selected, onClick = null)
            Column(Modifier.padding(start = 16.dp)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                Text(summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
