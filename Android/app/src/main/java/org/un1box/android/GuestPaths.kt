package org.un1box.android

/** What a guest directory entry is, as the helper's ls reports it ("dir", "file", "link", anything else). */
enum class GuestEntryKind(val glyph: String) {
    DIRECTORY("\uD83D\uDCC1"), FILE("\uD83D\uDCC4"), LINK("\uD83D\uDD17"), OTHER("\u25AB");

    companion object {
        fun of(name: String) = when (name) {
            "dir" -> DIRECTORY
            "file" -> FILE
            "link" -> LINK
            else -> OTHER
        }
    }
}

/** One entry of a guest folder. [modifiedMs] is 0 when the guest gave no time. */
data class GuestEntry(val name: String, val kind: GuestEntryKind, val size: Long, val modifiedMs: Long, val linkTarget: String?) {
    /** Something a tap opens as a folder: a folder, or a link (which may lead to one). */
    val navigable get() = kind == GuestEntryKind.DIRECTORY || kind == GuestEntryKind.LINK
}

/** One folder as the helper listed it. [service] is the guest file service that answered. */
data class GuestListing(
    val path: String,
    val service: String,
    val entries: List<GuestEntry>,
    val truncated: Boolean,
    val freeBytes: Long,
    val totalBytes: Long,
) {
    /** afc2: the whole file system, which a jailbroken guest offers. Otherwise only the media partition. */
    val wholeFileSystem get() = service == "com.apple.afc2"
}

/**
 * Paths and names inside the guest, as the file manager builds them. Plain functions, no Android classes, so the
 * rules the native helper enforces again (lt_appservice.c, guest_path_valid) can be tested on a plain JVM.
 */
object GuestPaths {
    const val ROOT = "/"

    /** The longest path, in bytes, the helper accepts. */
    const val MAX_PATH = 480

    /** The longest single name, in bytes, the guest's file systems take. */
    const val MAX_NAME_BYTES = 255

    fun child(parent: String, name: String): String = if (parent == ROOT) "/$name" else "$parent/$name"

    fun parent(path: String): String {
        val trimmed = path.trimEnd('/')
        val slash = trimmed.lastIndexOf('/')
        return if (slash <= 0) ROOT else trimmed.substring(0, slash)
    }

    fun name(path: String): String = path.trimEnd('/').substringAfterLast('/')

    /** The same rules as the helper: absolute, no "." or ".." part, no empty part, no trailing slash, not too long. */
    fun isValidPath(path: String): Boolean {
        if (!path.startsWith("/") || path.toByteArray(Charsets.UTF_8).size > MAX_PATH) return false
        if (path == ROOT) return true
        return path.substring(1).split('/').all { it.isNotEmpty() && it != "." && it != ".." }
    }

    /** A name the user may give a file or folder: one path part, not "." or "..", no control characters. */
    fun isValidName(name: String): Boolean =
        name.isNotBlank() && name != "." && name != ".." && '/' !in name &&
            name.none { it.code < 0x20 || it.code == 0x7F } && name.toByteArray(Charsets.UTF_8).size <= MAX_NAME_BYTES

    /** A phone file's name made into one the guest takes: bad characters become "_", and it is never empty. */
    fun safeName(raw: String): String {
        val cleaned = raw.map { if (it == '/' || it.code < 0x20 || it.code == 0x7F) '_' else it }.joinToString("").trim()
        val name = if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") "file" else cleaned
        if (name.toByteArray(Charsets.UTF_8).size <= MAX_NAME_BYTES) return name
        val dot = name.lastIndexOf('.')
        val extension = if (dot > 0 && name.length - dot <= 16) name.substring(dot) else ""
        var stem = name.removeSuffix(extension)
        while (stem.isNotEmpty() && (stem + extension).toByteArray(Charsets.UTF_8).size > MAX_NAME_BYTES) stem = stem.dropLast(1)
        return stem + extension
    }

    /** (label, path) for each step from the root down to [path], for the bar across the top. */
    fun crumbs(path: String): List<Pair<String, String>> {
        val steps = mutableListOf(ROOT to ROOT)
        var at = ROOT
        for (part in path.split('/').filter { it.isNotEmpty() }) {
            at = child(at, part)
            steps += part to at
        }
        return steps
    }

    /** Is [path] the folder itself or something inside it? */
    fun isWithin(path: String, folder: String): Boolean =
        path == folder || path.startsWith(if (folder == ROOT) ROOT else "$folder/")

    /** [wanted] if it is free, else "name (2).ext", "name (3).ext" ... the first that is not in [taken]. */
    fun uniqueName(taken: Set<String>, wanted: String): String {
        if (wanted !in taken) return wanted
        val dot = wanted.lastIndexOf('.')
        val stem = if (dot > 0) wanted.substring(0, dot) else wanted
        val extension = if (dot > 0) wanted.substring(dot) else ""
        var n = 2
        while ("$stem ($n)$extension" in taken) n++
        return "$stem ($n)$extension"
    }

    /** Folders (and links, which may lead to one) first, then by name without regard to case. */
    fun sorted(entries: List<GuestEntry>): List<GuestEntry> =
        entries.sortedWith(compareBy<GuestEntry>({ !it.navigable }, { it.name.lowercase() }, { it.name }))

    fun size(bytes: Long): String = when {
        bytes >= 1_000_000_000L -> "%.1f GB".format(bytes / 1e9)
        bytes >= 1_000_000L -> "%.1f MB".format(bytes / 1e6)
        bytes >= 1_000L -> "%.0f KB".format(bytes / 1e3)
        else -> "$bytes B"
    }
}
