//! N72Board: the iPod touch 2G (n72ap, recipe "n72") side of create. Swift's N72/N72Recipe.swift (ipod2g_device
//! build/bake + build_nand.py --epoch).
//!
//! Boot files: nor.bin, iBoot.bin (3.x+: the machine's direct-iboot), gid-blobs.bin. Volume: the IPSW rootfs grown to
//! the recipe, fstab, the kernelcache at the path iBoot names, the bake (the shared pieces of system_edits plus the
//! iPod's own: sound defaults, guest-tools markers), owners patched in the catalog. Store: n72nand's page directory.
//! There is no seal boot: the legacy FTL store needs no clean halt. Data protection (4.x: entry::data_protection, or
//! options.data_protection) adds the restore-ramdisk keybag one-shot (n72keybag) through the helper.
//!
//! The recipe: storage "8g" (model MB528; 16g MB531, 32g MB533; region LL/A), system_mib = the volume, options
//! gles_shim / appsync / web_proxy / data_protection / jailbreak. The guest tools hold OpenGLES (the GL front end,
//! every build, 2.x to 4.x) and gles-names.h, sblaunch, sbdlicon (optional), it_agent, it_typein.dylib,
//! com.qemu.it-agent.plist, libappsync.dylib, armv6.itpack and it_keybag-armv6 (data protection). Without the helpers
//! (a set that does not load on this firmware), the SpringBoard preferences it_prefs would set are baked instead.
use crate::create::{Context, Options};
use crate::error::{Code, Error, Result};
use crate::fitcheck::{self, Firmware};
use crate::hfs::Editor;
use crate::identity::UnitIdentity;
use crate::n72_helpers::{guest_tool_owners, guest_tools_fit, sound_defaults, AGENT_JOB, PREFS};
use crate::plistedit;
use crate::system_edits::{self, helpers, APPSYNC_LAUNCHER_PATH, APPSYNC_PATH, LOCKDOWND, PAC_PATH};
use plist::Value as Plist;
use serde_json::{json, Map, Value};
use std::collections::HashSet;
use std::path::PathBuf;

// The pieces other modules import from this one keep their paths: n45_recipe takes the readers, bake_prefs and the
// SpringBoard path from here; k48_recipe takes kernelcache_path.
pub use crate::n72_helpers::{bootrom_path, gid_blobs, kernelcache_path};
pub(crate) use crate::n72_helpers::{bake_prefs, file_record, find, iboot_version, kernel_version, read, SPRINGBOARD};

const MODELS: [(&str, &str); 3] = [("8g", "MB528"), ("16g", "MB531"), ("32g", "MB533")];
pub(crate) const FSTAB_RW: &str = "/dev/disk0s1 / hfs rw 0 1\n";
/// The pair the machine boots every n72 device with (qemu-ios ipod_touch_2g.c; FitCheck.amfiArgs).
pub(crate) const AMFI_ARGS: &str = "amfi_allow_any_signature=1 cs_enforcement_disable=1";
/// The switches the bake sets in SpringBoard's job, each under its 3.x+ (CoreAnimation) and 2.x (LayerKit) name.
const SB_SWITCHES: [[&str; 2]; 2] = [["CA_ENABLE_OGL", "LK_ENABLE_OGL"], ["CA_AUTO_ENABLE_OGL", "LK_AUTO_ENABLE_OGL"]];
pub(crate) const KEYBAG_HELPER_BASE: &str = "it_keybag";
/// The -machine options every device this recipe builds boots with (the lock's "machine"). hardware: the AES mode
/// register reads back, so iBoot's UID derivation encrypts, as n72nor wraps for.
pub const MACHINE: [(&str, &str); 1] = [("aes-uid", "hardware")];
pub struct N72Board {
    pub(crate) recipe: crate::entry::Recipe,
    pub(crate) model: &'static str,
    pub(crate) blocks: usize,
    pub(crate) data_protection: bool,
    pub(crate) bootrom: Option<PathBuf>,
    pub(crate) ident: Option<UnitIdentity>,
    pub(crate) epoch: u32,
    pub(crate) major: u32,
    pub(crate) kc_path: String,
    pub(crate) kc_member: String,
    pub(crate) prefix: String,
    pub(crate) volume: Option<PathBuf>,
    pub(crate) derived: Map<String, Value>,
}

impl N72Board {
    pub fn new(o: &Options) -> Result<N72Board> {
        Self::with_models(o, &MODELS, "n72")
    }

