package com.zipbolt.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.zipbolt.app.data.AppSettingsStore
import com.zipbolt.app.theme.ZipBoltTheme
import com.zipbolt.app.theme.ThemeEngine
import com.zipbolt.app.ui.BrowserScreen
import com.zipbolt.app.ui.SettingsScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val settingsStore = AppSettingsStore(this)
        val initialArchivePath = intent?.data?.path

        setContent {
            var settings by remember { mutableStateOf(settingsStore.load()) }
            var showSettings by remember { mutableStateOf(false) }
            val themePreset = ThemeEngine.byId(settings.themeId)

            ZipBoltTheme(
                preset = themePreset,
                customAccentHex = settings.customAccentHex
            ) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    if (showSettings) {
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
                            initialArchivePath = initialArchivePath,
                            hasAllFilesAccess = checkAllFilesAccess(),
                            onRequestAllFilesAccess = { requestAllFilesAccess() },
                            onOpenSettings = { showSettings = true }
                        )
                    }
                }
            }
        }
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
