package org.un1box.android

import android.os.SystemClock

/**
 * What one library import came back with: the device took it, there was nothing to run it with (the
 * guest package for this device has no helper), or it refused and said why.
 */
class Import(val taken: Boolean, val missing: Boolean, val message: String) {
    companion object {
        val TAKEN = Import(true, false, "")
        fun missing(message: String) = Import(false, true, message)
        fun refused(message: String) = Import(false, false, message)
    }
}

/**
 * The device's own Media library takes a file the host has already uploaded, through the guest agent:
 * the agent hands the path to iOS's framework, which writes iTunesDB, the artwork cache and the photo
 * library itself, exactly as a sync would. The host never writes a database, so a mistake here can't
 * leave a broken Music or Photos behind.
 *
 * The id is all that travels: the runtime builds the helper's argv from it, so no path of the host's
 * ever reaches a shell in the guest -- and the agent's spawn needs no shell at all, which a stock
 * guest does not have. A package without the helper answers -ENOENT, reported as [Import.missing] so
 * the caller can fall back to what that device can do.
 *
 * Called off the main thread. [importMusic] takes a staged track and its metadata.plist,
 * [importPhoto] a staged picture (baseline JPEG, saved as image.jpg).
 */
internal fun importMusic(engine: IEngine?, stagingId: String): Import =
    runImport(engine, GuestFiles.IMPORT_MEDIA, stagingId,
        "Music needs the guest's own importer, and this device doesn't have it.",
        "iOS didn't add the track")

internal fun importPhoto(engine: IEngine?, stagingId: String): Import =
    runImport(engine, GuestFiles.IMPORT_PHOTO, stagingId,
        "Photos needs the guest's own importer, and this device doesn't have it.",
        "iOS didn't add the picture")

private fun runImport(engine: IEngine?, operation: Int, stagingId: String, missing: String, what: String): Import {
    val worker = engine ?: return Import.refused(if (operation == GuestFiles.IMPORT_PHOTO)
        "Start the device before adding pictures." else "Start the device before adding music.")
    return try {
        val request = worker.guestRequest(operation, stagingId, 120_000)
        val refusal = request.getString("error").orEmpty()
        if (refusal.isNotEmpty()) return if (refusal.contains("unsupported", true))
            Import.missing("The device's guest tools can't do this yet: they need a newer guest package.")
        else Import.refused("$what: $refusal")
        val id = request.getLong("requestId")
        val deadline = SystemClock.uptimeMillis() + 125_000
        while (SystemClock.uptimeMillis() < deadline) {
            val poll = worker.guestPoll(id)
            val state = poll.getInt("state")
            if (state >= 2) {
                runCatching { worker.guestCancel(id) }
                val status = poll.getInt("guestStatus")
                val said = poll.getString("output")?.trim().orEmpty()
                // A negative status is the agent's own errno, not the helper's exit code: -2 is ENOENT,
                // "the thing to run is not there", which is what a package without the helper answers.
                return when {
                    state == 2 && status == 0 -> Import.TAKEN
                    status == -2 || status == -20 -> Import.missing(missing)
                    status < 0 -> Import.refused("$what (guest tools failed: $status).")
                    said.isNotEmpty() -> Import.refused(said)
                    else -> Import.refused("$what (helper exit $status).")
                }
            }
            Thread.sleep(100)
        }
        runCatching { worker.guestCancel(id) }
        Import.refused("iOS didn't answer in time.")
    } catch (e: Exception) {
        Import.refused(e.message ?: "The guest worker is unavailable.")
    }
}
