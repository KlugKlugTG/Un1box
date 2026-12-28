#!/usr/bin/env python3
"""The Customize page, checked as text: the case a device is drawn in.

Drawing only -- the guest never learns which colour it is in -- which is exactly why nothing in
the engine or the firmware would notice it going wrong, and why a build is the expensive way to
find out that the page is not wired at all:

  the colours    the palette exists, every colour but Original says what it paints, and Original
                 leaves the skin exactly as it was
  the setting    the choice is a preference that survives a restart, not a field of the screen
  the drawing    both pages that draw the device take the colour, and the preview does too
  the model      the original iPhone's solid is there, hollow of firmware, and only that device's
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


@check("the Home button can be painted on its own")
def home_button():
    source = read(ANDROID / "CaseColour.kt")
    require("enum class HomeColour" in source,
            "the Home button has no colours of its own: it can only ever follow the case")
    require('FOLLOWS("Like the case")' in source, "there is no way to leave the button to the case")
    require("fun homeOrnament(home: HomeColour, case: CaseColour)" in source,
            "the button is not painted from the choice: the setting would change nothing")
    settings = read(ANDROID / "AppSettings.kt")
    require('enumPref("homeColour", HomeColour.FOLLOWS)' in settings,
            "the button colour is not read from the preferences: it would reset on every start")
    require('putString("homeColour", v.name)' in settings, "the button colour is never written back")
    for page in ["HomeScreen.kt", "FullscreenScreen.kt"]:
        require(".withHome(host.settings.homeColour)" in read(ANDROID / page),
                f"{page} draws the button in the case's colour, whoever chose another")
    page = read(ANDROID / "CustomizationScreen.kt")
    require("HomeColour.entries" in page and '"Home button"' in page,
            "the Customize page has no Home button section to choose from")
    require("skin.withCase(settings.caseColour).withHome(settings.homeColour)" in page,
            "the page's own preview ignores the button choice")


@check("the original iPhone is a solid, and only the original iPhone")
def model():
    model_source = read(ANDROID / "IphoneModel3D.kt")
    # The hardware's own numbers: a model built on guessed ones is a different phone.
    for number in ["WIDTH = 61f", "HEIGHT = 115f", "THICKNESS = 11.6f", "CORNER = 9.5f"]:
        require(number in model_source, f"the model does not use the 2G's {number.split('=')[0].strip()}")
    require("SEAM = 79f" in model_source, "the model has no black plastic foot across the bottom of its back")
    require("class Camera(" in model_source, "the model has no camera: it could not be turned or show a back")
    require("fun hasModel(board: String?)" in model_source, "nothing decides which device has a model")
    gate = model_source.split("fun hasModel(board: String?)", 1)[1].split("}", 1)[0]
    require('startsWith("m68")' in gate and 'startsWith("n45")' in gate,
            "the model is not gated on the original iPhone's boards")
    require("startsWith(\"m" not in gate.replace('startsWith("m68")', ""),
            "the model claims a board it has no numbers for")
    # Drawing only: a model that reached for the engine would be a different kind of change altogether.
    for forbidden in ["Qemu", "qemu", "Engine", "JNI", "System.loadLibrary", "opengl", "GLSurface"]:
        require(forbidden not in model_source, f"the model reaches outside the drawing ({forbidden})")
    page = read(ANDROID / "CustomizationScreen.kt")
    require('"Enable 3D model"' in page, "the Customize page has no Enable 3D model switch")
    require('"model_3d_toggle"' in page, "the switch has no test tag, so no test could find it")
    require("IphoneModel3D.hasModel(board)" in page,
            "the page offers the model without asking the device whether it has one")
    require("Model3DView(" in page, "the switch turns nothing on: the page never draws the model")
    require('testTag("model_3d")' in model_source, "the model has no test tag of its own")
    require("detectDragGestures" in model_source, "the model cannot be turned, so its back cannot be seen")
    # Opaque: every surface is turned, the ones facing away are dropped, and what is left is painted far to near. A
    # model painted as whole parts in a fixed order is what showed its own inside through the glass.
    require("fun DrawScope.frontFace" not in model_source and "fun DrawScope.backFace" not in model_source,
            "the model still paints whole faces in a fixed order instead of sorting its surfaces")
    require("if (!camera.visible(p.normal)) " in model_source, "the model does not drop the surfaces facing away")
    require("while (j >= 0 && polys[order[j]].depth > kd)" in model_source,
            "the model does not paint its surfaces from the far side to the near one")
    # Buttons that cannot come loose: closed solids buried in the body, sharing the mesh they are drawn from.
    require("ringFor(0f, -2.4f)" in model_source, "the buttons are not buried in the body, so a gap can open")
    require("hit = GuestButton.VOLUME_UP" in model_source and "hit = GuestButton.POWER" in model_source,
            "a drawn button answers no press, so the geometry and the controls can disagree")
    # The back has to be the 2G's back: an apple, not a dot.
    require("private val APPLE" in model_source and "private val LEAF" in model_source,
            "the back has no apple on it")
    require("mirrored(apple(" in model_source, "the apple is not laid on the back of the phone")
    # The Home ring is drawn as its own outline, on the button it belongs to.
    require("hit = GuestButton.HOME, stroke" in model_source,
            "the Home button has no ring of its own")
    # The solid stands where the flat drawing stood, with the guest's own surface for a screen.
    frame = read(ANDROID / "DeviceFrame.kt")
    require("solid: Boolean = false" in frame, "the device frame cannot be asked for the solid")
    require("if (solid) {" in frame and "Model3DView(skin" in frame,
            "asking for the solid draws nothing in place of the flat device")
    solid = frame.split("if (solid) {", 1)[1].split("return@BoxWithConstraints", 1)[0]
    for part in ["screen = screen", "controls = true", "enabled = enabled", "button = button"]:
        require(part in solid, f"the solid is not wired into the app ({part})")
    home = read(ANDROID / "HomeScreen.kt")
    require("solid = host.settings.model3d && IphoneModel3D.hasModel(host.selected?.board)" in home,
            "the device page never asks for the solid, or asks on a device that has none")
    require("screen: (@Composable (Modifier) -> Unit)? = null" in model_source,
            "the model has nowhere to put the guest's screen")
    require('testTag("model_panel")' in model_source, "the panel laid on the glass has no test tag")
    require("if (screen != null && facing)" in model_source,
            "the panel would be drawn on the back of a turned phone")
    require("skin.screenLeft + skin.screenWidth / 2f" in model_source,
            "the panel is not placed from the skin's own screen")
    # The panel is turned with the glass: a TextureView, which Compose can rotate, not a SurfaceView.
    require("rotationY = yaw" in model_source and "cameraDistance" in model_source,
            "the panel is a flat rectangle on a turned phone rather than part of its glass")
    texture = read(ANDROID / "GuestTextureDisplay.kt")
    require("TextureView(context)" in texture and "SurfaceTextureListener" in texture,
            "there is no surface that Compose could turn with the glass")
    require("GuestTextureDisplay(context, onSurfaceError, active, ownerTicket)" in read(ANDROID / "WorkerGuestSurface.kt"),
            "the textured presenter is never built, so nothing can turn")
    main = read(ANDROID / "MainActivity.kt")
    require("textured = settings.model3d && IphoneModel3D.hasModel(selected?.board)" in main,
            "the textured presenter is not tied to the solid, or is used where there is no model")
    require("onDoubleTap" in model_source and "IphoneModel3D.overBody(cam, position)" in model_source,
            "the phone cannot be turned over with two taps on the air around it")
    settings = read(ANDROID / "AppSettings.kt")
    require('prefs.getBoolean("model3d"' in settings, "the switch is not read from the preferences")
    require('putBoolean("model3d"' in settings, "the switch is never written back")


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
