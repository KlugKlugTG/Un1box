"""The link watchdog's connections, checked as text: the patch has to be armed, fed and saved.

tests/network/run.py compiles and drives the watchdog itself. What it cannot see is whether the rest
of the dongle model feeds it: the events are only re-sent if the guest's own frames are counted where
they leave the model, the timer has to exist for it to be armed, the state has to be cleared with the
machine, and a saved machine has to carry it.

Each check raises with one sentence when it fails, and returns a short note when it passes.
"""
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
PATCH = ROOT / "ci" / "engine-patches" / "0002-engine-sdio-link-retry.patch"
HEADER = "include/hw/net/bcm_fullmac.h"
SOURCE = "hw/arm/bcm_fullmac.c"


def read(path):
    if not path.is_file():
        raise AssertionError(f"{path.relative_to(ROOT)} is missing")
    return path.read_text(errors="ignore")


def added_lines(patch):
    return "\n".join(line[1:] for line in read(patch).splitlines() if line.startswith("+"))


def require(condition, message):
    if not condition:
        raise AssertionError(message)


def the_watchdog_is_armed_by_every_association():
    patch = read(PATCH)
    require("static void sdio_link_check(void *opaque)" in added_lines(PATCH),
            "the patch adds no link check: a join the guest drops is never repeated")
    # The hunk header names the function it patches (git puts it there), so the arming is looked for
    # in the hunk that changes sdio_send_assoc_events rather than anywhere in the file.
    for hunk in patch.split("\n@@ "):
        if "sdio_send_assoc_events" not in hunk.splitlines()[0]:
            continue
        arming = "\n".join(line[1:] for line in hunk.splitlines() if line.startswith("+"))
        require("timer_mod(s->link_timer" in arming,
                "the association does not arm the check, so nothing looks at whether the guest used it")
        require("s->link_frames = s->guest_frames;" in arming,
                "the join does not record which frame count it started from: every guest would look "
                "silent or none would")
        return "armed by the association, with the frame count it starts from"
    raise AssertionError("the patch no longer adds the arming to sdio_send_assoc_events")


def the_guest_s_own_traffic_is_the_signal():
    body = added_lines(PATCH)
    check = body.split("static void sdio_link_check", 1)
    require(len(check) > 1, "the check itself is gone")
    check = check[1].split("\n}", 1)[0]
    require("s->guest_frames != s->link_frames" in check,
            "the check does not look at whether the guest has sent anything: it would either retry "
            "for ever or never")
    require(re.search(r"if \(!s->iscan_reported\)", check) is not None,
            "the check does not defer while a scan is outstanding, and a join during a scan is the "
            "one the driver drops -- what the retry must not run into")
    require("SDIO_LINK_RETRIES_MAX" in check,
            "the retries are unbounded: a guest that never comes up would be joined at for ever")
    require("s->guest_frames++" in body,
            "nothing counts the guest's frames, so the check can never see the guest talking: the "
            "count has to be added where a guest frame leaves the dongle")
    return "guest frames counted, scan-guarded, bounded"


def the_state_lives_and_dies_with_the_machine():
    body = added_lines(PATCH)
    for field in ("link_timer", "link_retries", "guest_frames", "link_frames"):
        require(field in read(PATCH),
                f"the patch does not carry {field}: the watchdog would read state the model has not got")
    require("timer_del(s->link_timer);" in body,
            "the machine's reset does not stop the check: a stale timer would fire into a new session")
    require(re.search(r"s->link_retries = s->guest_frames = s->link_frames = 0;", body) is not None,
            "the machine's reset does not clear the counters")
    require(re.search(r"s->link_timer = timer_new_ns\(QEMU_CLOCK_VIRTUAL, sdio_link_check, s\);", body)
            is not None,
            "the check's timer is never created, so the arming has nothing to arm")
    require("VMSTATE_TIMER_PTR_V(fullmac.link_timer" in body and "version_id = 2" in body,
            "a saved machine does not carry the watchdog (or its version was not raised for the new "
            "fields)")
    require(re.search(r"s->link_retries = 0;", body) is not None,
            "a join the driver asks for does not get a fresh retry budget")
    return "created, reset, saved (version 2), and a driver-asked join starts over"


def the_resolver_caches_what_the_phone_answered():
    """A phone's resolver can take seconds behind a VPN, and Cydia asks for the same names again."""
    patch = ROOT / "ci" / "engine-patches" / "0003-engine-dns-cache.patch"
    body = read(patch)
    require("dns_cache_lookup" in body and "dns_cache_store" in body,
            "the Android resolver still asks the phone's resolver for every query: with a slow DNS "
            "(seconds per name) the guest feels dead")
    require("DNS_CACHE_TTL_S" in body and "DNS_CACHE_FAILURE_TTL_S" in body,
            "the cache has no lifetime: an answer would be reused for ever")
    require("G_LOCK" in body,
            "the cache is shared between the jobs' own threads with no lock")
    require("dns_cache_lookup(j, name, qtype)" in body,
            "the resolver does not consult the cache before asking")
    return "cached with a TTL, locked, and consulted first"


