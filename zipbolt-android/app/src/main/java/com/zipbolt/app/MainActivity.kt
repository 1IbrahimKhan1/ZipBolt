package com.zipbolt.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.zipbolt.app.data.AppSettingsStore
import com.zipbolt.app.theme.ThemeEngine
import com.zipbolt.app.theme.ZipBoltTheme
import com.zipbolt.app.ui.BrowserScreen
import com.zipbolt.app.ui.SettingsScreen
import java.io.File

class MainActivity : ComponentActivity() {
    private var hasAllFilesAccessState by mutableStateOf(false)
    private var incomingArchivePathState by mutableStateOf<String?>(null)
    private var incomingArchiveNonce by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        hasAllFilesAccessState = checkAllFilesAccess()
        cleanupOldIncomingCache()
        val settingsStore = AppSettingsStore(this)
        incomingArchivePathState = resolveIncomingArchive(intent?.data)

        setContent {
            var settings by remember { mutableStateOf(settingsStore.load()) }
            var showSettings by remember { mutableStateOf(false) }
            val themePreset = ThemeEngine.byId(settings.themeId)

            ZipBoltTheme(
                preset = themePreset,
                useDynamicColor = settings.useDynamicColor,
                customAccentHex = settings.customAccentHex
            ) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    // Fluid slide + fade transition between browser and settings
                    AnimatedContent(
                        targetState = showSettings,
                        transitionSpec = {
                            if (targetState) {
                                (slideInHorizontally(tween(260)) { it / 4 } + fadeIn(tween(220))) togetherWith
                                    (slideOutHorizontally(tween(260)) { -it / 6 } + fadeOut(tween(180)))
                            } else {
                                (slideInHorizontally(tween(260)) { -it / 6 } + fadeIn(tween(220))) togetherWith
                                    (slideOutHorizontally(tween(260)) { it / 4 } + fadeOut(tween(180)))
                            }
                        },
                        label = "screen_transition"
                    ) { isSettings ->
                        if (isSettings) {
                            SettingsScreen(
                                settings = settings,
                                onSettingsChange = { updated ->
                                    settings = updated
                                    settingsStore.save(updated)
                                },
                                onBack = { showSettings = false }
                            )
                        } else {
                            BrowserScreen(
                                settings = settings,
                                themePreset = themePreset,
                                initialArchivePath = incomingArchivePathState,
                                incomingArchiveNonce = incomingArchiveNonce,
                                hasAllFilesAccess = hasAllFilesAccessState,
                                onRequestAllFilesAccess = { requestAllFilesAccess() },
                                onSettingsChange = { updated ->
                                    settings = updated
                                    settingsStore.save(updated)
                                },
                                onOpenSettings = { showSettings = true }
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val resolved = resolveIncomingArchive(intent.data)
        if (resolved != null) {
            incomingArchivePathState = resolved
            incomingArchiveNonce++
        }
    }

    override fun onResume() {
        super.onResume()
        hasAllFilesAccessState = checkAllFilesAccess()
    }

    private fun cleanupOldIncomingCache() {
        runCatching {
            val dir = File(cacheDir, "incoming")
            if (!dir.exists()) return
            val cutoff = System.currentTimeMillis() - 24L * 60 * 60 * 1000
            dir.listFiles()?.forEach { f ->
                if (f.lastModified() < cutoff) f.delete()
            }
        }
    }

    private fun resolveIncomingArchive(uri: Uri?): String? {
        if (uri == null) return null
        if (uri.scheme == "file") {
            return uri.path?.takeIf { File(it).exists() }
        }
        if (uri.scheme != "content") return null

        return runCatching {
            var displayName = "incoming_archive.zip"
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val raw = cursor.getString(idx).orEmpty()
                        val safe = raw.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                            .trimStart('.')
                            .take(120)
                        if (safe.isNotEmpty()) displayName = safe
                    }
                }
            }

            val incomingDir = File(cacheDir, "incoming").apply { mkdirs() }
            val outFile = File(incomingDir, displayName)
            contentResolver.openInputStream(uri)?.use { input ->
                outFile.outputStream().use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
            } ?: return@runCatching null
            outFile.absolutePath
        }.getOrNull()
    }

    private fun checkAllFilesAccess(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }
    }

    private fun requestAllFilesAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        }
    }
}
