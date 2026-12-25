package org.un1box.android

import android.content.Context
import android.system.Os
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeParseException

/**
 * How the guest reaches the network. The guest itself only ever sees an HTTP proxy: the engine forwards
 * `10.0.2.100:3128` to a private Unix socket, and what answers there decides everything else (docs/NETWORK.md).
 *
 * Public because `AppSettings` holds one, and a public property cannot expose an internal type.
 */
enum class GuestNetworkMode(val label: String) {
    /** Nothing leaves the guest: every request through the proxy is refused at once. */
    OFF("Off"),
    /** The live internet, through this phone. */
    DIRECT("Direct"),
    /** A dated capture of the web, through the same proxy. */
    ARCHIVE("Archive"),
}

/** The settings one boot runs with; read from the same preferences the Settings page writes. */
internal data class GuestNetwork(val mode: GuestNetworkMode, val archiveDate: String, val localNetwork: Boolean) {
    companion object {
        fun read(context: Context): GuestNetwork {
            val prefs = context.getSharedPreferences("ui", Context.MODE_PRIVATE)
            val mode = prefs.getString("networkMode", null)
                ?.let { name -> GuestNetworkMode.entries.firstOrNull { it.name == name } } ?: GuestNetworkMode.OFF
            return GuestNetwork(mode, prefs.getString("networkArchiveDate", "") ?: "",
                prefs.getBoolean("networkLocalNetwork", false))
        }

        /** The date an archive starts on when none was chosen: the day the first iPhone went on sale. */
        const val DEFAULT_DATE = "2007-06-29"

        /**
         * Whether [text] is a date the archive can serve: `YYYY-MM-DD`, a real calendar day, from 1996 (the first
         * Wayback captures) to today. The proxy's own rule, checked here so a typo is refused before it is saved.
         */
        fun validDate(text: String): Boolean {
            if (!Regex("""\d{4}-\d{2}-\d{2}""").matches(text)) return false
            val day = try {
                LocalDate.parse(text)
            } catch (_: DateTimeParseException) {
                return false
            }
            return !day.isBefore(LocalDate.of(1996, 1, 1)) && !day.isAfter(LocalDate.now())
        }
    }
}

/**
 * The guest's egress for one boot.
 *
 * The proxy is created the first time a boot has one in its build ([present]) and then serves this device's private
 * socket for the whole session: a mode is a policy of the proxy, not whether it exists. That is what makes switching
 * modes live possible, and it keeps the guest's remembered proxy from ever pointing at a socket nobody answers on --
 * a forward to nothing is worse than no forward at all, and the engine is told about the socket only once it listens.
 *
 * The proxy lives in the device's own private folder: the CA's key never leaves it, and only the public certificate
 * goes to the guest.
 */
internal object NetworkSession {
    /** Whether this build carries the proxy at all (it needs OpenSSL for the APK's ABI: `-PnetworkDeps`). */
    val present: Boolean by lazy { runCatching { NetworkNative.present() }.getOrDefault(false) }

    private var handle = 0L

    /** The private folder this device's proxy lives in. */
    fun directory(context: Context, recordId: String) = File(context.filesDir, "library/records/$recordId/network")

    /** The socket the engine forwards the guest's proxy address to: one path per device. */
    fun socket(context: Context, recordId: String) = File(directory(context, recordId), "proxy.sock")

    /**
     * Starts the proxy for this boot's settings and puts its socket where the engine reads it. Called before the engine
     * starts. Returns "" when there is nothing to report, else why the proxy is not serving.
     */
    fun begin(context: Context, recordId: String): String {
        val network = GuestNetwork.read(context)
        if (!present) {
            // No proxy in this build: the guest keeps the plain NAT the engine makes for it.
            announce("")
            return ""
        }
        if (handle != 0L) return apply(context, network)
        val directory = directory(context, recordId).apply { mkdirs() }
        val socket = socket(context, recordId).absoluteFile
        // Creating a proxy in off mode is not a thing (it has no identity to serve), so it is made in the mode it
        // would serve and told to be off before it listens: nothing can reach it in between.
        val createMode = if (network.mode == GuestNetworkMode.OFF) GuestNetworkMode.DIRECT.ordinal else network.mode.ordinal
        val created = runCatching {
            NetworkNative.create(directory.absolutePath, createMode, network.archiveDate, network.localNetwork)
        }.getOrElse { arrayOf(it.message ?: "The proxy could not be created", "0") }
        val error = created.getOrElse(0) { "" }
        val made = created.getOrElse(1) { "0" }
        if (made == "0") {
            announce("")
            return error.ifEmpty { "The proxy could not be created" }
        }
        handle = made.toLong()
        if (network.mode == GuestNetworkMode.OFF) NetworkNative.configure(handle, GuestNetworkMode.OFF.ordinal,
            network.archiveDate, network.localNetwork)
        val listening = runCatching { NetworkNative.listen(handle, socket.path) }
            .getOrElse { it.message ?: "The proxy could not listen for the guest" }
        if (listening.isNotEmpty()) {
            stop()
            return listening
        }
        announce(socket.path)
        return ""
    }

    /**
     * Applies settings to the proxy already serving the guest: connections not yet made take them, the socket stays, and
     * the guest needs no new setup. "" when it worked.
     */
    fun apply(context: Context, network: GuestNetwork = GuestNetwork.read(context)): String {
        if (!present) return ""
        if (handle == 0L) return "the proxy is not running"
        return runCatching {
            NetworkNative.configure(handle, network.mode.ordinal, network.archiveDate, network.localNetwork)
        }.getOrElse { it.message ?: "The proxy refused the settings" }
    }

    /** Stops the listener and takes the socket away from the engine: the guest has nowhere to go again. */
    fun stop() {
        announce("")
        if (handle == 0L) return
        runCatching { NetworkNative.destroy(handle) }
        handle = 0L
    }

    /** The public CA certificate (DER) the guest's trust store is given, empty when the proxy is not running. */
    fun certificate(): ByteArray =
        if (handle == 0L) ByteArray(0) else runCatching { NetworkNative.certificate(handle) }.getOrDefault(ByteArray(0))

    /** [connections, active, completed, failed, last_result_error], for the page that shows what the guest is doing. */
    fun activity(): LongArray =
        if (handle == 0L) LongArray(5) else runCatching { NetworkNative.activity(handle) }.getOrDefault(LongArray(5))

    /** The engine reads `LT_GUESTFWD` when it builds its machine (`Portable/src/Storage.cpp`): a path, or nothing. */
    private fun announce(path: String) {
        Os.setenv("LT_GUESTFWD", path, true)
    }
}
