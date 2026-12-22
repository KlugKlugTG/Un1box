package org.un1box.android

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties

/**
 * "Send files to the device": the picker, the send, and the one dialog that follows it.
 *
 * The row is the whole entry point -- anything the phone can pick goes to [GuestFiles.REMOTE_DIR] on the
 * running device -- and the dialog holds all of the send's state, so the feature needs no screen of its
 * own and no change to how Settings is routed. One batch at a time, one Cancel, and a finished send
 * says where the files are.
 */
@Composable
internal fun SendFilesAction(host: GuestHost) {
    val context = LocalContext.current
    val socket = host.guestSocket
    val files = remember { GuestFiles(context) }
    var running by remember { mutableStateOf(false) }
    var cancelling by remember { mutableStateOf(false) }
    var cancelRequested by remember { mutableStateOf(false) }
    var current by remember { mutableStateOf("") }
    var percent by remember { mutableIntStateOf(0) }
    var index by remember { mutableIntStateOf(0) }
    var total by remember { mutableIntStateOf(0) }
    var sent by remember { mutableIntStateOf(0) }
    var failure by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNullOrEmpty()) return@rememberLauncherForActivityResult
        running = true
        cancelling = false
        cancelRequested = false
        failure = null
        sent = 0
        percent = 0
        index = 0
        total = uris.size
        current = ""
        Thread({
            try {
                files.send(socket, uris, GuestFiles.REMOTE_DIR, { cancelRequested },
                    onFile = { name, _, i, n -> current = name; index = i; total = n; percent = 0 },
                    onPercent = { percent = it },
                    onSent = { sent += 1 })
            } catch (e: Exception) {
                failure = e.message ?: "The device didn't take the files."
            } finally {
                running = false
            }
        }, "send-files").start()
    }

    ActionRow(LtIcons.File, "Send files to the device",
        if (!host.running || socket.isEmpty()) "Start the device to put files into its file system"
        else "Anything from this phone: photos, music, .ipa, archives",
        enabled = host.running && socket.isNotEmpty(), tag = "send_files") { picker.launch(arrayOf("*/*")) }

    if (running || failure != null || sent > 0) {
        val done = !running
        AlertDialog(onDismissRequest = { if (done) { sent = 0; failure = null } },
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
                    }
                    if (done && failure == null) Text(if (sent == 1) "1 file is in ${GuestFiles.REMOTE_DIR}"
                        else "$sent files are in ${GuestFiles.REMOTE_DIR}",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("send_files_done"))
                    failure?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("send_files_error")) }
                }
            },
            confirmButton = { if (done) TextButton({ sent = 0; failure = null },
                modifier = Modifier.testTag("send_files_close")) { Text("Done") } },
            dismissButton = { if (running) TextButton({ cancelRequested = true; cancelling = true }, enabled = !cancelling,
                modifier = Modifier.testTag("send_files_cancel")) { Text(if (cancelling) "Stopping…" else "Cancel") } })
    }
}