    /// `new` with the storage models and the recipe name supplied: the iPhone 3G (n82_recipe) reuses this board's
    /// volumes, bake, store and keybag, and differs only in its boot files and identity.
    pub(crate) fn with_models(o: &Options, models: &[(&'static str, &'static str)], name: &str) -> Result<N72Board> {
        let e = &o.entry;
        let recipe = e.recipe.clone().ok_or_else(|| crate::unsupported!("{}: no {name} recipe for storage none", e.id))?;
        let model = models
            .iter()
            .find(|(s, _)| *s == recipe.storage)
            .map(|(_, m)| *m)
            .ok_or_else(|| crate::unsupported!("{}: no {name} recipe for storage {}", e.id, recipe.storage))?;
        Ok(N72Board {
            model,
            blocks: (recipe.system_mib * 256) as usize,
            data_protection: recipe.option("data_protection").unwrap_or_else(|| crate::entry::data_protection(&e.version)),
            recipe,
            bootrom: None,
            ident: None,
            epoch: 0,
            major: 0,
            kc_path: String::new(),
            kc_member: String::new(),
            prefix: String::new(),
            volume: None,
            derived: Map::new(),
        })
    }

    pub(crate) fn it_keybag(&self) -> String {
        helpers::name(KEYBAG_HELPER_BASE, "armv6")
    }

