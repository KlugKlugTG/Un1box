#!/usr/bin/env python3
"""The guest file manager's parts agree with each other.

Nothing here builds or runs the app. It reads the sources and checks the places where two files have to say the
same thing: the verbs the Kotlin client sends are verbs the native helper has; the path limit is one number; the
helper never lets pull's old silent cut-off apply to a download; and the Jailbreak tab really offers the Files list.

    python3 tests/files/run.py
"""
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parents[2]
ANDROID = ROOT / "Android"
HELPER = ANDROID / "native-services" / "lt_appservice.c"
KOTLIN = ANDROID / "app" / "src" / "main" / "java" / "org" / "un1box" / "android"

failures = []


def check(ok, message):
    if not ok:
        failures.append(message)


def read(path):
    if not path.is_file():
        failures.append(f"missing: {path.relative_to(ROOT)}")
        return ""
    return path.read_text(encoding="utf-8")


helper = read(HELPER)
client = read(KOTLIN / "GuestFiles.kt")
paths = read(KOTLIN / "GuestPaths.kt")
browser = read(KOTLIN / "GuestFilesBrowser.kt")
jailbreak = read(KOTLIN / "JailbreakScreen.kt")

# 1. Every verb the client sends, the helper dispatches.
verbs = set(re.findall(r'listOf\("(ls|mkdir|rm|mv|pull)"', client)) | set(re.findall(r'mutableListOf\("(rm)"', client))
check(verbs >= {"ls", "mkdir", "rm", "mv", "pull"}, f"GuestFiles.kt should send ls, mkdir, rm, mv and pull; it sends {sorted(verbs)}")
for verb in ("ls", "mkdir", "rm", "mv"):
    check(f'strcmp(action, "{verb}") == 0' in helper, f"helper has no '{verb}' action")
    check(f"action_{verb}(" in helper, f"helper has no action_{verb} function")

# 2. The options the client passes are ones the helper parses.
for option in ("--remote", "--to", "--recursive", "--max-bytes", "--local"):
    check(f'"{option}"' in client, f"GuestFiles.kt never passes {option}")
    check(f'"{option}"' in helper, f"helper does not parse {option}")

# 3. One path limit, in both places.
kotlin_limit = re.search(r"const val MAX_PATH = (\d+)", paths)
helper_limit = re.search(r"strlen\(path\) > (\d+)\)\s*\n\s*return 0;\s*\n\s*if \(path\[1\]", helper)
check(kotlin_limit is not None, "GuestPaths.MAX_PATH not found")
check(helper_limit is not None, "guest_path_valid's length limit not found")
if kotlin_limit and helper_limit:
    check(kotlin_limit.group(1) == helper_limit.group(1),
          f"path limit differs: Kotlin {kotlin_limit.group(1)}, helper {helper_limit.group(1)}")

# 4. Downloads are strict; the old 16 MiB cut-off stays for the callers that rely on it.
check('"--max-bytes", MAX_DOWNLOAD.toString()' in client, "downloads must pass --max-bytes so a large file is an error")
check("PULL_DEFAULT_MAX (16u << 20)" in helper, "pull's default cap changed; the Jailbreak status read relies on it")
check("strict ? size > max_bytes : size >= max_bytes" in helper, "pull no longer separates strict from legacy limits")

# 5. The helper refuses to remove or move the root, and the top of the whole file system.
check("static int guest_protected(" in helper, "helper has no guest_protected check")
check(helper.count("guest_protected(") >= 4, "rm and mv should both use guest_protected")

# 6. A link is never removed recursively.
check("recursive = entry.kind == GuestEntryKind.DIRECTORY" in browser, "the browser must only delete folders recursively")

# 7. The Jailbreak tab offers the list and draws the browser.
check('FILES("Files"' in jailbreak, "JailbreakList has no FILES entry")
check("GuestFilesBrowser(" in jailbreak, "JailbreakScreen never draws GuestFilesBrowser")
check("JailbreakList.FILES" in jailbreak, "JailbreakScreen's list switches do not handle FILES")

if failures:
    print("files: FAILED")
    for failure in failures:
        print("  - " + failure)
    sys.exit(1)
print("files: ok")
