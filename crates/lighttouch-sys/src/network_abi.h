// The guest's proxy, as the frontends see it: a C ABI over Portable/network.
//
// One implementation, two callers: the Rust worker on the desktop binds these from crates/lighttouch-sys, and the
// Android app calls the same functions through JNI (Android/app/src/main/cpp/network_jni.cpp). The struct layouts are
// what crosses that boundary, so they live here once rather than in each side.
#pragma once
#include <cstddef>
#include <cstdint>

extern "C" {

/** A running proxy. Opaque: everything about it is behind lt_net_*. */
struct lt_net_proxy;

/** What the proxy has done: counters, and the last connection in a line for the UI. */
struct lt_net_activity {
    uint64_t connections, active, completed, failed;
    uint32_t last_result_error;
    char summary[160];
    char last_result[512];
};

/** 1 when date is a date the archive accepts (YYYY-MM-DD from 1996), else 0. */
int lt_net_valid_date(const char *date);

/** mode: 1 direct, 2 archive. directory is the device's private proxy folder -- its CA key lives there and never
 *  leaves it. Returns null with error set when the configuration or the identity could not be made. */
lt_net_proxy *lt_net_create(const char *directory, uint32_t mode, const char *date, uint32_t local, char *error,
                            size_t capacity);

/** Applies to new requests; connections already in flight keep the settings they started with. 0 on success. */
int lt_net_configure(lt_net_proxy *proxy, uint32_t mode, const char *date, uint32_t local, char *error,
                     size_t capacity);

/** Listens on a private AF_UNIX socket, which the engine's guestfwd hands one guest TCP connection at a time. */
int lt_net_listen(lt_net_proxy *proxy, const char *path, char *error, size_t capacity);

/** The public CA certificate (DER) for the guest's trust store: the full size, whether or not it fit in out. */
size_t lt_net_certificate(const lt_net_proxy *proxy, uint8_t *out, size_t capacity);

/** Its fingerprint, for a UI that shows which certificate a guest was given. */
void lt_net_fingerprint(const lt_net_proxy *proxy, char *out, size_t capacity);

void lt_net_activity_read(const lt_net_proxy *proxy, lt_net_activity *out);

/** Stops the listener, waits for connections in flight, and removes the socket. */
void lt_net_destroy(lt_net_proxy *proxy);

/** Windows only: writes the host's trusted roots (the ROOT store) to path as PEM, for OpenSSL's SSL_CERT_FILE. */
int lt_net_export_system_roots(const char *path, char *error, size_t capacity);

} // extern "C"
