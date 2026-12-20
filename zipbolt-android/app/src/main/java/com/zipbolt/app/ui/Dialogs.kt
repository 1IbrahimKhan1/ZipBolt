package com.zipbolt.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zipbolt.app.SecurityReportModel
import com.zipbolt.app.data.AppSettingsState
import com.zipbolt.app.data.SUPPORTED_FORMATS

private val KNOWN_ARCHIVE_SUFFIXES = listOf(
    ".tar.gz", ".tar.bz2", ".tar.xz", ".tar.zst",
    ".tgz", ".tbz2", ".txz", ".tzst",
    ".zip", ".7z", ".tar"
)

private fun stripKnownArchiveExtension(name: String): String {
    val lower = name.lowercase()
    for (suffix in KNOWN_ARCHIVE_SUFFIXES) {
        if (lower.endsWith(suffix) && name.length > suffix.length) {
            return name.dropLast(suffix.length)
        }
    }
    return name.substringBeforeLast('.', name)
}

@Composable
fun ExtractDialog(
    archiveName: String,
    defaultDestDir: String,
    onDismiss: () -> Unit,
    onConfirm: (destDir: String, password: String) -> Unit
) {
    var destDir by remember { mutableStateOf(defaultDestDir) }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Extract $archiveName") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = destDir,
                    onValueChange = { destDir = it },
                    label = { Text("Destination folder") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password (optional)") },
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                imageVector = if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (showPassword) "Hide password" else "Show password"
                            )
                        }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(destDir.trim(), password) }) { Text("Scan & Extract") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun SecurityScanDialog(
    archiveName: String,
    report: SecurityReportModel,
    onCancel: () -> Unit,
    onProceed: () -> Unit
) {
    val badgeColor = when (report.overallRisk) {
        "Critical" -> Color(0xFFEF4444)
        "High" -> Color(0xFFF97316)
        "Medium" -> Color(0xFFF59E0B)
        else -> Color(0xFF10B981)
    }

    AlertDialog(
        onDismissRequest = onCancel,
        title = {
            Column {
                Text("Security Shield — $archiveName", fontWeight = FontWeight.Bold)
                Text(
                    text = "Risk Level: ${report.overallRisk.uppercase()} (${"%.1f".format(report.overallRatio)}:1 ratio)",
                    color = badgeColor,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "Entries: ${report.totalEntries} | Encrypted: ${report.encryptedCount}",
                    fontSize = 13.sp
                )
                if (report.findings.isEmpty()) {
                    Text(
                        "No suspicious executables, double extensions, zip-slip paths, or bomb ratios detected.",
                        color = Color(0xFF10B981)
                    )
                } else {
                    report.findings.take(12).forEach { f ->
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(8.dp)) {
                                Text("[${f.severity}] ${f.entryPath}", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                Text(f.reason, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    if (report.findings.size > 12) {
                        Text("...and ${report.findings.size - 12} more flagged entries.", fontSize = 12.sp)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onProceed,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (report.safeToExtract) MaterialTheme.colorScheme.primary else Color(0xFFEF4444)
                )
            ) {
                Text(if (report.safeToExtract) "Extract Anyway" else "Risky — Proceed")
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text("Block & Cancel") }
        }
    )
}

@Composable
fun SplitFileDialog(
    fileName: String,
    onDismiss: () -> Unit,
    onConfirm: (partSizeMb: Int) -> Unit
) {
    var partMb by remember { mutableFloatStateOf(100f) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Split $fileName") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Part size: ${partMb.toInt()} MB")
                Slider(
                    value = partMb,
                    onValueChange = { partMb = it },
                    valueRange = 10f..2048f
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(25, 100, 500, 1024).forEach { preset ->
                        FilterChip(
                            selected = partMb.toInt() == preset,
                            onClick = { partMb = preset.toFloat() },
                            label = { Text("${preset}M") }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(partMb.toInt()) }) { Text("Split") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CompressDialog(
    defaultName: String,
    settings: AppSettingsState,
    onDismiss: () -> Unit,
    onConfirm: (filename: String, formatId: String, level: Int, password: String) -> Unit
) {
    var selectedFormat by remember {
        mutableStateOf(
            SUPPORTED_FORMATS.firstOrNull { it.id == settings.defaultFormatId } ?: SUPPORTED_FORMATS.first()
        )
    }
    var filename by remember { mutableStateOf("$defaultName.${selectedFormat.extension}") }
    var level by remember { mutableFloatStateOf(settings.defaultLevel.coerceIn(0, selectedFormat.maxLevel).toFloat()) }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create Archive") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = filename,
                    onValueChange = { filename = it },
                    label = { Text("Archive name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                ExposedDropdownMenuBox(
                    expanded = expanded,
                    onExpandedChange = { expanded = !expanded }
                ) {
                    OutlinedTextField(
                        value = selectedFormat.label,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Format") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                        modifier = Modifier
                            .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                            .fillMaxWidth()
                    )
                    ExposedDropdownMenu(
                        expanded = expanded,
                        onDismissRequest = { expanded = false }
                    ) {
                        SUPPORTED_FORMATS.forEach { fmt ->
                            DropdownMenuItem(
                                text = { Text(fmt.label) },
                                onClick = {
                                    selectedFormat = fmt
                                    val stem = stripKnownArchiveExtension(filename.trim())
                                    filename = "$stem.${fmt.extension}"
                                    level = level.coerceIn(0f, fmt.maxLevel.toFloat())
                                    expanded = false
                                }
                            )
                        }
                    }
                }

                if (selectedFormat.maxLevel > 0) {
                    Text("Compression level: ${level.toInt()}")
                    Slider(
                        value = level,
                        onValueChange = { level = it },
                        valueRange = 0f..selectedFormat.maxLevel.toFloat()
                    )
                }

                if (selectedFormat.supportsPassword) {
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Password (AES-256 optional)") },
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(
                                    imageVector = if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showPassword) "Hide password" else "Show password"
                                )
                            }
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val safeName = filename.trim().replace(Regex("[/\\\\:*?\"<>|]"), "_")
                if (safeName.isNotEmpty() && safeName != "." && safeName != "..") {
                    onConfirm(safeName, selectedFormat.id, level.toInt(), password)
                }
            }) {
                Text("Compress")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
