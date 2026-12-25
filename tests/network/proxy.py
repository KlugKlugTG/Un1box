"""The guest's egress, checked as text: the proxy is in the tree and both builds compile it.

The guest has exactly one way out: the engine forwards `10.0.2.100:3128` to a private AF_UNIX socket
(`net/slirp.c::slirp_guestfwd()` understands `...-unix:PATH`), and the worker serves that socket from
the shared C++ backend in `Portable/network`. Nothing here drives a guest connection -- `run.py` has no
proxy to drive without a device -- but every link in that chain is a file in this repository, and a
chain that has been cut somewhere (a missing source, a build that stopped compiling it, a guest policy
that names another port) looks exactly like a working one until a guest asks for a page.

Each check raises with one sentence when it fails, and returns a short note when it passes.
"""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
NETWORK = ROOT / "Portable" / "network"
SHIM = ROOT / "crates" / "lighttouch-sys" / "src" / "network.cpp"
BUILD = ROOT / "crates" / "lighttouch-sys" / "build.rs"
CMAKE = ROOT / "Portable" / "CMakeLists.txt"
CORE = ROOT / "crates" / "lighttouch-core" / "src" / "network.rs"
RUNTIME = ROOT / "crates" / "lighttouch-core" / "src" / "runtime.rs"
EDITS = ROOT / "crates" / "lighttouch-firmware" / "src" / "system_edits.rs"

# The guest's side of the contract: one address, one port, named in the PAC and the engine's guestfwd.
PROXY_ENDPOINT = "10.0.2.100:3128"


def read(path):
    if not path.is_file():
        raise AssertionError(f"{path.relative_to(ROOT)} is missing")
    return path.read_text(errors="ignore")


def require(condition, message):
    if not condition:
        raise AssertionError(message)


def the_backend_is_in_the_tree():
    for name in ("Network.cpp", "Network.hpp", "AppleRoots.hpp"):
        read(NETWORK / name)
    source = read(NETWORK / "Network.cpp")
    for symbol in ("Proxy::listen", "Proxy::configure", "Proxy::serve", "Proxy::activity"):
        require(symbol in source, f"the backend no longer defines {symbol}: the socket would accept and never answer")
    header = read(NETWORK / "Network.hpp")
    require("void listen(const std::string &socket_path)" in header,
            "the backend's listener is gone: the private socket cannot be served")
    return "the backend, its header and the roots are in the tree"


def both_builds_compile_it():
    build = read(BUILD)
    require('include(portable.join("network"))' in build,
            "the Rust shim does not see Network.hpp: the worker would not build at all")
    require('file(portable.join("network/Network.cpp"))' in build,
            "the Rust shim stopped compiling the backend: the ABI would link against nothing")
    cmake = read(CMAKE)
    require("LIGHTTOUCH_ENABLE_NETWORK" in cmake,
            "the C++ build has no network option: the backend's own tests cannot be built")
    require("network/Network.cpp" in cmake,
            "the C++ build no longer compiles the backend it offers")
    require("find_package(OpenSSL 3" in cmake,
            "the backend needs OpenSSL 3 and the C++ build no longer asks for it")
    return "compiled by the Rust shim and offered by the C++ build"


def the_abi_is_the_same_on_both_sides():
    # A rename on one side is a link error at best. The two files are checked against each other here
    # because the C compiler never sees the Rust names.
    declared = set()
    for name in ("create", "configure", "listen", "certificate", "fingerprint", "activity_read", "destroy",
                 "valid_date", "export_system_roots"):
        declared.add(f"lt_net_{name}")
    core = read(CORE)
    shim = read(SHIM)
    for name in sorted(declared):
        require(name in core, f"{name} is no longer called from the worker: the backend would be dead code")
        require(name in shim, f"{name} is no longer exported by the shim: the worker's call would not link")
    return f"{len(declared)} ABI calls agree"


def the_guest_is_pointed_at_the_private_socket():
    edits = read(EDITS)
    require(f"PROXY {PROXY_ENDPOINT}" in edits,
            "the guest's PAC no longer names the proxy: every client would try slirp's NAT instead")
    runtime = read(RUNTIME)
    require("proxy_socket: PathBuf" in runtime,
            "the worker no longer learns where the engine forwards guestfwd: the socket has no path")
    require(PROXY_ENDPOINT in runtime,
            "the runtime no longer records which endpoint it forwards")
    # Off is a mode of the same proxy, not the absence of one: the engine forwards guestfwd whatever the
    # mode is, so booting offline still has something listening on that socket.
    shim = read(SHIM)
    require("NetworkMode::Off" in runtime or "Mode::off" in shim,
            "off is no longer a proxy mode: an offline boot would forward the guest to a socket nobody serves")
    return f"the guest asks for {PROXY_ENDPOINT}, the engine forwards it per boot"


