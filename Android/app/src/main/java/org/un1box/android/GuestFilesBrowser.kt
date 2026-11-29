package org.un1box.android

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/** Where the browser was, so a trip to another tab and back lands in the same folder (until the guest restarts). */
private object FilesMemory {
    @Volatile var socket = ""
    @Volatile var path = GuestPaths.ROOT
}

/**
 * The guest's file manager: browse its folders, copy files in from this phone and out to it, make folders, rename
 * and delete. It talks to the guest over AFC through the app-services helper (GuestFiles). On a jailbroken guest
 * that is the whole file system; otherwise it is the media partition, and the footer says which.
 *
 * Names and paths are the guest's data, so they are drawn with material3's Text, which does not translate.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun GuestFilesBrowser(running: Boolean, socket: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val files = remember { GuestFiles(context) }
    val scope = rememberCoroutineScope()
    var path by remember { mutableStateOf(if (FilesMemory.socket == socket) FilesMemory.path else GuestPaths.ROOT) }
    var listing by remember { mutableStateOf<GuestListing?>(null) }
    var loading by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf("") }
    var reload by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf("") }
    var fraction by remember { mutableFloatStateOf(-1f) }
    var renaming by remember { mutableStateOf<GuestEntry?>(null) }
    var deleting by remember { mutableStateOf<GuestEntry?>(null) }
    var details by remember { mutableStateOf<GuestEntry?>(null) }
    var creating by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf<Pair<GuestEntry, String>?>(null) }
    val cancel = remember { AtomicBoolean(false) }
    val busyNow = busy.isNotEmpty()

    // Leaving the tab ends a transfer in flight: its helper process is killed by the same flag the Cancel button sets.
    DisposableEffect(Unit) { onDispose { cancel.set(true) } }
    LaunchedEffect(socket, path) { FilesMemory.socket = socket; FilesMemory.path = path }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { File(context.cacheDir, "guest-files").deleteRecursively() } }

    LaunchedEffect(running, socket, path, reload) {
        if (!running || socket.isEmpty() || !files.available) { listing = null; return@LaunchedEffect }
        loading = true
        val outcome = withContext(Dispatchers.IO) {
            try { Result.success(files.list(socket, path)) } catch (e: Exception) { Result.failure(e) }
        }
        loading = false
        outcome.onSuccess { listing = it; failure = "" }
            .onFailure { listing = null; failure = it.message ?: it.javaClass.simpleName }
    }

    BackHandler(enabled = path != GuestPaths.ROOT && !busyNow) { path = GuestPaths.parent(path) }

    /** One operation at a time: [work] runs on a coroutine, then the folder is listed again. */
    fun perform(label: String, work: suspend () -> Unit) {
        if (busy.isNotEmpty()) return
        busy = label; fraction = -1f; failure = ""; notice = ""; cancel.set(false)
        scope.launch {
            try {
                work()
            } catch (e: Exception) {
                if (cancel.get()) notice = "Cancelled" else failure = e.message ?: e.javaClass.simpleName
            } finally {
                busy = ""; fraction = -1f; reload++
            }
        }
    }

    // Download: the user names where the copy goes, then the helper copies off the guest into the cache and from there
    // into that document, which is removed again if anything fails.
    val saveFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val pending = downloading
        downloading = null
        if (uri == null || pending == null) return@rememberLauncherForActivityResult
        val (entry, remote) = pending
        perform("Downloading ${entry.name}") {
            val staging = File(File(context.cacheDir, "guest-files").apply { mkdirs() }, "download-${System.nanoTime()}")
            try {
                withContext(Dispatchers.IO) {
                    files.download(socket, remote, staging, { cancel.get() }) { done, total ->
                        if (total > 0) fraction = (done.toFloat() / total).coerceIn(0f, 1f)
                    }
                    val out = context.contentResolver.openOutputStream(uri) ?: throw IllegalStateException("The file couldn't be created.")
                    out.use { sink -> staging.inputStream().use { it.copyTo(sink) } }
                }
                notice = "Saved ${entry.name} (${GuestPaths.size(entry.size)})"
            } catch (e: Exception) {
                runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
                throw e
            } finally {
                staging.delete(); File(staging.path + ".part").delete()
            }
        }
    }

    // Upload: each picked document is copied into the cache, then onto the guest under its own name, or "name (2)" if
    // that name is taken, so nothing already there is overwritten.
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val folder = path
        val taken = listing?.entries?.map { it.name }?.toMutableSet() ?: mutableSetOf()
        perform("Uploading") {
            var done = 0
            for ((index, uri) in uris.withIndex()) {
                val name = GuestPaths.uniqueName(taken, GuestPaths.safeName(displayName(context, uri)))
                taken += name
                busy = "Uploading $name" + if (uris.size > 1) " (${index + 1} of ${uris.size})" else ""
                fraction = -1f
                val staging = File(File(context.cacheDir, "guest-files").apply { mkdirs() }, "upload-${System.nanoTime()}")
                try {
                    withContext(Dispatchers.IO) {
                        val input = context.contentResolver.openInputStream(uri) ?: throw IllegalStateException("The file couldn't be read.")
                        input.use { source -> staging.outputStream().use { source.copyTo(it) } }
                        if (staging.length() == 0L) throw IllegalStateException("$name is empty, and the device can't take an empty file.")
                        files.upload(socket, staging, GuestPaths.child(folder, name), { cancel.get() }) { percent -> fraction = percent / 100f }
                    }
                    done++
                } finally {
                    staging.delete()
                }
            }
            notice = "Uploaded $done file" + if (done == 1) "" else "s"
        }
    }

    fun open(entry: GuestEntry) {
        if (entry.navigable) path = GuestPaths.child(path, entry.name) else details = entry
    }

    Column(modifier.fillMaxSize().testTag("guest_files")) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            GuestPaths.crumbs(path).forEachIndexed { index, (label, target) ->
                if (index > 0) androidx.compose.material3.Text("\u203A", color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { path = target }, enabled = !busyNow && target != path) {
                    androidx.compose.material3.Text(label, maxLines = 1)
                }
            }
        }

        if (running && listing != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { pickFiles.launch(arrayOf("*/*")) }, enabled = !busyNow,
                    modifier = Modifier.testTag("files_upload")) { Text("Upload") }
                OutlinedButton(onClick = { creating = true }, enabled = !busyNow,
                    modifier = Modifier.testTag("files_new_folder")) { Text("New folder") }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { reload++ }, enabled = !busyNow, modifier = Modifier.testTag("files_refresh")) {
                    Icon(Icons.Filled.Refresh, "Refresh")
                }
            }
        }

        if (busyNow) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                androidx.compose.material3.Text(busy, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (fraction >= 0f) LinearProgressIndicator({ fraction }, Modifier.fillMaxWidth().padding(top = 4.dp))
                else LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Leaving this tab cancels the transfer.", Modifier.weight(1f), style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { cancel.set(true) }) { Text("Cancel") }
                }
            }
        }
        if (failure.isNotEmpty()) androidx.compose.material3.Text(failure, Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        if (notice.isNotEmpty()) androidx.compose.material3.Text(notice, Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)

        Box(Modifier.weight(1f).fillMaxWidth()) {
            val shown = listing
            when {
                !running || socket.isEmpty() -> FilesNote("Start the device to browse its files.")
                !files.available -> FilesNote("File access is not included in this build.")
                shown == null && loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(34.dp), color = Ios6.Blue, strokeWidth = 3.dp)
                }
                shown == null -> Column(Modifier.fillMaxWidth()) {
                    FilesNote("This folder can't be opened.")
                    Row(Modifier.padding(horizontal = 12.dp)) {
                        TextButton(onClick = { reload++ }) { Text("Try again") }
                        if (path != GuestPaths.ROOT) TextButton(onClick = { path = GuestPaths.parent(path) }) { Text("Go up") }
                    }
                }
                else -> LazyColumn(Modifier.fillMaxSize().testTag("files_list"),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)) {
                    if (shown.entries.isEmpty()) item { FilesNote("This folder is empty.") }
                    items(shown.entries, key = { it.name }) { entry ->
                        EntryRow(entry, enabled = !busyNow,
                            canDownload = entry.kind == GuestEntryKind.FILE && entry.size <= GuestFiles.MAX_DOWNLOAD,
                            onOpen = { open(entry) }, onDetails = { details = entry },
                            onDownload = { downloading = entry to GuestPaths.child(path, entry.name); saveFile.launch(entry.name) },
                            onRename = { renaming = entry }, onDelete = { deleting = entry })
                    }
                    if (shown.truncated) item { FilesNote("Only the first ${shown.entries.size} items are shown.") }
                }
            }
        }

        listing?.let { shown ->
            Text(footer(shown), Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    details?.let { entry ->
        AlertDialog(onDismissRequest = { details = null }, modifier = DialogTags,
            title = { androidx.compose.material3.Text(entry.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = { androidx.compose.material3.Text(detailText(GuestPaths.child(path, entry.name), entry)) },
            confirmButton = { TextButton(onClick = { details = null }) { Text("Close") } })
    }

    val names = listing?.entries?.map { it.name }.orEmpty().toSet()
    renaming?.let { entry ->
        NameDialog("Rename", entry.name, names - entry.name, "Rename", { renaming = null }) { newName ->
            renaming = null
            val from = GuestPaths.child(path, entry.name)
            val to = GuestPaths.child(path, newName)
            perform("Renaming ${entry.name}") { withContext(Dispatchers.IO) { files.rename(socket, from, to) } }
        }
    }
    if (creating) {
        NameDialog("New folder", "", names, "Create", { creating = false }) { name ->
            creating = false
            val target = GuestPaths.child(path, name)
            perform("Creating $name") { withContext(Dispatchers.IO) { files.makeDirectory(socket, target) } }
        }
    }

    deleting?.let { entry ->
        val whole = listing?.wholeFileSystem == true
        AlertDialog(onDismissRequest = { deleting = null }, modifier = DialogTags, icon = { Icon(Icons.Filled.Delete, null) },
            title = { androidx.compose.material3.Text("Delete ${entry.name}?", style = MaterialTheme.typography.titleMedium) },
            text = {
                Text(when {
                    entry.kind == GuestEntryKind.LINK -> "Only the link is removed, not what it points to."
                    entry.kind == GuestEntryKind.DIRECTORY && whole -> "The folder and everything in it is removed from the device. This can't be undone, and deleting system files can stop iOS from starting."
                    entry.kind == GuestEntryKind.DIRECTORY -> "The folder and everything in it is removed from the device. This can't be undone."
                    whole -> "The file is removed from the device. This can't be undone, and deleting system files can stop iOS from starting."
                    else -> "The file is removed from the device. This can't be undone."
                })
            },
            confirmButton = {
                Button(onClick = {
                    deleting = null
                    val target = GuestPaths.child(path, entry.name)
                    val recursive = entry.kind == GuestEntryKind.DIRECTORY
                    perform("Deleting ${entry.name}") { withContext(Dispatchers.IO) { files.remove(socket, target, recursive) } }
                }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("files_confirm_delete")) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } })
    }
}

/** One row of the folder: its glyph, name and summary, and its menu. */
@Composable
private fun EntryRow(
    entry: GuestEntry,
    enabled: Boolean,
    canDownload: Boolean,
    onOpen: () -> Unit,
    onDetails: () -> Unit,
    onDownload: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val dark = Ios6.isDark()
    Row(Modifier.fillMaxWidth().ios6TableRow(dark = dark, background = Ios6.cell(dark))
        .clickable(enabled = enabled, onClick = onOpen)
        .padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp).testTag("files_row"),
        verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.material3.Text(entry.kind.glyph, Modifier.width(32.dp), style = MaterialTheme.typography.titleMedium)
        Column(Modifier.weight(1f)) {
            androidx.compose.material3.Text(entry.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            androidx.compose.material3.Text(summary(entry), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box {
            IconButton(onClick = { menu = true }, enabled = enabled) { Icon(Icons.Filled.MoreVert, "Options for ${entry.name}") }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem(text = { Text("Details") }, leadingIcon = { Icon(LtIcons.Info, null) },
                    onClick = { menu = false; onDetails() })
                DropdownMenuItem(text = { Text("Download") }, leadingIcon = { Icon(LtIcons.Download, null) }, enabled = canDownload,
                    onClick = { menu = false; onDownload() }, modifier = Modifier.testTag("files_download"))
                DropdownMenuItem(text = { Text("Rename") }, leadingIcon = { Icon(Icons.Filled.Edit, null) },
                    onClick = { menu = false; onRename() })
                DropdownMenuItem(text = { Text("Delete") }, leadingIcon = { Icon(Icons.Filled.Delete, null) },
                    onClick = { menu = false; onDelete() })
            }
        }
    }
}

/** The one text field the file manager asks for: a name for a new folder, or a new name for an entry. */
@Composable
private fun NameDialog(
    title: String,
    initial: String,
    taken: Set<String>,
    confirm: String,
    onDismiss: () -> Unit,
    onDone: (String) -> Unit,
) {
    // Opens with the whole name selected, so typing replaces it.
    var value by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val name = value.text.trim()
    val problem = when {
        name.isEmpty() -> ""
        !GuestPaths.isValidName(name) -> "A name can't contain / or be . or .."
        name in taken -> "Something in this folder already has that name."
        else -> ""
    }
    val ready = name.isNotEmpty() && problem.isEmpty() && name != initial
    val save = { if (ready) onDone(name) }
    AlertDialog(onDismissRequest = onDismiss, modifier = DialogTags, title = { Text(title, style = MaterialTheme.typography.titleMedium) },
        text = {
            OutlinedTextField(value, { value = it }, singleLine = true, label = { Text("Name") }, isError = problem.isNotEmpty(),
                supportingText = { Text(problem) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { save() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("files_name_field"))
        },
        confirmButton = { TextButton(onClick = save, enabled = ready, modifier = Modifier.testTag("files_name_save")) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

@Composable
private fun FilesNote(text: String) {
    Text(text, Modifier.fillMaxWidth().padding(24.dp), style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun modified(entry: GuestEntry): String =
    if (entry.modifiedMs > 0) SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date(entry.modifiedMs)) else ""

private fun summary(entry: GuestEntry): String {
    val what = when (entry.kind) {
        GuestEntryKind.DIRECTORY -> "Folder"
        GuestEntryKind.LINK -> "Link" + (entry.linkTarget?.let { " \u2192 $it" } ?: "")
        GuestEntryKind.FILE -> GuestPaths.size(entry.size)
        GuestEntryKind.OTHER -> "Special file"
    }
    val date = modified(entry)
    return if (date.isEmpty()) what else "$what \u00B7 $date"
}

private fun detailText(path: String, entry: GuestEntry): String = buildString {
    append("Path: ").append(path).append('\n')
    append("Kind: ").append(when (entry.kind) {
        GuestEntryKind.DIRECTORY -> "Folder"; GuestEntryKind.FILE -> "File"; GuestEntryKind.LINK -> "Link"; GuestEntryKind.OTHER -> "Special file"
    })
    if (entry.kind == GuestEntryKind.FILE) append('\n').append("Size: ").append(GuestPaths.size(entry.size))
    entry.linkTarget?.let { append('\n').append("Points to: ").append(it) }
    modified(entry).takeIf { it.isNotEmpty() }?.let { append('\n').append("Modified: ").append(it) }
}

private fun footer(listing: GuestListing): String {
    val access = if (listing.wholeFileSystem) "Whole file system" else "Media folder only"
    return if (listing.totalBytes > 0) "$access \u00B7 ${GuestPaths.size(listing.freeBytes)} free of ${GuestPaths.size(listing.totalBytes)}" else access
}

/** The name a picked document reports. */
private fun displayName(context: Context, uri: Uri): String =
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()?.substringAfterLast('/')?.takeIf { it.isNotEmpty() } ?: "file"
