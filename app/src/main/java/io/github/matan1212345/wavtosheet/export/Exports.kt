package io.github.matan1212345.wavtosheet.export

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.pdf.PdfDocument
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader
import io.github.matan1212345.wavtosheet.play.StemMixer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Saves files into the phone's Downloads folder (Download/wavToSheet/<song>/), no permission needed. */
object Downloads {
    const val ROOT = "wavToSheet"

    fun folderFor(title: String): String = safeName(title).ifBlank { "Song" }

    fun safeName(s: String): String = s.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().take(100)

    /** Where [folder] shows up for the user, e.g. "Download/wavToSheet/Starless". */
    fun displayPath(folder: String) = "${Environment.DIRECTORY_DOWNLOADS}/$ROOT/$folder"

    fun save(context: Context, folder: String, fileName: String, mime: String, write: (OutputStream) -> Unit) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, displayPath(folder))
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Couldn't create $fileName in Downloads")
        try {
            (resolver.openOutputStream(uri) ?: throw IOException("Couldn't write $fileName")).use(write)
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    fun saveFile(context: Context, folder: String, fileName: String, mime: String, src: File) =
        save(context, folder, fileName, mime) { out -> src.inputStream().use { it.copyTo(out) } }
}

/** Sheet pages (PNG images of A4 pages) to a PDF document. */
object PdfPages {
    private const val A4_W = 595
    private const val A4_H = 842

    fun write(pngBase64: List<String>, out: OutputStream) {
        if (pngBase64.isEmpty()) throw IOException("No pages")
        val doc = PdfDocument()
        try {
            val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
            pngBase64.forEachIndexed { i, b64 ->
                val bytes = Base64.decode(b64, Base64.DEFAULT)
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw IOException("Page ${i + 1} couldn't be read")
                val page = doc.startPage(PdfDocument.PageInfo.Builder(A4_W, A4_H, i + 1).create())
                page.canvas.drawBitmap(bmp, null, Rect(0, 0, A4_W, A4_H), paint)
                doc.finishPage(page)
                bmp.recycle()
            }
            doc.writeTo(out)
        } finally {
            doc.close()
        }
    }
}

/** A stored 16-bit mono track (the app's .pcm files) as a WAV file. */
object Wav {
    fun write(pcm: File, out: OutputStream, sampleRate: Int = StemMixer.SAMPLE_RATE) {
        val dataBytes = pcm.length()
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt((36 + dataBytes).toInt()); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(1)
            putInt(sampleRate); putInt(sampleRate * 2); putShort(2); putShort(16)
            put("data".toByteArray()); putInt(dataBytes.toInt())
        }
        out.write(header.array())
        pcm.inputStream().use { it.copyTo(out, 1 shl 16) }
    }
}

/** Receives the page images that viewer.html's exportPages() sends. */
class PageCollector {
    private val pages = ArrayList<String>()
    @Volatile
    private var result: CompletableDeferred<List<String>>? = null

    fun begin(): CompletableDeferred<List<String>> {
        synchronized(pages) { pages.clear() }
        return CompletableDeferred<List<String>>().also { result = it }
    }

    fun fail(message: String) {
        result?.completeExceptionally(IOException(message))
    }

    @JavascriptInterface
    fun exportPage(index: Int, count: Int, png: String) {
        synchronized(pages) { pages.add(png) }
    }

    @JavascriptInterface
    fun exportDone(count: Int) {
        result?.complete(synchronized(pages) { pages.toList() })
    }

    @JavascriptInterface
    fun exportFailed(message: String) = fail(message)
}

/**
 * Draws sheet music without showing it: a small WebView loads the viewer page in export mode for one
 * MusicXML file at a time and hands back its pages. Must be used from the main thread, and the
 * [webView] must be attached to the screen (it can be 1 dp in size) while exporting.
 */
@SuppressLint("SetJavaScriptEnabled")
class SheetExporter(context: Context, outDir: File) {
    private val collector = PageCollector()
    private var loads = 0

    val webView: WebView = run {
        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
            .addPathHandler("/song/", WebViewAssetLoader.InternalStoragePathHandler(context, outDir))
            .build()
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                    loader.shouldInterceptRequest(request.url)

                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true
            }
            addJavascriptInterface(collector, "Exporter")
            addJavascriptInterface(object {
                @JavascriptInterface
                fun rendered(pages: Int) = Unit

                @JavascriptInterface
                fun failed(message: String) {
                    Log.w("wavToSheet", "Export failed: $message")
                    collector.fail(message)
                }
            }, "Android")
        }
    }

    /** The pages of one output file (e.g. "bass.musicxml") as PNG images. */
    suspend fun pages(fileName: String): List<String> {
        val done = collector.begin()
        loads++
        val q = "file=" + android.net.Uri.encode("/song/$fileName?x=$loads") + "&export=1"
        webView.loadUrl("https://appassets.androidplatform.net/assets/web/viewer.html?$q")
        return try {
            withTimeout(180_000) { done.await() }
        } catch (e: TimeoutCancellationException) {
            throw IOException("Drawing $fileName took too long")
        }
    }

    /** Renders [fileName] and saves it as a PDF in Downloads. */
    suspend fun savePdf(context: Context, fileName: String, folder: String, pdfName: String) {
        val pngs = pages(fileName)
        withContext(Dispatchers.IO) {
            Downloads.save(context, folder, pdfName, "application/pdf") { PdfPages.write(pngs, it) }
        }
    }

    fun destroy() = webView.destroy()
}
