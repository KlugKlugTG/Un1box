package org.un1box.android

import android.os.SystemClock

/**
 * What one library import came back with: the device took it, there was nothing to run it with (the
 * guest package for this device has no helper), or it refused and said why.
 *
 * [note] is the fourth answer, and not a failure: stopped by the user, or the device never said. The
 * helper usually does its work in the first second and iOS shows the result a moment later, so "no
 * answer yet" is said without claiming either outcome.
 */
class Import(val taken: Boolean, val missing: Boolean, val message: String, val note: Boolean = false) {
    companion object {
        val TAKEN = Import(true, false, "")
        fun missing(message: String) = Import(false, true, message)
        fun refused(message: String) = Import(false, false, message)
        fun noted(message: String) = Import(false, false, message, note = true)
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
 * [importPhoto] a staged picture (baseline JPEG, saved as image.jpg). [cancelled] is asked between
 * polls: a helper that never answers must not make the app's Stop do nothing.
 */
internal fun importMusic(engine: IEngine?, stagingId: String, cancelled: () -> Boolean = { false }): Import =
    runImport(engine, GuestFiles.IMPORT_MEDIA, stagingId, cancelled,
        "Music needs the guest's own importer, and this device doesn't have it.",
        "iOS didn't add the track", "Music")

internal fun importPhoto(engine: IEngine?, stagingId: String, cancelled: () -> Boolean = { false }): Import =
    runImport(engine, GuestFiles.IMPORT_PHOTO, stagingId, cancelled,
        "Photos needs the guest's own importer, and this device doesn't have it.",
        "iOS didn't add the picture", "Photos")

private fun runImport(engine: IEngine?, operation: Int, stagingId: String, cancelled: () -> Boolean,
                      missing: String, what: String, place: String): Import {
    val worker = engine ?: return Import.refused(if (operation == GuestFiles.IMPORT_PHOTO)
        "Start the device before adding pictures." else "Start the device before adding music.")
    var id = 0L
    val stopped = "Stopped. If iOS had already begun, it may still show it in a moment."
    val silent = "The device didn't answer in time: $place may still show it in a moment."
    fun done(result: Import): Import { id = 0; return result }
    return try {
        val request = worker.guestRequest(operation, stagingId, 120_000)
        val refusal = request.getString("error").orEmpty()
        if (refusal.isNotEmpty()) return if (refusal.contains("unsupported", true))
            Import.missing("The device's guest tools can't do this yet: they need a newer guest package.")
        else if (refusal.contains("already pending", true))
            Import.refused("$what: the device is still busy with an earlier import. Stop the device and start it again.")
        else Import.refused("$what: $refusal")
        id = request.getLong("requestId")
        // The runtime stops waiting on its own at 65 s; a little more here only lengthens the wait,
        // never the answer, and the polls are what notice both the reply and its absence.
        val deadline = SystemClock.uptimeMillis() + 70_000
        while (SystemClock.uptimeMillis() < deadline) {
            if (cancelled()) { runCatching { worker.guestCancel(id) }; return done(Import.noted(stopped)) }
            val poll = worker.guestPoll(id)
            val state = poll.getInt("state")
            if (state >= 2) {
                runCatching { worker.guestCancel(id) }
                val status = poll.getInt("guestStatus")
                val said = poll.getString("output")?.trim().orEmpty()
                // A negative status is the agent's own errno, not the helper's exit code: -2 is ENOENT,
                // "the thing to run is not there", which is what a package without the helper answers.
                return done(when {
                    state == 2 && status == 0 -> Import.TAKEN
                    status == -2 || status == -20 -> Import.missing(missing)
                    // The agent's own child deadline (-110) and our own timeout (state 5): the helper
                    // was cut off, not refused, and the library often keeps what it wrote by then.
                    state == 5 || status == -110 -> Import.noted(silent)
                    // itphoto says this only past a receipt that the picture was saved: on iOS 4 its
                    // own asset lookup never answers, so the picture is in Saved Photos already.
                    operation == GuestFiles.IMPORT_PHOTO && said.contains("cannot inspect the saved photo") -> Import.TAKEN
                    status < 0 -> Import.refused("$what (guest tools failed: $status).")
                    said.isNotEmpty() -> Import.refused(said)
                    else -> Import.refused("$what (helper exit $status).")
                })
            }
            Thread.sleep(100)
        }
        runCatching { worker.guestCancel(id) }
        done(Import.noted(silent))
    } catch (e: Exception) {
        // A poll that failed leaves the request pending in the runtime; cancel it, or the next import
        // would be refused as "already pending".
        if (id != 0L) runCatching { worker.guestCancel(id) }
        id = 0
        Import.refused(e.message ?: "The guest worker is unavailable.")
    }
}
