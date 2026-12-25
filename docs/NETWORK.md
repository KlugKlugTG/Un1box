# The guest's network

A guest has exactly one way out: an HTTP proxy. The engine forwards `10.0.2.100:3128` from the guest to a
private AF_UNIX socket owned by the app, and the worker serves that socket. slirp still carries the guest's
packets to that one address, and nothing else leaves the machine through it.

That is deliberate. slirp's own TCP translation is the part of the path we neither wrote nor can watch: a
connection it drops is a connection the guest sees as a hang, in the middle of a `Loading` spinner, with no
error anywhere. The proxy is ours end to end — a refused connection, a refused certificate, an upstream
timeout and an archived page all come back as responses we produced and can log, per connection.

## The chain

| Hop | Lives in | What it does |
| --- | --- | --- |
| guest policy | `crates/lighttouch-firmware/src/system_edits.rs` (`PAC`, `PAC_PATH`) | the guest's PAC names `PROXY 10.0.2.100:3128`; plain host names and private/loopback literals stay `DIRECT` |
| engine | `qemu-ios` `net/slirp.c::slirp_guestfwd()` | `-netdev user,...,guestfwd=tcp:10.0.2.100:3128-unix:PATH`; `slirp_add_unix()` opens one host connection per guest TCP connection — no subprocess, no host TCP listener |
| socket path | `crates/lighttouch-core/src/runtime.rs` (`NetworkBoot::proxy_socket`) | per boot, inside the device's private storage; the engine forwards it whatever the mode is, so the worker can start listening later without a reboot |
| ABI | `crates/lighttouch-sys/src/network.cpp` | `lt_net_create/configure/listen/certificate/fingerprint/activity_read/destroy/valid_date/export_system_roots` |
| worker | `crates/lighttouch-core/src/network.rs` | mode policy, lazy listener, guest trust store, activity counters |
| backend | `Portable/network/` | HTTP framing, DNS, modern upstream TLS with verification, a legacy-TLS bridge for old guests, the dated archive, redirects, a bounded cache |

The guest is taught the proxy, not the other way round: a client that ignores the PAC has nowhere to go,
because the only forwarded address is the proxy's.

## Modes

- **Off** — the proxy is still constructed and still listening, and answers the guest's Wi-Fi location
  requests (`locationd` asks before Settings is ever opened). A proxy constructed off has no TLS identity
  and cannot be switched on live: turning networking on replaces it.
  DNS is the exception today: the guest resolves through the engine's resolver
  (`ci/engine-patches/0003`, `0016`, `0018`), which keeps answering while the proxy is off, so an offline
  guest can still learn names. Closing that is step 3 below.
- **Direct** — real upstream connections, modern TLS verified against the host's roots: `Proxy`'s optional
  `ca_directory` takes Android's Conscrypt directory, and on Windows `export_system_roots` writes the ROOT
  store out as a PEM for OpenSSL. Bodies up to 32 MiB are buffered; larger ones stream. Guest loopback and
  the host's own loopback are never reachable.
- **Archive** — the same requests answered from a dated capture, one fetch at a time, `Retry-After`
  honoured, oversized bodies refused rather than truncated.

Live switching goes through `lt_runtime_network_policy` in the worker's bottom half, never on a UI or
Binder thread.

## What is wired today

- Desktop worker (macOS, Linux, Windows): the whole chain. `Portable/network` is compiled by
  `crates/lighttouch-sys/build.rs`, so `cargo build` builds the proxy.
- Engine: `unix:` guestfwd targets and the machines' `type=user,id=wifi0,lan=off` defaults are in
  `KlugKlugTG/qemu-ios`.
- Engine DNS policy: ours (`0003`, `0016`, `0017`, `0018`) is a cache and an IPv4-only rewrite, not an
  egress policy; it does not know the proxy's mode.
- The engine's forward, on every machine: `Portable/src/Storage.cpp` passes `-netdev user,id=wifi0,lan=off` -- plus
  `guestfwd=tcp:10.0.2.100:3128-unix:$LT_GUESTFWD` when the app set it -- and the machines take that backend instead
  of making a NAT one of their own. One line decides the guest's egress, and it is the same line on every platform.
- Android: **wired end to end.** The APK workflow builds the proxy's OpenSSL for the ABI (the checksum read from the
  release page, since the tree carries no copy) and hands the prefix to Gradle as `-PnetworkDeps`, so the published APK
  carries the proxy; the app serves the guest's socket through `NetworkNative` (JNI over the same C ABI the desktop
  worker binds, because `build.gradle.kts` has no cargo step and the worker's crate is not part of the app). Settings →
  Network chooses Off, Direct or Archive, the archive's date (a real day, 1996 to today) and the local-network opt-in,
  Off by default; a change applies at once -- the proxy keeps serving the session's socket and takes the new mode for
  connections not yet made -- and coming back from Off re-teaches the guest first.
