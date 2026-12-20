package com.zipbolt.app.ui

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.zipbolt.app.ZipBoltBridge
import com.zipbolt.app.data.AppSettingsState
import com.zipbolt.app.data.RowDensity
import com.zipbolt.app.data.SUPPORTED_FORMATS
import com.zipbolt.app.theme.ThemeEngine

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: AppSettingsState,
    onSettingsChange: (AppSettingsState) -> Unit,
    onBack: () -> Unit
) {
    BackHandler { onBack() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Customization & Security", fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("Security Shield (Offline Zero-Trust)", style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("Pre-extract malware & bomb scan", modifier = Modifier.weight(1f))
                Switch(
                    checked = settings.preExtractScan,
                    onCheckedChange = { onSettingsChange(settings.copy(preExtractScan = it)) }
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("Block symlinks, FIFOs & device nodes", modifier = Modifier.weight(1f))
                Switch(
                    checked = settings.blockSymlinks,
                    onCheckedChange = { onSettingsChange(settings.copy(blockSymlinks = it)) }
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("Verify CRC32 integrity on extract", modifier = Modifier.weight(1f))
                Switch(
                    checked = settings.verifyCrcOnExtract,
                    onCheckedChange = { onSettingsChange(settings.copy(verifyCrcOnExtract = it)) }
                )
            }
            Text("Max extracted size limit: ${settings.maxExtractGb} GB")
            Slider(
                value = settings.maxExtractGb.toFloat(),
                onValueChange = { onSettingsChange(settings.copy(maxExtractGb = it.toInt())) },
                valueRange = 1f..64f
            )
            Text("Zip-bomb ratio limit: ${settings.maxCompressionRatio}:1")
            Slider(
                value = settings.maxCompressionRatio.toFloat(),
                onValueChange = { onSettingsChange(settings.copy(maxCompressionRatio = it.toInt())) },
                valueRange = 20f..500f
            )

            HorizontalDivider()

            Text("Theme", style = MaterialTheme.typography.titleMedium)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("Follow phone color theme (Material You)", modifier = Modifier.weight(1f))
                    Switch(
                        checked = settings.useDynamicColor,
                        onCheckedChange = { onSettingsChange(settings.copy(useDynamicColor = it)) }
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ThemeEngine.presets.forEach { preset ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(
                            selected = settings.themeId == preset.id,
                            onClick = { onSettingsChange(settings.copy(themeId = preset.id)) }
                        )
                        Text(preset.name)
                    }
                }
            }

            if (!settings.useDynamicColor) {
                OutlinedTextField(
                    value = settings.customAccentHex,
                    onValueChange = { onSettingsChange(settings.copy(customAccentHex = it)) },
                    label = { Text("Custom accent hex (e.g. #FF5722)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            HorizontalDivider()

            Text("List Density", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RowDensity.entries.forEach { d ->
                    FilterChip(
                        selected = settings.density == d,
                        onClick = { onSettingsChange(settings.copy(density = d)) },
                        label = { Text(d.label) }
                    )
                }
            }

            Text("Font Scale: ${"%.2f".format(settings.fontScale)}x")
            Slider(
                value = settings.fontScale,
                onValueChange = { onSettingsChange(settings.copy(fontScale = it)) },
                valueRange = 0.85f..1.4f
            )

            HorizontalDivider()

            Text("Browser & Archiving", style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("Show hidden files (.*)", modifier = Modifier.weight(1f))
                Switch(
                    checked = settings.showHidden,
                    onCheckedChange = { onSettingsChange(settings.copy(showHidden = it)) }
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("Keep folders on top", modifier = Modifier.weight(1f))
                Switch(
                    checked = settings.foldersFirst,
                    onCheckedChange = { onSettingsChange(settings.copy(foldersFirst = it)) }
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("Extract to subfolder by default", modifier = Modifier.weight(1f))
                Switch(
                    checked = settings.extractToSubfolder,
                    onCheckedChange = { onSettingsChange(settings.copy(extractToSubfolder = it)) }
                )
            }

            Text("Conflict Policy", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("overwrite" to "Overwrite", "skip" to "Skip", "rename" to "Rename").forEach { (id, label) ->
                    FilterChip(
                        selected = settings.conflictPolicy == id,
                        onClick = { onSettingsChange(settings.copy(conflictPolicy = id)) },
                        label = { Text(label) }
                    )
                }
            }

            Text("Default Compression Format", style = MaterialTheme.typography.titleSmall)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SUPPORTED_FORMATS.forEach { fmt ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(
                            selected = settings.defaultFormatId == fmt.id,
                            onClick = {
                                onSettingsChange(
                                    settings.copy(
                                        defaultFormatId = fmt.id,
                                        defaultLevel = settings.defaultLevel.coerceIn(0, fmt.maxLevel)
                                    )
                                )
                            }
                        )
                        Text(fmt.label)
                    }
                }
            }

            HorizontalDivider()
            val versionText = runCatching { ZipBoltBridge.engineVersion() }.getOrElse { "zipbolt-core (not loaded)" }
            Text(
                text = "Engine: $versionText • INTERNET permission: NONE",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}
