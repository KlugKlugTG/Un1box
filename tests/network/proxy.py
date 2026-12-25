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
    ("off mode still answers the guest", off_mode_still_answers_the_guest),
]