def the_android_build_can_take_a_prefix():
    # Android has no OpenSSL of its own, so the proxy is compiled in only when the APK build is handed a prefix for
    # the ABI. That has to stay opt-in: a build without one must not start requiring an OpenSSL it cannot have.
    cmake = read(ROOT / "Android" / "app" / "src" / "main" / "cpp" / "CMakeLists.txt")
    require('set(LT_NETWORK_DEPS "" CACHE PATH' in cmake,
            "the Android build no longer takes an OpenSSL prefix: the proxy cannot be compiled for any ABI")
    require("LIGHTTOUCH_ENABLE_NETWORK ON CACHE BOOL" in cmake,
            "the Android build no longer turns the proxy on when it is given a prefix")
    require('target_link_libraries(un1box_jni PRIVATE lighttouch_network)' in cmake,
            "nothing links the proxy into the app, so -PnetworkDeps would build a library nobody uses")
    require('${LT_REPO_ROOT}/crates/lighttouch-sys/src' in cmake,
            "the ABI header's directory is not on the include path: network_jni.cpp cannot find network_abi.h")
    gradle = read(ROOT / "Android" / "app" / "build.gradle.kts")
    require('providers.gradleProperty("networkDeps")' in gradle,
            "the Gradle build has no networkDeps property: the prefix could not be passed at all")
    script = ROOT / "Android" / "scripts" / "build-openssl-android.sh"
    body = read(script)
    require("OPENSSL_SHA256" in body and "sha256sum -c -" in body,
            "the OpenSSL builder no longer verifies what it fetches: the proxy would be linked against unknown bytes")
    require("no-shared no-tests" in body,
            "the OpenSSL builder no longer asks for a static build, which is the only kind an APK can carry")
    require("no-apps" not in body,
            "OpenSSL 3.0 refuses no-apps: Configure stops with Unsupported options")
    # The APK workflow builds that prefix, reading the checksum OpenSSL publishes (the tree carries no copy), and hands
    # it to Gradle: the APK it publishes serves the guest instead of merely having the code for it.
    workflow = read(ROOT / ".github" / "workflows" / "android-perf-apk.yml")
    require("Build OpenSSL for the proxy" in workflow, "the APK workflow never builds the proxy's OpenSSL")
    require("build-openssl-android.sh arm64-v8a" in workflow, "the APK workflow builds no prefix for its ABI")
    require("OPENSSL_SHA256: " in workflow,
            "the workflow pins no checksum, so the script cannot verify what it unpacks")
    require("openssl-3.0.15.tar.gz.sha256" in workflow,
            "the pinned checksum does not say which published digest it is")
    require('deps_args=(-PnetworkDeps="$LT_NETWORK_DEPS")' in workflow,
            "the workflow builds a prefix it never hands to Gradle")
    return "built by the APK workflow from a verified static prefix"


def the_guest_is_forwarded_to_the_app_s_socket():
    # The engine takes "-netdev id=wifi0" as the Wi-Fi card's backend and makes a NAT one only when none is given, so
    # this single line in the runtime is what decides whether the guest has an egress at all -- and where to.
    storage = read(ROOT / "Portable" / "src" / "Storage.cpp")
    require("LT_GUESTFWD" in storage, "the runtime never reads the proxy's socket path: the guest is never forwarded")
    require('"user,id=wifi0,lan=off"' in storage, "the Wi-Fi backend the machines look for is not passed any more")
    require("guestfwd=tcp:10.0.2.100:3128-unix:" in storage,
            "the engine is not told to forward the guest's proxy address to the socket")
    # Forwarded for every machine, not only the iPhone 5: the older ones then use this backend instead of their own NAT.
    forwarded = storage.split('d->args = {"Chestnut"', 1)
    require(len(forwarded) == 2, "the engine's argument list moved: this check needs rewriting")
    before_a6 = forwarded[1].split("if (a6)", 1)[0]
    require('"-netdev", wifi' in before_a6,
            "the Wi-Fi backend is only passed for the iPhone 5: the older machines would keep their own NAT")
    return "one netdev line, forwarded to the private socket for every machine"


