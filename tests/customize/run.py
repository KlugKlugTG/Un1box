#!/usr/bin/env python3
"""The Customize page, checked as text: the case a device is drawn in.

Drawing only -- the guest never learns which colour it is in -- which is exactly why nothing in
the engine or the firmware would notice it going wrong, and why a build is the expensive way to
find out that the page is not wired at all:

  the colours    the palette exists, every colour but Original says what it paints, and Original
                 leaves the skin exactly as it was
  the setting    the choice is a preference that survives a restart, not a field of the screen
  the drawing    both pages that draw the device take the colour, and the preview does too
  the page       the tab, the branch and the settings it is handed are all there

  python3 tests/customize/run.py [-v]
"""
import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ANDROID = ROOT / "Android" / "app" / "src" / "main" / "java" / "org" / "un1box" / "android"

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


def require(condition, message):
    if not condition:
        raise AssertionError(message)


@check("the palette exists, and Original changes nothing")
def palette():
    source = read(ANDROID / "CaseColour.kt")
    entries = re.findall(r"^\s{4}([A-Z][A-Z_]+)\(\"([^\"]+)\", (Color\([^)]+\)|Color\.Unspecified),", source, re.M)
    require(len(entries) >= 6, f"the palette has {len(entries)} colours: not much of a choice")
    names = [name for name, _, _ in entries]
    require("ORIGINAL" in names, "there is no Original: the device cannot be shown as it was sold")
    require("RED" in names and "WHITE" in names,
            "a black iPad cannot be turned red and a black iPod white without those two colours")
    for name, label, face in entries:
        if name != "ORIGINAL":
            require(face != "Color.Unspecified", f"{name} paints no front at all")
    original = source.split("ORIGINAL -> this", 1)
    require(len(original) == 2, "Original does not leave the skin alone")


@check("the choice is a preference, so it survives a restart")
def setting():
    settings = read(ANDROID / "AppSettings.kt")
    require(settings.count("caseColour") >= 3, "AppSettings has no caseColour")
    require('enumPref("caseColour", CaseColour.ORIGINAL)' in settings,
            "the case is not read from the preferences: it would reset on every start")
    require('putString("caseColour", v.name)' in settings, "the case is never written back")


@check("both pages that draw the device draw it in that case")
def drawing():
    for page in ["HomeScreen.kt", "FullscreenScreen.kt"]:
        source = read(ANDROID / page)
        require(".withCase(host.settings.caseColour)" in source,
                f"{page} draws the device in the skin's own colours, whoever chose another")
    page = read(ANDROID / "CustomizationScreen.kt")
    require("skin.withCase(settings.caseColour)" in page, "the page's own preview ignores the choice")
    require("DeviceBody(" in page, "the preview is not drawn by the device's own drawing")
    require("controls = false" in page, "the preview has live buttons on it")


@check("the page is a tab an ordinary build can open")
def reachable():
    shell = read(ANDROID / "Shell.kt")
    require("CUSTOMIZATION" in shell, "Screen has no CUSTOMIZATION")
    bar = read(ANDROID / "UiKit.kt").split("internal fun LtNavBar", 1)
    require(len(bar) == 2, "UiKit.kt has no LtNavBar")
    require('Screen.CUSTOMIZATION to Ios6TabItem(' in bar[1], "the bar has no Customize tab")
    require('Screen.CUSTOMIZATION to "open_customize"' in bar[1], "the tab has no test tag")
    # The jailbreak build's filter must not swallow it: Customize is for every build.
    gate = bar[1].split("filter {", 1)[1].split("}", 1)[0]
    require("CUSTOMIZATION" not in gate, "the Customize tab is hidden from some builds")
    main = read(ANDROID / "MainActivity.kt")
    branch = main.split("Screen.CUSTOMIZATION ->", 1)
    require(len(branch) == 2, "MainActivity has no Screen.CUSTOMIZATION branch")
    require("CustomizationScreen(settings, selected?.board)" in branch[1],
            "the branch does not hand the page the settings and the device it should draw")
    table = read(ANDROID / "CustomizationScreen.kt")
    for english in ["Customize", "Case colour"]:
        require(f'"{english}"' in table, f'the page never says "{english}"')


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("-v", "--verbose", action="store_true")
    parser.parse_args()
    failures = 0
    for title, fn in CHECKS:
        try:
            fn()
            print(f"  ok   {title}")
        except AssertionError as error:
            failures += 1
            print(f"  FAIL {title}: {error}")
    if failures:
        print(f"\n{failures} of {len(CHECKS)} customization checks failed")
        return 1
    print(f"\nall {len(CHECKS)} customization checks pass")
    return 0


if __name__ == "__main__":
    sys.exit(main())
