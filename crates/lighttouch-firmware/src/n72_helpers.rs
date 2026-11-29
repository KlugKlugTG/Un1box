//! The iPod touch 2G recipe's standalone pieces: the tables the bake writes, and the Mach-O, img3 and plist readers
//! the board's steps use. n72_recipe.rs re-exports the ones other modules import from it (n45_recipe's readers and
//! bake_prefs, k48_recipe's kernelcache_path), so their paths stay as they were.

use crate::create::Context;
use crate::error::Result;
use crate::fitcheck::{self, Firmware, Fit};
use crate::hfs::Editor;
use crate::plistedit;
use crate::{files, img3};
use plist::Value as Plist;
use serde_json::{json, Value};
use std::collections::BTreeSet;
use std::path::{Path, PathBuf};

const KC_PREFIX: &str = "/System/Library/Caches/com.apple.kernelcaches/";
pub(crate) const PREFS: &str = "private/var/mobile/Library/Preferences";
pub(crate) const AGENT_JOB: &str = "System/Library/LaunchDaemons/com.qemu.it-agent.plist";
pub(crate) const SPRINGBOARD: &str = "System/Library/CoreServices/SpringBoard.app/SpringBoard";
const MBX: &str = "System/Library/Frameworks/OpenGLES.framework/MBXGLEngine.bundle/MBXGLEngine";
/// The baked guest tools (and it_typein in SpringBoard) that must all load for any to be installed.
const GUEST_TOOLS: [&str; 4] = ["it_agent", "it_typein.dylib", "sblaunch", "sbdlicon"];
/// SpringBoard's first-run "Edit Home Screen" tip stays down once com.apple.springboard SBDidShowReorderText is true.
const REORDER_TIP: &str = "SBDidShowReorderText";

/// set-sound-defaults.py: the five Sounds switches of a new device.
pub(crate) fn sound_defaults() -> Vec<(&'static str, Vec<(&'static str, Plist)>)> {
    vec![
        ("com.apple.mobilemail.plist", vec![("PlayNewMailSound", true.into()), ("PlaySentMailSound", true.into())]),
        (
            "com.apple.springboard.plist",
            vec![("calendar-alarm", "/Applications/MobileCal.app/alarm.aiff".into()), ("lock-unlock", true.into())],
        ),
        ("com.apple.preferences.sounds.plist", vec![("keyboard", true.into())]),
    ]
}

/// Paths the guest-tools bake creates (ipod2g_device.GUEST_TOOL_OWNERS), owner set in the catalog if present.
pub(crate) fn guest_tool_owners() -> Vec<(u32, String)> {
    let mut v: Vec<(u32, String)> = [
        "usr/local",
        "usr/local/bin",
        "usr/local/bin/it_agent",
        "usr/local/bin/sblaunch",
        "usr/local/bin/sbdlicon",
        "usr/lib/it_typein.dylib",
        AGENT_JOB,
    ]
    .iter()
    .map(|p| (0, p.to_string()))
    .collect();
    v.push((0, format!("{MBX}.stock")));
    for p in ["com.apple.mobilemail.plist", "com.apple.springboard.plist", "com.apple.preferences.sounds.plist"] {
        v.push((501, format!("{PREFS}/{p}")));
    }
    for n in 1..=3 {
        v.push((501, format!("private/var/mobile/Media/.lt-guest-tools-v{n}")));
    }
    v
}


/// bake_prefs' keys and values (it_prefs' SETTINGS and defaults() for SpringBoard): the reorder tip, Brightness at
/// maximum (SBBacklightLevel2, 1.x SBBacklightLevel), Auto-Lock Never (SBAutoLockTime -1 with SBAutoDimTime -1), the
/// AC-power UI hidden, Auto-Brightness off and Battery % off.
fn prefs_baked() -> Vec<(&'static str, Plist)> {
    vec![
        (REORDER_TIP, true.into()),
        ("SBBacklightLevel2", Plist::Real(1.0)),
        ("SBBacklightLevel", Plist::Real(1.0)),
        ("SBAutoLockTime", Plist::Integer((-1).into())),
        ("SBAutoDimTime", Plist::Integer((-1).into())),
        ("SBHideACPower", true.into()),
        ("SBEnableALS", false.into()),
        ("SBShowBatteryPercentage", false.into()),
    ]
}


