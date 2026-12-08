package io.github.matan1212345.wavtosheet.ui.song

import android.content.Context
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.matan1212345.wavtosheet.R
import io.github.matan1212345.wavtosheet.WavToSheetApp
import io.github.matan1212345.wavtosheet.core.model.Analysis
import io.github.matan1212345.wavtosheet.core.model.Edits
import io.github.matan1212345.wavtosheet.core.model.PartEdit
import io.github.matan1212345.wavtosheet.core.model.SectionEdit
import io.github.matan1212345.wavtosheet.core.notate.PartKind
import io.github.matan1212345.wavtosheet.core.notate.Score
import io.github.matan1212345.wavtosheet.core.separate.DemucsSeparator
import io.github.matan1212345.wavtosheet.export.Downloads
import io.github.matan1212345.wavtosheet.export.SheetExporter
import io.github.matan1212345.wavtosheet.export.Wav
import io.github.matan1212345.wavtosheet.process.ProcessingService
import io.github.matan1212345.wavtosheet.ui.components.AppIcon
import io.github.matan1212345.wavtosheet.ui.components.Format
import io.github.matan1212345.wavtosheet.ui.components.Group
import io.github.matan1212345.wavtosheet.ui.components.GroupLabel
import io.github.matan1212345.wavtosheet.ui.components.Monogram
import io.github.matan1212345.wavtosheet.ui.components.Share
import io.github.matan1212345.wavtosheet.ui.theme.AppTheme
import io.github.matan1212345.wavtosheet.ui.theme.LocalPureBlack
import io.github.matan1212345.wavtosheet.ui.theme.tabular
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

