package com.zipbolt.app.ui

import android.os.Environment
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zipbolt.app.ArchiveEntryModel
import com.zipbolt.app.SecurityReportModel
import com.zipbolt.app.ZipBoltBridge
import com.zipbolt.app.data.AppSettingsState
import com.zipbolt.app.data.SortMode
import com.zipbolt.app.theme.ZipBoltThemePreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
    incomingArchiveNonce: Int = 0,
    hasAllFilesAccess: Boolean,
    onRequestAllFilesAccess: () -> Unit,
    onSettingsChange: (AppSettingsState) -> Unit,
    onOpenSettings: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val appCacheDir = LocalContext.current.cacheDir.absolutePath
    val haptic = LocalHapticFeedback.current
    val clipboardManager = LocalClipboardManager.current
    val snackbarHostState = remember { SnackbarHostState() }

    val rootDir = remember { Environment.getExternalStorageDirectory() ?: File("/storage/emulated/0") }
    var currentDir by remember { mutableStateOf(rootDir) }
    var currentArchive by remember { mutableStateOf<File?>(initialArchivePath?.let(::File)?.takeIf { it.exists() }) }
    var archiveInnerDir by remember { mutableStateOf("") }
    var archiveEntries by remember { mutableStateOf<List<ArchiveEntryModel>>(emptyList()) }
    var fsItems by remember { mutableStateOf<List<File>>(emptyList()) }

    var searchQuery by remember { mutableStateOf("") }
    var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var isBusy by remember { mutableStateOf(false) }
    var busyLabel by remember { mutableStateOf("") }
    var refreshTrigger by remember { mutableIntStateOf(0) }

    var extractTarget by remember { mutableStateOf<File?>(null) }
    var pendingScan by remember { mutableStateOf<Triple<File, String, String>?>(null) }
    var scanResultDialog by remember { mutableStateOf<Pair<SecurityReportModel, () -> Unit>?>(null) }
    var showCompressDialog by remember { mutableStateOf(false) }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<File?>(null) }
    var fileClipboard by remember { mutableStateOf<Pair<List<String>, Boolean>?>(null) } // (paths, isMove)
    var splitTarget by remember { mutableStateOf<File?>(null) }
    var checksumDialog by remember { mutableStateOf<Pair<String, String>?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    LaunchedEffect(initialArchivePath, incomingArchiveNonce) {
        val path = initialArchivePath ?: return@LaunchedEffect
        val file = File(path)
        if (file.exists() && file.isFile) {
            currentArchive = file
            archiveInnerDir = ""
            selectedPaths = emptySet()
        }
    }

    LaunchedEffect(currentDir, currentArchive, refreshTrigger) {
        if (currentArchive == null) {
            val dir = currentDir
            val listed = withContext(Dispatchers.IO) {
                dir.listFiles()?.toList() ?: emptyList()
            }
            fsItems = listed
        }
    }

    LaunchedEffect(currentArchive, refreshTrigger) {
        val arch = currentArchive
        if (arch != null) {
            archiveEntries = emptyList()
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

    val rows = remember(
        currentDir,
        currentArchive,
        archiveInnerDir,
        archiveEntries,
        fsItems,
        searchQuery,
        settings.showHidden,
        settings.foldersFirst,
        settings.sortMode,
        settings.sortAscending
    ) {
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
            fsItems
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

        val comparator = Comparator<BrowserRow> { a, b ->
            if (settings.foldersFirst && a.isDir != b.isDir) {
                return@Comparator if (a.isDir) -1 else 1
            }
            val raw = when (settings.sortMode) {
                SortMode.NAME -> a.name.lowercase().compareTo(b.name.lowercase())
                SortMode.SIZE -> a.sizeBytes.compareTo(b.sizeBytes)
                SortMode.TYPE -> {
                    val extA = a.name.substringAfterLast('.', "").lowercase()
                    val extB = b.name.substringAfterLast('.', "").lowercase()
                    val c = extA.compareTo(extB)
                    if (c != 0) c else a.name.lowercase().compareTo(b.name.lowercase())
                }
            }
            if (settings.sortAscending) raw else -raw
        }

        baseRows
            .filter { searchQuery.isBlank() || it.name.contains(searchQuery, ignoreCase = true) }
            .sortedWith(comparator)
    }

    BackHandler(enabled = currentArchive != null || currentDir != rootDir) {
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
                            } else if (selectedPaths.isNotEmpty()) {
                                val totalBytes = rows
                                    .filter { it.fsPath != null && selectedPaths.contains(it.fsPath) && !it.isDir }
                                    .sumOf { it.sizeBytes }
                                "${selectedPaths.size} selected • ${formatBytes(totalBytes)}"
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
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Up")
                        }
                    }
                },
                actions = {
                    if (currentArchive == null && selectedPaths.isNotEmpty()) {
                        IconButton(onClick = {
                            val allFs = rows.mapNotNull { it.fsPath }.toSet()
                            selectedPaths = if (selectedPaths.size == allFs.size) emptySet() else allFs
                        }) {
                            Icon(Icons.Default.SelectAll, contentDescription = "Select all")
                        }
                        if (selectedPaths.size == 1) {
                            val single = File(selectedPaths.first())
                            if (single.isFile) {
                                IconButton(onClick = {
                                    scope.launch {
                                        isBusy = true
                                        busyLabel = "Computing checksums..."
                                        val res = withContext(Dispatchers.IO) {
                                            ZipBoltBridge.fileChecksums(single.absolutePath)
                                        }
                                        isBusy = false
                                        res.onSuccess { c ->
                                            checksumDialog = single.name to "CRC32: ${c.crc32}\n\nSHA-256:\n${c.sha256}"
                                        }.onFailure {
                                            snackbarHostState.showSnackbar("Checksum failed: ${it.message}")
                                        }
                                    }
                                }) {
                                    Icon(Icons.Default.Fingerprint, contentDescription = "Checksums")
                                }
                                IconButton(onClick = { splitTarget = single }) {
                                    Icon(Icons.Default.CallSplit, contentDescription = "Split file")
                                }
                            }
                            IconButton(onClick = {
                                scope.launch {
                                    val info = withContext(Dispatchers.IO) {
                                        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                                        val modified = fmt.format(Date(single.lastModified()))
                                        val perms = buildString {
                                            append(if (single.canRead()) "r" else "-")
                                            append(if (single.canWrite()) "w" else "-")
                                        }
                                        if (single.isDirectory) {
                                            var count = 0
                                            var size = 0L
                                            runCatching {
                                                single.walkTopDown().maxDepth(6).forEach { f ->
                                                    if (f != single) {
                                                        count++
                                                        if (f.isFile) size += f.length()
                                                    }
                                                }
                                            }
                                            "Type: Folder\nItems (up to depth 6): $count\nTotal Size: ${formatBytes(size)}\nModified: $modified\nPermissions: $perms\n\nPath:\n${single.absolutePath}"
                                        } else {
                                            "Type: File\nSize: ${formatBytes(single.length())} (${single.length()} B)\nModified: $modified\nPermissions: $perms\n\nPath:\n${single.absolutePath}"
                                        }
                                    }
                                    checksumDialog = single.name to info
                                }
                            }) {
                                Icon(Icons.Default.Info, contentDescription = "Properties")
                            }
                            IconButton(onClick = { renameTarget = single }) {
                                Icon(Icons.Default.DriveFileRenameOutline, contentDescription = "Rename")
                            }
                        }
                        IconButton(onClick = {
                            fileClipboard = selectedPaths.toList() to false
                            selectedPaths = emptySet()
                        }) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "Copy")
                        }
                        IconButton(onClick = {
                            fileClipboard = selectedPaths.toList() to true
                            selectedPaths = emptySet()
                        }) {
                            Icon(Icons.Default.ContentCut, contentDescription = "Move")
                        }
                        IconButton(onClick = { confirmDelete = true }) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete selected")
                        }
                    } else if (currentArchive == null) {
                        IconButton(onClick = { refreshTrigger++ }) {
                            Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                        }
                        IconButton(onClick = { showNewFolderDialog = true }) {
                            Icon(Icons.Default.CreateNewFolder, contentDescription = "New folder")
                        }
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings")
                    }
                }
            )
        },
        floatingActionButton = {
            AnimatedVisibility(
                visible = (currentArchive == null && selectedPaths.isNotEmpty()) || currentArchive != null,
                enter = scaleIn(tween(180)) + fadeIn(tween(160)),
                exit = scaleOut(tween(150)) + fadeOut(tween(140))
            ) {
                if (currentArchive == null) {
                    ExtendedFloatingActionButton(
                        onClick = { showCompressDialog = true },
                        icon = { Icon(Icons.Default.Archive, contentDescription = null) },
                        text = { Text("Compress (${selectedPaths.size})") }
                    )
                } else {
                    ExtendedFloatingActionButton(
                        onClick = { extractTarget = currentArchive },
                        icon = { Icon(Icons.Default.Unarchive, contentDescription = null) },
                        text = { Text("Scan & Extract") }
                    )
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
            AnimatedVisibility(
                visible = !hasAllFilesAccess,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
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

            // Quick bookmarks + sort bar
            AnimatedVisibility(
                visible = currentArchive == null,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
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
                    FilterChip(
                        selected = false,
                        onClick = {
                            val next = when (settings.sortMode) {
                                SortMode.NAME -> SortMode.SIZE
                                SortMode.SIZE -> SortMode.TYPE
                                SortMode.TYPE -> SortMode.NAME
                            }
                            onSettingsChange(settings.copy(sortMode = next))
                        },
                        label = { Text("Sort: ${settings.sortMode.label}") }
                    )
                    FilterChip(
                        selected = !settings.sortAscending,
                        onClick = { onSettingsChange(settings.copy(sortAscending = !settings.sortAscending)) },
                        label = { Text(if (settings.sortAscending) "A→Z" else "Z→A") }
                    )
                }
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Filter files...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear filter")
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
            )

            AnimatedVisibility(
                visible = isBusy,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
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


            AnimatedVisibility(
                visible = currentArchive == null && fileClipboard != null,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                val clip = fileClipboard
                if (clip != null) {
                    val (clipPaths, isMove) = clip
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${if (isMove) "Move" else "Copy"} ${clipPaths.size} item(s) here?",
                                modifier = Modifier.weight(1f),
                                fontSize = 13.sp
                            )
                            TextButton(onClick = { fileClipboard = null }) { Text("Cancel") }
                            Button(onClick = {
                                val destDir = currentDir
                                fileClipboard = null
                                scope.launch(Dispatchers.IO) {
                                    var count = 0
                                    var skipped = 0
                                    clipPaths.forEach { srcStr ->
                                        val src = File(srcStr)
                                        if (!src.exists()) {
                                            skipped++
                                            return@forEach
                                        }
                                        val dst = File(destDir, src.name)
                                        val srcCanon = runCatching { src.canonicalPath }.getOrDefault(src.absolutePath)
                                        val dstCanon = runCatching { dst.canonicalPath }.getOrDefault(dst.absolutePath)
                                        // Guard against copying/moving a folder into itself or a subdirectory
                                        if (dstCanon == srcCanon || (src.isDirectory && dstCanon.startsWith(srcCanon + File.separator))) {
                                            skipped++
                                            return@forEach
                                        }
                                        val ok = if (isMove) {
                                            src.renameTo(dst) || runCatching {
                                                src.copyRecursively(dst, overwrite = true) && src.deleteRecursively()
                                            }.getOrDefault(false)
                                        } else {
                                            runCatching { src.copyRecursively(dst, overwrite = true) }.getOrDefault(false)
                                        }
                                        if (ok) count++ else skipped++
                                    }
                                    withContext(Dispatchers.Main) {
                                        refreshTrigger++
                                        val action = if (isMove) "Moved" else "Copied"
                                        val msg = if (skipped > 0) "$action $count item(s), skipped $skipped" else "$action $count item(s)"
                                        snackbarHostState.showSnackbar(msg)
                                    }
                                }
                            }) { Text("Paste") }
                        }
                    }
                }
            }

            if (rows.isEmpty() && !isBusy) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (searchQuery.isNotBlank()) Icons.Default.SearchOff else Icons.Default.FolderOpen,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(44.dp)
                        )
                        Text(
                            text = if (searchQuery.isNotBlank()) "No matching files" else "This folder is empty",
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(rows, key = { it.fsPath ?: it.archiveInnerPath ?: it.name }) { row ->
                    val isSelected = row.fsPath != null && selectedPaths.contains(row.fsPath)
                    val rowBg by animateColorAsState(
                        targetValue = if (isSelected) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                        } else {
                            Color.Transparent
                        },
                        animationSpec = tween(180),
                        label = "row_bg"
                    )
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
                            .animateItem()
                            .fillMaxWidth()
                            .background(rowBg)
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
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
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
    }

    if (showNewFolderDialog) {
        var folderName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            title = { Text("New Folder") },
            text = {
                OutlinedTextField(
                    value = folderName,
                    onValueChange = { folderName = it },
                    label = { Text("Folder name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    val clean = folderName.trim().replace(Regex("[/\\\\:*?\"<>|]"), "_")
                    if (clean.isNotEmpty() && clean != "." && clean != "..") {
                        val target = File(currentDir, clean)
                        val msg = when {
                            target.exists() -> "Folder $clean already exists"
                            target.mkdirs() -> "Created folder $clean"
                            else -> "Could not create folder"
                        }
                        refreshTrigger++
                        scope.launch {
                            snackbarHostState.showSnackbar(msg)
                        }
                    }
                    showNewFolderDialog = false
                }) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showNewFolderDialog = false }) { Text("Cancel") }
            }
        )
    }

    extractTarget?.let { arch ->
        ExtractDialog(
            archiveName = arch.name,
            defaultDestDir = if (settings.extractToSubfolder) {
                File(arch.parentFile ?: currentDir, arch.nameWithoutExtension.removeSuffix(".tar")).absolutePath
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
                        ZipBoltBridge.createArchive(sources, outPath, formatId, level, pw, appCacheDir)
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
                            var deleted = 0
                            var failed = 0
                            toDelete.forEach { path ->
                                if (runCatching { File(path).deleteRecursively() }.getOrDefault(false)) {
                                    deleted++
                                } else {
                                    failed++
                                }
                            }
                            withContext(Dispatchers.Main) {
                                selectedPaths = emptySet()
                                refreshTrigger++
                                val msg = if (failed > 0) "Deleted $deleted, failed $failed" else "Deleted $deleted item(s)"
                                snackbarHostState.showSnackbar(msg)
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

    renameTarget?.let { target ->
        var newName by remember(target.absolutePath) { mutableStateOf(target.name) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("New name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    val clean = newName.trim().replace(Regex("[/\\\\:*?\"<>|]"), "_")
                    renameTarget = null
                    if (clean.isNotEmpty() && clean != "." && clean != ".." && clean != target.name) {
                        val dest = File(target.parentFile ?: currentDir, clean)
                        val msg = if (dest.exists()) {
                            "A file named $clean already exists"
                        } else if (target.renameTo(dest)) {
                            "Renamed to $clean"
                        } else {
                            "Rename failed"
                        }
                        selectedPaths = emptySet()
                        refreshTrigger++
                        scope.launch { snackbarHostState.showSnackbar(msg) }
                    }
                }) { Text("Rename") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Cancel") }
            }
        )
    }

    checksumDialog?.let { (title, summary) ->
        AlertDialog(
            onDismissRequest = { checksumDialog = null },
            title = { Text("Details — $title") },
            text = { Text(summary) },
            confirmButton = {
                TextButton(onClick = { checksumDialog = null }) { Text("OK") }
            },
            dismissButton = {
                TextButton(onClick = {
                    clipboardManager.setText(AnnotatedString(summary))
                    scope.launch { snackbarHostState.showSnackbar("Copied to clipboard") }
                }) { Text("Copy") }
            }
        )
    }
}
