package io.github.matan1212345.wavtosheet.ui.components

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import io.github.matan1212345.wavtosheet.ui.theme.LocalPureBlack
import io.github.matan1212345.wavtosheet.ui.theme.SchemeGenerator
import java.io.File
import java.util.Locale

/** Every song's artwork: two letters on its color, in a squircle (28% corners; 22% on the hero). */
@Composable
fun Monogram(title: String, color: Int, size: Dp, hero: Boolean = false) {
    val seed = if (color != 0) color else SchemeGenerator.seedFor(title)
    val text = initials(title)
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(percent = if (hero) 22 else 28))
            .background(Color(seed))
            .clearAndSetSemantics { },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = Color(SchemeGenerator.onColor(seed)),
            fontSize = (size.value * if (text.length > 1) 0.36f else 0.46f).sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

fun initials(title: String): String {
    val letters = title.trim().filter { it.isLetterOrDigit() }
    if (letters.isEmpty()) return "♪"
    return letters.take(1).uppercase(Locale.getDefault()) + letters.drop(1).take(1).lowercase(Locale.getDefault())
}

/** Shape of a row in a grouped list: 24 dp outer corners, 4 dp inner corners. */
fun groupShape(index: Int, count: Int): Shape {
    val outer = 24.dp
    val inner = 4.dp
    return RoundedCornerShape(
        topStart = if (index == 0) outer else inner,
        topEnd = if (index == 0) outer else inner,
        bottomStart = if (index == count - 1) outer else inner,
        bottomEnd = if (index == count - 1) outer else inner,
    )
}

/** A group label (titleSmall in primary) above a grouped list. */
@Composable
fun GroupLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(start = 32.dp, end = 32.dp, top = 24.dp, bottom = 8.dp),
    )
}

/** Rows as one card: each row its own surface, 2 dp apart. */
@Composable
fun Group(count: Int, row: @Composable (index: Int, shape: Shape) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp)) {
        for (i in 0 until count) {
            row(i, groupShape(i, count))
            if (i < count - 1) Spacer(Modifier.height(2.dp))
        }
    }
}

@Composable
fun GroupRow(shape: Shape, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(shape = shape, color = MaterialTheme.colorScheme.surfaceContainer, modifier = modifier.fillMaxWidth()) {
        content()
    }
}

@Composable
fun AppIcon(@DrawableRes id: Int, contentDescription: String?, modifier: Modifier = Modifier, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Icon(painter = painterResource(id), contentDescription = contentDescription, modifier = modifier, tint = tint)
}

/** primary at 16% fading out over the top ~320 dp of a main screen (off in pure black). */
@Composable
fun TopWash(color: Color = MaterialTheme.colorScheme.primary, height: Dp = 320.dp) {
    if (LocalPureBlack.current) return
    Box(
        Modifier
            .fillMaxWidth()
            .height(height)
            .background(Brush.verticalGradient(listOf(color.copy(alpha = 0.16f), Color.Transparent))),
    )
}

@Composable
fun OneLine(text: String, style: androidx.compose.ui.text.TextStyle, color: Color, modifier: Modifier = Modifier) {
    Text(text = text, style = style, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = modifier)
}

object Format {
    /** 12:31, or 1:02:03. */
    fun duration(sec: Double): String {
        val s = sec.toLong().coerceAtLeast(0)
        return if (s >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
        else String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60)
    }

    fun size(context: Context, bytes: Long): String = Formatter.formatShortFileSize(context, bytes)

    /** 4 min 12 s, 25 s, 1.2 s. */
    fun elapsed(sec: Double): String = when {
        sec < 10 -> String.format(Locale.getDefault(), "%.1f s", sec)
        sec < 60 -> String.format(Locale.getDefault(), "%d s", sec.toLong())
        sec < 3600 -> String.format(Locale.getDefault(), "%d min %d s", sec.toLong() / 60, sec.toLong() % 60)
        else -> String.format(Locale.getDefault(), "%d h %d min", sec.toLong() / 3600, sec.toLong() / 60 % 60)
    }

    private val MAJOR = arrayOf("C♭", "G♭", "D♭", "A♭", "E♭", "B♭", "F", "C", "G", "D", "A", "E", "B", "F♯", "C♯")
    private val MINOR = arrayOf("A♭", "E♭", "B♭", "F", "C", "G", "D", "A", "E", "B", "F♯", "C♯", "G♯", "D♯", "A♯")

    /** The tonic of a key signature: "B♭" major or "G" minor. */
    fun keyTonic(fifths: Int, minor: Boolean): String {
        val i = (fifths + 7).coerceIn(0, 14)
        return if (minor) MINOR[i] else MAJOR[i]
    }
}

object Share {
    const val MUSICXML = "application/vnd.recordare.musicxml+xml"
    const val MIDI = "audio/midi"

    fun files(context: Context, files: List<File>, mime: String, chooserTitle: String) {
        if (files.isEmpty()) return
        val uris = files.map { FileProvider.getUriForFile(context, context.packageName + ".files", it) }
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList<Uri>(uris))
        }
        intent.type = mime
        val clip = ClipData.newRawUri(null, uris[0])
        for (u in uris.drop(1)) clip.addItem(ClipData.Item(u))
        intent.clipData = clip
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(intent, chooserTitle))
    }

    fun openUrl(context: Context, url: Uri) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}
