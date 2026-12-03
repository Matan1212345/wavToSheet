package io.github.matan1212345.wavtosheet.ui.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.matan1212345.wavtosheet.R
import io.github.matan1212345.wavtosheet.WavToSheetApp
import io.github.matan1212345.wavtosheet.core.model.SongInfo
import io.github.matan1212345.wavtosheet.data.SongStatus
import io.github.matan1212345.wavtosheet.process.Job
import io.github.matan1212345.wavtosheet.process.ProcessingService
import io.github.matan1212345.wavtosheet.process.ProcessingState
import io.github.matan1212345.wavtosheet.ui.components.AppIcon
import io.github.matan1212345.wavtosheet.ui.components.Format
import io.github.matan1212345.wavtosheet.ui.components.Monogram
import io.github.matan1212345.wavtosheet.ui.components.TopWash
import io.github.matan1212345.wavtosheet.ui.theme.tabular
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    app: WavToSheetApp,
    onOpenSong: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onImport: () -> Unit,
    onRetry: (SongInfo) -> Unit,
) {
    val songs by app.songs.songs.collectAsStateWithLifecycle()
    val loaded by app.songs.loaded.collectAsStateWithLifecycle()
    val job by ProcessingState.job.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var hiddenId by rememberSaveable { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf<SongInfo?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val deletedText = stringResource(R.string.song_deleted)
    val undoText = stringResource(R.string.action_undo)

    fun deleteWithUndo(song: SongInfo) {
        hiddenId = song.id
        scope.launch {
            val result = snackbar.showSnackbar(deletedText, undoText, duration = SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) {
                hiddenId = null
            } else {
                withContext(Dispatchers.IO) { app.songs.delete(song.id) }
                hiddenId = null
            }
        }
    }

    val visible = songs.filter { it.id != hiddenId }
        .filter { query.isBlank() || it.title.contains(query.trim(), ignoreCase = true) }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                text = { Text(stringResource(R.string.action_import)) },
                icon = { AppIcon(R.drawable.ic_add, null, tint = MaterialTheme.colorScheme.onPrimaryContainer) },
                onClick = onImport,
            )
        },
        containerColor = MaterialTheme.colorScheme.surface,
    ) { padding ->
        Box(Modifier.fillMaxSize()) {
            TopWash()
            LazyColumn(
                contentPadding = PaddingValues(bottom = padding.calculateBottomPadding() + 96.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                item(key = "top") {
                    SearchRow(query, { query = it }, onOpenSettings)
                }
                job?.let { j ->
                    item(key = "job") {
                        val song = songs.firstOrNull { it.id == j.songId }
                        ProcessingCard(j, song) { ProcessingService.cancel(context, j.songId) }
                    }
                }
                if (loaded && songs.isEmpty()) {
                    item(key = "empty") { EmptyCard(onImport) }
                } else if (songs.isNotEmpty()) {
                    item(key = "title") {
                        Text(
                            text = stringResource(R.string.songs),
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp),
                        )
                    }
                    if (visible.isEmpty() && query.isNotBlank()) {
                        item(key = "nomatch") {
                            Text(
                                text = stringResource(R.string.no_match, query.trim()),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                    items(visible, key = { it.id }) { song ->
                        SongRow(
                            song = song,
                            job = job?.takeIf { it.songId == song.id },
                            onClick = {
                                when (song.status) {
                                    SongStatus.READY -> onOpenSong(song.id)
                                    SongStatus.FAILED, SongStatus.CANCELLED -> failed = song
                                    else -> Unit
                                }
                            },
                            onDelete = { deleteWithUndo(song) },
                            onDeleteStems = { scope.launch(Dispatchers.IO) { app.songs.deleteStems(song.id) } },
                            stemsBytes = { app.songs.stemsBytes(song.id) },
                        )
                    }
                }
            }
        }
    }

    failed?.let { song ->
        AlertDialog(
            onDismissRequest = { failed = null },
            title = { Text(if (song.status == SongStatus.CANCELLED) stringResource(R.string.cancelled_title) else stringResource(R.string.failed_dialog_title)) },
            text = { Text(errorText(song)) },
            confirmButton = {
                TextButton(onClick = { failed = null; onRetry(song) }) { Text(stringResource(R.string.action_try_again)) }
            },
            dismissButton = {
                TextButton(onClick = { failed = null; deleteWithUndo(song) }) { Text(stringResource(R.string.action_delete_song)) }
            },
        )
    }
}

@Composable
fun errorText(song: SongInfo): String = when {
    song.status == SongStatus.CANCELLED -> stringResource(R.string.error_cancelled)
    else -> when (song.error) {
        "memory" -> stringResource(R.string.error_memory)
        "unreadable" -> stringResource(R.string.error_unreadable)
        "missing" -> stringResource(R.string.error_missing)
        "space" -> stringResource(R.string.error_space)
        "model" -> stringResource(R.string.error_model)
        "interrupted" -> stringResource(R.string.error_interrupted)
        else -> stringResource(R.string.error_other)
    }
}

@Composable
private fun SearchRow(query: String, onQuery: (String) -> Unit, onOpenSettings: () -> Unit) {
    val hint = stringResource(R.string.search_hint)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .statusBarsPadding()
            .padding(start = 16.dp, end = 8.dp, top = 8.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier
                .weight(1f)
                .height(56.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 16.dp)) {
                AppIcon(R.drawable.ic_search, null)
                Spacer(Modifier.width(12.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text(
                            hint,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = onQuery,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { contentDescription = hint },
                    )
                }
                if (query.isNotEmpty()) {
                    IconButton(onClick = { onQuery("") }) {
                        AppIcon(R.drawable.ic_close, stringResource(R.string.action_clear_search))
                    }
                }
            }
        }
        IconButton(onClick = onOpenSettings, modifier = Modifier.padding(start = 4.dp)) {
            AppIcon(R.drawable.ic_settings, stringResource(R.string.settings))
        }
    }
}

@Composable
private fun ProcessingCard(job: Job, song: SongInfo?, onCancel: () -> Unit) {
    val context = LocalContext.current
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 16.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Monogram(job.title, song?.color ?: 0, 48.dp)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(job.title, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    Text(
                        ProcessingService.statusLine(context, job),
                        style = MaterialTheme.typography.bodyMedium.tabular(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            LinearProgressIndicator(progress = { job.overall.toFloat() }, modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                if (job.queued > 0) {
                    Text(
                        context.resources.getQuantityString(R.plurals.songs_waiting, job.queued, job.queued),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
            }
        }
    }
}

@Composable
private fun EmptyCard(onImport: () -> Unit) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.empty_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.empty_text), style = MaterialTheme.typography.bodyMedium)
            FilledTonalButton(onClick = onImport) { Text(stringResource(R.string.action_import)) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SongRow(
    song: SongInfo,
    job: Job?,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    onDeleteStems: () -> Unit,
    stemsBytes: () -> Long,
) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var stems by remember { mutableStateOf(0L) }
    LaunchedEffect(menu) { if (menu) stems = withContext(Dispatchers.IO) { stemsBytes() } }
    val status = when (song.status) {
        SongStatus.READY -> stringResource(R.string.status_ready)
        SongStatus.PROCESSING -> job?.let { ProcessingService.statusLine(context, it) } ?: stringResource(R.string.status_processing)
        SongStatus.QUEUED -> stringResource(R.string.status_waiting)
        SongStatus.CANCELLED -> stringResource(R.string.status_cancelled)
        else -> stringResource(R.string.status_failed)
    }
    val meta = if (song.durationSec > 0) Format.duration(song.durationSec) + " · " + status else status
    Box {
        ListItem(
            headlineContent = { Text(song.title, maxLines = 1) },
            supportingContent = {
                Text(
                    meta,
                    style = MaterialTheme.typography.bodyMedium.tabular(),
                    color = if (song.status == SongStatus.FAILED) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            },
            leadingContent = { Monogram(song.title, song.color, 48.dp) },
            colors = ListItemDefaults.colors(
                containerColor = if (job != null) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent,
            ),
            modifier = Modifier
                .padding(horizontal = 8.dp)
                .semantics(mergeDescendants = true) { }
                .combinedClickable(onClick = onClick, onLongClick = { menu = true }),
        )
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_delete_song)) },
                leadingIcon = { AppIcon(R.drawable.ic_delete, null) },
                onClick = { menu = false; onDelete() },
                enabled = song.status != SongStatus.PROCESSING && song.status != SongStatus.QUEUED,
            )
            if (stems > 0) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.action_delete_stems_size, Format.size(context, stems))) },
                    leadingIcon = { AppIcon(R.drawable.ic_remove, null) },
                    onClick = { menu = false; onDeleteStems() },
                    enabled = song.status == SongStatus.READY,
                )
            }
        }
    }
}
