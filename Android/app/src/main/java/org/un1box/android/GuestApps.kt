package org.un1box.android

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/** One app the guest has, as its installer lists it. */
/** SpringBoard and the guest agent's result for an app launch; null means it opened successfully. */
internal fun validGuestText(text: String): Boolean = text.isNotEmpty() && text.toByteArray(Charsets.UTF_8).size < 4096

internal fun guestLaunchError(state: Int, status: Int, output: String?): String? = when {
    state == 2 && status == 0 -> null
    state == 5 -> "iOS didn't answer in time. Try again."
    status == -13 || status == 3 -> "iOS is locked. Unlock it first."
    status == 7 -> "iOS doesn't have that app any more. Refresh the list."
    status == 6 -> "iOS is still opening another app. Try again."
    !output.isNullOrBlank() -> "iOS didn't open it: " + output.trim().trimEnd('.') + "."
    else -> "SpringBoard didn't open the app (error $status)."
}

data class InstalledApp(
    val bundleId: String, val name: String?, val build: String?, val shortVersion: String?,
    /** What the installer said beyond the version: "User" or "System", where the app is, its data folder. */
    val kind: String? = null, val container: String? = null, val executable: String? = null,
    /** Where the bundle is on the guest: /Applications/X.app, or the older /var/mobile/Applications/<uuid>/X.app. */
    val path: String? = null, val icon: String? = null,
) {
    /** What the app calls its version, which is what the store's version numbers match (the build number can be anything). */
    val version get() = shortVersion ?: build
    val title get() = name ?: bundleId

    /** The letter an app without a readable icon shows instead: two letters read better than one. */
    val initials: String
        get() = title.trim().split(" ", "·", "-").filter { it.isNotEmpty() }.take(2)
            .map { it.first().uppercaseChar() }.joinToString("").ifEmpty { "?" }
}

/** One row of a guest folder: a name, whether it is a folder, and a file's size in bytes. */
data class GuestEntry(val name: String, val dir: Boolean, val size: Long) {
    /** What a file browser shows on the right of a file's name. */
    val sizeText: String
        get() = when {
            dir -> ""
            size < 0 -> ""
            size < 1024 -> "$size B"
            size < 1024 * 1024 -> "${size / 1024} KB"
            size < 1024L * 1024 * 1024 -> String.format("%.1f MB", size / (1024.0 * 1024.0))
            else -> String.format("%.2f GB", size / (1024.0 * 1024.0 * 1024.0))
        }
}

/**
 * Runs the bundled app-service helper (liblt_appservice.so, libimobiledevice over the
 * :engine worker's private usbmux socket) as a finite child process. One request per process:
 * a stuck library call can only hang that child, which the deadline kills.
 */
internal class GuestApps(private val context: Context) {
    class Failure(message: String) : Exception(message)

    /** Words that mark a line as part of the story: what dyld wanted, what killed the app, what failed. */
    private val INTERESTING = listOf("dyld", "libobjc", "SpringBoard", "backboardd", "launchd", "Jetsam", "watchdog",
        "EXC_", "Termination", "code signature", "sandbox", "assert", "abnormal", "not found", "no such file",
        "unable to", "failed", "error")