def the_app_serves_that_socket():
    session = read(ROOT / "Android" / "app" / "src" / "main" / "java" / "org" / "un1box" / "android" / "NetworkSession.kt")
    require('Os.setenv("LT_GUESTFWD"' in session,
            "the app never tells the engine where the socket is: nothing would be forwarded")
    require("NetworkNative.listen(handle" in session, "the app creates a proxy it never listens with")
    require('announce(socket.path)' in session,
            "the engine is told about the socket before it listens: a forward to nothing")
    require('fun stop() {\n        announce("")' in session or 'announce("")' in session,
            "the socket path is never taken away: the engine would keep forwarding to a dead socket")
    require("NetworkNative.destroy(handle)" in session, "the listener is never stopped")
    # Only a socket that is really there is forwarded. A forward to nothing makes every guest connection fail, which is
    # what a device with the guest's remembered proxy pointed at it sees as 'the internet does not work at all'.
    storage = read(ROOT / "Portable" / "src" / "Storage.cpp")
    require("S_ISSOCK(details.st_mode)" in storage,
            "the runtime forwards to a path it never checked is a socket")
    service = read(ROOT / "Android" / "app" / "src" / "main" / "java" / "org" / "un1box" / "android" / "EngineService.kt")
    begin = service.find("NetworkSession.begin(")
    started = service.find("Native.start(libraryRoot")
    require(begin >= 0 and started >= 0 and begin < started,
            "the proxy is served after the engine starts: the forward would point at nothing")
    require("NetworkSession.stop()" in service, "the proxy is never stopped: the socket outlives the device")
    native = read(ROOT / "Android" / "app" / "src" / "main" / "java" / "org" / "un1box" / "android" / "NetworkNative.kt")
    for call in ("present", "create", "configure", "listen", "certificate", "activity", "destroy"):
        require(f"external fun {call}(" in native, f"the app cannot call {call}: the proxy would be half reachable")
    jni = read(ROOT / "Android" / "app" / "src" / "main" / "cpp" / "network_jni.cpp")
    require("Java_org_un1box_android_NetworkNative_present" in jni,
            "no JNI entry point answers whether this build has the proxy")
    for call in ("create", "configure", "listen", "certificate", "activity", "destroy"):
        require(f"NetworkNative_{call}" in jni, f"no JNI entry point for {call}")
    cmake = read(ROOT / "Android" / "app" / "src" / "main" / "cpp" / "CMakeLists.txt")
    require("network_jni.cpp" in cmake,
            "the JNI file is not compiled: NetworkNative would fail to link")
    return "served before the engine starts, only for a socket that is there, stopped with the device"


def the_mode_changes_without_a_restart():
    # The proxy keeps serving the session's socket whatever the mode is, so a mode is a policy it takes at once; the
    # guest is only re-taught when it comes back from off.
    session = read(ROOT / "Android" / "app" / "src" / "main" / "java" / "org" / "un1box" / "android" / "NetworkSession.kt")
    require("fun apply(context: Context" in session and "NetworkNative.configure(handle, network.mode.ordinal" in session,
            "a mode change has no path to the running proxy")
    require("GuestNetworkMode.OFF.ordinal" in session,
            "an off boot is not served by a proxy that refuses, so the guest would sit on a dead proxy")
    service = read(ROOT / "Android" / "app" / "src" / "main" / "java" / "org" / "un1box" / "android" / "EngineService.kt")
    require("ACTION_NETWORK" in service and "NetworkSession.apply(this, network)" in service,
            "the running session never hears about a settings change")
    require("fun applyNetwork(" in service, "the UI has no way to tell the session")
    settings = read(ROOT / "Android" / "app" / "src" / "main" / "java" / "org" / "un1box" / "android" / "SettingsScreen.kt")
    require("EngineService.applyNetwork(context)" in settings, "the mode row does not apply the change")
    require('"network_date"' in settings, "Archive has no date to choose")
    return "applied through the running proxy, and the date is chosen in Settings"


