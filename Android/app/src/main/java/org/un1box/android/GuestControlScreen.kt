package org.un1box.android

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** The two halves of the Control guest tab: the guest's files, and what it has installed. */
private enum class GuestSection(val label: String) { FILES("Files"), APPS("Apps") }

/** Where the browser starts: the guest's media partition, the one its file service always serves. */
private const val GUEST_MEDIA_ROOT = "/var/mobile/Media"

/**
 * The Control guest tab: the guest's own files and apps, worked through the app-service helper over
 * the engine's usbmux socket -- no jailbreak, no afc2, only the media partition's file service and
 * the installation service every iOS offers. Files can be browsed, taken onto the phone (into its
 * Downloads folder), and put back; apps can be opened, looked at and removed.
 *
 * It sits beside the Jailbreak tab rather than inside it: none of this needs a jailbreak, and a
 * device without one has no other way to reach its files.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun GuestControlScreen(
    running: Boolean,
    socket: String,
    onLaunch: (String) -> String?,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val apps = remember { GuestApps(context) }
    val scope = rememberCoroutineScope()
    val live = running && socket.isNotEmpty() && apps.available

    var section by remember { mutableStateOf(GuestSection.FILES) }
    var path by remember { mutableStateOf(GUEST_MEDIA_ROOT) }
    var entries by remember { mutableStateOf<List<GuestEntry>>(emptyList()) }
    var reading by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf("") }
    var installed by remember { mutableStateOf<List<InstalledApp>>(emptyList()) }
    var listing by remember { mutableStateOf(false) }
    var revision by remember { mutableStateOf(0) }
    var deleteAsk by remember { mutableStateOf<InstalledApp?>(null) }
    var about by remember { mutableStateOf<InstalledApp?>(null) }

    // The listing of the folder that is open. It runs again when the folder, the section or the
    // guest changes -- never on every scroll, because a helper run is a child process.
    LaunchedEffect(live, socket, path, section, revision) {
        if (section != GuestSection.FILES) return@LaunchedEffect
        if (!live) { entries = emptyList(); failure = ""; return@LaunchedEffect }
        reading = true
        failure = ""
        val outcome = runCatching { withContext(Dispatchers.IO) { apps.entries(socket, path) } }
        reading = false
        outcome.onSuccess { entries = it }.onFailure {
            entries = emptyList()
            failure = it.message ?: "The guest would not list that folder."
        }
    }

    // The installed apps, read the one time the section is opened (and after a removal).
    LaunchedEffect(live, socket, section, revision) {
        if (section != GuestSection.APPS) return@LaunchedEffect
        if (!live) { installed = emptyList(); failure = ""; return@LaunchedEffect }
        listing = true
        failure = ""
        val outcome = runCatching { withContext(Dispatchers.IO) { apps.installedApps(socket) } }
        listing = false
        outcome.onSuccess { installed = it }.onFailure {
            installed = emptyList()
            failure = it.message ?: "The guest would not list its apps."
        }
    }

    fun download(entry: GuestEntry) {
        if (busy.isNotEmpty() || !live) return
        scope.launch {
            busy = "Saving ${entry.name}"
            val outcome = runCatching {
                withContext(Dispatchers.IO) {
                    val cache = File(context.cacheDir, "guest-pull").apply { mkdirs() }
                    val temp = File(cache, entry.name.replace('/', '_'))
                    apps.pull(socket, joinGuestPath(path, entry.name), temp)
                    saveToDownloads(context, temp, entry.name)
                    temp.delete()
                }
            }
            busy = ""
            notice = outcome.fold({ "Saved ${entry.name} to Downloads." },
                { "Couldn't save ${entry.name}: ${it.message}" })
        }
    }

    fun remove(app: InstalledApp) {
        if (busy.isNotEmpty() || !live) return
        scope.launch {
            busy = "Removing ${app.title}"
            val outcome = runCatching { withContext(Dispatchers.IO) { apps.uninstall(socket, app.bundleId) } }
            busy = ""
            notice = outcome.fold({ "Removed ${app.title}." }, { "Couldn't remove ${app.title}: ${it.message}" })
            revision++
        }
    }

    fun open(app: InstalledApp) {
        if (busy.isNotEmpty() || !live) return
        scope.launch {
            busy = "Opening ${app.title}"
            val outcome = runCatching { withContext(Dispatchers.IO) { onLaunch(app.bundleId) } }
            busy = ""
            val why = outcome.getOrNull() ?: outcome.exceptionOrNull()?.message
            notice = if (why.isNullOrBlank()) "" else why
        }
    }

    // A file from this phone into the folder that is open: the other direction of the download, and
    // how a ROM, a save or a document gets where the guest can see it.
    val uploadPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        if (!live) { notice = "Start the guest first."; return@rememberLauncherForActivityResult }
        scope.launch {
            busy = "Copying into the device"
            val outcome = runCatching {
                withContext(Dispatchers.IO) {
                    val name = documentName(context, uri)
                    val cache = File(context.cacheDir, "guest-push").apply { mkdirs() }
                    val temp = File(cache, name)
                    val input = context.contentResolver.openInputStream(uri)
                        ?: throw GuestApps.Failure("That file could not be read.")
                    input.use { source -> temp.outputStream().use { source.copyTo(it) } }
                    try {
                        apps.push(socket, temp, joinGuestPath(path, name))
                    } finally {
                        temp.delete()
                    }
                    name
                }
            }
            busy = ""
            notice = outcome.fold({ "Copied $it into the device." }, { "Couldn't copy that file: ${it.message}" })
            revision++
        }
    }

    BackHandler(enabled = section == GuestSection.FILES && path != GUEST_MEDIA_ROOT) {
        path = guestParent(path)
    }

    Ios6Page(Modifier.testTag("guest_control").semantics { testTagsAsResourceId = true }) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            Ios6NavBar(
                title = "Control guest",
                subtitle = when {
                    !apps.available -> "Not included in this build"
                    !running -> "The guest is not running"
                    socket.isEmpty() -> "Waiting for the guest"
                    else -> if (section == GuestSection.FILES) path else "Installed apps"
                },
                start = {
                    if (section == GuestSection.FILES && path != GUEST_MEDIA_ROOT) {
                        Ios6BackButton("Back", onClick = { path = guestParent(path) })
                    }
                },
                end = { Ios6BarButton(label = "Close", onClick = onClose) })

            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                for (choice in GuestSection.entries) {
                    SectionChip(choice.label, choice == section, "guest_section_${choice.name.lowercase()}") {
                        section = choice
                        failure = ""
                        notice = ""
                    }
                }
                Spacer(Modifier.weight(1f))
                if (busy.isEmpty() && live) {
                    Ios6BarButton(icon = if (section == GuestSection.FILES) LtIcons.Upload else null,
                        label = if (section == GuestSection.FILES) null else "Refresh",
                        onClick = {
                            if (section == GuestSection.FILES) uploadPicker.launch(arrayOf("*/*")) else revision++
                        },
                        tag = if (section == GuestSection.FILES) "guest_upload" else "guest_refresh")
                }
            }

            if (busy.isNotEmpty()) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                    Text(busy, style = MaterialTheme.typography.bodySmall)
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
                }
            }
            if (notice.isNotEmpty()) {
                Text(notice, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp)
                    .clickable { notice = "" }, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (failure.isNotEmpty()) {
                Text(failure, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    !live -> EmptyLine(if (apps.available) "Start the guest to use this tab."
                        else "This build has no guest services.")
                    section == GuestSection.FILES -> FileList(entries, reading, path,
                        onEnter = { path = joinGuestPath(path, it) }, onDownload = ::download)
                    else -> AppList(installed, listing, onOpen = ::open,
                        onInfo = { about = it }, onDelete = { deleteAsk = it })
                }
            }
        }
    }

    deleteAsk?.let { app ->
        AlertDialog(
            onDismissRequest = { deleteAsk = null },
            title = { Text("Remove ${app.title}?") },
            text = { Text("Its data goes with it. Apple's own apps cannot be removed.") },
            confirmButton = { TextButton(onClick = { deleteAsk = null; remove(app) }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { deleteAsk = null }) { Text("Cancel") } })
    }
    about?.let { app ->
        AlertDialog(
            onDismissRequest = { about = null },
            title = { Text(app.title) },
            text = {
                Column {
                    Line("Bundle", app.bundleId)
                    app.version?.let { Line("Version", it) }
                    app.build?.let { Line("Build", it) }
                }
            },
            confirmButton = { TextButton(onClick = { about = null }) { Text("Done") } })
    }
}