pub(crate) fn read(path: &Path) -> Result<Vec<u8>> {
    std::fs::read(path).map_err(|e| crate::internal!("{}: {e}", path.display()))
}

pub(crate) fn file_record(c: &Context, name: &str) -> Result<Value> {
    Ok(json!({"path": name, "sha256": files::sha256_file(&c.file(name))?}))
}

pub(crate) fn find(hay: &[u8], needle: &[u8], from: usize) -> Option<usize> {
    if needle.is_empty() || hay.len() < needle.len() {
        return None;
    }
    (from..=hay.len() - needle.len()).find(|&i| &hay[i..i + needle.len()] == needle)
}

/// "Darwin Kernel Version ..." up to its NUL.
pub(crate) fn kernel_version(d: &[u8]) -> Option<String> {
    let start = find(d, b"Darwin Kernel Version ", 0)?;
    let end = d[start..].iter().position(|&b| b == 0).map(|n| start + n).unwrap_or(d.len());
    Some(String::from_utf8_lossy(&d[start..end]).into_owned())
}

/// The first "iBoot-<digits and dots>".
pub(crate) fn iboot_version(d: &[u8]) -> Option<String> {
    let mut from = 0;
    while let Some(i) = find(d, b"iBoot-", from) {
        let n = d[i + 6..].iter().take_while(|b| b.is_ascii_digit() || **b == b'.').count();
        if n > 0 {
            return Some(String::from_utf8_lossy(&d[i..i + 6 + n]).into_owned());
        }
        from = i + 6;
    }
    None
}

/// The volume path the decrypted iBoot loads the kernelcache from (its one KC_PREFIX string), without the "/".
pub fn kernelcache_path(iboot: &[u8]) -> Result<String> {
    let p = KC_PREFIX.as_bytes();
    let mut hits = BTreeSet::new();
    let mut i = 0;
    while let Some(r) = find(iboot, p, i) {
        let mut j = r + p.len();
        while j < iboot.len() && (0x21..=0x7E).contains(&iboot[j]) {
            j += 1;
        }
        if j > r + p.len() {
            hits.insert(String::from_utf8_lossy(&iboot[r + 1..j]).into_owned());
        }
        i = r + p.len();
    }
    if hits.len() != 1 {
        return Err(crate::unsupported!("iBoot names {} kernelcache paths ({hits:?}); expected exactly one", hits.len()));
    }
    Ok(hits.into_iter().next().unwrap_or_default())
}

/// KBAG || IV-key for NOR, normal boot and stock restore (the emulated AES engine's GID table): the all_flash img3s
/// in archive order, then the other build components sorted.
pub fn gid_blobs(ipsw: &crate::ipsw::Ipsw, entry: &crate::entry::Entry) -> Result<(Vec<u8>, Vec<String>)> {
    let prefix = format!("Firmware/all_flash/all_flash.{}.production/", entry.board);
    let images: Vec<String> = ipsw.names()?.into_iter().filter(|n| n.starts_with(&prefix) && n.ends_with(".img3")).collect();
    let components = crate::ipsw::build_components(ipsw, &entry.board)?;
    let rest: BTreeSet<&String> = components.values().filter(|v| !images.contains(v)).collect();
    let members: Vec<String> = images.iter().cloned().chain(rest.into_iter().cloned()).collect();
    let (mut out, mut names) = (Vec::new(), Vec::new());
    for n in members {
        let name = n.rsplit('/').next().unwrap_or(&n).to_string();
        let Some(k) = entry.keys.values().find(|k| k.file == name) else { continue };
        let (Some(iv), Some(key)) = (k.iv.as_deref().and_then(crate::entry::from_hex), crate::entry::from_hex(&k.key)) else {
            continue;
        };
        if iv.len() + key.len() != 32 {
            continue;
        }
        let d = ipsw.read(&n)?;
        let Some(t) = img3::tags(&d)?.get("KBAG").copied() else { continue };
        if t.data_length < 40 || t.offset + 52 > d.len() {
            continue;
        }
        let le = |o: usize| u32::from_le_bytes([d[o], d[o + 1], d[o + 2], d[o + 3]]);
        if le(t.offset + 12) != 1 || le(t.offset + 16) != 128 {
            continue; // production, AES-128
        }
        out.extend_from_slice(&d[t.offset + 20..t.offset + 52]);
        out.extend_from_slice(&iv);
        out.extend_from_slice(&key);
        names.push(name);
    }
    Ok((out, names))
}

