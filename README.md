# Un1box

<p align="center"><img src="./Picsart_26-10-25_03-23-04-384.jpg" alt="Un1box" width="700"></p>

**Un1box** runs classic iPhone OS and iOS on Android: pick a device and a version, prepare it on the phone, and a
real, touchable iOS device appears in a window. **Android only, for now** — the desktop ports here still ship
under their **Chestnut** names, unchanged. The interface speaks Simplified Chinese
([docs/TRANSLATION.md](docs/TRANSLATION.md)).

It is a fork of **[Chestnut](https://github.com/blake-lucas/Chestnut)** — and of
[Light Touch for Mac](https://github.com/samhenrigold/LightTouchMac) before it — on the shared
[qemu-ios engine](https://github.com/blake-lucas/qemu-ios). Chestnut gave this project its emulator, its device
preparation and most of its code; Un1box adds its own Android app, name and direction. The settings, store, device
library and prepared-system format are the same, so either app opens the other's devices, and one prepared system
can back several saved devices, each with its own storage.

Chestnut used to be called LightTouch. Updating keeps your devices and old links to the LightTouch repository
lead here; the code inside still says `lighttouch` (the crates, `lighttouch.h`, the `LT_` environment), which is
why a search for the old name still finds things.

Discord: https://discord.gg/ZpEkAV47H9 · Telegram: https://t.me/hyperhle

## Download

[Releases](https://github.com/KlugKlugTG/Un1box/releases). CI builds every commit, and a run's `app_version` input
(9.0 by default) is the version Settings shows. The plain Chestnut release, desktop builds included, is
[upstream](https://github.com/blake-lucas/Chestnut/releases/latest), v0.0.16. Un1box is still early and things
can change between versions.

## Devices

| Device | iOS | Status |
| --- | --- | --- |
| iPod touch 2G | 3.1.3 | **Tested**: the main target, fastest. Flight Control and Jetpack Joyride run at or near 60 fps. |
| iPod touch 2G | 4.2.1 | **Tested** |
| iPod touch 3G | 4.2.1 | **Tested** |
| iPod touch 4G | 6.1.6 | **Tested**: on a Pixel 10, Infinity Blade and Infinity Blade II run at full speed, Epic Citadel at 60 fps. |
| iPod touch 1G, original iPhone | iPhone OS 1 | **Tested**: they boot and run on Un1box (2026-12-23). |
| iPhone 3GS | 5.1.1 | **Tested, slow** |
| iPhone 4 | 4.2.1, 4.3.5 | **Tested, slow** |
| iPhone 4 | 6.1.3 | **Tested** |
| iPad | 5.1.1 | **Tested** |
| iPhone 5 | 10.3.4 | **Experimental**: works, but runs much slower for now; preparing it on a phone takes 20 to 40 minutes and about 10 GB. |
| Others in the [firmware catalog](Portable/firmware/firmware-catalog.json) | iPhone OS 1 to iOS 7 | Can be prepared and tried; [docs/COMPATIBILITY.md](docs/COMPATIBILITY.md) records what has been run. |

## Platforms

| Platform | Build | Status |
| --- | --- | --- |
| **Android** | APK, ARM64 (Android 10+) | **This is Un1box.** Tested on a Poco F3 and a Pixel 10. Graphics, audio, touch, tilt, the back camera and IPA installs work; the Legacy Store browses like the website, with installs queued in the background; **Settings › Bluetooth** finds a computer or phone near you, pairs with it and hands it a file. |
| Linux | x86_64 AppImage | Chestnut frontend. Boot, input, accelerated graphics, audio, the Legacy Store and IPA installs work; prepares devices with `firmwarekit`. |
| Windows | x86_64 ZIP | Chestnut preview. Boot, graphics, audio and store installs confirmed by users. Cannot prepare devices yet: copy a prepared `.itbase`. |
| macOS | Apple Silicon app ZIP | The shared desktop UI builds and packages; guest services are not fully checked, and it needs macOS 26. Upstream's [Light Touch for Mac](https://github.com/samhenrigold/LightTouchMac/releases) is the tested Mac app. |

## Getting started

Install the APK and tap **Get started**: pick a device and iOS version, and the app downloads iOS and prepares it
on the phone (the iPod touch 2G on 3.1.3 takes about a minute). No files of your own are needed; if you already
have device files, tap **I already have the device files**. Home, Sleep/Wake and volume sit under the display,
**Stop** shuts iOS down cleanly, and each device keeps its own storage — the prepared system is never changed.
The package is `org.un1box.android`, so Android installs it beside Chestnut rather than over it.

## Building and contributing

`scripts/build.sh` builds the engine, the Linux frontend, the Android APK, `firmwarekit` and (on a Mac, over ssh)
the guest tools; `scripts/build-release.sh` builds all four platforms. [docs/BUILDING.md](docs/BUILDING.md) has
the inputs, [CONTRIBUTING.md](CONTRIBUTING.md) the layout, firmware preparation, tests and style, and
[docs/ASSETS.md](docs/ASSETS.md) how the desktop ports get a system. Work happens on `dev/*` branches here and in
the engine; releases come from `main`.

Engine work is speed: QEMU's TCG translates the guest CPU, so there is no hardware virtualization, and this fork
adds cross-page chaining, indirect-branch caches, fewer big-lock waits and a faster OpenGL ES path
([docs/PERFORMANCE.md](docs/PERFORMANCE.md)). On Android the vCPU stays on the phone's fast cores, and the overlay
shows host-side engine load, not CPU use inside iOS.

Tests with no build, device or CI run:

```sh
python3 tests/branding/run.py    # the name: label, package, sources, JNI
python3 tests/idle/run.py        # the app's idle loops
python3 tests/mic/run.py         # the microphone path
python3 tests/camera/run.py      # the camera path
python3 tests/gles/run.py        # the guest's GL bridge
python3 tests/i18n/run.py        # the Simplified-Chinese catalogue and its coverage
```

## License and credits

GPL version 2 or, at your option, any later version; see [LICENSE](LICENSE). Upstream authorship and licenses are
retained. Un1box exists because of **[Chestnut](https://github.com/blake-lucas/Chestnut)** by blake-lucas,
which builds on [Light Touch for Mac](https://github.com/samhenrigold/LightTouchMac) by Sam Henri Gold; its name
and Android app are its own, the emulator underneath is theirs.

It also builds on [qemu-ios](https://github.com/samhenrigold/qemu-ios), [QEMU](https://www.qemu.org), devos50's
[qemu-ios](https://github.com/devos50/qemu-ios), [libimobiledevice](https://libimobiledevice.org), libusbmuxd,
libplist, libtatsu, the upstream usbmuxd fork, iBoot32Patcher, FFmpeg, GLib, libslirp, PCRE2, pixman, OpenSSL,
Swift and its Foundation, swift-crypto, ZIPFoundation and Unrar.swift with RARLAB's UnRAR. Preserve each package's
bundled license and source notices.

iPhone, iPod touch and iPad are trademarks of Apple Inc. Un1box is not affiliated with Apple.