def the_resolver_does_not_hand_out_ipv6_the_user_net_cannot_carry():
    """AAAA answers on an IPv4 user net stall every page for a connect that never leaves the phone."""
    patch = ROOT / "ci" / "engine-patches" / "0016-engine-dns-ipv4-only.patch"
    body = read(patch)
    require("if (qtype == 28)" in body and "j->rcode = 0;" in body,
            "an AAAA question is still resolved, and iOS 6 will try an address the user net cannot route")
    require("if (a->ai_family == AF_INET)" in body and "\n+        if (a->ai_family == AF_INET6)" not in body,
            "the ANY path can still return an IPv6 address")
    require(".ai_family = qtype == 1 ? AF_INET : AF_UNSPEC" in body,
            "the IPv4 question does not ask for AF_INET explicitly")
    require("DNS_CACHE_TTL_S 300" in body,
            "the resolver cache still expires in a minute, so Cydia re-asks all its names that often")
    net = read(ROOT / "ci" / "engine-patches" / "0017-engine-user-net-ipv4.patch")
    require(net.count("id=wifi0,lan=off,ipv6=off") >= 3,
            "the boards' user net still offers IPv6, so the guest can pick an address slirp's NAT66 carries badly")
    require("s5l8920.c" in net and "ipad1.c" in net and "ipod_touch_1g.c" in net,
            "not every board's default netdev is IPv4-only")


def the_resolver_does_not_remember_a_failure_as_an_answer():
    """A cached failure used to be stored as a success, so one hiccup hid the name for five minutes."""
    body = added_lines(ROOT / "ci" / "engine-patches" / "0018-engine-dns-page-load.patch")
    require("fresh.rcode = j->rcode;" in body,
            "a failed lookup is still stored as rcode 0: the name then answers empty for the good "
            "answer's lifetime, and every page that needs it waits on nothing")
    require("fresh.rcode = j->rcode;" in body and "dns_inflight_leave(slot);" in body,
            "the failed path does not finish its bookkeeping, so the name stays claimed for ever")
    return "stored with the rcode it got, so a failure expires in seconds"


def the_phone_is_asked_once_per_name():
    """Safari opens six connections and Cydia a screen of icons: they ask for the same few names."""
    body = added_lines(ROOT / "ci" / "engine-patches" / "0018-engine-dns-page-load.patch")
    require("dns_inflight_join" in body and "dns_inflight_leave" in body,
            "concurrent queries for one name each run their own getaddrinfo, so the guest waits for "
            "the phone's resolver once per query instead of once per name")
    require("DNS_JOIN_WAIT_MS" in body and "g_usleep" in body,
            "a query that finds the name in flight does not wait for that answer")
    require("dns_inflight_leave(slot);" in body,
            "a query never gives its place back, so the table fills with names nobody is asking for")
    return "one lookup per name, and the ones behind it use its answer"


def a_query_beyond_the_limit_is_answered_instead_of_dropped():
    """A dropped query is the guest waiting out its own timeout for an answer that will not come."""
    body = added_lines(ROOT / "ci" / "engine-patches" / "0018-engine-dns-page-load.patch")
    require("DNS_MAX_PENDING" in body and "j->rcode = 2;" in body,
            "a query over the in-flight limit is still dropped in silence")
    require("dns_send_reply(j);" in body,
            "the refusal is never sent, so the guest still waits for its own timeout")
    require("DNS_CACHE_ENTRIES 256" in body,
            "the cache is still too small for a page load's names, so Cydia's icons evict each other")
    return "SERVFAIL at once, and a cache that holds a page's names"


CHECKS = [
    ("the patch: every association arms the check", the_watchdog_is_armed_by_every_association),
    ("the patch: the guest's own traffic is the signal", the_guest_s_own_traffic_is_the_signal),
    ("the patch: the state is created, reset and saved", the_state_lives_and_dies_with_the_machine),
    ("the engine: the Android resolver caches its answers", the_resolver_caches_what_the_phone_answered),
    ("the engine: the user net is IPv4 and AAAA is answered empty", the_resolver_does_not_hand_out_ipv6_the_user_net_cannot_carry),
    ("the engine: a cached failure is not an answer", the_resolver_does_not_remember_a_failure_as_an_answer),
    ("the engine: one lookup per name, not per query", the_phone_is_asked_once_per_name),
    ("the engine: a query over the limit is answered", a_query_beyond_the_limit_is_answered_instead_of_dropped),
]