/** Edits are written and parts rewritten one at a time, in order. */
private val editWriter = Dispatchers.IO.limitedParallelism(1)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SongScreen(app: WavToSheetApp, songId: String, onBack: () -> Unit, onOpenPart: (String) -> Unit) {
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val songs by app.songs.songs.collectAsStateWithLifecycle()
    val loaded by app.songs.loaded.collectAsStateWithLifecycle()
    val outputsVersion by app.songs.outputsVersion.collectAsStateWithLifecycle()
    val info = songs.firstOrNull { it.id == songId }
    if (info == null) {
        LaunchedEffect(loaded) { if (loaded) onBack() }
        return
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var analysis by remember { mutableStateOf<Analysis?>(null) }
    var edits by remember { mutableStateOf(Edits()) }
    var score by remember { mutableStateOf<Score?>(null) }
    var hasStems by remember { mutableStateOf(false) }
    var stemsBytes by remember { mutableStateOf(0L) }
    var editing by rememberSaveable { mutableStateOf<Int?>(null) }
    var updating by remember { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<String?>(null) } // "song" or a part id
    var confirmDelete by remember { mutableStateOf(false) }
    val audio = remember(songId) { SongAudio(context, app.songs.files(songId)) }
    var exporter by remember { mutableStateOf<SheetExporter?>(null) }
    var saving by remember { mutableStateOf<String?>(null) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, audio) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) audio.pauseAll() }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            audio.release()
        }
    }
    DisposableEffect(Unit) {
        onDispose { exporter?.destroy() }
    }
    LaunchedEffect(hasStems) {
        if (!hasStems) audio.closeMixer()
    }

    /** Saves PDFs, MIDI files or each instrument's audio to Download/wavToSheet/<song>/. */
    fun save(kind: SaveKind) {
        val sc = score ?: return
        if (saving != null) return
        val folder = Downloads.folderFor(info.title)
        val base = Downloads.safeName(info.title).ifBlank { "Song" }
        val f = app.songs.files(songId)
        scope.launch {
            var n = 0
            try {
                if (kind == SaveKind.AUDIO) {
                    val tracks = listOf(SongAudio.ORIGINAL) + DemucsSeparator.SOURCES
                    tracks.forEachIndexed { i, t ->
                        val label = SongAudio.label(context, t)
                        saving = context.getString(R.string.saving_n_of_m, label, i + 1, tracks.size)
                        val pcm = if (t == SongAudio.ORIGINAL) f.mix else f.stem(t)
                        if (pcm.exists()) {
                            withContext(Dispatchers.IO) {
                                Downloads.save(context, folder, "$base - ${Downloads.safeName(label)}.wav", "audio/wav") { Wav.write(pcm, it) }
                            }
                            n++
                        }
                    }
                } else {
                    val items = sc.parts.filter { edits.parts[it.id]?.hidden != true }.map { it.id to it.name } +
                        ("score" to context.getString(R.string.full_score))
                    val ex = if (kind == SaveKind.PDF) exporter ?: SheetExporter(context, f.outDir).also { exporter = it } else null
                    items.forEachIndexed { i, (id, label) ->
                        saving = context.getString(R.string.saving_n_of_m, label, i + 1, items.size)
                        val name = "$base - ${Downloads.safeName(label)}"
                        if (ex != null) {
                            ex.savePdf(context, "$id.musicxml", folder, "$name.pdf")
                        } else {
                            withContext(Dispatchers.IO) { Downloads.saveFile(context, folder, "$name.mid", "audio/midi", File(f.outDir, "$id.mid")) }
                        }
                        n++
                    }
                }
                val msg = context.resources.getQuantityString(R.plurals.saved_files, n, n, Downloads.displayPath(folder))
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("wavToSheet", "Save failed", e)
                Toast.makeText(context, context.getString(R.string.save_failed, e.message ?: e.javaClass.simpleName), Toast.LENGTH_LONG).show()
            } finally {
                saving = null
            }
        }
    }

    LaunchedEffect(songId, outputsVersion, info.title) {
        withContext(Dispatchers.IO) {
            analysis = app.songs.readAnalysis(songId)
            edits = app.songs.readEdits(songId)
            score = app.songs.score(songId)
            hasStems = app.songs.hasStems(songId)
            stemsBytes = app.songs.stemsBytes(songId)
        }
    }

    fun saveEdits(next: Edits) {
        edits = next
        updating++
        scope.launch {
            withContext(editWriter) {
                app.songs.writeEdits(songId, next)
                app.songs.writeOutputs(songId)
            }
            updating--
        }
    }

    AppTheme(settings, seed = info.color) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.surface,
            topBar = {
                TopAppBar(
                    title = {},
                    navigationIcon = {
                        IconButton(onClick = onBack) { AppIcon(R.drawable.ic_back, stringResource(R.string.action_back), tint = MaterialTheme.colorScheme.onSurface) }
                    },
                    actions = {
                        IconButton(onClick = { menu = true }) {
                            AppIcon(R.drawable.ic_more, stringResource(R.string.more_options), tint = MaterialTheme.colorScheme.onSurface)
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_rename_song)) },
                                leadingIcon = { AppIcon(R.drawable.ic_edit, null) },
                                onClick = { menu = false; renaming = "song" },
                            )
                            if (hasStems) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.action_reanalyze)) },
                                    leadingIcon = { AppIcon(R.drawable.ic_refresh, null) },
                                    onClick = { menu = false; ProcessingService.start(context, songId, reanalyze = true); onBack() },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.action_delete_stems_size, Format.size(context, stemsBytes))) },
                                    leadingIcon = { AppIcon(R.drawable.ic_remove, null) },
                                    onClick = {
                                        menu = false
                                        scope.launch(Dispatchers.IO) { app.songs.deleteStems(songId); hasStems = false }
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_delete_song)) },
                                leadingIcon = { AppIcon(R.drawable.ic_delete, null) },
                                onClick = { menu = false; confirmDelete = true },
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                )
            },
        ) { padding ->
            Box(Modifier.fillMaxSize()) {
                // Draws sheet music for "Save PDF" without showing it (it must be on screen to render).
                exporter?.let { ex -> AndroidView(factory = { ex.webView }, modifier = Modifier.size(1.dp).alpha(0f)) }
                if (!LocalPureBlack.current) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(440.dp)
                            .background(
                                Brush.verticalGradient(
                                    listOf(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f), Color.Transparent),
                                ),
                            ),
                    )
                }
                val s = score
                val a = analysis
                LazyColumn(
                    contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = 32.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    item(key = "hero") { Hero(info.title, info.color, a, info.timings, info.durationSec) }
                    if (s == null || a == null) {
                        item(key = "loading") {
                            Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator()
                            }
                        }
                    } else {
                        item(key = "parts") {
                            GroupLabel(stringResource(R.string.parts))
                            val parts = s.parts
                            if (parts.isEmpty()) {
                                Text(
                                    stringResource(R.string.no_parts),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 32.dp),
                                )
                            }
                            Group(parts.size) { i, shape ->
                                val p = parts[i]
                                val hidden = edits.parts[p.id]?.hidden == true
                                PartRow(
                                    name = p.name,
                                    drums = p.kind == PartKind.DRUMS,
                                    count = p.noteCount,
                                    hidden = hidden,
                                    shape = shape,
                                    midiPlaying = audio.midiFile == "${p.id}.mid",
                                    onPlayMidi = { audio.playMidi("${p.id}.mid", p.name) },
                                    onOpen = { onOpenPart(p.id) },
                                    onRename = { renaming = p.id },
                                    onToggleHidden = {
                                        val e = edits.parts[p.id] ?: PartEdit()
                                        saveEdits(edits.copy(parts = edits.parts + (p.id to e.copy(hidden = !hidden))))
                                    },
                                )
                            }
                        }
                        item(key = "midi") { MidiCard(audio, stringResource(R.string.full_score)) }
                        item(key = "listen") { ListenCard(audio, hasStems) }
                        item(key = "download") {
                            DownloadCard(Downloads.displayPath(Downloads.folderFor(info.title)), hasStems, saving) { save(it) }
                        }
                        item(key = "sections") {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                GroupLabel(stringResource(R.string.sections), Modifier.weight(1f))
                                if (updating > 0) {
                                    Text(
                                        stringResource(R.string.updating),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(end = 32.dp, top = 16.dp),
                                    )
                                }
                            }
                            val sections = s.grid.sections
                            Group(sections.size) { i, shape ->
                                val sec = sections[i]
                                val end = sections.getOrNull(i + 1)?.startSec ?: a.durationSec
                                ListItem(
                                    leadingContent = { Mark(sec.mark) },
                                    headlineContent = {
                                        Text(sec.label.ifBlank { stringResource(R.string.section_n, sec.mark) }, maxLines = 1)
                                    },
                                    supportingContent = {
                                        Text(
                                            stringResource(
                                                R.string.section_line,
                                                Format.duration(sec.startSec), Format.duration(end),
                                                sec.beatsPerBar, sec.beatUnit, Math.round(sec.bpm).toInt(),
                                            ),
                                            style = MaterialTheme.typography.bodyMedium.tabular(),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                        )
                                    },
                                    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                                    modifier = Modifier
                                        .clip(shape)
                                        .semantics(mergeDescendants = true) { }
                                        .clickable { editing = sec.index },
                                )
                            }
                        }
                        item(key = "share") {
                            GroupLabel(stringResource(R.string.share_section))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(horizontal = 24.dp),
                            ) {
                                FilledTonalButton(onClick = {
                                    scope.launch { shareFiles(app, context, songId, listOf("score.musicxml" to context.getString(R.string.full_score)), Share.MUSICXML) }
                                }) { Text(stringResource(R.string.action_share_score)) }
                                FilledTonalButton(onClick = {
                                    val visible = s.parts.filter { edits.parts[it.id]?.hidden != true }
                                    scope.launch { shareFiles(app, context, songId, visible.map { "${it.id}.musicxml" to it.name }, Share.MUSICXML) }
                                }) { Text(stringResource(R.string.action_share_parts)) }
                                FilledTonalButton(onClick = {
                                    scope.launch { shareFiles(app, context, songId, listOf("score.mid" to context.getString(R.string.full_score)), Share.MIDI) }
                                }) { Text(stringResource(R.string.action_share_midi)) }
                            }
                        }
                    }
                }
            }
        }

        val sel = editing
        val sc = score
        val layout = if (sel != null) sc?.grid?.sections?.firstOrNull { it.index == sel } else null
        if (sel != null && sc != null && layout != null) {
            val end = sc.grid.sections.firstOrNull { it.index == sel + 1 }?.startSec ?: (analysis?.durationSec ?: 0.0)
            SectionSheet(
                layout = layout,
                endSec = end,
                edit = edits.sections[sel.toString()] ?: SectionEdit(),
                updating = updating > 0,
                onChange = { e ->
                    val map = if (e == SectionEdit()) edits.sections - sel.toString() else edits.sections + (sel.toString() to e)
                    saveEdits(edits.copy(sections = map))
                },
                onDismiss = { editing = null },
            )
        }

        renaming?.let { target ->
            val current = if (target == "song") info.title else score?.parts?.firstOrNull { it.id == target }?.name ?: ""
            RenameDialog(
                title = stringResource(if (target == "song") R.string.action_rename_song else R.string.action_rename_part),
                initial = current,
                onDismiss = { renaming = null },
                onConfirm = { name ->
                    renaming = null
                    if (target == "song") {
                        scope.launch(Dispatchers.IO) { app.songs.rename(songId, name) }
                    } else {
                        val e = edits.parts[target] ?: PartEdit()
                        saveEdits(edits.copy(parts = edits.parts + (target to e.copy(name = name))))
                    }
                },
            )
        }

        if (confirmDelete) {
            AlertDialog(
                onDismissRequest = { confirmDelete = false },
                title = { Text(stringResource(R.string.delete_song_title, info.title)) },
                text = { Text(stringResource(R.string.delete_song_text)) },
                confirmButton = {
                    TextButton(onClick = {
                        confirmDelete = false
                        scope.launch {
                            withContext(Dispatchers.IO) { app.songs.delete(songId) }
                            onBack()
                        }
                    }) { Text(stringResource(R.string.action_delete)) }
                },
                dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.action_keep)) } },
            )
        }
    }
}