/** One of the tab's two halves, drawn as iOS 6 draws a segmented control. */
@Composable
private fun SectionChip(label: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    val background = if (selected) MaterialTheme.colorScheme.primary
    else MaterialTheme.colorScheme.surfaceContainerHigh
    val colour = if (selected) MaterialTheme.colorScheme.onPrimary
    else MaterialTheme.colorScheme.onSurfaceVariant
    Box(Modifier.clip(RoundedCornerShape(8.dp)).background(background).clickable { onClick() }
        .testTag(tag).padding(horizontal = 14.dp, vertical = 7.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge.copy(color = colour, fontWeight = FontWeight.Medium))
    }
}

/** The open folder: its rows, and the way back up. */
@Composable
private fun FileList(entries: List<GuestEntry>, reading: Boolean, path: String,
                     onEnter: (String) -> Unit, onDownload: (GuestEntry) -> Unit) {
    when {
        reading && entries.isEmpty() -> ProgressLine("Reading the folder")
        entries.isEmpty() -> EmptyLine("This folder is empty.")
        else -> LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (path != GUEST_MEDIA_ROOT) {
                item {
                    GlassSurface(Modifier.fillMaxWidth().clickable { onEnter("..") }) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(LtIcons.Folder, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(10.dp))
                            Text("Up one folder", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
            items(entries, key = { it.name }) { entry ->
                GlassSurface(Modifier.fillMaxWidth().clickable {
                    if (entry.dir) onEnter(entry.name) else onDownload(entry)
                }) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (entry.dir) LtIcons.Folder else LtIcons.File, null, Modifier.size(20.dp),
                            tint = if (entry.dir) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(entry.name, style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (!entry.dir && entry.sizeText.isNotEmpty()) {
                                Text(entry.sizeText, style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Icon(if (entry.dir) Icons.Filled.KeyboardArrowRight else LtIcons.Download, null,
                            Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/** What the guest has installed: the row opens it, the icons look at it and remove it. */
@Composable
private fun AppList(installed: List<InstalledApp>, listing: Boolean, onOpen: (InstalledApp) -> Unit,
                    onInfo: (InstalledApp) -> Unit, onDelete: (InstalledApp) -> Unit) {
    when {
        listing && installed.isEmpty() -> ProgressLine("Reading the installed apps")
        installed.isEmpty() -> EmptyLine("No apps of your own are installed.")
        else -> LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(installed, key = { it.bundleId }) { app ->
                GlassSurface(Modifier.fillMaxWidth().clickable { onOpen(app) }) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(32.dp).clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                            contentAlignment = Alignment.Center) {
                            Icon(LtIcons.Package, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(app.title, style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(listOfNotNull(app.bundleId, app.version).joinToString(" · "),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Box(Modifier.clip(RoundedCornerShape(8.dp)).clickable { onInfo(app) }
                            .testTag("guest_app_info").padding(6.dp)) {
                            Icon(LtIcons.Info, null, Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Box(Modifier.clip(RoundedCornerShape(8.dp)).clickable { onDelete(app) }
                            .testTag("guest_app_delete").padding(6.dp)) {
                            Icon(LtIcons.Trash, null, Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProgressLine(text: String) {
    Row(Modifier.fillMaxWidth().padding(24.dp), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun EmptyLine(text: String) {
    Text(text, Modifier.fillMaxWidth().padding(24.dp), style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Line(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(label, Modifier.width(76.dp), style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
    }
}

/** A folder and a name, with one slash between them however the folder was written. */
internal fun joinGuestPath(folder: String, name: String): String {
    val base = folder.trimEnd('/')
    return when {
        name == ".." -> guestParent(folder)
        base.isEmpty() -> "/$name"
        else -> "$base/$name"
    }
}

/** The folder a path is in; the media root is as far up as the browser goes. */
internal fun guestParent(path: String): String {
    val trimmed = path.trimEnd('/')
    val cut = trimmed.lastIndexOf('/')
    if (cut <= 0) return GUEST_MEDIA_ROOT
    val parent = trimmed.substring(0, cut)
    return if (parent.length < GUEST_MEDIA_ROOT.length) GUEST_MEDIA_ROOT else parent
}

/**
 * Puts a file into the phone's Downloads folder, where its own file manager shows it: a private
 * folder inside the app's data would keep the file, and hide it from the person who asked for it.
 */
private fun saveToDownloads(context: Context, file: File, name: String) {
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Downloads.DISPLAY_NAME, name)
        put(MediaStore.Downloads.MIME_TYPE, mimeOf(name))
        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Un1box")
    }
    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        ?: throw IOException("Downloads refused the file.")
    try {
        resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
            ?: throw IOException("Downloads refused the file.")
    } catch (e: Exception) {
        runCatching { resolver.delete(uri, null, null) }
        throw e
    }
}

/** The name the phone's document picker shows for a picked file. */
private fun documentName(context: Context, uri: Uri): String {
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val name = cursor.getString(0)
                if (!name.isNullOrBlank()) return name
            }
        }
    }
    return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "file"
}

private fun mimeOf(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
    "png" -> "image/png"
    "jpg", "jpeg" -> "image/jpeg"
    "gif" -> "image/gif"
    "mp3" -> "audio/mpeg"
    "m4a" -> "audio/mp4"
    "mp4", "m4v" -> "video/mp4"
    "mov" -> "video/quicktime"
    "pdf" -> "application/pdf"
    "zip" -> "application/zip"
    "txt", "log" -> "text/plain"
    "plist" -> "application/xml"
    "ipa" -> "application/octet-stream"
    else -> "application/octet-stream"
}
