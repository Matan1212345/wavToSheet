package io.github.matan1212345.wavtosheet.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import io.github.matan1212345.wavtosheet.core.SongFiles
import io.github.matan1212345.wavtosheet.core.model.Analysis
import io.github.matan1212345.wavtosheet.core.model.Edits
import io.github.matan1212345.wavtosheet.core.model.JsonFormat
import io.github.matan1212345.wavtosheet.core.model.SongInfo
import io.github.matan1212345.wavtosheet.core.notate.Notation
import io.github.matan1212345.wavtosheet.core.notate.Score
import io.github.matan1212345.wavtosheet.ui.theme.SchemeGenerator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

object SongStatus {
    const val QUEUED = "queued"
    const val PROCESSING = "processing"
    const val READY = "ready"
    const val FAILED = "failed"
    const val CANCELLED = "cancelled"
}

/**
 * Songs on the device: one folder each under files/songs (SPEC-04). All methods do file I/O and
 * must be called off the main thread, except the flows.
 */
class SongRepository(private val context: Context, scope: CoroutineScope) {
    private val root = File(context.filesDir, "songs")
    private val _songs = MutableStateFlow<List<SongInfo>>(emptyList())
    val songs: StateFlow<List<SongInfo>> = _songs.asStateFlow()
    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    /** Bumped whenever a song's notation files are rewritten, so open screens reload them. */
    private val _outputsVersion = MutableStateFlow(0)
    val outputsVersion: StateFlow<Int> = _outputsVersion.asStateFlow()

    init {
        scope.launch(Dispatchers.IO) {
            // Processing runs in this process, so after a restart nothing is still running.
            for (s in readAll()) {
                if (s.status == SongStatus.PROCESSING || s.status == SongStatus.QUEUED) {
                    writeInfo(s.copy(status = SongStatus.FAILED, error = ERROR_INTERRUPTED))
                }
            }
            refresh()
            _loaded.value = true
        }
    }

    fun files(id: String) = SongFiles(File(root, id))

    fun info(id: String): SongInfo? = _songs.value.firstOrNull { it.id == id }

    fun refresh() {
        _songs.value = readAll()
    }

    private fun readAll(): List<SongInfo> =
        (root.listFiles() ?: emptyArray()).filter { it.isDirectory }
            .mapNotNull { readInfo(SongFiles(it)) }
            .sortedByDescending { it.createdAt }

    private fun readInfo(f: SongFiles): SongInfo? =
        if (f.info.exists()) runCatching { JsonFormat.decodeFromString(SongInfo.serializer(), f.info.readText()) }.getOrNull()
        else null

    private fun writeInfo(s: SongInfo) {
        val f = files(s.id)
        f.dir.mkdirs()
        val tmp = File(f.dir, "song.json.tmp")
        tmp.writeText(JsonFormat.encodeToString(SongInfo.serializer(), s))
        if (!tmp.renameTo(f.info)) {
            f.info.delete()
            tmp.renameTo(f.info)
        }
    }

    @Synchronized
    fun update(id: String, transform: (SongInfo) -> SongInfo): SongInfo? {
        val current = readInfo(files(id)) ?: return null
        val next = transform(current)
        writeInfo(next)
        _songs.value = _songs.value.map { if (it.id == id) next else it }
        return next
    }

    /** A new song from a picked or shared file, queued for processing. */
    @Synchronized
    fun create(uri: Uri): SongInfo {
        val name = displayName(uri) ?: "Recording"
        val title = name.substringBeforeLast('.').replace('_', ' ').trim().ifEmpty { name }
        var id = "s" + System.currentTimeMillis().toString(36)
        while (File(root, id).exists()) id += "x"
        val info = SongInfo(
            id = id, title = title, sourceName = name, createdAt = System.currentTimeMillis(),
            status = SongStatus.QUEUED, sourceUri = uri.toString(), color = SchemeGenerator.seedFor(title),
        )
        writeInfo(info)
        _songs.value = listOf(info) + _songs.value
        return info
    }

    fun rename(id: String, title: String) {
        update(id) { it.copy(title = title) }
        runCatching { writeOutputs(id) }
    }

    fun delete(id: String) {
        files(id).dir.deleteRecursively()
        _songs.value = _songs.value.filterNot { it.id == id }
    }

    fun deleteStems(id: String) {
        val f = files(id)
        f.stemsDir.deleteRecursively()
        f.mix.delete()
        _songs.value = _songs.value.toList()
    }

    fun hasStems(id: String): Boolean = files(id).hasStems()

    fun stemsBytes(id: String): Long {
        val f = files(id)
        return sizeOf(f.stemsDir) + (if (f.mix.exists()) f.mix.length() else 0L)
    }

    fun songBytes(id: String): Long = sizeOf(files(id).dir)

    fun totalBytes(): Long = sizeOf(root)

    fun allStemsBytes(): Long = _songs.value.sumOf { stemsBytes(it.id) }

    fun deleteAllStems() {
        for (s in _songs.value) deleteStems(s.id)
    }

    fun readAnalysis(id: String): Analysis? = files(id).readAnalysis()

    fun readEdits(id: String): Edits = files(id).readEdits()

    fun writeEdits(id: String, edits: Edits) = files(id).writeEdits(edits)

    /** The score as notated now, hidden parts included (for the song screen's lists). */
    fun score(id: String): Score? {
        val info = info(id) ?: readInfo(files(id)) ?: return null
        val analysis = readAnalysis(id) ?: return null
        return Notation.score(info.title, analysis, readEdits(id), includeHidden = true)
    }

    /** Writes MusicXML and MIDI for every part and the full score (SPEC-04 out/). */
    fun writeOutputs(id: String): Score? {
        val info = readInfo(files(id)) ?: return null
        val analysis = readAnalysis(id) ?: return null
        val f = files(id)
        val score = Notation.score(info.title, analysis, readEdits(id))
        val out = f.outDir
        val tmp = File(f.dir, "out.tmp")
        tmp.deleteRecursively()
        tmp.mkdirs()
        for (p in score.parts) {
            File(tmp, "${p.id}.musicxml").writeText(Notation.musicXml(score, listOf(p.id)))
            File(tmp, "${p.id}.mid").writeBytes(Notation.midi(score, listOf(p.id)))
        }
        File(tmp, "score.musicxml").writeText(Notation.musicXml(score))
        File(tmp, "score.mid").writeBytes(Notation.midi(score))
        out.deleteRecursively()
        if (!tmp.renameTo(out)) {
            tmp.copyRecursively(out, overwrite = true)
            tmp.deleteRecursively()
        }
        _outputsVersion.value = _outputsVersion.value + 1
        return score
    }

    /**
     * A copy of an output file with a readable name ("Starless - Bass.musicxml") for sharing,
     * in a folder the FileProvider serves.
     */
    fun shareCopy(id: String, fileName: String, label: String): File? {
        val f = files(id)
        val src = File(f.outDir, fileName)
        if (!src.exists()) return null
        val title = info(id)?.title ?: "Song"
        val ext = fileName.substringAfterLast('.')
        val safe = "$title - $label".replace(Regex("[\\\\/:*?\"<>|]"), "_").take(120)
        val dir = File(f.dir, "share")
        dir.mkdirs()
        val dst = File(dir, "$safe.$ext")
        src.copyTo(dst, overwrite = true)
        return dst
    }

    private fun displayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')

    private fun sizeOf(f: File): Long =
        if (!f.exists()) 0L else if (f.isFile) f.length() else f.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    companion object {
        /** Stored as the error of songs whose processing stopped when the app was closed. */
        const val ERROR_INTERRUPTED = "interrupted"
    }
}
