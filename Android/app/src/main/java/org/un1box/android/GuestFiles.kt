package org.un1box.android

import android.content.Context
import java.io.File

/**
 * The file manager's side of the guest app-services helper (lt_appservice.c): list, create, move, delete,
 * upload and download, each one request to a finite child process over AFC, run by [GuestApps]. Every call
 * blocks until the helper answers, so call them off the main thread. A failure is a [GuestApps.Failure]
 * carrying the helper's own message.
 */
internal class GuestFiles(context: Context) {
    private val apps = GuestApps(context.applicationContext)

    val available get() = apps.available

    companion object {
        /** The largest file the file manager copies off the guest; the helper refuses a bigger one outright. */
        const val MAX_DOWNLOAD = 2L * 1024 * 1024 * 1024
        private const val TRANSFER_SECONDS = 3600L
    }

    fun list(socket: String, path: String, cancelled: () -> Boolean = { false }): GuestListing {
        require(GuestPaths.isValidPath(path)) { "Not a guest path: $path" }
        val result = apps.run(socket, listOf("ls", "--remote", path), 120, cancelled)
        val array = result.optJSONArray("entries")
        val entries = mutableListOf<GuestEntry>()
        if (array != null) for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val name = item.optString("name")
            if (name.isEmpty()) continue
            entries += GuestEntry(name, GuestEntryKind.of(item.optString("kind")), item.optLong("size"),
                item.optLong("mtime") * 1000L, item.optString("link").takeIf { it.isNotEmpty() })
        }
        return GuestListing(result.optString("path", path), result.optString("service"), GuestPaths.sorted(entries),
            result.optBoolean("truncated"), result.optLong("free"), result.optLong("total"))
    }

    fun makeDirectory(socket: String, path: String) {
        require(GuestPaths.isValidPath(path) && path != GuestPaths.ROOT) { "Not a guest path: $path" }
        apps.run(socket, listOf("mkdir", "--remote", path), 60)
    }

    /** [recursive] for a folder and everything in it; never for a link, so what it points at is left alone. */
    fun remove(socket: String, path: String, recursive: Boolean) {
        require(GuestPaths.isValidPath(path) && path != GuestPaths.ROOT) { "Not a guest path: $path" }
        val args = mutableListOf("rm", "--remote", path)
        if (recursive) args += "--recursive"
        apps.run(socket, args, 600)
    }

    fun rename(socket: String, from: String, to: String) {
        require(GuestPaths.isValidPath(from) && GuestPaths.isValidPath(to)) { "Not a guest path" }
        apps.run(socket, listOf("mv", "--remote", from, "--to", to), 120)
    }

    /** Copies [remote] to [local] (staged as local.part and renamed when whole); [progress] gets bytes done and total. */
    fun download(socket: String, remote: String, local: File, cancelled: () -> Boolean, progress: (Long, Long) -> Unit) {
        require(GuestPaths.isValidPath(remote)) { "Not a guest path: $remote" }
        local.parentFile?.mkdirs()
        apps.run(socket, listOf("pull", "--local", local.absolutePath, "--remote", remote, "--max-bytes", MAX_DOWNLOAD.toString()),
            TRANSFER_SECONDS, cancelled) { event ->
            if (event.optString("phase") == "download") progress(event.optLong("bytes"), event.optLong("total"))
        }
    }

    /** Copies [local] to [remote], replacing a file of that name; [progress] gets the percent. */
    fun upload(socket: String, local: File, remote: String, cancelled: () -> Boolean, progress: (Int) -> Unit) {
        require(GuestPaths.isValidPath(remote)) { "Not a guest path: $remote" }
        apps.push(socket, local, remote, TRANSFER_SECONDS, cancelled) { event ->
            if (event.optString("phase") == "upload") progress(event.optInt("percent"))
        }
    }
}
