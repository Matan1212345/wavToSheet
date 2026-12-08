package io.github.matan1212345.wavtosheet.ui.song

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.matan1212345.wavtosheet.R
import io.github.matan1212345.wavtosheet.core.SongFiles
import io.github.matan1212345.wavtosheet.core.separate.DemucsSeparator
import io.github.matan1212345.wavtosheet.play.MidiPlayer
import io.github.matan1212345.wavtosheet.play.StemMixer
import io.github.matan1212345.wavtosheet.ui.components.AppIcon
import io.github.matan1212345.wavtosheet.ui.components.Format
import io.github.matan1212345.wavtosheet.ui.components.Group
import io.github.matan1212345.wavtosheet.ui.components.GroupLabel
import io.github.matan1212345.wavtosheet.ui.theme.tabular
import kotlinx.coroutines.delay
import java.io.File

/** The song screen's audio: the instrument mixer and the MIDI player (only one plays at a time). */
@Stable
class SongAudio(private val context: Context, private val files: SongFiles) {
    private val main = Handler(Looper.getMainLooper())
    private var mixer: StemMixer? = null
    private val midi = MidiPlayer()

    var playing by mutableStateOf(false)
        private set
    var positionSec by mutableStateOf(0.0)
        private set
    var durationSec by mutableStateOf(files.mix.length() / 2.0 / StemMixer.SAMPLE_RATE)
        private set

    /** The tracks heard: [ORIGINAL] alone, or any set of stems. */
    var enabled by mutableStateOf(setOf(ORIGINAL))
        private set

    /** The MIDI file playing now (an output file name such as "score.mid"), or null. */
    var midiFile by mutableStateOf<String?>(null)
        private set
    var midiLabel by mutableStateOf("")
        private set

    private fun mixer(): StemMixer? {
        mixer?.let { return it }
        return try {
            val tracks = mapOf(ORIGINAL to files.mix) + DemucsSeparator.SOURCES.associateWith { files.stem(it) }
            StemMixer(tracks.filterValues { it.exists() }).also { m ->
                m.gains = enabled.associateWith { 1f }
                m.onEnd = { main.post { playing = false; positionSec = 0.0 } }
                durationSec = m.durationSec
                mixer = m
            }
        } catch (e: Exception) {
            Log.w("wavToSheet", "Mixer failed", e)
            Toast.makeText(context, R.string.listen_failed, Toast.LENGTH_SHORT).show()
            null
        }
    }

    fun togglePlay() {
        if (playing) pause() else play()
    }

    fun play() {
        stopMidi()
        val m = mixer() ?: return
        m.play()
        playing = m.isPlaying
    }

    fun pause() {
        mixer?.pause()
        playing = false
        refreshPosition()
    }

    fun seek(sec: Double) {
        val m = mixer() ?: return
        m.seekTo((sec * StemMixer.SAMPLE_RATE).toLong())
        refreshPosition()
    }

    fun refreshPosition() {
        mixer?.let { positionSec = it.positionFrames.toDouble() / StemMixer.SAMPLE_RATE }
    }

    private fun hear(next: Set<String>) {
        enabled = next
        mixer?.gains = next.associateWith { 1f }
    }

    /** Only this track, and start playing. */
    fun solo(name: String) {
        hear(setOf(name))
        if (!playing) play()
    }

    fun setOn(name: String, on: Boolean) {
        if (name == ORIGINAL) {
            hear(if (on) setOf(ORIGINAL) else emptySet())
        } else {
            val stems = enabled - ORIGINAL
            hear(if (on) stems + name else stems - name)
        }
    }

    fun original() = hear(setOf(ORIGINAL))

    fun allInstruments() = hear(DemucsSeparator.SOURCES.toSet())

    fun playMidi(fileName: String, label: String) {
        if (midiFile == fileName) {
            stopMidi()
            return
        }
        pause()
        try {
            midi.play(File(files.outDir, fileName)) { main.post { midiFile = null } }
            midiFile = fileName
            midiLabel = label
        } catch (e: Exception) {
            Log.w("wavToSheet", "MIDI failed", e)
            midiFile = null
            Toast.makeText(context, R.string.midi_failed, Toast.LENGTH_SHORT).show()
        }
    }

    fun stopMidi() {
        midi.stop()
        midiFile = null
    }

    fun pauseAll() {
        pause()
        stopMidi()
    }

    fun closeMixer() {
        pause()
        mixer?.close()
        mixer = null
    }

    fun release() {
        closeMixer()
        midi.close()
    }

    companion object {
        const val ORIGINAL = "mix"

        fun label(context: Context, name: String): String = context.getString(
            when (name) {
                ORIGINAL -> R.string.track_original
                "drums" -> R.string.stem_drums
                "bass" -> R.string.stem_bass
                "vocals" -> R.string.stem_vocals
                "guitar" -> R.string.stem_guitar
                "piano" -> R.string.stem_piano
                else -> R.string.stem_other
            },
        )
    }
}

