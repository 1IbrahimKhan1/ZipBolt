package com.zipbolt.app.ui

import android.os.Environment
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zipbolt.app.ArchiveEntryModel
import com.zipbolt.app.ZipBoltBridge
import com.zipbolt.app.SecurityReportModel
import com.zipbolt.app.data.AppSettingsState
import com.zipbolt.app.theme.ZipBoltThemePreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private data class BrowserRow(
    val name: String,
    val isDir: Boolean,
    val isArchive: Boolean,
    val isSplitPart001: Boolean,
    val sizeBytes: Long,
    val fsPath: String? = null,
    val archiveInnerPath: String? = null
)

private val ARCHIVE_EXTS = listOf(
    ".zip", ".7z", ".tar", ".tar.gz", ".tgz", ".tar.zst", ".tzst",
    ".tar.bz2", ".tbz2", ".tar.xz", ".txz", ".apk", ".jar", ".cbz"
)

private fun looksLikeArchive(file: File): Boolean {
    if (!file.isFile) return false
    val lower = file.name.lowercase()
    return ARCHIVE_EXTS.any { lower.endsWith(it) }
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var value = bytes.toDouble() / 1024.0
    var idx = 0
    while (value >= 1024.0 && idx < units.lastIndex) {
        value /= 1024.0
        idx++
    }
    return "%.1f %s".format(value, units[idx])
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun BrowserScreen(
    settings: AppSettingsState,
    themePreset: ZipBoltThemePreset,
    initialArchivePath: String?,
    hasAllFilesAccess: Boolean,
    onRequestAllFilesAccess: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val rootDir = remember { Environment.getExternalStorageDirectory() ?: File("/storage/emulated/0") }
    var currentDir by remember { mutableStateOf(rootDir) }
    var currentArchive by remember { mutableStateOf<File?>(initialArchivePath?.let(::File)?.takeIf { it.exists() }) }
    var archiveInnerDir by remember { mutableStateOf("") }
    var archiveEntries by remember { mutableStateOf<List<ArchiveEntryModel>>(emptyList()) }

    var searchQuery by remember { mutableStateOf("") }
    var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var isBusy by remember { mutableStateOf(false) }
    var busyLabel by remember { mutableStateOf("") }
    var refreshTrigger by remember { mutableIntStateOf(0) }

    var extractTarget by remember { mutableStateOf<File?>(null) }
    var pendingScan by remember { mutableStateOf<Triple<File, String, String>?>(null) }
    var scanResultDialog by remember { mutableStateOf<Pair<SecurityReportModel, () -> Unit>?>(null) }
    var showCompressDialog by remember { mutableStateOf(false) }
    var splitTarget by remember { mutableStateOf<File?>(null) }
    var checksumDialog by remember { mutableStateOf<Pair<String, String>?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    LaunchedEffect(currentArchive, refreshTrigger) {
        val arch = currentArchive
        if (arch != null) {
            isBusy = true
            busyLabel = "Reading archive..."
            val result = withContext(Dispatchers.IO) { ZipBoltBridge.listArchive(arch.absolutePath) }
            result.onSuccess { archiveEntries = it }
                .onFailure { snackbarHostState.showSnackbar("Error: ${it.message}") }
            isBusy = false
        }
    }

    fun runActualExtract(arch: File, dest: String, pw: String) {
        scope.launch {
            isBusy = true
            busyLabel = "Extracting ${arch.name}..."
            val res = withContext(Dispatchers.IO) {
                ZipBoltBridge.extractArchive(
                    arch.absolutePath,
                    dest,
                    pw,
                    settings.conflictPolicy,
                    settings.toSecurityPolicy()
                )
            }
            isBusy = false
            refreshTrigger++
            res.onSuccess { snackbarHostState.showSnackbar("Extracted safely to $it") }
                .onFailure { snackbarHostState.showSnackbar("Blocked / Error: ${it.message}") }
        }
    }

    val rows = remember(currentDir, currentArchive, archiveInnerDir, archiveEntries, searchQuery, settings, refreshTrigger) {
        val baseRows = if (currentArchive != null) {
            val prefix = if (archiveInnerDir.isEmpty()) "" else "${archiveInnerDir.trimEnd('/')}/"
            val seenDirs = mutableSetOf<String>()
            val list = mutableListOf<BrowserRow>()
            for (e in archiveEntries) {
                val norm = e.path.removePrefix("./")
                if (!norm.startsWith(prefix)) continue
                val rest = norm.removePrefix(prefix)
                if (rest.isEmpty()) continue
                val slash = rest.indexOf('/')
                if (slash >= 0) {
                    val dirName = rest.substring(0, slash)
                    if (seenDirs.add(dirName)) {
                        list.add(
                            BrowserRow(
                                name = dirName,
                                isDir = true,
                                isArchive = false,
                                isSplitPart001 = false,
                                sizeBytes = 0L,
                                archiveInnerPath = "$prefix$dirName"
                            )
                        )
                    }
                } else if (!e.isDir) {
                    list.add(
                        BrowserRow(
                            name = rest,
                            isDir = false,
                            isArchive = false,
                            isSplitPart001 = false,
                            sizeBytes = e.size,
                            archiveInnerPath = norm
                        )
                    )
                }
            }
            list
        } else {
            (currentDir.listFiles() ?: emptyArray())
                .filter { settings.showHidden || !it.name.startsWith(".") }
                .map { f ->
                    BrowserRow(
                        name = f.name,
                        isDir = f.isDirectory,
                        isArchive = looksLikeArchive(f),
                        isSplitPart001 = f.isFile && f.name.endsWith(".001"),
                        sizeBytes = if (f.isDirectory) 0L else f.length(),
                        fsPath = f.absolutePath
                    )
                }
        }

        baseRows
            .filter { searchQuery.isBlank() || it.name.contains(searchQuery, ignoreCase = true) }
            .sortedWith(
                compareByDescending<BrowserRow> { settings.foldersFirst && it.isDir }
                    .thenBy { it.name.lowercase() }
            )
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = currentArchive?.name ?: currentDir.name.ifEmpty { "Storage" },
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (currentArchive != null) {
                                "Archive/$archiveInnerDir"
                            } else {
                                currentDir.absolutePath
                            },
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    if (currentArchive != null || currentDir != rootDir) {
                        IconButton(onClick = {
                            if (currentArchive != null) {
                                val trimmed = archiveInnerDir.trimEnd('/')
                                if (trimmed.isEmpty()) {
                                    currentArchive = null
                                    archiveEntries = emptyList()
                                } else {
                                    val idx = trimmed.lastIndexOf('/')
                                    archiveInnerDir = if (idx >= 0) trimmed.substring(0, idx) else ""
                                }
                            } else {
                                currentDir.parentFile?.let { currentDir = it }
                            }
                            selectedPaths = emptySet()
                        }) {
                            Icon(Icons.Default.ArrowBack, contentDescription = "Up")
                        }
                    }
                },
                actions = {
                    if (currentArchive == null && selectedPaths.isNotEmpty()) {
                        if (selectedPaths.size == 1) {
                            val single = File(selectedPaths.first())
                            if (single.isFile) {
                                IconButton(onClick = { splitTarget = single }) {
                                    Icon(Icons.Default.CallSplit, contentDescription = "Split file")
                                }
                            }
                        }
                        IconButton(onClick = { confirmDelete = true }) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete selected")
                        }
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings")
                    }
                }
            )
        },
        floatingActionButton = {
            if (currentArchive == null && selectedPaths.isNotEmpty()) {
                ExtendedFloatingActionButton(
                    onClick = { showCompressDialog = true },
                    icon = { Icon(Icons.Default.Archive, contentDescription = null) },
                    text = { Text("Compress (${selectedPaths.size})") }
                )
            } else if (currentArchive != null) {
                ExtendedFloatingActionButton(
                    onClick = { extractTarget = currentArchive },
                    icon = { Icon(Icons.Default.Unarchive, contentDescription = null) },
                    text = { Text("Scan & Extract") }
                )
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
            if (!hasAllFilesAccess) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Grant All Files Access to browse & extract archives anywhere on storage.",
                            modifier = Modifier.weight(1f),
                            fontSize = 13.sp
                        )
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = onRequestAllFilesAccess) { Text("Grant") }
                    }
                }
            }

            // Quick bookmarks bar
            if (currentArchive == null) {
                Row(
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val quickDirs = listOf(
                        "Internal" to rootDir,
                        "Downloads" to File(rootDir, "Download"),
                        "Documents" to File(rootDir, "Documents"),
                        "DCIM" to File(rootDir, "DCIM"),
                        "Pictures" to File(rootDir, "Pictures"),
                        "Music" to File(rootDir, "Music")
                    )
                    quickDirs.filter { it.second.exists() }.forEach { (label, dir) ->
                        AssistChip(
                            onClick = {
                                currentDir = dir
                                selectedPaths = emptySet()
                            },
                            label = { Text(label) }
                        )
                    }
                }
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Filter files...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
            )

            if (isBusy) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(busyLabel, fontSize = 12.sp)
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    TextButton(onClick = { ZipBoltBridge.cancelOperation() }) {
                        Text("Cancel")
                    }
                }
            }

            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(rows, key = { it.fsPath ?: it.archiveInnerPath ?: it.name }) { row ->
                    val isSelected = row.fsPath != null && selectedPaths.contains(row.fsPath)
                    val icon = when {
                        row.isDir -> Icons.Default.Folder
                        row.isArchive -> Icons.Default.FolderZip
                        row.isSplitPart001 -> Icons.Default.CallMerge
                        else -> Icons.Default.InsertDriveFile
                    }
                    val tint = when {
                        row.isDir -> themePreset.folderColor
                        row.isArchive || row.isSplitPart001 -> themePreset.archiveColor
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .combinedClickable(
                                onClick = {
                                    if (row.fsPath != null && selectedPaths.isNotEmpty()) {
                                        selectedPaths = if (isSelected) selectedPaths - row.fsPath else selectedPaths + row.fsPath
                                    } else if (currentArchive != null) {
                                        if (row.isDir && row.archiveInnerPath != null) {
                                            archiveInnerDir = row.archiveInnerPath
                                        }
                                    } else if (row.fsPath != null) {
                                        val file = File(row.fsPath)
                                        if (file.isDirectory) {
                                            currentDir = file
                                        } else if (row.isArchive) {
                                            currentArchive = file
                                            archiveInnerDir = ""
                                        } else if (row.isSplitPart001) {
                                            scope.launch {
                                                isBusy = true
                                                busyLabel = "Joining split parts..."
                                                val outPath = file.absolutePath.removeSuffix(".001")
                                                val res = withContext(Dispatchers.IO) {
                                                    ZipBoltBridge.joinFiles(file.absolutePath, outPath)
                                                }
                                                isBusy = false
                                                refreshTrigger++
                                                res.onSuccess { snackbarHostState.showSnackbar("Joined -> $it") }
                                                    .onFailure { snackbarHostState.showSnackbar("Join failed: ${it.message}") }
                                            }
                                        }
                                    }
                                },
                                onLongClick = {
                                    if (row.fsPath != null) {
                                        selectedPaths = if (isSelected) selectedPaths - row.fsPath else selectedPaths + row.fsPath
                                    }
                                }
                            )
                            .padding(
                                horizontal = 14.dp,
                                vertical = settings.density.verticalPaddingDp.dp
                            ),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (isSelected) Icons.Default.CheckCircle else icon,
                            contentDescription = null,
                            tint = if (isSelected) MaterialTheme.colorScheme.primary else tint,
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = row.name,
                                fontSize = (15f * settings.fontScale).sp,
                                fontWeight = if (row.isDir) FontWeight.Medium else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (row.isDir) "Folder" else formatBytes(row.sizeBytes),
                                fontSize = (12f * settings.fontScale).sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (row.isArchive && row.fsPath != null) {
                            IconButton(onClick = { extractTarget = File(row.fsPath) }) {
                                Icon(Icons.Default.Unarchive, contentDescription = "Scan & Extract")
                            }
                            IconButton(onClick = {
                                scope.launch {
                                    isBusy = true
                                    busyLabel = "Verifying ${row.name}..."
                                    val res = withContext(Dispatchers.IO) {
                                        ZipBoltBridge.testArchive(row.fsPath)
                                    }
                                    isBusy = false
                                    res.onSuccess { checksumDialog = row.name to it }
                                        .onFailure { snackbarHostState.showSnackbar("Test failed: ${it.message}") }
                                }
                            }) {
                                Icon(Icons.Default.Shield, contentDescription = "Verify")
                            }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant, thickness = 0.5.dp)
                }
            }
        }
    }

    extractTarget?.let { arch ->
        ExtractDialog(
            archiveName = arch.name,
            defaultDestDir = if (settings.extractToSubfolder) {
                File(arch.parentFile, arch.nameWithoutExtension.removeSuffix(".tar")).absolutePath
            } else {
                (arch.parentFile ?: currentDir).absolutePath
            },
            onDismiss = { extractTarget = null },
            onConfirm = { dest, pw ->
                extractTarget = null
                if (settings.preExtractScan) {
                    scope.launch {
                        isBusy = true
                        busyLabel = "Scanning ${arch.name} for threats..."
                        val scanRes = withContext(Dispatchers.IO) {
                            ZipBoltBridge.scanArchive(arch.absolutePath, pw, settings.toSecurityPolicy())
                        }
                        isBusy = false
                        scanRes.onSuccess { report ->
                            if (report.findings.isEmpty()) {
                                runActualExtract(arch, dest, pw)
                            } else {
                                pendingScan = Triple(arch, dest, pw)
                                scanResultDialog = report to {
                                    scanResultDialog = null
                                    pendingScan = null
                                    runActualExtract(arch, dest, pw)
                                }
                            }
                        }.onFailure {
                            snackbarHostState.showSnackbar("Scan failed: ${it.message}")
                        }
                    }
                } else {
                    runActualExtract(arch, dest, pw)
                }
            }
        )
    }

    scanResultDialog?.let { (report, onProceed) ->
        val archName = pendingScan?.first?.name ?: "archive"
        SecurityScanDialog(
            archiveName = archName,
            report = report,
            onCancel = {
                scanResultDialog = null
                pendingScan = null
            },
            onProceed = onProceed
        )
    }

    splitTarget?.let { file ->
        SplitFileDialog(
            fileName = file.name,
            onDismiss = { splitTarget = null },
            onConfirm = { mb ->
                splitTarget = null
                scope.launch {
                    isBusy = true
                    busyLabel = "Splitting ${file.name}..."
                    val res = withContext(Dispatchers.IO) {
                        ZipBoltBridge.splitFile(file.absolutePath, mb.toLong() * 1024L * 1024L)
                    }
                    isBusy = false
                    selectedPaths = emptySet()
                    refreshTrigger++
                    res.onSuccess { parts -> snackbarHostState.showSnackbar("Split into ${parts.size} parts") }
                        .onFailure { snackbarHostState.showSnackbar("Split failed: ${it.message}") }
                }
            }
        )
    }

    if (showCompressDialog) {
        val sources = selectedPaths.toList()
        val defaultName = if (sources.size == 1) {
            File(sources.first()).nameWithoutExtension
        } else {
            "archive"
        }
        CompressDialog(
            defaultName = defaultName,
            settings = settings,
            onDismiss = { showCompressDialog = false },
            onConfirm = { name, formatId, level, pw ->
                showCompressDialog = false
                val outPath = File(currentDir, name).absolutePath
                scope.launch {
                    isBusy = true
                    busyLabel = "Compressing $name..."
                    val res = withContext(Dispatchers.IO) {
                        ZipBoltBridge.createArchive(sources, outPath, formatId, level, pw)
                    }
                    isBusy = false
                    selectedPaths = emptySet()
                    refreshTrigger++
                    res.onSuccess { snackbarHostState.showSnackbar("Created $name") }
                        .onFailure { snackbarHostState.showSnackbar("Error: ${it.message}") }
                }
            }
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${selectedPaths.size} item(s)?") },
            text = { Text("This action cannot be undone.") },
            confirmButton = {
                Button(
                    onClick = {
                        confirmDelete = false
                        val toDelete = selectedPaths.toList()
                        scope.launch(Dispatchers.IO) {
                            toDelete.forEach { File(it).deleteRecursively() }
                            withContext(Dispatchers.Main) {
                                selectedPaths = emptySet()
                                refreshTrigger++
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
            }
        )
    }

    checksumDialog?.let { (title, summary) ->
        AlertDialog(
            onDismissRequest = { checksumDialog = null },
            title = { Text("Integrity Check — $title") },
            text = { Text(summary) },
            confirmButton = {
                TextButton(onClick = { checksumDialog = null }) { Text("OK") }
            }
        )
    }
}
