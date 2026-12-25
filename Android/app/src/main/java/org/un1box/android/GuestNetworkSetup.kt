package org.un1box.android

import android.os.SystemClock

/**
 * Teaches the guest about the proxy once its tools answer: install the public certificate, trust it, and point iOS's
 * Wi-Fi proxy at `10.0.2.100:3128`. The helper programs are part of the prepared firmware (FirmwareKit bakes them in),
 * so nothing is uploaded here -- the desktop worker uploads them only for packages that predate them.
 *
 * The operations, their order and their refusals are the desktop worker's (`configure_guest` in
 * `crates/lighttouch-model/src/network.rs`), so a device set up here and one set up on a Mac end up the same.
 */
internal object GuestNetworkSetup {
    /** The guest agent's typed operations (`crates/lighttouch-sys/src/lib.rs`). */
    private const val PING = 0
    private const val CERTIFICATE = 6
    private const val TRUST = 7
    private const val ROUTE = 8

    /** How long the tools may take to come up: iOS boots at its own pace, and a device that was just reset is slow. */
    private const val TOOLS_WAIT_MS = 60_000

    /** Whether the guest is using the proxy in this session. */
    @Volatile var ready = false
        private set

    /**
     * Waits for the guest's tools, then sets the proxy up. Blocking: run it on its own thread. Returns "" when the guest
     * is using the proxy, else what stopped it -- a stopped device reports that rather than a refusal.
     */
    fun run(running: () -> Boolean): String {
        val certificate = NetworkSession.certificate()
        if (certificate.isEmpty()) return "the guest's proxy is not running"
        if (!waitForTools(running)) return "the guest's tools did not answer, so the guest has no internet this session"
        val base64 = android.util.Base64.encodeToString(certificate, android.util.Base64.NO_WRAP)
        operation(CERTIFICATE, base64, 20_000).onFailure { return "installing the certificate: ${it.message}" }
        val trusted = operation(TRUST, "", 20_000).getOrElse { return "trusting the certificate: ${it.message}" }
        if (!trusted.contains("Guest trust add: 0"))
            return "the guest did not accept its HTTPS certificate; its guest tools may be older than this app"
        val routed = operation(ROUTE, "", 20_000).getOrElse { return "pointing the guest at the proxy: ${it.message}" }
        if (!routed.contains("Proxy enabled")) return "the guest did not accept the proxy"
        ready = true
        return ""
    }

    private fun waitForTools(running: () -> Boolean): Boolean {
        repeat(3) {
            if (!running()) return false
            if (operation(PING, "", TOOLS_WAIT_MS).isSuccess) return true
        }
        return false
    }

    /** One typed operation, waited out: the guest answers through poll, or not at all. */
    private fun operation(operation: Int, argument: String, timeoutMs: Int): Result<String> {
        val queued = runCatching { Native.guestRequest(operation, argument, timeoutMs) }
            .getOrElse { return Result.failure(it) }
        val refusal = queued.getOrElse(1) { "" }
        if (refusal.isNotEmpty()) return Result.failure(IllegalStateException(refusal))
        val id = queued.getOrElse(0) { "0" }.toLongOrNull() ?: 0L
        val deadline = SystemClock.uptimeMillis() + timeoutMs + 5_000
        while (SystemClock.uptimeMillis() < deadline) {
            val poll = Native.guestPoll(id)
            if (poll.getOrElse(0) { "0" }.toIntOrNull().orZero() >= 2) {
                Native.guestCancel(id)
                val status = poll.getOrElse(1) { "0" }.toIntOrNull().orZero()
                if (status != 0) return Result.failure(IllegalStateException("the guest refused it ($status)"))
                return Result.success(poll.getOrElse(2) { "" })
            }
            Thread.sleep(100)
        }
        runCatching { Native.guestCancel(id) }
        return Result.failure(IllegalStateException("the guest did not answer in time"))
    }

    private fun Int?.orZero() = this ?: 0
}