    private fun decodeHex(hex: String): ByteArray {
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            val high = hex[i * 2].digitToIntOrNull(16) ?: return out.copyOf(i)
            val low = hex[i * 2 + 1].digitToIntOrNull(16) ?: return out.copyOf(i)
            out[i] = ((high shl 4) or low).toByte()
        }
        return out
    }

    private val helper get() = File(context.applicationInfo.nativeLibraryDir, "liblt_appservice.so")
    val available get() = helper.canExecute()

    /**
     * Puts one file of the phone's into the guest, over AFC, and returns the guest path it is at.
     *
     * The Jailbreak tab's .deb: it is downloaded here (a modern TLS stack and the phone's own
     * connection) and staged in the guest's AutoInstall folder, which the guest's own Cydia startup
     * job installs from at its next boot -- nothing has to be executed in the guest, and a device
     * without afc2 is served over the media partition's own file service.
     */
    fun push(socket: String, local: File, remotePath: String, timeoutSeconds: Long = 600,
             cancelled: () -> Boolean = { false }, event: (JSONObject) -> Unit = {}): JSONObject {
        if (!local.isFile || local.length() == 0L) throw Failure("The package is not downloaded.")
        return run(socket, listOf("push", "--local", local.absolutePath, "--remote", remotePath),
            timeoutSeconds, cancelled, event)
    }

    /**
     * The names in one folder of the guest, so the caller can pick one that is free: Photos shows
     * pictures numbered the way its camera numbers them, and a send must not guess a name that is
     * already there.
     */
    fun files(socket: String, remotePath: String, timeoutSeconds: Long = 60,
              cancelled: () -> Boolean = { false }, event: (JSONObject) -> Unit = {}): List<String> {
        val result = run(socket, listOf("files", "--remote", remotePath), timeoutSeconds, cancelled, event)
        val names = result.optJSONArray("names") ?: return emptyList()
        return (0 until names.length()).mapNotNull { names.optString(it).takeIf { name -> name.isNotEmpty() } }
    }

    /**
     * What is in one folder of the guest, folders and files apart: the browser has to know which a
     * name is before it can open anything, and the helper answers that in the same listing it
     * already reads ([files]) instead of one call per row.
     */
    fun entries(socket: String, remotePath: String, timeoutSeconds: Long = 60,
                cancelled: () -> Boolean = { false }, event: (JSONObject) -> Unit = {}): List<GuestEntry> {
        val result = run(socket, listOf("files", "--remote", remotePath), timeoutSeconds, cancelled, event)
        val rows = result.optJSONArray("entries")
        if (rows != null) {
            return (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }
                .mapNotNull { row ->
                    val name = row.optString("name")
                    name.takeIf { it.isNotEmpty() }?.let { GuestEntry(it, row.optBoolean("dir"), row.optLong("size")) }
                }
                .sortedWith(compareByDescending<GuestEntry> { it.dir }.thenBy { it.name.lowercase() })
        }
        // A helper from before this listing existed: the names are still true, a name's kind is not.
        val names = result.optJSONArray("names") ?: return emptyList()
        return (0 until names.length()).mapNotNull { names.optString(it).takeIf { name -> name.isNotEmpty() } }
            .map { GuestEntry(it, false, -1) }
            .sortedBy { it.name.lowercase() }
    }

    /**
     * Takes one file of the guest's onto the phone, over AFC: the other direction of [push], and how
     * the Jailbreak tab learns what a device already has (dpkg's own status file).
     */
    fun pull(socket: String, remotePath: String, local: File, timeoutSeconds: Long = 120,
             cancelled: () -> Boolean = { false }, event: (JSONObject) -> Unit = {}): JSONObject {
        local.parentFile?.mkdirs()
        return run(socket, listOf("pull", "--local", local.absolutePath, "--remote", remotePath),
            timeoutSeconds, cancelled, event)
    }

    /** Streams each JSON event to [event]; returns the final "result" object or throws its "error". */
    fun run(socket: String, args: List<String>, timeoutSeconds: Long, cancelled: () -> Boolean = { false }, event: (JSONObject) -> Unit = {}): JSONObject {
        if (!available) throw Failure("Guest app services are not included in this build.")
        val process = ProcessBuilder(listOf(helper.absolutePath) + args.take(1) + listOf("--socket", socket) + args.drop(1))
            .redirectErrorStream(true).start()
        process.outputStream.close()
        val watchdog = Thread({
            try {
                // Polled, so a cancelled request stops within a quarter second.
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds)
                while (!process.waitFor(250, TimeUnit.MILLISECONDS)) {
                    if (cancelled() || System.nanoTime() > deadline) { process.destroyForcibly(); break }
                }
            } catch (_: InterruptedException) { }
        }, "guest-apps-watchdog").apply { isDaemon = true; start() }
        var result: JSONObject? = null; var error: String? = null; var lastLine = ""
        try {
            process.inputStream.bufferedReader().useLines { lines ->
                for (line in lines) {
                    if (line.isBlank()) continue
                    lastLine = line.take(300)
                    val value = try { JSONObject(line) } catch (_: org.json.JSONException) { continue }
                    value.optJSONObject("result")?.let { result = it }
                    if (value.has("error")) error = value.optString("error")
                    event(value)
                }
            }
            val code = process.waitFor()
            // A helper may report an attempt it recovered from before the result it produced -- the
            // file service it asked for first, then the one that answered, or afc2 against a device
            // that only has the media partition's. The result is what counts.
            if (result == null) error?.let { throw Failure(it) }
            if (code != 0 || result == null) throw Failure(if (code == 137 || code == 9) "The guest did not answer in time; the result is unconfirmed."
                else "Guest app service exited ($code) without a result. ${lastLine}".trim())
            return result!!
        } finally { watchdog.interrupt(); process.destroy() }
    }

    fun target(socket: String): StoreTarget {
        var target: StoreTarget? = null
        run(socket, listOf("info"), 60) { e -> e.optJSONObject("target")?.let { target = StoreTarget.of(it.getString("product_type"), it.getString("ios")) } }
        return target ?: throw Failure("The guest did not report its device type.")
    }

    /** The apps the user added (not Apple's own), by name. */
    fun installedApps(socket: String): List<InstalledApp> {
        val apps = run(socket, listOf("list"), 90).optJSONArray("apps") ?: return emptyList()
        return (0 until apps.length()).mapNotNull { apps.optJSONObject(it) }.filter { it.optString("bundle_id").isNotEmpty() }
            .map { app ->
                InstalledApp(app.optString("bundle_id"), app.text("name"), app.text("version"), app.text("short_version"),
                    kind = app.text("ApplicationType"), container = app.text("Container"),
                    executable = app.text("CFBundleExecutable"), path = app.text("Path"),
                    icon = app.text("CFBundleIconFiles"))
            }
            .sortedBy { it.title.lowercase() }
    }

    /**
     * The picture the app ships, read out of its own bundle over the file service, and null when it
     * cannot be had. A system app lives on the system volume, which only afc2 reaches: on a device
     * without a jailbreak every name here misses, and the tile keeps the app's letters -- which is
     * what it drew before this existed, so a miss is not an error and is not reported as one.
     */
    fun icon(socket: String, app: InstalledApp, timeoutSeconds: Long = 20): ByteArray? {
        val bundle = app.path?.trimEnd('/')?.takeIf { it.isNotEmpty() } ?: return null
        // A device whose bundles are out of reach for good (no afc2) is asked once, not once per app.
        if (iconsUnreachable == socket) return null
        val cache = File(context.cacheDir, "guest-icons").apply { mkdirs() }
        for (name in iconNames(app.icon)) {
            // keyed by version too: an updated app has a new picture
            val target = File(cache, ("${app.bundleId}-${app.version ?: "0"}-$name").replace('/', '_'))
            if (target.isFile && target.length() > 0L) return target.takeIf { it.length() <= MAX_ICON }?.readBytes()
            val attempt = runCatching { pull(socket, "$bundle/$name", target, timeoutSeconds) }
            val reason = attempt.exceptionOrNull()?.message ?: ""
            if (reason.contains("No file service answered")) iconsUnreachable = socket
            val pulled = attempt.isSuccess && target.isFile && target.length() in 1..MAX_ICON && looksLikeImage(target)
            if (pulled) return target.readBytes()
            target.delete()
        }
        return null
    }

    /** The names an app's icon goes by: its own icon-file name first, then the stock ones. */
    private fun iconNames(icon: String?): List<String> {
        val base = icon?.trim()?.takeIf { it.isNotEmpty() } ?: "Icon"
        val own = if (base.endsWith(".png")) listOf(base) else listOf("$base.png", "$base@2x.png", "$base~iphone.png")
        return (own + listOf("Icon@2x.png", "Icon.png", "Icon-72.png", "Icon-114.png", "Icon60x60@2x.png")).distinct()
    }

    /** A PNG or a JPEG, so a name the guest answered with something else is not handed to a decoder. */
    private fun looksLikeImage(file: File): Boolean {
        val head = ByteArray(8)
        val read = file.inputStream().use { it.read(head) }
        val png = read >= 8 && head[0] == 0x89.toByte() && head[1] == 'P'.code.toByte() && head[2] == 'N'.code.toByte()
        val jpeg = read >= 3 && head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte()
        return png || jpeg
    }

    /** The socket whose guest has no service that reaches app bundles: its tiles keep their letters. */
    @Volatile private var iconsUnreachable: String? = null

    private companion object { const val MAX_ICON = 1048576L }   /* 1 MB: an icon is never near it */

    /** The guest's newest crash report: (file name, the report's description text), or null if it has none. */
    fun lastCrash(socket: String, timeoutSeconds: Long = 60): Pair<String, String>? {
        val result = run(socket, listOf("crashlog"), timeoutSeconds)
        val name = if (result.isNull("name")) return null else result.optString("name")
        val text = result.optString("text")
        // .plist reports wrap the human-readable report in a <string> under "description".
        val body = Regex("<key>description</key>\\s*<string>(.*?)</string>", RegexOption.DOT_MATCHES_ALL).find(text)?.groupValues?.get(1)
            ?.replace("&lt;", "<")?.replace("&gt;", ">")?.replace("&amp;", "&") ?: text
        return name to body
    }

    /**
     * Up to [seconds] of the guest's own system log, trimmed to the lines that explain a launch: dyld's
     * complaints, SpringBoard or the kernel killing an app, a missing service. This is the channel an app writes
     * to in the seconds before iOS writes its crash report, and the only one that shows a launch that never got
     * far enough to crash. Its chunks arrive hex-encoded with NUL separators, so a line may span two of them.
     */
    fun guestLog(socket: String, seconds: Int, cancelled: () -> Boolean = { false }, progress: (Int) -> Unit = {}): String {
        val text = StringBuilder()
        run(socket, listOf("syslog", "--seconds", seconds.toString()), seconds + 30L, cancelled) { event ->
            event.optJSONObject("syslog_chunk")?.optString("hex")?.takeIf { it.isNotEmpty() }?.let { hex ->
                text.append(String(decodeHex(hex), Charsets.UTF_8))
                // Bounded: an idle launch prints little, a busy one prints faster than anything reads it.
                if (text.length > 512 * 1024) text.delete(0, text.length - 256 * 1024)
                progress(text.length)
            }
        }
        val lines = text.toString().split('\u0000').flatMap { it.split('\n') }.map { it.trim() }.filter { it.isNotEmpty() }
        val explained = lines.filter { line -> INTERESTING.any { line.contains(it, ignoreCase = true) } }
        val chosen = if (explained.size > 60) explained.takeLast(60) else explained
        return if (chosen.isNotEmpty()) chosen.joinToString("\n") else lines.takeLast(40).joinToString("\n")
    }

    /** Removes the app and its data from the guest; the guest's installer answers once both are gone. */
    fun uninstall(socket: String, bundleId: String): JSONObject = run(socket, listOf("uninstall", "--bundle-id", bundleId), 120)

    fun install(socket: String, ipa: File, bundleId: String, cancelled: () -> Boolean, event: (JSONObject) -> Unit): JSONObject =
        run(socket, listOf("install", "--ipa", ipa.absolutePath, "--bundle-id", bundleId), 900, cancelled, event)
}
