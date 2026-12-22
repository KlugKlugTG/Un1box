package org.un1box.android

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File

/**
 * Files of the phone's into the guest: anything the picker returns -- photos, music, an .ipa, a zip, a
 * save file -- copied into the guest's media partition under [REMOTE_DIR], over the same AFC helper the
 * Store and the Jailbreak tab already use (`liblt_appservice.so push`).
 *
 * The media partition is where a device with no jailbreak still lets the host write
 * (`/var/mobile/Media`), so this works on every prepared device: the folder is created on the first
 * send, a file keeps its own name (made safe), and the guest sees it as soon as the upload ends. A
 * jailbroken device can browse it in iFile/Filza; on a stock one the DCIM folder is the place iOS
 * itself shows (`/var/mobile/Media/DCIM/100APPLE`).
 *
 * One file per helper process, as the helper is built for: a stuck upload can only hang its own
 * child, which the deadline kills. The picker's content URIs are first copied into the app's cache,
 * because the helper takes a path and a picker gives a stream -- a few MB of cache in exchange for
 * not needing the storage permission.
 */
internal class GuestFiles(private val context: Context) {
    class Failure(message: String) : Exception(message)

    companion object {
        /** Where the files land on the device, beside Apple's own folders. */
        const val REMOTE_DIR = "/var/mobile/Media/Un1box"

        /** Where photos and videos have to be for iOS to show them in Photos. */
        const val REMOTE_PHOTOS = "/var/mobile/Media/DCIM/100APPLE"
    }

    private val apps = GuestApps(context)
    val available get() = apps.available

    /** The name the picker shows for a document, or the URI's last segment when the provider has none. */
    fun displayName(uri: Uri): String {
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) {
                    val name = cursor.getString(0)
                    if (!name.isNullOrBlank()) return name
                }
            }
        } catch (_: Exception) {
            // A provider that refuses the query still has a path to offer below.
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "file"
    }

    /** The name as the guest's file system takes it: no separators, no control characters, not empty. */
    fun guestName(name: String): String {
        val cleaned = name.map { if (it.isISOControl() || it == '/' || it == '\\' || it == ':') '-' else it }
            .joinToString("").trim().trimStart('.').trim().take(180)
        return cleaned.ifEmpty { "file" }
    }

    /**
     * Copies one document into the cache, so the helper has a path to upload. The cache file keeps the
     * guest's name, which is what the progress line in the app shows.
     */
    private fun stage(uri: Uri, name: String): File {
        val folder = File(context.cacheDir, "outgoing")
        folder.mkdirs()
        val staged = File(folder, name)
        context.contentResolver.openInputStream(uri)?.use { input ->
            staged.outputStream().use { output -> input.copyTo(output, 1 shl 16) }
        } ?: throw Failure("Couldn't read $name: the picker gave no stream for it.")
        if (staged.length() == 0L) {
            staged.delete()
            throw Failure("$name is empty, and an empty file can't be uploaded to the device.")
        }
        return staged
    }

    /**
     * Sends every document to [remoteDir], one at a time, and reports each one as it goes: [onFile] with
     * the file's name and size before it starts moving, [onPercent] with the upload's percentage, and
     * [onSent] with the guest path once it is there. Stops (throwing) when the guest refuses; a file
     * that fails leaves the ones before it where they are.
     */
    fun send(socket: String, uris: List<Uri>, remoteDir: String = REMOTE_DIR,
             cancelled: () -> Boolean = { false },
             onFile: (name: String, bytes: Long, index: Int, total: Int) -> Unit = { _, _, _, _ -> },
             onPercent: (Int) -> Unit = {},
             onSent: (remote: String) -> Unit = {}) {
        if (!available) throw Failure("This build has no guest file service.")
        if (socket.isEmpty()) throw Failure("Start the device first: files are put into its own file system.")
        val names = uris.map { guestName(displayName(it)) }.toMutableList()
        // Two documents can share a name; the second is sent beside the first rather than over it.
        val seen = HashSet<String>()
        for (i in names.indices) {
            if (seen.add(names[i])) continue
            val dot = names[i].lastIndexOf('.')
            val stem = if (dot > 0) names[i].substring(0, dot) else names[i]
            val extension = if (dot > 0) names[i].substring(dot) else ""
            var n = 2
            while (!seen.add("$stem ($n)$extension")) n++
            names[i] = "$stem ($n)$extension"
        }
        uris.forEachIndexed { index, uri ->
            if (cancelled()) return
            val name = names[index]
            val staged = stage(uri, name)
            try {
                onFile(name, staged.length(), index + 1, uris.size)
                onPercent(0)
                val remote = "$remoteDir/$name"
                apps.push(socket, staged, remote, timeoutSeconds = 1800, cancelled = cancelled) { event ->
                    val percent = event.optInt("percent", -1)
                    if (percent >= 0 && event.optString("phase") == "upload") onPercent(percent)
                }
                onPercent(100)
                onSent(remote)
            } finally {
                staged.delete()
            }
        }
    }
}
