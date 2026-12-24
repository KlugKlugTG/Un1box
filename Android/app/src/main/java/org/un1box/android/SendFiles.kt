package org.un1box.android

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties

/**
 * "Send files to the device": the picker, the choice of where the files go, the send, and the one
 * dialog that follows it.
 *
 * The three places are picked independently, never as one "everything" button: the guest's own
 * folder takes any file, Photos takes images and videos (it is the DCIM folder iOS shows), and the
 * Music library takes audio only. A place whose format is not in the batch stays visible and
 * disabled with its reason, so the row explains itself instead of failing after the upload.
 *
 * One batch at a time, one Cancel, and a finished send says what is where.
 */
@Composable
internal fun SendFilesAction(host: GuestHost) {
    val context = LocalContext.current
    val socket = host.guestSocket
    val files = remember { GuestFiles(context) }
    val musicImporter = GuestFiles.canImportMusic(host.selected?.board, host.selected?.build)
    var choosing by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var pictures by remember { mutableStateOf(false) }
    var songs by remember { mutableStateOf(false) }
    var places by remember { mutableStateOf(setOf(GuestFiles.Place.FILES)) }
    var running by remember { mutableStateOf(false) }
    var cancelling by remember { mutableStateOf(false) }
    var cancelRequested by remember { mutableStateOf(false) }
    var current by remember { mutableStateOf("") }
    var stage by remember { mutableStateOf("") }
    var percent by remember { mutableIntStateOf(0) }
    var index by remember { mutableIntStateOf(0) }
    var total by remember { mutableIntStateOf(0) }
    var sent by remember { mutableStateOf<GuestFiles.Sent?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }

    fun send(uris: List<Uri>, chosen: Set<GuestFiles.Place>) {
        choosing = emptyList()
        running = true
        cancelling = false
        cancelRequested = false
        failure = null
        sent = null
        percent = 0
        index = 0
        total = uris.size
        current = ""
        stage = ""
        Thread({
            try {
                sent = files.send(socket, uris, chosen, { id, stop -> host.addToMusic(id, stop) },
                    { id, stop -> host.addToPhoto(id, stop) }, { cancelRequested },
                    onFile = { name, _, i, n -> current = name; index = i; total = n; percent = 0 },
                    onPercent = { percent = it },
                    onSent = { },
                    onStage = { stage = it })
            } catch (e: Exception) {
                failure = e.message ?: "The device didn't take the files."
            } finally {
                running = false
            }
        }, "send-files").start()
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNullOrEmpty()) return@rememberLauncherForActivityResult
        // The choice needs to know what the batch is: a batch of photos can't go to Music, and a
        // batch of tracks can't go to Photos.
        places = setOf(GuestFiles.Place.FILES)
        // A provider's type query can cross the network; the choice opens when the answers are in.
        Thread({
            val kinds = uris.map { files.kind(it) }
            pictures = kinds.any { it == GuestFiles.Kind.IMAGE || it == GuestFiles.Kind.VIDEO }
            songs = uris.indices.any { kinds[it] == GuestFiles.Kind.AUDIO && MusicMetadata.isSong(files.displayName(uris[it])) }
            choosing = uris
        }, "send-files-kinds").start()
    }

    ActionRow(LtIcons.File, "Send files to the device",
        if (!host.running || socket.isEmpty()) "Start the device to put files into its file system"
        else "Photos, music, documents: choose where each one goes",
        enabled = host.running && socket.isNotEmpty(), tag = "send_files") { picker.launch(arrayOf("*/*")) }

    if (choosing.isNotEmpty()) {
        fun toggle(place: GuestFiles.Place) {
            places = if (place in places) places - place else places + place
        }
        AlertDialog(onDismissRequest = { choosing = emptyList() },
            modifier = DialogTags.testTag("send_files_places"),
            icon = { Icon(LtIcons.File, null) },
            title = { Text("Where do they go?", style = MaterialTheme.typography.titleMedium) },
            text = {
                Column {
                    PlaceRow("The device's files", "Kept in /var/mobile/Media/Un1box, visible in iFile",
                        checked = GuestFiles.Place.FILES in places, enabled = true,
                        tag = "place_files") { toggle(GuestFiles.Place.FILES) }
                    PlaceRow("Photos", if (pictures) "Shown in the device's Photos app" else "Only images and videos go to Photos",
                        checked = GuestFiles.Place.PHOTOS in places, enabled = pictures,
                        tag = "place_photos") { toggle(GuestFiles.Place.PHOTOS) }
                    PlaceRow("Music", when {
                            !musicImporter -> "iOS 1.x has no guest tools for Music; 3.1.3 has them"
                            songs -> "Added to the device's Music library"
                            else -> "Only m4a, mp3 and wav songs go to Music"
                        },
                        checked = GuestFiles.Place.MUSIC in places, enabled = songs && musicImporter,
                        tag = "place_music") { toggle(GuestFiles.Place.MUSIC) }
                }
            },
            confirmButton = { TextButton({ send(choosing, places) }, enabled = places.isNotEmpty(),
                modifier = Modifier.testTag("places_send")) { Text("Send") } },
            dismissButton = { TextButton({ choosing = emptyList() },
                modifier = Modifier.testTag("places_cancel")) { Text("Cancel") } })
    }

    if (running || failure != null || sent != null) {
        val done = !running
        val result = sent
        AlertDialog(onDismissRequest = { if (done) { sent = null; failure = null } },
            properties = DialogProperties(dismissOnBackPress = done, dismissOnClickOutside = done),
            modifier = DialogTags.testTag("send_files_dialog"),
            icon = { Icon(if (done) LtIcons.Download else LtIcons.Upload, null) },
            title = { Text(when {
                failure != null -> "Files not sent"
                done -> "Sent"
                else -> "Sending files"
            }, style = MaterialTheme.typography.titleMedium) },
            text = {
                Column {
                    if (running) {
                        LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth().testTag("send_files_progress"))
                        Spacer(Modifier.height(12.dp))
                        Text("$current · $index of $total · $percent%", style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("send_files_status"))
                        // What the device itself is doing now (the library import), under the bar:
                        // an import is the device's work and takes as long as it takes.
                        if (stage.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text(stage, style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary, modifier = DialogTags.testTag("send_files_stage"))
                        }
                    }
                    if (done && failure == null && result != null) {
                        val lines = buildList {
                            if (result.files > 0) add(if (result.files == 1) "1 file is in ${GuestFiles.REMOTE_DIR}"
                                else "${result.files} files are in ${GuestFiles.REMOTE_DIR}")
                            if (result.photos > 0) add(if (result.photos == 1) "1 photo is in Photos"
                                else "${result.photos} photos are in Photos")
                            if (result.music > 0) add(if (result.music == 1) "1 track is in Music"
                                else "${result.music} tracks are in Music")
                        }
                        Text(lines.joinToString("\n"), style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("send_files_done"))
                        result.photoNote?.let {
                            Spacer(Modifier.height(8.dp))
                            Text(it, style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("send_files_photo_note"))
                        }
                        result.photoError?.let {
                            Spacer(Modifier.height(8.dp))
                            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.testTag("send_files_photo_error"))
                        }
                        // Metal note, not a refusal: stopped by the user, or the device has not
                        // answered yet -- Music often shows the track a moment after the dialog.
                        result.musicNote?.let {
                            Spacer(Modifier.height(8.dp))
                            Text(it, style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = DialogTags.testTag("send_files_music_note"))
                        }
                        result.musicError?.let {
                            Spacer(Modifier.height(8.dp))
                            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.testTag("send_files_music_error"))
                        }
                    }
                    failure?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("send_files_error")) }
                }
            },
            confirmButton = { if (done) TextButton({ sent = null; failure = null },
                modifier = Modifier.testTag("send_files_close")) { Text("Done") } },
            dismissButton = { if (running) TextButton({ cancelRequested = true; cancelling = true }, enabled = !cancelling,
                modifier = Modifier.testTag("send_files_cancel")) { Text(if (cancelling) "Stopping…" else "Cancel") } })
    }
}

/** One place of the choice: a checkbox, a name, and why it is not available when it is not. */
@Composable
private fun PlaceRow(title: String, detail: String, checked: Boolean, enabled: Boolean, tag: String,
                     onToggle: () -> Unit) {
    Row(Modifier.fillMaxWidth()
        .semantics { role = Role.Checkbox }
        .clickable(enabled = enabled, onClick = onToggle).padding(vertical = 6.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked && enabled, onCheckedChange = { if (enabled) onToggle() }, enabled = enabled)
        Spacer(Modifier.width(4.dp))
        Column {
            Text(title, style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