/** Copies the files with readable names (off the main thread), then opens the share sheet. */
internal suspend fun shareFiles(app: WavToSheetApp, context: Context, songId: String, files: List<Pair<String, String>>, mime: String) {
    val copies: List<File> = withContext(Dispatchers.IO) {
        files.mapNotNull { (name, label) -> app.songs.shareCopy(songId, name, label) }
    }
    Share.files(context, copies, mime, context.getString(R.string.action_share))
}

@Composable
private fun Hero(title: String, color: Int, a: Analysis?, timings: Map<String, Double>, durationSec: Double) {
    val context = LocalContext.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 8.dp),
    ) {
        Monogram(title, color, 140.dp, hero = true)
        Spacer(Modifier.height(20.dp))
        Text(
            title,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            maxLines = 2,
        )
        val parts = ArrayList<String>()
        if (durationSec > 0) parts.add(Format.duration(durationSec))
        if (a != null && a.sections.isNotEmpty()) {
            val main = a.sections.maxBy { it.end - it.start }
            val tonic = Format.keyTonic(main.keyFifths, main.keyMinor)
            parts.add(context.getString(if (main.keyMinor) R.string.key_minor else R.string.key_major, tonic))
            parts.add(context.getString(R.string.bpm, Math.round(main.bpm).toInt()))
        }
        Text(
            parts.joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium.tabular(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
        val total = timings.values.sum()
        if (total > 0) {
            Text(
                stringResource(R.string.processed_in, Format.elapsed(total)),
                style = MaterialTheme.typography.labelMedium.tabular(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun Mark(mark: String) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Text(mark, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
    }
}

@Composable
private fun PartRow(
    name: String, drums: Boolean, count: Int, hidden: Boolean, shape: androidx.compose.ui.graphics.Shape,
    midiPlaying: Boolean, onPlayMidi: () -> Unit,
    onOpen: () -> Unit, onRename: () -> Unit, onToggleHidden: () -> Unit,
) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    val countText = context.resources.getQuantityString(if (drums) R.plurals.hits else R.plurals.notes, count, count)
    ListItem(
        leadingContent = { AppIcon(if (drums) R.drawable.ic_drum else R.drawable.ic_music_note, null) },
        headlineContent = { Text(name, maxLines = 1) },
        supportingContent = {
            Text(
                if (hidden) stringResource(R.string.part_hidden, countText) else countText,
                style = MaterialTheme.typography.bodyMedium.tabular(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onPlayMidi, enabled = !hidden) {
                    AppIcon(
                        if (midiPlaying) R.drawable.ic_stop else R.drawable.ic_play,
                        stringResource(if (midiPlaying) R.string.action_stop_midi else R.string.action_play_part_midi, name),
                    )
                }
                Box {
                    IconButton(onClick = { menu = true }) { AppIcon(R.drawable.ic_more, stringResource(R.string.part_options, name)) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_rename_part)) },
                            leadingIcon = { AppIcon(R.drawable.ic_edit, null) },
                            onClick = { menu = false; onRename() },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(if (hidden) R.string.action_show_part else R.string.action_hide_part)) },
                            leadingIcon = { AppIcon(R.drawable.ic_visibility_off, null) },
                            onClick = { menu = false; onToggleHidden() },
                        )
                    }
                }
            }
        },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier
            .clip(shape)
            .clickable(onClick = onOpen),
    )
}

@Composable
private fun RenameDialog(title: String, initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true) },
        confirmButton = {
            TextButton(onClick = { onConfirm(text.trim()) }, enabled = text.isNotBlank()) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
