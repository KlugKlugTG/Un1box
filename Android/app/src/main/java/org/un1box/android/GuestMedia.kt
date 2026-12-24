package org.un1box.android

import android.os.SystemClock

/**
 * The device's own Music library takes a file the host has already uploaded, through the guest
 * agent (`LT_GUEST_IMPORT_MEDIA`): the agent hands the path to iOS's MediaLibrary, which writes
 * iTunesDB, iTunesCDB and the artwork cache itself, exactly as a sync would. The host never writes
 * the library database, so a mistake here can't leave a broken Music app behind.
 *
 * Audio only, and the id is all that travels: the runtime builds the helper's own command line from
 * it, so no path of the host's ever reaches a shell in the guest. An agent older than the operation answers LT_UNSUPPORTED, which is
 * reported as guest tools that are too old rather than as a track the device refused.
 *
 * Called off the main thread; returns "" when iOS took the track, else what to show.
 */
internal fun importMusic(engine: IEngine?, stagingId: String): String {
    val worker = engine ?: return "Start the device before adding music."
    return try {
        val request = worker.guestRequest(GuestFiles.IMPORT_MEDIA, stagingId, 120_000)
        val refusal = request.getString("error").orEmpty()
        if (refusal.isNotEmpty()) return if (refusal.contains("unsupported", true))
            "The device's guest tools can't add to Music yet: they need a newer guest package."
        else "iOS didn't take the track: $refusal"
        val id = request.getLong("requestId")
        val deadline = SystemClock.uptimeMillis() + 125_000
        while (SystemClock.uptimeMillis() < deadline) {
            val poll = worker.guestPoll(id)
            val state = poll.getInt("state")
            if (state >= 2) {
                runCatching { worker.guestCancel(id) }
                val status = poll.getInt("guestStatus")
                val said = poll.getString("output")?.trim().orEmpty()
                // A negative status is not the helper's exit code but the agent's own errno: -2 is
                // ENOENT, "the thing to run is not there", which is what a guest without the
                // package's importer answers.
                return when {
                    state == 2 && status == 0 -> ""
                    status == -2 || status == -20 -> "Music needs the guest's own importer, and this device doesn't have it."
                    status < 0 -> "iOS didn't add the track (guest tools failed: $status)."
                    said.isNotEmpty() -> said
                    else -> "iOS didn't add the track (helper exit $status)."
                }
            }
            Thread.sleep(100)
        }
        runCatching { worker.guestCancel(id) }
        "iOS didn't answer in time."
    } catch (e: Exception) {
        e.message ?: "The guest worker is unavailable."
    }
}
