package org.un1box.android

/**
 * The guest's proxy, as this app reaches it: [network_jni.cpp] over the same C ABI the desktop worker binds
 * (`crates/lighttouch-sys/src/network_abi.h`), so one implementation serves both.
 *
 * Every method exists in every build. [present] says whether this one carries the proxy at all -- it needs OpenSSL 3
 * for the APK's ABI, which the build is handed as `-PnetworkDeps` (docs/NETWORK.md) -- and the rest refuse rather than
 * fail to link when it does not.
 */
internal object NetworkNative {
    init { System.loadLibrary("un1box_jni") }

    external fun present(): Boolean

    /** [error, handle]: error "" when the proxy was made, else what went wrong; the handle is a decimal string. */
    external fun create(directory: String, mode: Int, date: String, local: Boolean): Array<String>

    /** Applies new settings to connections not yet made; "" when it worked. */
    external fun configure(handle: Long, mode: Int, date: String, local: Boolean): String

    /** Listens on a private AF_UNIX socket the engine's guestfwd hands one guest connection at a time; "" when it did. */
    external fun listen(handle: Long, path: String): String

    /** The public CA certificate (DER) the guest is given; the key stays in the device's private folder. */
    external fun certificate(handle: Long): ByteArray

    external fun fingerprint(handle: Long): String

    /** [connections, active, completed, failed, last_result_error]. */
    external fun activity(handle: Long): LongArray

    external fun destroy(handle: Long)
}
