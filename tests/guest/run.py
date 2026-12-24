#!/usr/bin/env python3
"""The Control guest tab, checked as text before a build spends ten minutes on it.

The tab is the first thing in Un1box that reaches the guest without a jailbreak: its files
over the media partition's own file service, its apps over the installation service. That
means four separate files have to agree, and nothing in a Compose file says so:

  the tab      Screen.GUEST exists, has a place in the bar beside Jailbreak, and the activity
               opens the screen with the guest's socket and its launch helper
  the listing  the helper describes each name (a folder or a file, and its size) in the same
               listing it already reads, and the Kotlin reads that description
  both ways    a file can be taken onto the phone (into Downloads, where its own file manager
               shows it) and put back into the folder that is open
  the apps     installed apps are listed, opened through the activity's launcher, looked at
               and removed -- each one wired, not just offered

  python3 tests/guest/run.py [-v]
"""
import argparse
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ANDROID = ROOT / "Android" / "app" / "src" / "main" / "java" / "org" / "un1box" / "android"
HELPER = ROOT / "Android" / "native-services" / "lt_appservice.c"

CHECKS = []


def check(title):
    def register(fn):
        CHECKS.append((title, fn))
        return fn
    return register


def read(path):
    if not path.is_file():
        raise AssertionError(f"{path.relative_to(ROOT)} is missing")
    return path.read_text(errors="ignore")


@check("the tab is a destination of its own, beside Jailbreak")
def tab():
    shell = read(ANDROID / "Shell.kt")
    body = shell.split("enum class Screen {", 1)
    require(len(body) == 2, "Shell.kt has no Screen enum")
    names = [name.strip() for name in body[1].split("}", 1)[0].split(",")]
    require("GUEST" in names, "Screen has no GUEST: there is nowhere to go")
    require(names.index("GUEST") == names.index("JAILBREAK") + 1,
            "GUEST is not beside JAILBREAK in Screen")

    nav = read(ANDROID / "UiKit.kt").split("internal fun LtNavBar", 1)
    require(len(nav) == 2, "UiKit.kt has no LtNavBar")
    bar = nav[1].split("@Composable", 1)[0]
    require('Screen.GUEST to Ios6TabItem(' in bar, "the bar has no Control tab")
    require(bar.index("Screen.GUEST to Ios6TabItem(") > bar.index("Screen.JAILBREAK to Ios6TabItem("),
            "the Control tab is not beside Jailbreak")
    require('Screen.GUEST to "open_guest"' in bar, "the Control tab has no test tag")


@check("the activity opens it with the running guest's socket")
def wiring():
    main = read(ANDROID / "MainActivity.kt")
    body = main.split("Screen.GUEST ->", 1)
    require(len(body) == 2, "MainActivity has no Screen.GUEST branch")
    branch = body[1].split("Screen.", 1)[0]
    require("GuestControlScreen(" in branch, "the branch draws no Control guest screen")
    require('socket = muxSocket' in branch, "the screen is not given the guest's socket")
    require('status == "running"' in branch, "the screen is not told whether the guest is running")
    require("::launchGuestApp" in branch, "the screen cannot open apps: no launcher is passed")


@check("the helper describes every name it lists")
def listing():
    helper = read(HELPER)
    body = helper.split("static int action_files", 1)
    require(len(body) == 2, "the helper has no files action")
    files = body[1].split("static int action_list", 1)[0]
    require('\\"entries\\":[' in files, "the listing carries no entries: a folder cannot be told from a file")
    require("afc_get_file_info(" in files, "the listing asks the guest nothing about each name")
    require('"st_ifmt"' in files, "the listing does not ask whether a name is a folder")
    require('"st_size"' in files, "the listing does not ask a file's size")
    require('\\"names\\":[' in files, "the plain names the older callers read are gone")
    # The names array is written before the entries one, or a caller reading names gets nothing.
    require(files.index('\\"names\\":[') < files.index('\\"entries\\":['), "entries are written before names")


@check("the Kotlin reads the description, and older helpers still list")
def parsing():
    apps = read(ANDROID / "GuestApps.kt")
    body = apps.split("fun entries(", 1)
    require(len(body) == 2, "GuestApps has no entries(): the browser would stat every row")
    reader = body[1].split("fun pull(", 1)[0]
    require('optJSONArray("entries")' in reader, "entries() does not read the entries array")
    require('optBoolean("dir")' in reader, "entries() ignores whether a name is a folder")
    require('optLong("size")' in reader, "entries() ignores a file's size")
    require('optJSONArray("names")' in reader, "entries() breaks on a helper that predates the listing")
    require("data class GuestEntry" in apps, "GuestApps has no GuestEntry")


@check("files go both ways: onto the phone, and back into the guest")
def both_ways():
    screen = read(ANDROID / "GuestControlScreen.kt")
    require("apps.pull(socket," in screen, "the browser cannot take a file onto the phone")
    require("apps.push(socket," in screen, "the browser cannot put a file into the guest")
    require("MediaStore.Downloads" in screen, "a downloaded file is not put where the phone shows it")
    require("Environment.DIRECTORY_DOWNLOADS" in screen, "a download does not land in Downloads")
    require("OpenDocument" in screen, "there is no way to pick a file to put into the guest")
    require("fun joinGuestPath(" in screen and "fun guestParent(" in screen,
            "the browser has no paths: a folder cannot be entered or left")
    require("GUEST_MEDIA_ROOT" in screen and "/var/mobile/Media" in screen,
            "the browser does not start at the media partition")


@check("apps are listed, opened, looked at and removed")
def apps():
    screen = read(ANDROID / "GuestControlScreen.kt")
    require("apps.installedApps(socket)" in screen, "the tab does not list the installed apps")
    require("apps.uninstall(socket," in screen, "the tab cannot remove an app")
    require("onLaunch(app.bundleId)" in screen, "the tab cannot open an app")
    require("AlertDialog(" in screen, "removing an app asks nothing first")


@check("the tab says what it cannot do instead of failing silently")
def messages():
    screen = read(ANDROID / "GuestControlScreen.kt")
    require("apps.available" in screen, "the tab does not know when guest services are missing")
    require("Start the guest to use this tab." in screen, "nothing tells the reader the guest is stopped")
    require("failure" in screen and "MaterialTheme.colorScheme.error" in screen,
            "a failure is not shown in red")
    for english in ["Control guest", "Files", "Apps", "Installed apps",
                    "This folder is empty.", "No apps of your own are installed."]:
        require(f'"{english}"' in screen, f'the tab never says "{english}"')


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("-v", "--verbose", action="store_true")
    args = parser.parse_args()
    failures = 0
    for title, fn in CHECKS:
        try:
            fn()
            print(f"  ok   {title}")
        except AssertionError as error:
            failures += 1
            print(f"  FAIL {title}: {error}")
    if failures:
        print(f"\n{failures} of {len(CHECKS)} guest checks failed")
        return 1
    print(f"\nall {len(CHECKS)} guest checks pass")
    return 0


def require(condition, message):
    if not condition:
        raise AssertionError(message)


if __name__ == "__main__":
    sys.exit(main())
