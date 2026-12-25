package org.un1box.android

import android.content.Context
import android.system.Os
import java.io.File

/**
 * How the guest reaches the network. The guest itself only ever sees an HTTP proxy: the engine forwards
 * `10.0.2.100:3128` to a private Unix socket, and what answers there decides everything else (docs/NETWORK.md).
 *
 * Public because `AppSettings` holds one, and a public property cannot expose an internal type.
 */
enum class GuestNetworkMode(val label: String) {
    /** Nothing listens on the guest's socket: it has nowhere to go. */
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
    }
}

/**
 * The guest's egress for one boot.
 *
 * The socket path is handed to the engine on every boot whatever the mode is, so networking can be turned on later in
 * the session without a restart. The proxy itself is created lazily, on the first boot that has networking on: with
 * the mode off nothing listens on the socket, and a guest that tries anyway is refused rather than left hanging.
 *
 * The proxy is created in the device's own private folder -- the CA's key never leaves it, and only the public
 * certificate goes to the guest.
 */
internal object NetworkSession {
    /** Whether this build carries the proxy at all. */
    val present: Boolean by lazy { runCatching { NetworkNative.present() }.getOrDefault(false) }

    private var handle = 0L

    /** The private folder this device's proxy lives in. */
    fun directory(context: Context, recordId: String) = File(context.filesDir, "library/records/$recordId/network")

    /** The socket the engine forwards the guest's proxy address to: one path per device, replaced when it listens. */
    fun socket(context: Context, recordId: String) = File(directory(context, recordId), "proxy.sock")

    /**
     * Puts the socket path where the engine reads it (`LT_GUESTFWD`, Portable/src/Storage.cpp), before the engine is
     * started. Done for every mode: the forward has to exist before a mode can be switched on live.
     */
    fun announce(context: Context, recordId: String): File {
        val socket = socket(context, recordId)
        socket.parentFile?.mkdirs()
        Os.setenv("LT_GUESTFWD", socket.absolutePath, true)
        return socket
    }

    /** Starts the proxy for this boot's settings, or re-applies them. Returns "" when it runs, else why it does not. */
    fun start(context: Context, recordId: String): String {
        val network = GuestNetwork.read(context)
        if (network.mode == GuestNetworkMode.OFF) {
            stop()
            return ""
        }
        if (!present) return "This build has no proxy"
        val mode = if (network.mode == GuestNetworkMode.DIRECT) 1 else 2
        if (handle == 0L) {
            val directory = directory(context, recordId).apply { mkdirs() }
            val created = runCatching {
                NetworkNative.create(directory.absolutePath, mode, network.archiveDate, network.localNetwork)
            }.getOrElse { arrayOf(it.message ?: "The proxy could not be created", "0") }
            val error = created.getOrElse(0) { "" }
            val made = created.getOrElse(1) { "0" }
            if (made == "0") return error.ifEmpty { "The proxy could not be created" }
            handle = made.toLong()
            val listening = runCatching { NetworkNative.listen(handle, socket(context, recordId).absolutePath) }
                .getOrElse { it.message ?: "The proxy could not listen for the guest" }
            if (listening.isNotEmpty()) {
                stop()
                return listening
            }
            return ""
        }
        return runCatching { NetworkNative.configure(handle, mode, network.archiveDate, network.localNetwork) }
            .getOrElse { it.message ?: "The proxy refused the settings" }
    }

    /** Stops the listener and removes the socket: the guest has nowhere to go again. */
    fun stop() {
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
}