def an_archive_date_is_a_real_day():
    session = read(ROOT / "Android" / "app" / "src" / "main" / "java" / "org" / "un1box" / "android" / "NetworkSession.kt")
    require("fun validDate(text: String): Boolean" in session, "nothing checks the date before it is saved")
    require("LocalDate.parse(text)" in session, "the date is not parsed as a calendar day: 2026-02-30 would pass")
    require("LocalDate.of(1996, 1, 1)" in session and "LocalDate.now()" in session,
            "the date is not bounded by the archive's own range")
    require('DEFAULT_DATE = "2007-06-29"' in session, "Archive opens on no particular day")
    return "a real calendar day, from 1996 to today"


def the_mode_is_a_setting():
    settings = read(ROOT / "Android" / "app" / "src" / "main" / "java" / "org" / "un1box" / "android" / "SettingsScreen.kt")
    require('"network_mode"' in settings and 'SettingsGroup("Network")' in settings,
            "Settings has no row for the guest's internet: the mode would be fixed forever")
    require('"network_local"' in settings, "there is no local-network opt-in")
    app = read(ROOT / "Android" / "app" / "src" / "main" / "java" / "org" / "un1box" / "android" / "AppSettings.kt")
    require('enumPref("networkMode", GuestNetworkMode.OFF)' in app,
            "the mode is not read from the preferences, or does not default to off")
    require('putString("networkMode", v.name)' in app, "the mode is never written back")
    return "Off by default, chosen in Settings, remembered"


def the_guest_is_taught_the_proxy():
    # The guest never learns about the proxy by itself: iOS has to be told to trust the certificate and to send the
    # Wi-Fi through 10.0.2.100:3128. Those are typed guest-agent operations, the same ones the desktop worker uses.
    setup = read(ROOT / "Android" / "app" / "src" / "main" / "java" / "org" / "un1box" / "android" / "GuestNetworkSetup.kt")
    for constant, value in (("CERTIFICATE", 6), ("TRUST", 7), ("ROUTE", 8)):
        require(f"private const val {constant} = {value}" in setup,
                f"the guest agent's {constant} operation is not the one this app sends")
    require("Guest trust add: 0" in setup, "the app never checks that the guest accepted its certificate")
    require("Proxy enabled" in setup, "the app never checks that the guest accepted the proxy")
    require("NetworkSession.certificate()" in setup, "the certificate sent to the guest does not come from the proxy")
    require("Native.guestRequest(" in setup and "Native.guestPoll(" in setup,
            "the setup talks to the guest through something other than its tools")
    service = read(ROOT / "Android" / "app" / "src" / "main" / "java" / "org" / "un1box" / "android" / "EngineService.kt")
    require("GuestNetworkSetup.run" in service, "nothing runs the setup: the guest would still have no internet")
    require('Thread({\n            val error = GuestNetworkSetup.run' in service or
            "startGuestNetwork()" in service and '"guest-network"' in service,
            "the setup runs on the calling thread: it would hold the session while iOS boots")
    require("GuestNetworkMode.OFF" in service.split("startGuestNetwork()", 1)[0][-400:] or
            "GuestNetwork.read(this@EngineService).mode != GuestNetworkMode.OFF" in service,
            "the setup runs even with networking off")
    return "certificate, trust and route, as the desktop worker does"


def off_mode_still_answers_the_guest():
    # Booting with networking off has to keep the proxy constructed: iOS asks locationd for a position
    # before Settings is ever opened, and a socket nobody serves is a stall, not an offline device.
    header = read(NETWORK / "Network.hpp")
    require("constructed off" in header,
            "the backend no longer documents what an off proxy answers: a disabled boot may now stall")
    return "an off proxy still has a policy for the guest"


CHECKS = [
    ("the backend is in the tree", the_backend_is_in_the_tree),
    ("both builds compile it", both_builds_compile_it),
    ("the ABI agrees on both sides", the_abi_is_the_same_on_both_sides),
    ("the guest is pointed at the private socket", the_guest_is_pointed_at_the_private_socket),
    ("the Android build can take a prefix", the_android_build_can_take_a_prefix),
    ("the guest is forwarded to the app's socket", the_guest_is_forwarded_to_the_app_s_socket),
    ("the app serves that socket", the_app_serves_that_socket),
    ("the mode changes without a restart", the_mode_changes_without_a_restart),
    ("an archive date is a real day", an_archive_date_is_a_real_day),
    ("the mode is a setting", the_mode_is_a_setting),
    ("the guest is taught the proxy", the_guest_is_taught_the_proxy),
    ("off mode still answers the guest", off_mode_still_answers_the_guest),
]
