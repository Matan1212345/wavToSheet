package io.github.matan1212345.wavtosheet

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import io.github.matan1212345.wavtosheet.core.model.SongInfo
import io.github.matan1212345.wavtosheet.crash.CrashReporter
import io.github.matan1212345.wavtosheet.process.ProcessingService
import io.github.matan1212345.wavtosheet.ui.components.Share
import io.github.matan1212345.wavtosheet.ui.home.HomeScreen
import io.github.matan1212345.wavtosheet.ui.settings.SettingsScreen
import io.github.matan1212345.wavtosheet.ui.sheet.SheetScreen
import io.github.matan1212345.wavtosheet.ui.song.SongScreen
import io.github.matan1212345.wavtosheet.ui.theme.AppTheme
import io.github.matan1212345.wavtosheet.ui.theme.isDark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {

    private val app get() = application as WavToSheetApp

    /** A song to open, from a notification. */
    private val openSong = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handleIntent(intent)
        val crash = CrashReporter.pending(this)

        setContent {
            val settings by app.settings.state.collectAsStateWithLifecycle()
            val dark = isDark(settings)
            LaunchedEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                    navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                )
            }
            AppTheme(settings) {
                val nav = rememberNavController()
                val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
                val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri != null) {
                        runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                        importSong(uri, copy = false)
                    }
                }
                fun askForNotifications() {
                    if (Build.VERSION.SDK_INT >= 33 &&
                        ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                    ) {
                        notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }

                val toOpen by openSong.collectAsStateWithLifecycle()
                LaunchedEffect(toOpen) {
                    val id = toOpen ?: return@LaunchedEffect
                    openSong.value = null
                    nav.popBackStack("home", inclusive = false)
                    nav.navigate("song/$id")
                }

                NavHost(navController = nav, startDestination = "home") {
                    composable("home") {
                        HomeScreen(
                            app = app,
                            onOpenSong = { nav.navigate("song/$it") },
                            onOpenSettings = { nav.navigate("settings") },
                            onImport = {
                                askForNotifications()
                                picker.launch(arrayOf("audio/*"))
                            },
                            onRetry = { song -> retry(song) },
                        )
                    }
                    composable("song/{id}") { entry ->
                        val id = entry.arguments?.getString("id") ?: return@composable
                        SongScreen(
                            app = app,
                            songId = id,
                            onBack = { nav.backToHome() },
                            onOpenPart = { part -> nav.navigate("sheet/$id/$part") },
                        )
                    }
                    composable("sheet/{id}/{part}") { entry ->
                        val id = entry.arguments?.getString("id") ?: return@composable
                        val part = entry.arguments?.getString("part") ?: return@composable
                        SheetScreen(app = app, songId = id, partId = part, onBack = { nav.popBackStack() })
                    }
                    composable("settings") {
                        SettingsScreen(app = app, onBack = { nav.backToHome() })
                    }
                }

                var report by remember { mutableStateOf(crash) }
                report?.let { text ->
                    AlertDialog(
                        onDismissRequest = { report = null; CrashReporter.clear(this) },
                        title = { Text(stringResource(R.string.crash_title)) },
                        text = { Text(stringResource(R.string.crash_text)) },
                        confirmButton = {
                            TextButton(onClick = {
                                report = null
                                CrashReporter.clear(this)
                                Share.openUrl(this, CrashReporter.issueUrl(text))
                            }) { Text(stringResource(R.string.action_report)) }
                        },
                        dismissButton = {
                            TextButton(onClick = {
                                getSystemService(ClipboardManager::class.java)
                                    .setPrimaryClip(ClipData.newPlainText("wavToSheet crash", text))
                                report = null
                                CrashReporter.clear(this)
                            }) { Text(stringResource(R.string.action_copy_details)) }
                        },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    /** A notification tap opens its song; "Open with" and "Share" import a recording. */
    private fun handleIntent(intent: Intent?) {
        intent ?: return
        intent.getStringExtra(EXTRA_OPEN_SONG)?.let { openSong.value = it; return }
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            else -> null
        }
        if (uri != null) importSong(uri, copy = true)
    }

    /**
     * Creates the song and starts processing. Files shared to the app are copied first: the
     * permission to read them ends when the sharing app's task does.
     */
    private fun importSong(uri: Uri, copy: Boolean) {
        lifecycleScope.launch {
            val id = withContext(Dispatchers.IO) {
                val info = app.songs.create(uri)
                if (copy) {
                    runCatching {
                        val dst = File(app.songs.files(info.id).dir, "source")
                        contentResolver.openInputStream(uri)!!.use { input -> dst.outputStream().use { input.copyTo(it) } }
                        app.songs.update(info.id) { it.copy(sourceUri = Uri.fromFile(dst).toString()) }
                    }
                }
                info.id
            }
            ProcessingService.start(this@MainActivity, id)
        }
    }

    private fun retry(song: SongInfo) {
        ProcessingService.start(this, song.id)
    }

    private fun NavHostController.backToHome() {
        if (!popBackStack("home", inclusive = false)) navigate("home")
    }

    companion object {
        const val EXTRA_OPEN_SONG = "open_song"
    }
}