/// The iPod bootrom the keybag boot's machine loads: --bootrom, LTM_FILES, then Resources/Device beside the helper's
/// folder, then the development assets.
pub fn bootrom_path(given: Option<&Path>, helper: &Path) -> Option<PathBuf> {
    if let Some(p) = given.filter(|p| p.is_file()) {
        return Some(p.to_path_buf());
    }
    let env = std::env::var_os("LTM_FILES").map(PathBuf::from);
    let bundled = files::resolved(helper).parent().map(|d| d.join("../Resources/Device"));
    let dev = std::env::var_os("HOME").map(|h| PathBuf::from(h).join("Developer/qemu-ios-files"));
    [env, bundled, dev].into_iter().flatten().map(|d| d.join("bootrom_240_4")).find(|p| p.is_file())
}

/// One Fit for the iPod's baked guest tools: each proven to load (sbdlicon only if the helpers have it).
pub(crate) fn guest_tools_fit(fw: &Firmware, helpers_dir: &Path) -> Result<Fit> {
    let mut fits = Vec::new();
    for n in GUEST_TOOLS {
        let p = helpers_dir.join(n);
        if !p.is_file() {
            if n == "sbdlicon" {
                continue;
            }
            return Err(crate::internal!("guest helper {n} missing from {}", helpers_dir.display()));
        }
        let host = (n == "it_typein.dylib").then(|| format!("/{SPRINGBOARD}"));
        fits.push(fitcheck::loads(n, &read(&p)?, fw, host.as_deref()));
    }
    let piece = format!("guest tools ({})", fits.iter().map(|f| f.piece.as_str()).collect::<Vec<_>>().join(", "));
    let lost: Vec<String> = fits.iter().filter(|f| !f.fits).map(|f| format!("{}: {}", f.piece, f.proof)).collect();
    if !lost.is_empty() {
        return Ok(Fit::new(piece, false, lost.join("; ")));
    }
    let first = &fits[0];
    let proof = format!("each loads ({}: {})", first.piece, first.proof);
    Ok(Fit::new(piece, true, proof))
}

/// contrib/it-prefs offline, where it cannot run: what it writes into the user's com.apple.springboard.plist in
/// `dir`, each key only if SpringBoard names it (the key and its NUL). Returns the report line.
pub(crate) fn bake_prefs(ed: &mut Editor, dir: &str) -> Result<String> {
    let Ok(sb) = ed.read(SPRINGBOARD) else { return Ok("no SpringBoard: left alone".into()) };
    let all = prefs_baked();
    let named: Vec<(&str, Plist)> =
        all.iter().filter(|(k, _)| find(&sb, format!("{k}\0").as_bytes(), 0).is_some()).cloned().collect();
    if named.is_empty() {
        let keys: Vec<&str> = all.iter().map(|(k, _)| *k).collect();
        return Ok(format!("SpringBoard names none of {}: left alone", keys.join(", ")));
    }
    let keys: Vec<&str> = named.iter().map(|(k, _)| *k).collect();
    plistedit::seed(ed, &format!("{dir}/com.apple.springboard.plist"), |d| {
        for (k, v) in &named {
            d.insert(k.to_string(), v.clone());
        }
        Ok(())
    })?;
    Ok(format!("{} baked (no helpers)", keys.join(", ")))
}

