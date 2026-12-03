package io.github.matan1212345.wavtosheet.ui.sheet

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.print.PrintAttributes
import android.print.PrintManager
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.webkit.WebViewAssetLoader
import io.github.matan1212345.wavtosheet.R
import io.github.matan1212345.wavtosheet.WavToSheetApp
import io.github.matan1212345.wavtosheet.ui.components.AppIcon
import io.github.matan1212345.wavtosheet.ui.components.Share
import io.github.matan1212345.wavtosheet.ui.song.shareFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "wavToSheet"
private const val HOST = "https://appassets.androidplatform.net"

private sealed interface ViewerState {
    data object Loading : ViewerState
    data class Ready(val pages: Int) : ViewerState
    data object Failed : ViewerState
}

/**
 * One part as sheet music: Verovio (WebAssembly, bundled in assets/web) draws the MusicXML in a
 * WebView; *Print or save as PDF* hands the same pages to the system print dialog (F-08, F-09).
 */
@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SheetScreen(app: WavToSheetApp, songId: String, partId: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val songs by app.songs.songs.collectAsStateWithLifecycle()
    val outputsVersion by app.songs.outputsVersion.collectAsStateWithLifecycle()
    val title = songs.firstOrNull { it.id == songId }?.title ?: ""
    var partName by remember { mutableStateOf("") }
    var state by remember { mutableStateOf<ViewerState>(ViewerState.Loading) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(songId, partId, outputsVersion) {
        partName = withContext(Dispatchers.IO) { app.songs.score(songId)?.parts?.firstOrNull { it.id == partId }?.name } ?: partId
    }
    val pageLabel = stringResource(R.string.page_label)

    val webView = remember {
        val main = Handler(Looper.getMainLooper())
        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
            .addPathHandler("/song/", WebViewAssetLoader.InternalStoragePathHandler(context, app.songs.files(songId).outDir))
            .build()
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                    loader.shouldInterceptRequest(request.url)

                // Only the bundled viewer page is ever shown here.
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true
            }
            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                    Log.i(TAG, "viewer: ${message.message()}")
                    return true
                }
            }
            addJavascriptInterface(object {
                @JavascriptInterface
                fun rendered(pages: Int) {
                    Log.i(TAG, "Sheet rendered: $pages pages")
                    main.post { state = ViewerState.Ready(pages) }
                }

                @JavascriptInterface
                fun failed(message: String) {
                    Log.w(TAG, "Sheet failed: $message")
                    main.post { state = ViewerState.Failed }
                }
            }, "Android")
        }
    }
    DisposableEffect(webView) {
        onDispose { webView.destroy() }
    }
    LaunchedEffect(partId, outputsVersion, reload) {
        state = ViewerState.Loading
        val q = "file=" + android.net.Uri.encode("/song/$partId.musicxml?v=$outputsVersion.$reload") +
            "&label=" + android.net.Uri.encode(pageLabel)
        webView.loadUrl("$HOST/assets/web/viewer.html?$q")
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(partName, maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = onBack) { AppIcon(R.drawable.ic_back, stringResource(R.string.action_back), tint = MaterialTheme.colorScheme.onSurface) }
                },
                actions = {
                    IconButton(
                        onClick = {
                            val job = "$title - $partName"
                            val pm = context.getSystemService(PrintManager::class.java)
                            pm.print(job, webView.createPrintDocumentAdapter(job),
                                PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.ISO_A4).build())
                        },
                        enabled = state is ViewerState.Ready,
                    ) { AppIcon(R.drawable.ic_print, stringResource(R.string.action_print), tint = MaterialTheme.colorScheme.onSurface) }
                    IconButton(onClick = {
                        scope.launch { shareFiles(app, context, songId, listOf("$partId.musicxml" to partName), Share.MUSICXML) }
                    }) { AppIcon(R.drawable.ic_share, stringResource(R.string.action_share_musicxml), tint = MaterialTheme.colorScheme.onSurface) }
                },
            )
        },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            AndroidView(factory = { webView }, modifier = Modifier.fillMaxSize())
            when (state) {
                ViewerState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                ViewerState.Failed -> Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp),
                ) {
                    Text(stringResource(R.string.sheet_failed), style = MaterialTheme.typography.bodyLarge)
                    Button(onClick = { reload++ }, modifier = Modifier.padding(top = 12.dp)) {
                        Text(stringResource(R.string.action_retry))
                    }
                }
                is ViewerState.Ready -> Unit
            }
        }
    }
}