    /// ipod2g_device.bake over the volume (bake-guest-tools.sh, patch-appsync-dylib.sh, install_web_proxy,
    /// activation) with the shared pieces of system_edits. Appends the owners to patch; returns the report (the
    /// lock's `derived`) and the Cydia modes.
    pub(crate) fn bake(&self, ed: &mut Editor, c: &mut Context, owners: &mut Vec<(u32, String)>) -> Result<(Map<String, Value>, Vec<(String, u16)>)> {
        let helpers_dir = c.o.guest_tools.clone();
        let opt = |k: &str| self.recipe.option(k);
        let cache = system_edits::dyld_cache("armv6");
        let helper = |n: &str| -> Result<Vec<u8>> {
            let p = helpers_dir.join(n);
            if !p.is_file() {
                return Err(crate::internal!("guest helper {n} missing from {}", helpers_dir.display()));
            }
            read(&p)
        };
        let keyboards = crate::keyboards::KeyboardCatalog::read(ed);
        let formats = crate::setup::region_formats(ed);
        // The guest helpers are checked against the volume's dyld and imports: old helper sets with
        // LC_DYLD_INFO_ONLY fail the fit check on 2.x/3.0 and are left out with a warning.
        let fw = Firmware::new(ed.snapshot()?, "armv6", None);
        let tools_fit = guest_tools_fit(&fw, &helpers_dir)?;
        let tools_proof = tools_fit.proof.clone();
        let tools = c.fit.check(tools_fit, false, "left out")?;
        let appsync = opt("appsync") == Some(true);
        if appsync {
            fitcheck::check_app_sync(&c.fit, &fw, &helpers_dir, helpers::APPSYNC)?;
        } else {
            c.fit.not_installed("AppSync", "appsync off");
        }
        // the reorder tip's key: set by it_prefs at boot (tools) or baked below; either way only if SpringBoard reads it
        if let Some(p) = fitcheck::IT_PREFS.first() {
            let outcome = if tools { "kept: it_prefs skips the key at boot" } else { "not baked" };
            if let Some(f) = fitcheck::prefs(&fw, &[*p]).into_iter().next() {
                c.fit.check(f, false, outcome)?;
            }
        }
        let mut report = Map::new();
        let mut gles = false;
        if opt("gles_shim").unwrap_or(true) {
            let log = |s: &str| c.log(s);
            let (engine, owned) = system_edits::install_ca_ogl(ed, &helpers_dir, &fw, &c.fit, &log)?;
            gles = true;
            owners.extend(owned.into_iter().map(|p| (0, p)));
            report.insert("gles".into(), json!(format!("GL front end {engine} as OpenGLES; CoreAnimation composites through it (CA_ENABLE_OGL=1)")));
        } else {
            report.insert("gles".into(), json!("stock OpenGLES, software CA: options.gles_shim off"));
        }
        report.insert("gles_shim".into(), json!(gles));
        report.insert("gles_engine".into(), if gles { json!(helpers::OPENGLES) } else { Value::Null });
        report.insert("guest_tools".into(), json!(if tools { "installed".to_string() } else { format!("omitted: {tools_proof}") }));

        // bake-guest-tools.sh
        if tools {
            ed.mkdirs("usr/local/bin")?;
            ed.write("usr/local/bin/sblaunch", helper("sblaunch")?, Some(0o755))?;
            if helpers_dir.join("sbdlicon").is_file() {
                ed.write("usr/local/bin/sbdlicon", helper("sbdlicon")?, Some(0o755))?;
            }
            ed.write("usr/local/bin/it_agent", helper("it_agent")?, Some(0o755))?;
            ed.write("usr/lib/it_typein.dylib", helper("it_typein.dylib")?, Some(0o755))?;
        }
        let switches: Vec<Vec<String>> = SB_SWITCHES.iter().map(|s| s.iter().map(|n| n.to_string()).collect()).collect();
        // the live volume's view: with the front end in place, its OpenGLES is the one read
        let also = if gles { vec![(helpers::OPENGLES.to_string(), helper(helpers::OPENGLES)?)] } else { Vec::new() };
        c.fit.check(fitcheck::environment(&fw, &switches, &also), false, "kept: a switch nothing reads is inert")?;
        system_edits::edit_springboard_job(ed, |job| {
            let env = plistedit::dict(job, "EnvironmentVariables");
            for k in ["CA_ENABLE_OGL", "LK_ENABLE_OGL"] {
                env.insert(k.into(), (if gles { "1" } else { "0" }).into());
            }
            for k in ["CA_AUTO_ENABLE_OGL", "LK_AUTO_ENABLE_OGL"] {
                env.insert(k.into(), "0".into());
            }
            let old: Vec<String> = env
                .get("DYLD_INSERT_LIBRARIES")
                .and_then(Plist::as_string)
                .map(|s| s.split(':').filter(|p| !p.is_empty()).map(str::to_string).collect())
                .unwrap_or_default();
            let mut libs: Vec<String> =
                old.into_iter().filter(|l| l != "/usr/lib/it_kbd_agent.dylib" && l != "/usr/lib/it_typein.dylib").collect();
            if tools {
                libs.push("/usr/lib/it_typein.dylib".into());
            }
            if libs.is_empty() {
                env.remove("DYLD_INSERT_LIBRARIES");
            } else {
                env.insert("DYLD_INSERT_LIBRARIES".into(), libs.join(":").into());
            }
            Ok(())
        })?;
        if tools {
            ed.write(AGENT_JOB, helper("com.qemu.it-agent.plist")?, Some(0o644))?;
        }
        let pbd = "System/Library/LaunchDaemons/com.qemu.it-pbd.plist";
        if ed.lstat(pbd)?.is_some() {
            ed.remove(pbd)?;
        }
        let sbp = format!("{PREFS}/com.apple.springboard.plist");
        if let Some(d) = plistedit::read(ed, &sbp).ok().flatten() {
            if d.contains_key("SBDontLockEver") || d.contains_key("SBDisableCABlanking") {
                plistedit::rewrite(ed, &sbp, |d| {
                    d.remove("SBDontLockEver");
                    d.remove("SBDisableCABlanking");
                    Ok(())
                })?;
            }
        }
        for (name, changes) in sound_defaults() {
            plistedit::seed(ed, &format!("{PREFS}/{name}"), |d| {
                for (k, v) in changes {
                    d.insert(k.into(), v);
                }
                Ok(())
            })?;
        }
        if let Some(l) = crate::setup::seed_language(
            ed,
            "private/var",
            c.o.language.as_deref(),
            c.o.keyboards.as_deref(),
            keyboards.as_ref(),
            formats.as_ref(),
        )? {
            report.insert("language".into(), json!(format!("{}, region {}, keyboards {:?}", l.language, l.locale, l.keyboards)));
        }
        let media = "private/var/mobile/Media";
        let markers: Vec<String> = (1..=3).map(|v| format!("{media}/.lt-guest-tools-v{v}")).collect();
        if tools {
            ed.mkdirs(media)?;
            for (v, m) in markers.iter().enumerate() {
                ed.write(m, format!("v{}\n", v + 1).into_bytes(), None)?;
            }
        } else {
            for rel in std::iter::once(AGENT_JOB.to_string()).chain(markers) {
                if ed.lstat(&rel)?.is_some() {
                    ed.remove(&rel)?;
                }
            }
        }

        let mut modes = Vec::new();
        if opt("jailbreak") == Some(true) {
            let bootstrap = c.cydia.clone().ok_or_else(|| crate::internal!("jailbreak: no Cydia bootstrap"))?;
            let jb = crate::cydia::install_jailbreak(ed, &bootstrap, tools)?;
            report.insert("afc2".into(), json!(jb.afc2));
            report.insert("cydia".into(), json!(jb.cydia));
            modes = jb.modes;
            owners.extend(jb.root.into_iter().map(|p| (0, p)));
            owners.extend(jb.mobile.into_iter().map(|p| (501, p)));
        }
        for ipa in &c.o.apps {
            let app = crate::preinstall::install(ed, "private/var", ipa, &c.work.join("apps"))?;
            report.insert(format!("app {}", app.bundle_id), json!(app.container));
            owners.extend(app.paths.into_iter().map(|p| (501, p)));
        }
        if !c.o.apps.is_empty() {
            owners.push((501, crate::preinstall::skip_reorder_tip(ed, "private/var")?));
        }
        if appsync {
            // patch-appsync-dylib.sh
            let log = |s: &str| c.log(s);
            let (line, job) = system_edits::install_app_sync(ed, &helpers_dir.join(helpers::APPSYNC), &cache, &log)?;
            report.insert(
                "appsync".into(),
                json!([line, format!("installation service ({job}) DYLD_INSERT_LIBRARIES += /{APPSYNC_PATH}")]),
            );
            owners.push((0, APPSYNC_PATH.into()));
            if ed.exists(APPSYNC_LAUNCHER_PATH) {
                owners.push((0, APPSYNC_LAUNCHER_PATH.into()));
            }
        }
        let prefs_line = if tools {
            // the seed package's it_prefs (its com.qemu.guest-prefs job), as on every later package
            "it_prefs (guest package): SBDidShowReorderText, then Brightness and Auto-Lock once, at first boot".to_string()
        } else {
            bake_prefs(ed, PREFS)?
        };
        report.insert("prefs".into(), json!(prefs_line));
        // install_web_proxy: the PAC, and the Wi-Fi service on the system volume's /private/var
        if opt("web_proxy").unwrap_or(true) {
            c.fit.check(fitcheck::web_proxy(&fw), false, "kept: the PAC is unused")?;
            let sc = "private/var/preferences/SystemConfiguration";
            owners.extend(system_edits::install_pac(ed, &[sc])?.into_iter().map(|p| (0, p)));
            let prefs = format!("{sc}/preferences.plist");
            plistedit::seed(ed, &prefs, system_edits::wifi_proxy_prefs)?;
            owners.push((0, prefs));
            report.insert("web_proxy".into(), json!(format!("PAC /{PAC_PATH} on the en0 Wi-Fi service")));
        }
        let activation = {
            let log = |s: &str| c.log(s);
            system_edits::activate(ed, "armv7", &log)
                .map_err(|f| Error { code: Code::ActivationFailed, message: f.0, piece: None })?
        };
        c.activation = Some(activation);
        owners.push((0, LOCKDOWND.into()));
        // iPhone OS 2.x: lockdownd keeps -BrickState, the "connect to iTunes once" state, in its data ark, apart from
        // activation. A fresh iPod starts with it set, so SpringBoard stays on the Connect to iTunes screen although
        // lockdownd reports Activated (compatibility.json: 5F138, "status-bar-only UI"). The 1.x board seeds it false
        // for the same reason (n45_recipe.rs); 3.x boots to Home without it, so it is left alone there.
        if self.major < 3 {
            let dir = "private/var/root/Library/Lockdown";
            ed.mkdirs(dir)?;
            let ark = format!("{dir}/data_ark.plist");
            let mut dictionary: plist::Dictionary = plistedit::read(ed, &ark).ok().flatten().unwrap_or_default();
            dictionary.insert("-BrickState".into(), false.into());
            ed.write(&ark, plistedit::serialize(&Plist::Dictionary(dictionary), plistedit::Format::Xml)?, Some(0o600))?;
            for path in ["private/var/root", "private/var/root/Library", dir] {
                owners.push((0, path.to_string()));
            }
            owners.push((0, ark));
            report.insert("brick_state".into(), json!("-BrickState false in lockdown's data ark (iPhone OS 2.x first-connection state)"));
        }
        // mkpkg.seed: the loader and the seed package; it_boot loads the package's jobs (com.qemu.it-agent). On 2.x
        // and 3.0 the package carries only the GL front end's hook.
        if tools || gles {
            let mut omitted = HashSet::new();
            if !appsync {
                omitted.insert(format!("/{APPSYNC_PATH}"));
            }
            let log = |s: &str| c.log(s);
            let (seeded, record) = system_edits::seed_guest_package(ed, &helpers_dir, "armv6", gles, &omitted, &c.fit, &log)?;
            c.guest_package = Some(record);
            owners.extend(seeded.into_iter().map(|p| (0, p)));
        }
        for (uid, p) in guest_tool_owners() {
            if ed.lstat(&p)?.is_some() {
                owners.push((uid, p));
            }
        }
        let keys: Vec<&String> = report.keys().collect();
        c.log(&format!("bake: {keys:?}"));
        drop(fw);
        Ok((report, modes))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn versions_and_paths() {
        let d = b"xx\0Darwin Kernel Version 10.0.0d3: Fri; root:xnu\0iBoot-\0iBoot-636.66.33\0";
        assert_eq!(kernel_version(d).as_deref(), Some("Darwin Kernel Version 10.0.0d3: Fri; root:xnu"));
        assert_eq!(iboot_version(d).as_deref(), Some("iBoot-636.66.33"));
        let ib = b"..\0/System/Library/Caches/com.apple.kernelcaches/kernelcache.s5l8720x\0../System/Library/Caches/com.apple.kernelcaches/kernelcache.s5l8720x\0";
        assert_eq!(kernelcache_path(ib).unwrap(), "System/Library/Caches/com.apple.kernelcaches/kernelcache.s5l8720x");
    }
}