/** Play/pause, a position slider, and every separated instrument with Solo and an on/off switch. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ListenCard(audio: SongAudio, hasStems: Boolean) {
    val context = LocalContext.current
    GroupLabel(stringResource(R.string.listen_section))
    if (!hasStems) {
        Text(
            stringResource(R.string.listen_no_stems),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 32.dp),
        )
        return
    }
    LaunchedEffect(audio.playing) {
        while (audio.playing) {
            audio.refreshPosition()
            delay(250)
        }
    }
    var drag by remember { mutableStateOf<Float?>(null) }
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilledIconButton(onClick = { audio.togglePlay() }, modifier = Modifier.size(56.dp)) {
                    AppIcon(
                        if (audio.playing) R.drawable.ic_pause else R.drawable.ic_play,
                        stringResource(if (audio.playing) R.string.action_pause else R.string.action_play),
                        tint = MaterialTheme.colorScheme.onPrimary,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    val dur = audio.durationSec.toFloat().coerceAtLeast(0.01f)
                    Slider(
                        value = (drag ?: audio.positionSec.toFloat()).coerceIn(0f, dur),
                        valueRange = 0f..dur,
                        onValueChange = { drag = it },
                        onValueChangeFinished = {
                            drag?.let { audio.seek(it.toDouble()) }
                            drag = null
                        },
                    )
                    Text(
                        Format.duration((drag ?: audio.positionSec.toFloat()).toDouble()) + " / " + Format.duration(audio.durationSec),
                        style = MaterialTheme.typography.labelMedium.tabular(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                stringResource(R.string.listen_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                TextButton(onClick = { audio.original() }) { Text(stringResource(R.string.action_original)) }
                TextButton(onClick = { audio.allInstruments() }) { Text(stringResource(R.string.action_all_instruments)) }
            }
        }
    }
    Spacer(Modifier.height(2.dp))
    val names = listOf(SongAudio.ORIGINAL) + DemucsSeparator.SOURCES
    Group(names.size) { i, shape ->
        val name = names[i]
        val on = name in audio.enabled
        ListItem(
            headlineContent = { Text(SongAudio.label(context, name), maxLines = 1) },
            supportingContent = {
                Text(
                    stringResource(if (on) R.string.stem_on else R.string.stem_off),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { audio.solo(name) }) { Text(stringResource(R.string.action_solo)) }
                    Spacer(Modifier.width(8.dp))
                    Switch(checked = on, onCheckedChange = { audio.setOn(name, it) })
                }
            },
            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            modifier = Modifier
                .clip(shape)
                .clickable { audio.setOn(name, !on) },
        )
    }
}

/** The full score as MIDI; each part has its own play button in the parts list. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MidiCard(audio: SongAudio, fullScoreLabel: String) {
    GroupLabel(stringResource(R.string.midi_section))
    Column(Modifier.padding(horizontal = 24.dp)) {
        val scorePlaying = audio.midiFile == "score.mid"
        FilledTonalButton(onClick = { audio.playMidi("score.mid", fullScoreLabel) }) {
            AppIcon(if (scorePlaying) R.drawable.ic_stop else R.drawable.ic_play, null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(if (scorePlaying) R.string.action_stop_midi else R.string.action_play_midi))
        }
        if (audio.midiFile != null) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                Text(
                    stringResource(R.string.midi_playing, audio.midiLabel),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { audio.stopMidi() }) { Text(stringResource(R.string.action_stop)) }
            }
        }
    }
}

enum class SaveKind { PDF, MIDI, AUDIO }

/** One-tap saving of PDFs, MIDI files or each instrument's audio into Downloads. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DownloadCard(folderPath: String, hasStems: Boolean, saving: String?, onSave: (SaveKind) -> Unit) {
    GroupLabel(stringResource(R.string.download_section))
    Column(Modifier.padding(horizontal = 24.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val tint = MaterialTheme.colorScheme.onSecondaryContainer
            FilledTonalButton(onClick = { onSave(SaveKind.PDF) }, enabled = saving == null) {
                AppIcon(R.drawable.ic_download, null, tint = tint)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.action_save_pdfs))
            }
            FilledTonalButton(onClick = { onSave(SaveKind.MIDI) }, enabled = saving == null) {
                AppIcon(R.drawable.ic_download, null, tint = tint)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.action_save_midi))
            }
            if (hasStems) {
                FilledTonalButton(onClick = { onSave(SaveKind.AUDIO) }, enabled = saving == null) {
                    AppIcon(R.drawable.ic_download, null, tint = tint)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.action_save_audio))
                }
            }
        }
        if (saving != null) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
                Text(saving, style = MaterialTheme.typography.bodyMedium)
            }
        }
        Text(
            stringResource(R.string.download_hint, folderPath),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}