- The guest itself, on both: `GuestNetworkSetup` (Android) and `configure_guest` (desktop worker) send the guest agent
  the same three typed operations -- the public certificate, its trust, and the Wi-Fi proxy -- and check the same two
  answers (`Guest trust add: 0`, `Proxy enabled`). The helpers (`ittrust`, `itproxy`) are part of the prepared
  firmware, so the app uploads nothing; only the public leaf reaches the guest, and the key stays on the host.
- A forward is made only to a socket that is really there: `Storage.cpp` stats the path. A guest forward to nothing is
  worse than none -- every connection the guest makes to it waits and fails, and a guest whose remembered Wi-Fi proxy
  points at it has no internet at all -- so without a socket the guest keeps the plain NAT every machine gets.
- Android, still missing: the engine's DNS policy (below), and nothing else on the app side.

## Building it for Android

The APK compiles `Portable` natively, so the proxy needs an OpenSSL 3 for the ABI being assembled — Android ships
none, and the NDK does not include one. `Android/scripts/build-openssl-android.sh` builds a static prefix per ABI
(pinned tarball, verified against the checksum OpenSSL publishes with the release; it refuses to run without one,
because a proxy linked against the wrong bytes is worse than no proxy):

```sh
ANDROID_NDK_ROOT="$ANDROID_HOME/ndk/28.2.13676358" OPENSSL_SHA256=<published> \
  ./Android/scripts/build-openssl-android.sh arm64-v8a x86_64
./gradlew :app:assembleDebug -PnetworkDeps=Android/build/openssl/3.0.15/arm64-v8a
```

The APK workflow does this itself: "Build OpenSSL for the proxy" in `.github/workflows/android-perf-apk.yml` pins the
digest OpenSSL publishes beside the release (written next to the step, so a bump is a reviewable line), builds the
`arm64-v8a` prefix, caches it, and passes `-PnetworkDeps` to every Gradle step that compiles native code -- so the APK
it publishes carries the proxy, and the script still refuses to unpack anything the digest does not match.

`-PnetworkDeps` is optional and inert until given: without it `Android/app/src/main/cpp/CMakeLists.txt` does not
turn `LIGHTTOUCH_ENABLE_NETWORK` on, nothing links `lighttouch_network`, and the APK is built exactly as before.
With it the app compiles the same C ABI the desktop worker uses (`crates/lighttouch-sys/src/network.cpp`) and
defines `LT_ANDROID_NETWORK` for the JNI session that drives it.

## Next, in order

1. Android, done: the proxy is in the APK, serves one private socket per device, the engine forwards the guest's proxy
   address to it, the guest is taught the certificate and the proxy through its own tools, and Settings chooses the
   mode (applied live) and the archive's date.
2. A live mode change does not touch the engine's own NAT policy (`lt_runtime_network_policy`); the guest reaches the
   internet through the proxy, so that only matters for a guest configured to bypass it.
3. Guest-side policy: DNS. Today the guest's DNS goes through the engine's slirp, whose policy is ours but is not an
   egress policy: off and archive boots should answer NXDOMAIN immediately rather than resolve and then be refused.
4. Tests: `Portable/tests/network/NetworkTests.cpp` and `LiveConfiguration.cpp` cover the backend on the
   host (no device needed); `tests/network/proxy.py` checks the chain above as text.

## Provenance

`Portable/network/` and `Portable/tests/network/` are imported unmodified from
`blake-lucas/Chestnut` at `e9b8d8e2e00014c8911d6c64c9c5c1d081d5a1f0` (the same lineage as this app, and the
same licence: GPL-2.0, see `LICENSE`). `Network.hpp` is the API both sides are written against; the C ABI
in `crates/lighttouch-sys/src/network.cpp` is ours and translates the worker's calls onto it.

Build the backend and its own tests without Rust:

```sh
cmake -S Portable -B build/portable -DLIGHTTOUCH_QEMU_SOURCE=../qemu-ios \
      -DLIGHTTOUCH_ENABLE_NETWORK=ON -DLIGHTTOUCH_BUILD_TESTS=ON
cmake --build build/portable --target lighttouch_network_test lighttouch_network_live_test
```

Check the chain as text, with or without an engine checkout:

```sh
python3 tests/network/run.py --engine ../qemu-ios
```
