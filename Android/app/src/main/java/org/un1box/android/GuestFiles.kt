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

    /** The three places a picked file can go, chosen per send. They are independent: a photo can be
     * both in the guest's folder and in Photos, and a track in the folder and in the library. */
    enum class Place { FILES, PHOTOS, MUSIC }

    /** What a file is, as far as the places care. iOS's Photos takes images and videos, its Music
     * library takes audio, and the folder takes anything. */
    enum class Kind { AUDIO, IMAGE, VIDEO, OTHER }

    /** What one send put where, and the one refusal that can stop a place from taking it. */
    class Sent(val files: Int, val photos: Int, val music: Int, val musicError: String?,
               val photoNote: String? = null, val photoError: String? = null, val musicNote: String? = null)

    companion object {
        /** Where the files land on the device, beside Apple's own folders. */
        const val REMOTE_DIR = "/var/mobile/Media/Un1box"

        /** Where photos and videos have to be for iOS to show them in Photos. */
        const val REMOTE_PHOTOS = "/var/mobile/Media/DCIM/100APPLE"

        /** Where a track waits for the guest helper to add it to the library: the folder the
         * helper reads, named by staging id. iOS copies the file into iTunes_Control itself. */
        const val REMOTE_STAGING = "/var/mobile/Media/LightTouch"

        /** LT_GUEST_IMPORT_MEDIA: the agent adds an uploaded track to the device's own Music library. */
        const val IMPORT_MEDIA = 13

        /** LT_GUEST_IMPORT_PHOTO: the agent saves an uploaded picture to the device's Saved Photos. */
        const val IMPORT_PHOTO = 14

        /** True when [place] can show this file at all: Photos takes pictures and videos, Music
         *  takes the songs the guest helper imports, the folder takes anything. */
        /**
         * Whether the guest package for this device carries the library importers at all.
         *
         * The 1G and the original iPhone get the GL front end alone on 1.x (contrib/guest-package's
         * n45-ios1 family: every helper is 2.x-era code, so that family has no binaries), and Music
         * there has nothing to run. Their 3.1.x builds are a family of their own, n45-ios3, with the
         * same armv6 helpers the iPod touch 2G's 3.1.x family ships.
         */
        fun canImportMusic(board: String?, build: String?): Boolean =
            !(board == "n45ap" || board == "m68ap") || build?.startsWith("7") == true

        fun takes(place: Place, name: String, kind: Kind): Boolean = when (place) {
            Place.FILES -> true
            Place.PHOTOS -> kind == Kind.IMAGE || kind == Kind.VIDEO
            Place.MUSIC -> kind == Kind.AUDIO && MusicMetadata.isSong(name)
        }

        private val AUDIO = setOf("mp3", "m4a", "m4b", "aac", "alac", "wav", "aif", "aiff", "caf", "aax")
        private val IMAGE = setOf("jpg", "jpeg", "png", "gif", "bmp", "tif", "tiff", "heic")
        private val VIDEO = setOf("mov", "mp4", "m4v", "3gp")

        /** A picker that reports no type still has a name, and the name has an extension. */
        fun kindOf(name: String, mime: String?): Kind {
            val type = mime?.lowercase().orEmpty()
            when {
                type.startsWith("audio/") -> return Kind.AUDIO
                type.startsWith("image/") -> return Kind.IMAGE
                type.startsWith("video/") -> return Kind.VIDEO
                type.isNotEmpty() && type != "application/octet-stream" -> return Kind.OTHER
            }
            return when (name.substringAfterLast('.', "").lowercase()) {
                in AUDIO -> Kind.AUDIO
                in IMAGE -> Kind.IMAGE
                in VIDEO -> Kind.VIDEO
                else -> Kind.OTHER
            }
        }
    }

    /** What the picker says this document is; a provider that refuses the query is read by its name. */
    fun kind(uri: Uri): Kind = kindOf(displayName(uri), try { context.contentResolver.getType(uri) } catch (_: Exception) { null })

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
     * Sends every document to each of [places] that takes it, one at a time, and reports each one as
     * it goes: [onFile] with the file's name and size before it starts moving, [onPercent] with the
     * upload's percentage, and [onSent] with the guest path once it is there. A track for Music is
     * staged for the guest helper and imported through [addToMusic]. Stops (throwing) when the guest
     * refuses; a file that fails leaves the ones before it where they are.
     */
    fun send(socket: String, uris: List<Uri>, places: Set<Place> = setOf(Place.FILES),
             addToMusic: (String, () -> Boolean) -> Import = { _, _ -> Import.TAKEN },
             addToPhoto: (String, () -> Boolean) -> Import = { _, _ -> Import.TAKEN },
             cancelled: () -> Boolean = { false },
             onFile: (name: String, bytes: Long, index: Int, total: Int) -> Unit = { _, _, _, _ -> },
             onPercent: (Int) -> Unit = {},
             onSent: (remote: String) -> Unit = {},
             onStage: (what: String) -> Unit = {}): Sent {
        if (!available) throw Failure("This build has no guest file service.")
        if (socket.isEmpty()) throw Failure("Start the device first: files are put into its own file system.")
        if (places.isEmpty()) throw Failure("Choose where the files should go.")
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
        // Photos shows camera output and nothing else: a picture is there only as IMG_0001.JPG, so
        // a file under its own name is copied to the folder and never appears in the app. The first
        // picture sent asks the guest which numbers are taken; if that fails it keeps its own name.
        var photoNumber = 0
        var photoNumbers = false
        var photoNumbersRead = false
        fun nextPhotoName(name: String): String {
            if (!photoNumbersRead) {
                photoNumbersRead = true
                val number = runCatching { nextPhotoNumber(socket) }.getOrNull()
                photoNumbers = number != null
                if (number != null) photoNumber = number
            }
            if (!photoNumbers) return name
            return photoName(name, photoNumber++)
        }
        var lastPhoto: String? = null
        var files = 0
        var photos = 0
        var dcimPhotos = 0
        var music = 0
        var musicError: String? = null
        var musicNote: String? = null
        var photoError: String? = null
        var photoNote: String? = null
        uris.forEachIndexed { index, uri ->
            if (cancelled()) return Sent(files, photos, music, musicError)
            val name = names[index]
            val kind = kindOf(name, try { context.contentResolver.getType(uri) } catch (_: Exception) { null })
            // Photos only takes pictures and videos, Music only audio: a place that would refuse the
            // file is skipped here rather than reported as a failure by the guest.
            val wanted = places.filter { takes(it, name, kind) }
            val staged = stage(uri, name)
            try {
                onFile(name, staged.length(), index + 1, uris.size)
                onPercent(0)
                // The folder and Photos are copies in the guest's own file system; Music is the
                // library, which the guest helper imports once the track is staged where it reads.
                val mime = try { context.contentResolver.getType(uri) } catch (_: Exception) { null }
                for (place in wanted) {
                    if (place == Place.MUSIC) continue
                    if (cancelled()) return Sent(files, photos, music, musicError)
                    if (place == Place.PHOTOS && isJpeg(name, mime)) {
                        // A photo is not a folder either: the helper asks iOS to save the picture, so
                        // Photos shows it at once, with no restart and no IMG_ numbering. A package
                        // without the helper falls through to the folder below.
                        val import = importPicture(socket, staged, name, index, cancelled, onPercent, onStage, addToPhoto)
                        if (import.taken) {
                            photos++
                            onSent("Saved Photos")
                            continue
                        }
                        // Stopped or unanswered: the picture may be in Saved Photos already, so it is
                        // not copied to DCIM behind iOS's back either.
                        if (import.note) { photoNote = import.message; continue }
                        if (!import.missing) {
                            photoError = import.message
                            continue
                        }
                    }
                    val remoteName = if (place == Place.PHOTOS) nextPhotoName(name) else name
                    val remote = "${dir(place)}/$remoteName"
                    upload(socket, staged, remote, cancelled, onPercent)
                    if (place == Place.PHOTOS) { lastPhoto = remoteName; dcimPhotos++ }
                    if (place == Place.FILES) files++ else photos++
                    onSent(remote)
                }
                if (Place.MUSIC in wanted) {
                    if (cancelled()) return Sent(files, photos, music, musicError)
                    // The library is not a folder: the helper wants the file staged beside a
                    // metadata.plist, in a directory named by an id, and iOS imports it from there.
                    val import = importTrack(socket, staged, name, index, cancelled, onPercent, onStage, onSent, addToMusic)
                    when {
                        import.taken -> music++
                        import.note -> musicNote = import.message
                        else -> musicError = import.message
                    }
                }
                onPercent(100)
            } finally {
                staged.delete()
            }
        }
        // Photos is not a folder the app writes to and forgets: iOS builds its own library, so say
        // whether the picture is really in the folder, and when it will be on the screen.
        if (dcimPhotos > 0 && photoNote == null) photoNote = runCatching {
            val names = apps.files(socket, REMOTE_PHOTOS)
            val landed = lastPhoto
            if (landed != null && landed !in names)
                "The picture never reached $REMOTE_PHOTOS: the folder holds ${names.size} files."
            else "iOS reads this folder when it starts: stop the device and start it again to see the picture."
        }.getOrNull()
        return Sent(files, photos, music, musicError, photoNote, photoError, musicNote)
    }

    /** The first free number in Photos' camera roll: the highest IMG_nnnn there plus one. */
    private fun nextPhotoNumber(socket: String): Int {
        val highest = apps.files(socket, REMOTE_PHOTOS)
            .mapNotNull { PHOTO_NAME.matchEntire(it)?.groupValues?.get(1)?.toIntOrNull() }
            .maxOrNull() ?: 0
        return maxOf(highest + 1, 1000)
    }

    /** The name Photos reads: IMG_0001.JPG, the picture's own extension in capitals. */
    private fun photoName(name: String, number: Int): String {
        val dot = name.lastIndexOf('.')
        val extension = if (dot in 1 until name.length - 1) name.substring(dot + 1).uppercase() else "JPG"
        return "IMG_%04d.%s".format(number, extension)
    }

    private val PHOTO_NAME = Regex("IMG_(\\d{1,9})\\.[A-Za-z0-9]{1,5}")

    private fun dir(place: Place): String = when (place) {
        Place.FILES -> REMOTE_DIR
        Place.PHOTOS -> REMOTE_PHOTOS
        Place.MUSIC -> REMOTE_STAGING
    }

    /**
     * Stages one track for the guest helper and asks it to add the track to the library: the file
     * under a plain component name, a metadata.plist beside it, then the staging id. "" when iOS
     * took it, else what to show -- a track whose headers don't give a length is refused here,
     * because the helper will not import one without it.
     */
    private fun importTrack(socket: String, staged: File, name: String, index: Int, cancelled: () -> Boolean,
                            onPercent: (Int) -> Unit, onStage: (String) -> Unit, onSent: (String) -> Unit,
                            addToMusic: (String, () -> Boolean) -> Import): Import {
        val duration = MusicMetadata.durationMs(staged, name)
            ?: return Import.refused("$name: its headers don't say how long it is, so Music can't take it.")
        val id = "un1box-" + System.currentTimeMillis() + "-" + index
        val folder = "$REMOTE_STAGING/$id"
        val stagedName = MusicMetadata.component(name)
        upload(socket, staged, "$folder/$stagedName", cancelled, onPercent)
        onSent("$folder/$stagedName")
        val tags = MusicMetadata.tags(staged, name)
        val plist = File(staged.parentFile, "metadata.plist")
        try {
            plist.writeText(MusicMetadata.plist(stagedName, tags.title, tags.artist, tags.album, duration))
            upload(socket, plist, "$folder/metadata.plist", cancelled, onPercent)
        } finally {
            plist.delete()
        }
        // The upload is over and the library is the device's own work now: say so, or a helper that
        // takes a while reads as a frozen 100%.
        onStage("Adding $name to Music…")
        return addToMusic(id, cancelled)
    }

    /**
     * Stages one picture where the helper reads it (image.jpg inside a folder named by an id) and
     * asks iOS to save it to Saved Photos: itphoto refuses anything that is not a baseline JPEG of at
     * most 2048 pixels a side, and says so.
     */
    private fun importPicture(socket: String, staged: File, name: String, index: Int, cancelled: () -> Boolean,
                              onPercent: (Int) -> Unit, onStage: (String) -> Unit,
                              addToPhoto: (String, () -> Boolean) -> Import): Import {
        val id = "un1box-photo-" + System.currentTimeMillis() + "-" + index
        upload(socket, staged, "$REMOTE_STAGING/$id/image.jpg", cancelled, onPercent)
        onStage("Saving $name to Photos…")
        return addToPhoto(id, cancelled)
    }

    /** JPEG is what the photo library's importer reads; anything else still goes to the folder. */
    private fun isJpeg(name: String, mime: String?): Boolean {
        if (mime != null && mime.isNotEmpty()) return mime.equals("image/jpeg", true)
        val dot = name.lastIndexOf('.')
        if (dot < 0) return false
        return name.substring(dot + 1).lowercase() in setOf("jpg", "jpeg")
    }

    private fun upload(socket: String, staged: File, remote: String, cancelled: () -> Boolean, onPercent: (Int) -> Unit) {
        apps.push(socket, staged, remote, timeoutSeconds = 1800, cancelled = cancelled) { event ->
            val percent = event.optInt("percent", -1)
            if (percent >= 0 && event.optString("phase") == "upload") onPercent(percent)
        }
    }
}
