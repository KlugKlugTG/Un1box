# Open work

Tick items off here as they land (with the commit), so nothing is lost between sessions.
Performance results go in [PERFORMANCE.md](PERFORMANCE.md).

## Support targets

Performance and graphics work aims at one good iOS per device first. Upstream Light Touch for Mac marks as
tested only the iPad on 3.2, 3.2.2 and 4.2.1 and the iPod touch 2G on 2.2, 2.2.1 and 3.1.3 (catalog
`available`); everything below starts from its `experimental` set.

| Device | Target iOS | Why | Today (Android) |
| --- | --- | --- | --- |
| iPod touch 2G (n72ap) | 3.1.3 (7E18) | upstream's tested pick, fastest on phones | Tested, recommended |
| iPod touch 2G | 4.2.1 (8C148) | its last iOS; apps that need iOS 4 | Tested |
| iPod touch 4G (n81ap) | 6.1.6 (10B500) | its last iOS, widest app range of the iPods | Tested; most games at or near 60 fps on a Poco F3 (Jetpack Joyride's title ~55, Epic Citadel ~30) |
| iPhone 4 (n90ap) | 6.1.3 (10B329) | its last iOS 6 (6.1.6 shipped only for the 3GS and iPod touch 4G); wide app range | not run off the Mac |

Later: the iPhone 4 on 4.2.1/4.3.5 and the 3GS on 5.1.1 (Tested, slow), the iPod touch 3G 4.2.1 (Tested), the
iPad, the iPod touch 1G and the original iPhone (never booted off the Mac), iOS 7 (skipped for now).

- [ ] Bring up the iPhone 4 on 6.1.3: prepare on Linux and the Poco, `compat.py` and `services.py` to `clean`.
- [ ] iPod touch 1G / original iPhone white screen: the S5L8900's iBoot never boots the kernel after preparation
  (upstream rechecked 2026-11-01). They now show **Doesn't start yet** in the app's device and version lists.
  The engine's own `docs/ipod1g/README.md` and `docs/m68/README.md` boot these boards with devos50's assets, so the
  fault is in what preparation writes (generated NOR, nvram, FTL store), not the machine. `LT_1X_UART_DEBUG=1` now
  adds `debug-uarts=3` to the 8900 boot-args: iBoot prints nothing without it, which is why this has stayed a blank
  screen. One instrumented boot's serial log locates the stop.
- [ ] iPhone 3G (n82ap): **nothing has booted; do not call any of this working.** What exists: the board in the host
  (`Board::N82`, iPhone1,2, S5L8900), the machine (`ci/engine-patches/0019`, `-M iPhone-3G`), the LLB entry
  (`0020`: `llb=` stages a decrypted LLB at 0x22000000 and resets into it, skipping the 1.x iBoot-204 stubs), the
  NOR builder (`n82nor`: the 2G's layout and cipher under the S5L8900's SHSH key) and the preparation board (`n82_recipe`:
  nor.bin, llb.bin, gid-blobs.bin, an iPhone identity with IMEI, the 2G's volume bake and FTL store). What has run: the three
  catalog rows exist (`n82ap-5H11`, `-7E18`, `-8C148`) with the iPhone1,2 SHA1s, and their keys are the Apple Wiki's
  per-build pages; `firmwarekit decrypt` produced LLB.bin (69,632 B, plaintext: the img3 carries no KBAG), iBoot.bin,
  the kernelcache, both ramdisks and a 201,922,018 B rootfs; a full `create` on the real 5H11 IPSW with the
  release's guest tools (v0.0.15 APK) then ran all six steps to `device.lock.json`: identity.json (IMEI, Wi-Fi/BT MAC,
  ECID), nor.bin (1 MiB, images in `ORDER`, the LLB's SHSH left unwrapped and every other image's wrapped: the
  IPSW's SCEP is 4, so the epoch-2+ rule), llb.bin, the 7 GiB volume with the bake (GL front end, AppSync,
  activation, `-BrickState`, web proxy, seed package n72-ios2 serial 48) and the NAND (epoch 4, 110,161 filesystem
  pages). `boot::tests::ipod1g_passes_the_llb_for_the_phone` runs: the firmware crate's dev-dependency on OpenSSL is
  vendored, so `cargo test -p lighttouch-firmware --lib` needs no system OpenSSL.
  Boot attempts (engine built here, `-M iPhone-3G,bootrom=...,llb=/tmp/dev5H11/llb.bin,nand=/tmp/dev5H11/nand,nand-overlay=DIR`):
  the machine refused the prepared device at first -- `geometry.json "page_bytes" is not the model's 2048`, because
  the FMC's page geometry was a compile-time 2048+64 constant. `0021` makes it the machine's (`page-bytes`,
  `spare-bytes`, `pages-per-block`, `blocks-per-chip` properties; the N82 board asks for 4096, the N45/M68 keep
  2048), and the 4 KiB store then attaches:
  the machine runs, stages the bootrom and enters the LLB. **It still does
  not boot.** With no block device behind it, that device only reached 56 UART register writes (ULCON, UCON,
  UBRDIV, UFCON, UMCON on UART0-4), clock/PLL writes, the USB device configured (the model says `USB: cfg`), and
  then a task named "uart reader" (task struct at 0x22013558: entry 0x22003d12, arg 0 = UART0) polling UFSTAT --
  PC 0x22003c5e, R3 = 0x3cc00018, testing `(UFSTAT & 0xf) | (UFSTAT & 0x100) >> 4` -- 1.3 M reads in 14 s. The
  reason was two calls long: `boot_flash` (0x220006d0) asked the blockdev lookup (0x22009a56) for a device, got
  none, took the "boot_flash: could not find image" branch (0x220006e0) and returned -1, so the read itself
  (0x220099e0) never ran; `flash_spi_init` (0x22000c94) and `spi_init()` (0x22003354) were never probed, and no
  timer was set up either (0x3E200000's TCFG0/1 and TCON still 0 while its free-running counter at 0x3E200080/84
  advances). `console_enable` (0x220068c4) never ran as well, so `console_putc` (0x2200771c) returned on its flag
  test and every message the LLB formatted was dropped: that empty serial log was the console being off, not a
  silent LLB. The staged entry itself skips nothing the LLB uses: `_start`
  (0x22000040) clears BSS, sets the mode stacks and `bx`es main (0x220000d4 -> 0x22000880), and main ignores r0-r2,
  so no bootrom register or boot-mode word matters here. Also: UBRDIV's last write is 0xfffc000c, whose low half is
  12 -- a real divisor -- so the UART clock is reachable after all and the baud was never what silenced the console.
  Since then the machine grew the other half of that path (`0022`): `ipod_touch_spi` channel 0
  with an `ipod_touch_nor_spi` device behind chip select GPIO 32, an RX FIFO depth of 8, and the 8900's real AES
  convention behind an `aes-uid` property (the `s5l8900-compat` shim is off for this board). With those, the LLB
  probes the flash (`spi_init()`), registers "nor0", and reads the image list: every entry prints (`image 0x...:
  bdev 0x22015600 type illb offset 0x8000 len 0x11048`, `... type ibot offset 0x19d00 len 0x2b08c`, then dtre,
  logo, nsrv, bat0, bat1, recm, glyC, glyP) and it then fails in the img3 load/verify with `do_boot: failed to
  find anything to load` / `LLB done, failed to boot asking for DFU...`. Where that stops, read off breakpoints:
  `0x220055d8` unwraps the iBoot img3's SHSH in place (`0x22005dc4`), hashes `[0x0c, 0x2b0a0)` through the SHA-1
  block and calls `0x22009d40` with the CERT tag. The unwrap now provably yields Apple's own signature: the
  plaintext at 0x1802b0ac equals the 128 bytes the leaf certificate signed, and the SHA-1 block's state
  (`-trace ipod_touch_sha1_log`) is exactly the digest inside that signature (`8ab5c6bd...`). `0x22009d40` used to
  return -1 from its per-certificate RSA step (`0x22009af8`, left through `0x2200a162`), on untouched Apple
  certificates as well, and forcing that one check to pass in a scratch LLB only moved the stop. The cause was not
  the chain and not the RSA arithmetic: `0x22009af8` never runs it in software. It fills the **PKE** engine --
  modulus, exponent and signature in its operand segments, `+0x14` size class, `+0xc` segment select, `+0x8` START,
  then polls bit 0 for completion -- at `0x3D000000`, the address the 2G machine maps `ipodtouch.pke` to and this
  machine left unmapped (a stub at `0x3F000000` was all it had). Every product read back as nothing, so the
  "decrypted" block stayed zero and 0x22009c42 rejected it. `0022` maps `ipodtouch.pke` at `0x3D000000` with the
  SHA-1 engine wired, as the 2G does -- **N82 only**: the 1G's and the iPhone's machines leave that window
  unassigned as before (their 1.x chains RSA in software and never read it, and their NORs are signed for
  devos50's model), so their memory maps are unchanged. The chain now verifies: the padding check reads exactly the block computed
  offline (`cd49d3b3...` -- reversed DigestInfo, 00, ff-run, 01 00), `0x22009d40` returns 0, the img3 verify at
  `0x220055d8` returns 0 and the loader takes its success branch at `0x22005b04`.
  Done since: the SHSH wrap convention is settled and is what `n82nor` writes -- the key is iBoot's KDF constant
  with each 32-bit word byte-reversed (the LLB copies the constant straight into the AES key bank), not a UID
  derivation, and the tag is a plain AES-128-CBC encryption with a zero IV. The prepared device's NOR from
  `firmwarekit create` unwraps back to that same genuine signature in the machine, checked through gdb.
  The gate at the end of that path is **not** the blocker, which is what this entry blamed before: `0x22007da4`
  reads the word at `0x22010f60` (not 0x22000f60 -- one page off) and returns 1 only when its bit 4 (0x10) is
  set, and nothing in the LLB ever sets it. The word lives in the LLB's own BSS (cleared from 0x22010380 to
  0x22012000 by `_start`), its only writer is `0x22007e48` -- reached from do_boot's *failure* path at
  `0x220007e4` -- and that writes 0x003C0020 (bits 5 and 18-21), never bit 4. A run against a rebuilt NOR
  (nor.bin from `n82nor`'s layout, `llb=` + a 4-byte dummy bootrom) reads 0x003C0020 at `0x22005be4`: the gate
  returns 0 and the loader lands on `0x22005cf2`, exactly as before.
  The real stop was one call earlier, and it is now resolved. The success path at `0x22005b04` walks eight
  device-identity names against two things at once: a synthetic "cert" img3 the LLB built at 0x220156e0 (0x44
  bytes: SDOM=1, PROD=1, CHIP=0x8900) and the device's fuses -- SDOM from chip id +8 bits 9:8 (`0x220069e0`),
  PROD = 1 (constant; the call is skipped when `0x2200a580` returns 0), CHIP = 0x8900 (constant, `0x22006a10`),
  SEPO from chip id +8 bits 6:0 (`0x220069f0`, floored at 4), BORD from POWER_ID bits 23:16 (`0x2200672c`), then
  ECID, DATA and KBAG. The tag op `0x22005968` recurses into the handle's child (`0x220057f4` is `[handle+0x14]`)
  and returns the child's result even when its own walk is skipped, so the SDOM lookup at `0x22005b1e` was
  failing on the synthetic certificate, not on Apple's iBoot img3. The 8900 machine used to hand
  `ipodtouch.chipid` `word2 = 0` and left POWER_ID[23:16] at 0, so SDOM read 0 against the certificate's 1 and
  the op returned 1 (tag found, wrong value, then no second tag). `0022` now gives the N82 board a retail part's
  fuses -- chip id +8 = 0x104 (SDOM 1, epoch 4) and a SYSIC `board-id` property driving POWER_ID bits 23:16 with
  4, matching the BORD/SEPO 4 in Apple's own iBoot tags. Both are N82-only; the 1G and the iPhone keep 0 exactly
  as before. With them every check passes (SDOM 1, CHIP 0x8900, SEPO 4, BORD 4; an absent ECID is accepted) and
  the LLB jumps into the iBoot payload at 0x18000000 (lr 0x220074c1).
  **That is still not a boot.** iBoot runs, and the first KBAG operation after the jump reaches the AES device
  with a keybag the engine's built-in GID blob table did not have. The ciphertext at 0x220106e0 is Apple's
  published 5H11 iBoot KBAG (7f0231a5...a9dbca14); its plaintext IV||key is fed02c39a823e52a115e29669d51eb8f
  e47196d2050e913e6eee6fbc00d47a62 (Keys:SUTimberline_5H11). The LLB addresses the AES engine with low
  (0x22...) aliases for its own buffers while the engine's addr-offset (0x80000000) assumed high (0xa2...)
  aliases, so the engine read zeros; 0022 now exposes the LLB window at +0x80000000 (N82-only) and adds the
  5H11 iBoot entry to it_gid_blobs[]. The KBAG op now matches and iBoot decrypts. The 0x3cc00018 wait has been
  short-circuited: a `short-circuit-rx` property was added to the exynos4210 UART (UFSTAT reads 1, UCON reads
  bit 31) and enabled for N82 UART0 only, so the inner poll completes immediately. The LLB's caller still busy-
  loops reading zero bytes from the (empty) FIFO; iBoot is not yet observed to run, so this remains **not a boot**.
  Next: determine whether the busy loop is a DFU/recovery wait needing host input, or whether returning a
  specific byte (or a timeout with no data) lets the LLB proceed to jump into iBoot.
  (Portable/src/Storage.cpp's `boot_route`) must pass `llb=` for this board as `boot::ipod1g` now does (verified by
  running it: `iPhone-3G,...,llb=/a/llb.bin`), and 4.x needs the keybag one-shot through this machine
  (`Hardware::N82` plus an `llb=` restore boot in the helper), refused with that reason until written.
- [ ] A validation run per target that a person doesn't have to watch, extending LT Bench and the
  compat harness (`tools/compat/`):
  1. Machine-readable results: LT Bench writes its results as JSON to its Documents folder, and the
     harness launches it through the guest tools and fetches the file over the USB bridge (house_arrest), in
     place of reading screenshots.
  2. Graphics correctness: fixed scenes drawn into an offscreen framebuffer, read back with `glReadPixels` and
     compared with reference images within a tolerance. ES 1.1 on every device: texture formats (PVRTC,
     RGB565/4444/5551, A8/L8/LA88), blend modes, texture environment and multitexture, point sprites, depth,
     stencil, mipmaps, framebuffer objects. ES 2.0 on SGX devices (iPod touch 3G and later, not the 2G's MBX):
     shaders, render to texture, non-power-of-two textures, depth and stencil formats. Reference images from
     a real device where possible, else from the macOS host; the harness keeps the diff image of a failure.
  3. Performance at a fixed workload, frame times as median and 1% low: a 2D sprite scene (Jetpack's
     title, ~230 sprites), a 3D ES 1.1 mesh scene (Asphalt 5's race, ~125 draws), an ES 2.0 shader scene on
     SGX devices. Plus boot to Home, app launch and Home-screen swipe fps. The current microbenchmarks stay.
  4. A short list of real games per target with the frame rate each should hold, for checks by hand.
  5. Run on Linux, the Poco and the Pixel; results per target in COMPATIBILITY.md and PERFORMANCE.md.

## Performance (current focus)

- [ ] Storage space: give back the space iOS frees. A device's NAND page files only grow: pages iOS
  erases or no longer maps keep their bytes in the app's storage. Options: punch holes
  (`fallocate(FALLOC_FL_PUNCH_HOLE)`) for pages an erase clears, the way QEMU discards; or compact a
  stopped device's page files. Check what Android's file systems (f2fs, ext4) support first.
- [ ] Android: steady ~60 Hz guest UI. Poco F3, engine 64d111110b, Home ↔ Spotlight swipes
  (`inappfps.py --swipes 10`, two runs): 55.3 / 56.3 fps, 94% of frames on the 16.7 ms cadence (was
  44.8–49.2). Pixel not re-measured.
- [ ] Android: steady target frame rate in common period games. Jetpack Joyride's title is the default
  benchmark on both phones, the heaviest scene found on the iPod 2G (Flight Control, Doodle Jump and
  JellyCar hold their targets on both phones and have left the set). Poco, guest tools serial 27: 53.4 fps without the BQL spin (ceiling 58, median 54, 1% low ~28, 8–13
  hitches per 60 s); 57.5 with a 50 µs spin and 58.4 with the 150 µs budget, now the Android default (median 58–60, 1% low
  ~29–30, 1–8 hitches per 60 s). Desktop Jetpack 59. The 1% low (~33 ms frames) is what is left; see
  the hitch leads below.
- [ ] iPod touch 4G 6.1.6 on the Poco (PERFORMANCE.md, "iPod touch 4G"): Doodle Jump's title 45–49 fps
  (ceiling 54–60), Asphalt 5's intro movie ~16 of 30, Jetpack's title ~23–24 (median 24; desktop
  ~27–28, vCPU-bound), Epic Citadel ~6–8 (runs since `d3768ae49c`; vCPU-bound). Next: Flight Control
  (desktop 54–58; on the Poco its PLAY! button ignores `adb input` taps that UIKit alerts take: find out
  why before measuring), Real Racing (desktop attract demo 35–45), the Asphalt 5 race. Open option:
  report a headset plugged in (CS42L59 register 0x33 bit 7) so iOS skips speaker protection (~10% of
  the vCPU in games); a product decision, since the guest then routes audio as to headphones.
- [x] IPA installs (PERFORMANCE.md, "App installs"): unpacking progress from the guest's free space,
  limits that follow it, 1 MiB AFC writes, NAND FIFO bulk moves. Asphalt 5 on the Poco 4G: timed out
  after ~10 min → done in 240 s. Left: the 2G's unpack is guest-CPU-bound (~148 s on the desktop); the
  4G's IOP round trip per NAND request (~1.6 ms on the Poco). Check the Pixel.
- [x] BQL spin on by default on Android with the 150 µs budget (engine `b5708085da`): +7.6% and
  hitches 30 → 8 on the Poco, then +2.1% for 150 µs (PERFORMANCE.md).
- [ ] BQL spin follow-ups: interleaved pairs on the Pixel (JellyCar and a 60 fps scene) and one more
  Poco game with `LT_BQL_SPIN=off` as the A arm, idle engine CPU with the spin on (it burns up to
  150 µs per contended take), and a desktop measurement before turning it on there.
- [ ] APPLE_fence as a real EGL fence sync (patch `ci/engine-patches/0002-engine-gles-apple-fence.patch`,
  `LT_GLES_APPLE_FENCE=glfinish` for A/B). Setting, testing and finishing a fence used to be a
  `glFinish()` each. Count the fence calls per frame in the benchmark scenes first (`IT_GLES_PROF=1`);
  an ordinary scene may make none, and then there is nothing to win. Measure in the SGX-era titles that
  pipeline uploads against frames (Real Racing, Asphalt 5, Epic Citadel), interleaved, and check that a
  fence still tests true after it has been finished.
- [ ] Presenter: the per-frame convert is a table shuffle on AArch64 now (`convert_row_rgba`,
  four pixels a lookup); before that it was a scalar R/B swap over every pixel, which at the
  iPod touch 4G's 960x640 is 614K pixels a frame on the thread that also shares cores with the
  vCPU. Take `present_stage`'s Scale time on the 4G (`F post-complete-ns` profile lines) before and
  after, and the game frame rate in the same pairs; the arithmetic says ~0.5 ms a frame, which is
  small unless the frame budget is tight.
- [ ] One guest read per draw for interleaved arrays (patch
  `ci/engine-patches/0008-engine-gles-interleaved-arrays.patch`): the bind copied overlapping array
  ranges once per array. Unmeasured, and its size depends entirely on how much the games' arrays
  overlap, so take it in a game and not as an average: `IT_GLES_PROF=1`'s array time per draw, and the
  draw's host time, in Jetpack's title and Asphalt 5's race. Check the geometry is unchanged (`gl-dump`
  scenes, and a game's HUD text), since a wrong interior pointer shows up as displaced or garbled
  vertices rather than as an error.
- [ ] vCPU threads on the big cores (`cpu_affinity.h`, `LT_VCPU_BIG_CORES=off` for A/B): a scheduling
  guess, so it needs interleaved runs on both phones with the 1% low and the hitch count as the numbers,
  not the mean. Read the `[perf] vCPU threads prefer N of M cores` line first to know what mask the
  device actually produced -- on the Pixel's Tensor the clusters are not the Poco's, and a mask of one
  core would be worse than none. Also check the engine's other threads are not starved (frame time
  distribution, and `IT_VCPU_ACCT` for vCPU busy time) and that a hot phone (thermal throttling) does
  not lose more from the restriction than it gains.
- [ ] A presented frame's pages resolved once (patch `ci/engine-patches/0006-engine-gles-frame-pages.patch`):
  the synchronous copy wrote a 960x640 frame with 640 `gles_guest_rw` calls. Unmeasured, and small by
  arithmetic (tens of microseconds); take it where the frame budget is tight rather than as an average:
  `IT_GLES_PROF=1` present time on the Poco, and one run on the 2G, whose presents go through the panel
  path and not this one. Confirm the fallback still reissues a present when a page is missing: an app
  that has just mapped its CA surface is the case (`present:write` must not appear when the reissue
  works).
- [ ] Presenter fallbacks (patch `ci/engine-patches/0007-engine-gles-present-fallbacks.patch`): the
  readback no longer drains the pipeline first (`LT_READBACK_FINISH=on` to compare), the AHB lock is the
  only submit a present makes, and the RGBA/BGRA row swap is a shuffle on AArch64. The readback is the
  iPod touch 2G's path and the ANGLE provider's: take `IT_GLES_PROF=1` present time on a 2G boot, and in
  a game on a 16-bit surface, before believing the average; check the picture did not change (a torn or
  swapped frame is the failure mode of the `glFinish` removal), and check the swap on a device that
  actually refuses BGRA storage (`[gles-ahb]` says which format the surface got).
- [ ] The synchronous present's GPU wait (patch `ci/engine-patches/0005-engine-ahb-present-fence.patch`,
  `LT_AHB_FENCE=off` for A/B): the path that copies the frame on the vCPU waited with `glFinish()` and then
  locked the buffer with no fence; it now passes an EGL native fence to `AHardwareBuffer_lock`, as the
  queued present does. Unmeasured: `LT_GLES_AHB_PATH=on` reports stage 1 (GPU completion) and stage 2 (row
  pitch, now asked once at attach) per present, so take those two on the Poco and the Pixel, then the frame
  rate in interleaved pairs **with recording on** -- the frame metrics turn the queued present off, so a
  recorded run is the case this changes. Check the pixel report (`IT_GLES_FRAME_METRICS=1`) and the picture
  for a torn frame, and that `eglCreateSyncKHR`/`eglDupNativeFenceFDANDROID` exist on both phones: the
  engine prints `[gles-ahb] no native fence` once if they do not and falls back.
- [ ] Presenter and vsync threads at `THREAD_PRIORITY_DISPLAY` (`display_priority.h`,
  `LT_PRESENT_PRIO=off` for A/B). Unmeasured: take the 1% low and the hitch count rather than the mean,
  on both phones, and check that the presenter preempting the vCPU costs the guest nothing.
- [ ] Confirm the two engine fast paths, now on by default on Android (PERFORMANCE.md, patch
  `ci/engine-patches/0003-engine-tcg-fast-paths.patch`; `LT_IBTC_L2=off` and `LT_TB_LOOKUP_INLINE=off`
  are the A/B arms): the indirect miss-helper cache (+2.2% in 3 of 3 pairs) and the inlined TB lookup
  hit (ahead in 6 of 6 pairs, flat with the array cache). Measure each on top of the BQL spin (now the
  Android default) and in a game on the iPod touch 4G, which is the vCPU-bound case they should help most.
- [ ] Transparent huge pages for guest RAM (patch `ci/engine-patches/0003-engine-tcg-fast-paths.patch`,
  `LT_RAM_HUGEPAGE=off` for A/B): unmeasured, and a no-op where the kernel has no THP. Take a 3D scene
  (Asphalt 5's race, Epic Citadel) as well as Jetpack, since the guess is host dTLB pressure on guest
  data; also check the engine's RSS and that nothing stalls while khugepaged collapses the 128 MiB.
- [ ] Assassin's Creed: Altair's Chronicles holds ~19–20 fps on the Pixel 10, which may be the game's
  own cap (as Asphalt 5's 25 is). The overlay shows the guest CPU at 50–60% while the engine reports
  95–100%: find where the engine time goes that the guest does not account for (frame inspector
  capture `lighttouch-hitch-20261019-225636.zip`, then a simpleperf profile), and confirm the cap on the
  desktop. An audio loop was seen once; reopening the app cleared it.
- [ ] Jetpack hitches on the Poco (PERFORMANCE.md, "Hitches in Jetpack's title"; capture tools in
  PROFILING.md). Leads, by evidence:
  1. Held refreshes recur 88–92 ticks (~1.5 s) apart in four sparse captures (`LT_FRAME_PATH`). Follow
     the guest present and compositor queue boundaries before each one, including the work that starts
     before the visible gap, and compare with ordinary intervals.
  2. Audio: the AAC decoder runs before 48 of 87 gaps over 30 ms, and its converter's 2-mod-4 output
     batches take ~420 µs a call through ARM1176 alignment traps (25 µs aligned). Join exact converter
     batches to the recurring misses. Android now performs a misaligned LDM/STM instead of faulting
     (patch `ci/engine-patches/0004-engine-ldm-unaligned.patch`, `IT_LDM_UNALIGNED=off` for A/B): check
     that the trap count falls to zero, that the converter call time follows it, that the 30 ms gaps
     drop, and that the sound is unchanged in a game with music — then either keep it or revert it.
  3. Logging: the two longest gaps in one capture follow ~26 ms of launchd + syslogd work. Find which
     stderr or IPC request it serves before changing logging again (the tally experiments were rejected).
  4. Bluetooth: a 166 ms gap with 84 ms of BTServer work, and a 10 s BTServer timeout and relaunch at
     one boot (`LT_BT_PATH` shows every HCI reply injected). Capture UART FIFO drain, timeout and IRQ
     state around a reproduced failure. Don't log firmware payloads.
  5. The rest of the BQL waits: the 150 µs spin removes most short sleeps, but longer waits and slow
     wakeups from guest idle remain. Find the lock owners and main-loop work first; the PL080's
     per-element audio dispatch and the LCD's dirty tracking are the known holders.
- [ ] Pixel gameplay pauses: a 214 ms Jetpack gap had 206 ms of execution wall time and 83 ms of vCPU
  CPU time. Capture a scheduler trace with CPU samples during the scene. Don't assume the Poco's causes.
- [ ] Recording overhead: the Android Start/Stop profile costs 6–7% of the Jetpack frame rate on the
  Poco (54.0 → 50.0 and 52.7 → 48.6 fps in pairs). Make it cheaper, or say in the UI that recorded rates
  run low. Consider Android 15's `ProfilingManager` for host scheduling traces next to it.
- [ ] Indirect branches with many targets (`objc_msgSend`'s final jump goes to every method): LT Bench
  `icall` is 3–6× a direct call. Rejected so far (PERFORMANCE.md): 2-way and 64K jump caches,
  revalidation across TLBIASID, an inline jump-cache probe in generated code (`icall` 32 → 15 ns, no game
  gain) and an eight-bucket per-site cache (+96 bytes per TB). Untried: promoting an inline probe's hit
  into the site's two-entry cache. `LT_IBTC_L2` (above) is the open lead.
- [ ] LT Bench `thread-switch`: a pipe round trip between two threads takes 65 µs on the Poco (26 µs on
  the desktop), 4× a Mach RPC to another process. Not a wait: during the test the vCPU runs ~95% of
  the time and is halted <1%, and a desktop profile is flat (no emulator hotspot), so it is guest
  kernel work: four BSD syscalls and two scheduler switches per round trip, against two Mach traps
  with a direct handoff for the RPC. Left open only to compare with a real device.
- [x] Install the quiet GL shim in place (engine `7f744e80cc`, guest tools serial 27): Linux
  `lighttouch-linux --library LIB --record ID --set-guest-package ITPACK`, Android "Guest tools" on a
  stopped device. Both benchmark phones have it; the Poco has the private serial 29 from the rejected
  tally experiment, which behaves as 27 against the current host.
- [x] Prepare guest tools for public distribution (serial 30, engine `e95888e9cb`). AppSync's signer
  certificate was Apple's "iPhone Activation" certificate; it is now a self-signed Un1box one.
  The `contrib/` sources carry no per-file headers, which qemu-ios's LICENSE covers as
  GPL-2.0-or-later. Tested on the Poco: serial 30 installed at boot (good 30), and Enigmo 4.1
  installed through AppSync and opened. The armv7 package was built but not run. The helpers still
  build against Apple's iPhoneOS 3.1.3/3.2 SDK headers and link stubs from a third-party mirror.
  Apple's own 3.1.3 SDK installer is on the Internet Archive (docs/BUILDING.md, "The Mac"); try
  building from it instead.
- [x] Guest package verdicts on Android and Linux. The portable runtime never told the guest's loader
  (qemu-ios `contrib/it-boot`) that a package was good, so `it_boot` reverted any package newer than
  the record's after two boots (`MAX_TRIES`) and refused that serial from then on. That is why serial
  27 installed by hand lasted two boots. `Portable/src/GuestPackageJudge.hpp` now judges each boot as
  the macOS app's `GuestPackage.verdict` does: good after 10 s with the agent alive and a loader
  report, bad after 300 s of running time without that. Time paused does not count. The verdicts go to
  `state/guest-verdicts`, and each offer carries them as `verdict good N` / `verdict bad N` lines.
- [x] Update a record's guest tools in place, keeping the device. `lt_library_set_guest_package(library,
  id, path, ...)` refuses while the record is open (`state/.lease`) or when the file is not an
  `ITPACK01` package, then stages and swaps `assets/guest.itpack` and rewrites `guest_package_sha256` in
  `record.json`. The guest's `it_boot` installs a newer serial over the existing system at the next
  boot, keeping apps and data. Linux: `lighttouch-linux --library LIB --record ID --set-guest-package
  ITPACK`. Android: "Guest tools" on a stopped device applies the file to the selected device. Tested:
  desktop (serial 26 record → 27, two boots judged good) and the Pixel (26 ↔ 27 through the picker).
- [ ] Guest tools update, follow-ups: check that the package has a family for the record's board and
  build before swapping (today an older or mismatched package is accepted; `it_boot` then keeps the
  installed serial), and add the action to the Windows and macOS apps.
- [x] LT Bench GL tests (`gl-get`, `gl-state`, `gl-draw`, `gl-sprite`, `gl-upload`, `gl-present`), run on
  the desktop, the Poco and the Pixel (docs/GUEST-BENCHMARKS.md, PERFORMANCE.md).
- [x] Fewer host GL calls per draw: the client-array cache (engine `6762325419`, on by default) skips
  pointer, enable and client-unit calls that change nothing (setup + cleanup 0.619 → 0.228 µs per draw on
  the Pixel). Strict `glGetError` checks stay (`IT_GLES_STRICT=0` was rejected).
- [ ] Dynamic TLS in the engine. `libqemu-arm.so` is `dlopen`ed, so each `__thread` access in QEMU's
  hot paths (`current_cpu`, the RCU reader) goes through `tlsdesc_resolver_dynamic`: 1.2% of the vCPU
  in Jetpack, 3.2% in `gl-sprite` on the Poco. Find the hot accessors (a call-graph profile), then cache
  them or move them out of TLS.
- [ ] Texture upload on the Pixel: `gl-upload` (16 KiB `glTexSubImage2D`) is 51–57 µs against 12 µs on
  the Poco and 3–4 µs on the desktop. It looks like the Pixel's GL stack (ANGLE or the IMG driver).
  Profile it before testing a game that streams textures.
- [ ] The guest kernel is 22% of the vCPU in Jetpack on the Poco (half the time in translated code).
  It is spread thin: locks, Mach IPC, the scheduler, timers, IOKit work loops. `0addc3e156` made its
  lock and interrupt-mask instructions cheaper. `LT_EXCEPTION_PROF=on` counts exceptions, SVCs and
  Mach messages; next, find which of them the emulator makes expensive.
- [ ] Desktop IPA install rejects archives Android accepts: Jetpack Joyride 1.3.5 (Legacy Store copy
  5997) has an entry whose central-directory name differs from its local header (an OpenFeint
  `.norm` file aliasing `Default-Portrait~ipad.png`), and Python's `zipfile` refuses it ("File name in
  directory ... and header ... differ"). Skip or tolerate such entries like the Android installer.
- [x] Pixel: the AHardwareBuffer present (engine 4de4ae5ba1) takes the `IOSurface` path on the Pixel's
  PowerVR driver and renders correctly (LT Bench).
- [ ] Pixel: the user sees Doodle Jump's menu swing between fast and stuttering. Per-second fps
  (`FC_SERIES=1`, 60 s, 974c213352 + b11ef28b): ADPF on 31.3 and 29.5 mean, each second 19–44; ADPF off
  17.3 and 18.6, 11–29. The swing is the same proportion (about ±25%) either way and no second
  reaches 60, so ADPF is not causing it (it is worth 1.7× here). Next: per-frame gaps against the
  BQL hold log, to see whether the slow seconds line up with main-loop work (audio DMA, LCD).
- [ ] Try the engine's upstream merge (`qemu-ios` `dev/upstream-sync`, 7ab545390b) on a phone;
  verified on Linux only.
- [ ] Desktop frontends poll for frames (Linux 10 ms loop, Windows `SDL_Delay(8)`); move them to
  frame-published wakeups like Android.
- [x] Document every performance change and its measurement: [PERFORMANCE.md](PERFORMANCE.md).
- [x] Guest fps readout and 60 s graph in the Android app (b11ef28b).
- [x] Manual Start/Stop profile in the Android app, next to the fps graph (engine `50a08eb2d2`):
  frontmost app, per-frame GL totals, slow GL calls, BQL waits and holds, Android present stages
  ([PROFILING.md](PROFILING.md)).

## Audio

- [ ] Voice Memos can stop a recording (patch `ci/engine-patches/0012-engine-voice-memos-aac.patch`): iOS
  encodes AAC on the AMC and the model only decoded, so on the iPod touch 4G's 6.1.6 neither Stop nor
  Pause ever took effect and the guest sat at 100% CPU from the moment a recording started — AudioCodecs'
  ACTransformerEncoder polled the transformer for packets forever. The patch adds the encoder program
  (libavcodec's `aac`: AAC-LC at the parameter block's channels, rate and bit rate), the port's PCM input
  (CDMA 0x17 writes TO the port, and `port_sink` -> `s5l8930_cdma_sink_done` completes the chain), the
  packets out through bank 5's list and the slot status the driver reads. It also names a slot by the
  larger of its job and the program's capacity, so the LC program's 2 KiB mono frame in 4 KiB slots plays
  back to the end instead of stopping after the first frame until the driver restarts the stream. FFmpeg
  builds gain `--enable-encoder=aac` (the engine's `contrib/portable/build-deps.py` here, and
  `Windows/tools/build-engine.sh` for the Windows engine): without it libavcodec has the decoder only, the
  encoder warns and fails the stream, and Voice Memos behaves exactly as it does today. Ported from the
  engine's upstream, `blake-lucas/qemu-ios` `34761c9b0` and `dad27392d`, and checked there on a Poco F3:
  a 5 s memo records from the phone's microphone, stops, lists as 0:05 and plays back to the end, at ~50%
  guest CPU while recording instead of 100%. **Not re-run on a Un1box build.** To check, in order: the
  same recording on the 4G (needs the microphone switch on, `0009`); a pause and a resume mid-recording; a
  second recording straight after the first; a ringtone still playing, since 32-bit stereo jobs share the
  slot arithmetic; and a snapshot taken mid-recording, where the encoder's codec state is not migrated (it
  re-primes) but its position in the output is. The engine's own slice test (`tests/slice/ipod-amc-aac.c`)
  encodes a tone through the same path and decodes the packets back. Upstream's later "AMC: decode without
  the BQL" rework is not in this engine and the encoder needs none of it, so the patch carries the
  encoder's fields only.
- [ ] Microphone on the phone (patches `ci/engine-patches/0009-engine-microphone-input.patch` and
  `ci/engine-patches/0013-engine-microphone-a4-boards.patch`): the phone's
  engine runs its audio backend as `driver=none`, and a first build of this patch put the frontend's ring
  *behind* the port's input voice as a fallback — which is why the first device test still heard silence
  in Voice Memos and Talking Tom. `audio/noaudio.c` does open an input voice (`max_voices_in`,
  `no_init_in`, `no_read`) and hands out silence paced at the port's rate, so the fallback was never
  reached. The RX FIFO now asks the ring first (`host_mic_read_frame`) and only falls through to the
  voice's ring when the frontend pushed nothing, which is every case on the Mac and every case with the
  switch off. Every layer of the path is checkable without a device or an engine build:
  `python3 tests/mic/run.py --engine qemu-ios` (`--sanitize` adds ASan/UBSan) slices the capture port
  out of `hw/arm/s5l8930_i2s.c`, the API out of `Portable/src/Runtime.cpp` and the JNI glue out of
  `un1box_jni.cpp`, runs them, and checks the wiring between the layers — the ordering above is one
  of those checks, precisely because getting it wrong sounds exactly like a broken microphone. The CI
  job runs it before the engine build. The frontend pushes what `AudioRecord` captured into a bounded ring that the same RX FIFO
  reads (`hw/arm/host-mic.c`), and the guest side is unchanged: CDMA 0x1b, the same pacing, the same
  FIFO, all of which the iPad's `mic-check` and Shazam already exercised with a host voice and with
  `tone-hz`. **Not measured and not yet heard on a device by us.** Every board this app builds now sets
  the property: the A4 ones — the iPad 1, the iPhone 4 and the iPod touch 4G — in `hw/arm/ipad1.c`, and
  the S5L8920 boards (the iPhone 3GS and the iPod touch 3G/2G) in `hw/arm/s5l8920.c`
  (`0014`). The S5L8920 was left out before because a 3GS was heard recording silence with the ring
  wired; that run predates the ordering fix, when the backend's silent input voice was read before the
  frontend's ring, so every phone without a real host voice heard silence. `0014` also maps the
  S5L8920's separate FIFO window at 0x84500000 to its full 1 KiB instead of four bytes: its capture
  chain reads the RX FIFO at +0x38 of that window, where the old model returned 0, which is a second
  way a 3GS could record silence while the port itself ran. The 3GS also gets its i2s1/Voice port
  now: iOS 6 builds the input side of its audio device from both I2S controllers, and with only
  i2s0 the guest had an output route and no microphone at all (Voice Memos: "Connect a
  microphone"). The Voice port has no host output (it is the telephony path) but the same RX FIFO
  from the phone's ring. Check on the phone before believing it.
  The switch is read when the guest starts, so turn it on before starting (or restart the guest
  afterwards), and grant Android's microphone permission when it asks. To check, in order: the guest's
  Voice Memos recording of a known sound at 44.1 kHz; `Native.microphoneInfo` (`capturing` 1 and
  `sampleRate` 44100 while iOS records, `droppedFrames` staying near zero); a recording under a 22.05 kHz
  route (VoiceOver's speech rates, and the 4G's codec switch) where the resampler is what preserves pitch;
  a second recording straight after the first, where a stale tail would show; and a call in an app with
  audio input plus output at once. Then the cost: the ring costs the vCPU one mutex and a frame copy per
  RX frame, so compare a game's frame rate with the microphone switch on and off (the recorder itself
  runs on its own thread, in 23 ms blocks). One platform caveat to check on Android 14+: the worker's
  foreground service is declared `specialUse`, so a capture attempted while the app is in the background
  can be refused by the platform (the recorder's error then says so, and the guest hears silence); the
  switch is meant for recording while the device is on screen.
- [ ] Microphone for the desktop frontends: Linux and Windows push nothing, so the guest still hears
  silence there; macOS uses CoreAudio's input voice and does not go through the ring. An `lt_runtime_mic_*`
  frontend for Linux is a `parec`/`PulseAudio` reader in `Portable/`, not an engine change.

## Firmware and assets

- [x] Rewrite [ASSETS.md](ASSETS.md) easiest route first: `tools/get-assets.py` (downloads the
  upstream app ZIP and unpacks it on any OS, including guest.aar's LZFSE Apple Archive), then by
  hand, then IPSW preparation. `--verified-tools` makes the folder IPSW preparation needs
  (the n72-only `lighttouch-prepare` was verified with it; `firmwarekit` replaced it).
- [x] Boot the bases `get-assets.py` unpacks. LightTouchMac prepares them with `aes-uid=hardware`
  (its NOR wraps the SHSH with iBoot's encrypting UID derivation), and the v0.0.5 engine accepted only
  `engine` or `legacy`, so every port failed at engine start with "aes-uid must be 'engine' or
  'legacy'" (reported on Windows). Engine dev/perf now carries upstream's `cb400606d2`. Checked on Linux:
  the v0.0.5 engine fails with that error on an imported `n72ap-7E18.itbase`, and the new engine boots
  it to SpringBoard. Users need a new release to get it.
- [ ] Owner decision: attach `LightTouch-n72ap-7E18.zip` (itbase + armv6.itpack + bootrom.bin,
  built locally in `~/Documents/LightTouch-Development/release-assets/`) to a release. It is
  Apple's copyrighted firmware; upstream and devos50/qemu-ios `n72ap_v1` host the same kind of
  files, but rehosting carries DMCA-takedown risk. If attached, add it as route 1 in ASSETS.md.
- [ ] Android: download and unpack the upstream files in-app (port the get-assets.py decoder), so
  phone-only users need no computer and nothing is rehosted.

## Cleanup

- [x] Prune the upstream Mac app code (branch `dev/cleanup`; the macOS port still builds with SwiftPM
  from the root `Package.swift` via `macOS/build-shared.py`):
  1. [x] Xcode project/workspace, xctestplans, `Packages/BuildTools`, `Packages/ReleaseChecks`,
     `Models/`, the upstream `scripts/` (kept `check-android-package.py`, `measure-android-session.py`),
     `tests/offline`, `tests/sessions` and the Xcode-only `Configuration/` files (b40cb574).
  2. [x] `firmware-catalog.json` now lives in `Portable/firmware/` (2a9a518f). `CActivation` stays in
     `Packages/FirmwareKit/Sources`: SwiftPM cannot take a target path outside its package and FirmwareKit
     stays for the macOS port; `Portable/firmware` already compiles it from there.
  3. [x] `LightTouchMac/`, `LightTouchServices/`, `macOS/build-native.py`, the `macos-arm64` dispatcher
     target and the `Un1box`/`CLockdown`/`LightTouchServices` targets (57bb9aaa).
     `Packages/DeviceServices` stays: `LightTouchCore` (linked by `LightTouchDesktopHost`) depends on
     `HostServiceWire`/`HostServiceClient`.
  4. [x] `CONTRIBUTING.md` rewritten without Xcode; stale handoff/branch notes and the stopped TCG
     profiling proposals removed.
- [ ] Verify the SwiftPM macOS build after the cleanup on a Mac (`macOS/build-shared.py`, or at least
  `swift build --product LightTouchDesktopHost --product LightTouchDevice`, then
  `swift test --package-path Packages/LightTouchCore`). `Package.resolved` lost its Sparkle pin by hand;
  SwiftPM will refresh its origin hash.
- [ ] Further pruning, needs a Mac to compile-check: most of `Packages/LightTouchCore` is upstream Cocoa-app
  logic (App, Apps, UI, Capture, Catalog models) that `macOS/SharedHost` does not import; trim it to what
  `NativeSession`/`Import`/`NativeAppServices` use, then drop `Packages/DeviceServices` with it.
  Also unreferenced since `scripts/` went: `build-support/{sources.json,developer-disk-images.json}`.

## Android bugs seen, not yet fixed

- [x] The first touch after the guest wakes was often ignored: the "Guest screen asleep" label sat
  above the guest view and the view jumped down on wake. It is now an overlay on the guest view.
  (Harness note: the guest re-sleeps ~5 s after a Power wake; a second Power tap before the wake
  shows puts it back to sleep.)
- [ ] The camera is off and out of Settings again. On the iPod touch 4G (6.1.6) the phone's frames
  do reach Camera.app at 14 fps, but the picture is upside down (sensor orientation is not applied),
  the colours invert after the guest switches sensors (the NV12 conversion or the host frame's
  format), and the guest sat at 99% CPU with the sensor switch pressed. A fix needs a device to
  check each of those, so the worker keeps the capture off and the row is gone rather than shipping
  a broken switch. The engine models the ISP on the A4 boards only (iPhone 4, iPod touch 4G, iPad 1);
  the S5L8920 boards have no ISP model at all, so an iPhone 3GS still cannot use the camera.
- [ ] The guest's network is IPv4-only (`0016`, `0017`): every board's default `wifi0` user net is
  created with `ipv6=off`, and the Android resolver answers AAAA questions with an empty NOERROR
  instead of the phone's IPv6 addresses. netd answers whether or not the phone can route the
  address, and slirp's NAT66 is both slower than its IPv4 path and dead on a carrier or VPN that
  black-holes IPv6: iOS 6 then waits out a connect that never leaves the phone before trying the A
  record, on every site and every Cydia source. The resolver cache also lives 300 s now instead of
  60. This is a deliberate loss of IPv6 in the guest; if the phone's IPv6 path is later measured to
  be reliable, the filter should become a runtime check again. Not measured on a device yet.
- [ ] Stop was seen disabled once after Store use; not reproduced.
- [ ] The Store's install queue keeps the guest running with Un1box off screen (then pauses it when the
  queue is empty); not yet tried on a phone. Guest audio is not muted meanwhile, and Android 14+ ends a
  `dataSync` foreground service after six hours a day.
- [x] Store overlay lacks `testTagsAsResourceId`, so UI automation cannot find its controls.
- [ ] Some catalog apps marked compatible need iOS 4 APIs (Doodle Jump 3.x: GCD; the n72 search row
  is 3.6.1). Consider flagging apps that weak-link iOS 4 symbols, or surfacing the crash answer
  automatically after a quick quit.
- [ ] The Store's "Why did it quit?" now shows the faulting thread's frames (it filtered them out
  before, so every crash looked like the same `EXC_BAD_ACCESS at 0x0`), names the binary the crash
  is in and whether that it is the app or a system library, with the engine and guest-serial log
  tails. "Record the next launch (30 s)" captures the guest's syslog relay while the app starts,
  which the crash report cannot replay. The relay itself has never been exercised on a device.
- [ ] Asphalt 8's latest report was a null write in `libsystem_c.dylib`, called from Asphalt8. The
  engine log narrows it down: `glMapBuffer` could not return storage because the game's 96-byte
  buffer was created with `glBufferData(..., NULL, ...)`. The GLES shim now allocates guest-side
  backing for this case and the host maps it; verify the patched build and game on a phone.

- [x] Battle Bears: Zombies! was guest-CPU-bound (desktop ~24 fps, Pixel 22): its OpenFeint 2.9.1 `_mainDefault:`
  thread spins on an empty run loop. Guest tools serial 31 make that wait sleep (gles-public); 29.6–29.7 fps, the
  game's cap (PERFORMANCE.md). Check on the phones.

- [ ] Installing a very large app over the USB bridge: profiled and sped up (the IPA installs item
  above). The guest "crash" was likely a killed engine's NAND overlay (fixed in `b704f259fa`); not
  reproduced on the 4G or 2G desktop runs of 2026-10-22.

- [ ] Doodle Jump on the iPod touch 3G (5.1.1) plays at double speed: physics run twice as fast as they should.
  An accuracy bug (timer, display-link or vsync rate), not a performance one.

- [x] iPod touch 4G (6.1.6) on the Pixel 10: in gyro driving games (Real Racing with Gyroscope on), "down"
  re-centred every so often. The accelerometer's z was upside down (face up read as face down), so iOS's motion
  fusion disagreed with the gyro on every forward or back tilt. Fixed in the engine (cdd01aec99); confirm on the
  Pixel in Real Racing.

## Android front end (dev/ui)

- [ ] Save & Stop: keep the guest's state across app close and phone reboot. The engine has
  `qemu_ios_snapshot_save2` and `-incoming`, but `gles_save_blocker` refuses migration while GL
  contexts are live on EGL hosts, and the GL serializer (`hw/arm/gles-host-snapshot.c.inc`) is
  CGL-only. Needs: an ES1/ES2 state capture (no `glGetTexImage`, so read textures back through an
  FBO), a runtime save + "suspended" marker per record, and `-incoming` restore on start. The UI
  hook exists: `MainActivity.canSaveState` turns the Stop dialog's primary action into Save & Stop.

- [ ] Web proxy (port of the Mac's, per device in Settings: Off / Direct / Archive with a date). The guest
  half ships in the guest tools: `itproxy on|off` points iOS's HTTP/HTTPS proxy at 10.0.2.100:3128 and
  `ittrust` trusts a CA. The Mac's host half to port: `LightTouchDevice/WebProxy.swift` (HTTP/1.0 replies, TLS 1.0
  terminated with a per-host leaf; direct, archive from the Wayback Machine, off) with `WebProxyAdapters.swift`
  (Weather, Wi-Fi location, retired hosts), `DeviceRuntime/WebProxyCA.swift` (the device CA and leaves, hand-written
  DER), `LightTouchCore` `WebProxyConfiguration`/`WebProxySetup`/`DeviceWebProxy` (routing file, then route and
  trust through the guest agent). Android needs: (1) an engine guestfwd that reaches the app (the Mac's
  `guestfwd=...-cmd:/usr/bin/nc -U SOCK` needs `/bin/sh` and `nc`; a per-connection Unix-socket target in
  `net/slirp.c`, passed as `-netdev user,id=wifi0,...` in place of the boards' default); (2) the proxy in the
  engine service (check that Conscrypt still serves TLS 1.0 with a cipher iOS 3 offers, else the engine's OpenSSL); (3) the CA and leaves
  (port the DER writer; Android has no public certificate builder); (4) a guest agent client to run `itproxy` and
  `ittrust` (Android has none yet); (5) the Settings row. (Battle Bears' spinning thread waits on an empty run
  loop, not on the network, so this is unrelated to it.)

## Guest graphics

- [ ] `[gles] UNHANDLED glBindVertexArrayOES (id 837) argc=1 -- returning 0; the guest will render
  wrong` (engine patch 0014): an app that keeps its arrays in a vertex array object was handed 0 by
  `glGenVertexArraysOES`, so the object it bound was the default state and every pointer it had set
  through its VAO belonged to nothing -- the draw ran with the arrays off. The bridge now keeps a
  VAO as a name for the array state its context already holds (the ES1 client arrays, the texture
  coordinate ones, the generic attributes with their normalized flags, and the element-array
  binding), in the OES and the EXT spellings alike, and asks the host for no VAO of its own: the
  host may be an ES 1.1 context, and both draw paths re-apply the arrays anyway. Which apps this
  fixes is not yet measured; verify a patched build on a phone.
  `python3 tests/gles/run.py --engine qemu-ios` drives the state machine the engine implements.
- [x] Untextured white or grey geometry on Android (engine 4ae00eaca8): Jetpack Joyride's lab
  background, Battle Bears' zombies and menu art, Real Racing's opponent cars and scenery. Cause:
  ES `glTexImage2D` does not convert between formats, and the bridge uploaded opaque PVRTC (decoded
  to RGBA) as `GL_RGB`, so each such upload failed with `GL_INVALID_OPERATION` (engine log:
  `REFUSED upload-error:0xde1:0x502`) and the texture stayed empty. Desktop GL converts, which is
  why Linux and macOS never showed it. The upload now does the conversion itself. Confirmed on the
  Poco F3 (Jetpack: white before, correct after, same NAND) and by the user on the Pixel 10
  (Jetpack, Battle Bears, Real Racing).
