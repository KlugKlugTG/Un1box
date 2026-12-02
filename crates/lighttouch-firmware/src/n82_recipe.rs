//! N82Board: the iPhone 3G (n82ap, recipe "n82") side of create. The S5L8900 2.x chain: a real SecureROM -> NOR
//! LLB -> iBoot boot, which is what engine patch 0020's `llb=` entry makes possible.
//!
//! Everything the firmware side needs that is not board-specific -- the rootfs grown to the recipe, fstab, the
//! kernelcache at the path iBoot names, the bake (shared system_edits plus the 2G's own pieces), the legacy FTL
//! store, the 4.x keybag one-shot -- is the iPod touch 2G's, so this board reuses N72Board for it (n72_recipe's
//! `with_models`) and differs where the hardware does:
//!
//! - Boot files: nor.bin (n82nor: the 2G layout under the S5L8900 AES convention), llb.bin (the IPSW's LLB, host-
//!   decrypted, staged by the machine at 0x22000000) and gid-blobs.bin. There is no iBoot.bin: the LLB loads iBoot
//!   from the NOR, as on hardware.
//! - Identity: an iPhone (UnitIdentity::synthesize_iphone), so the unit has an IMEI as well as the Wi-Fi and
//!   Bluetooth MACs the 2G identity also carries.
//! - The SHSH wrap rule follows the NAND epoch the IPSW declares: 2.x epoch 1 wraps only iBoot's tag, epoch 2 wraps
//!   every image but the LLB, and 3.x+ (which never runs the bootrom) wraps all of them.
//!
//! Not supported yet, and refused with a message rather than half-written: iPhone OS 4.x. Its data protection needs
//! the keybag one-shot to boot the IPSW's restore ramdisk through this machine (`Hardware::N82` and an `llb=` restore
//! boot in the helper); n72keybag::run drives the 2G's `direct-iboot` machine only. 2.0 to 3.1.3 prepare.
//!
//! Nothing here is boot-tested: no iPhone 3G image has run on this tree (docs/TODO.md). The pieces that will tell
//! first are the LLB entry (engine 0020) and the NOR's SHSH wrap convention (n82nor).
use crate::create::{filled, Board, Context};
use crate::error::Result;
use crate::identity::{UnitIdentity, IPAD_REGION};
use crate::n72_helpers::{gid_blobs, iboot_version, kernel_version, kernelcache_path, read};
use crate::n72_recipe::file_record;
use crate::n72_recipe::{N72Board, MACHINE};
use crate::{n72nor, n82nor};
use serde_json::{json, Map, Value};
use std::collections::{BTreeMap, HashSet};
use std::path::Path;

/// The iPhone 3G's storage models (8 GB MB046, 16 GB MB048; region LL/A, the catalog's).
const MODELS: [(&str, &str); 2] = [("8g", "MB046"), ("16g", "MB048")];

pub struct N82Board {
    pub(crate) inner: N72Board,
}

impl N82Board {
    pub fn new(o: &crate::create::Options) -> Result<N82Board> {
        Ok(N82Board { inner: N72Board::with_models(o, &MODELS, "n82")? })
    }
}

impl Board for N82Board {
    fn arch(&self) -> &str {
        "armv6"
    }

    fn seed_prefix(&self) -> String {
        "iphone3g".into()
    }

    fn boot_step(&self) -> String {
        "Writing the identity, NOR, LLB and boot files".into()
    }

    fn volumes_step(&self) -> String {
        "Building the system volume".into()
    }

    fn keybag_step(&self) -> String {
        "Booting the restore ramdisk".into()
    }

    fn data_protection(&self) -> bool {
        self.inner.data_protection
    }

    fn needs_seal(&self) -> bool {
        false
    }

    fn shipped(&self) -> Vec<String> {
        ["nor.bin", "llb.bin", "gid-blobs.bin"].iter().map(|s| s.to_string()).collect()
    }

    fn check(&mut self, c: &mut Context) -> Result<()> {
        let major: u32 = c.e().version.split('.').next().and_then(|m| m.parse().ok()).unwrap_or(0);
        if major >= 4 {
            return Err(crate::unsupported!(
                "{}: iPhone OS 4.x on the iPhone 3G needs the 8900 keybag boot (Hardware::N82 and an llb= restore boot in the helper), which is not written yet: 2.0 to 3.1.3 prepare",
                c.e().id
            ));
        }
        // No bootrom input: the machine enters the NOR's LLB, it does not run the SecureROM.
        Ok(())
    }

    /// Restore.plist: the NAND epoch (DeviceMap SCEP) and the iOS major, as the 2G reads them.
    fn inspect(&mut self, c: &mut Context) -> Result<()> {
        self.inner.inspect(c)
    }

    fn identity(&mut self, _c: &mut Context, seed: &str, path: &Path) -> Result<Option<String>> {
        let ident = UnitIdentity::synthesize_iphone(seed, self.inner.model, IPAD_REGION)?;
        ident.write(path)?;
        let udid = ident.udid().map(str::to_string);
        self.inner.ident = Some(ident);
        Ok(udid)
    }

    /// nor.bin (n82nor), llb.bin, gid-blobs.bin, and the derived facts the lock records.
    fn boot_files(&mut self, c: &mut Context) -> Result<()> {
        let i = &mut self.inner;
        let ident = i.ident.as_ref().ok_or_else(|| filled("the identity"))?;
        let e = c.e().clone();
        let ipsw = c.ipsw()?;
        let llb = read(&c.dec_file("LLB.bin")?)?;
        let iboot = read(&c.dec_file("iBoot.bin")?)?;
        i.kc_path = kernelcache_path(&iboot)?;
        let components = crate::ipsw::build_components(&ipsw, &e.board)?;
        i.kc_member =
            components.get("KernelCache").cloned().ok_or_else(|| crate::unsupported!("{}: the IPSW names no KernelCache", e.id))?;
        let kernel = read(&c.dec_file("kernelcache.mach")?)?;
        let (epoch, major) = (i.epoch, i.major);

        i.derived.insert("storage_layout".into(), json!("n82-generated-v1"));
        i.derived.insert("nand_epoch".into(), json!(epoch));
        i.derived.insert("kernelcache_path".into(), json!(i.kc_path));
        i.derived.insert("kernelcache_member".into(), json!(i.kc_member));
        i.derived.insert("kernel".into(), kernel_version(&kernel).map(Value::String).unwrap_or(Value::Null));
        i.derived.insert("iboot".into(), json!(iboot_version(&iboot).unwrap_or_else(|| "?".into())));
        i.derived.insert("boot_strategy".into(), json!("llb"));
        i.derived.insert("direct_iboot".into(), json!(false));

        i.prefix = format!("Firmware/all_flash/all_flash.{}.production/", e.board);
        let mut images: BTreeMap<String, Vec<u8>> = BTreeMap::new();
        for n in ipsw.names()?.into_iter().filter(|n| n.starts_with(&i.prefix) && n.ends_with(".img3")) {
            let data = ipsw.read(&n)?;
            let t = n72nor::img3_type(&data)?;
            if images.contains_key(&t) {
                return Err(crate::unsupported!("duplicate img3 type {t} in all_flash"));
            }
            images.insert(t, data);
        }
        let manifest = String::from_utf8_lossy(&ipsw.read(&format!("{}manifest", i.prefix))?).into_owned();
        let mut shipped = HashSet::new();
        for m in manifest.split_whitespace() {
            shipped.insert(n72nor::img3_type(&ipsw.read(&format!("{}{m}", i.prefix))?)?);
        }
        let nor_types: Vec<String> = n82nor::ORDER.iter().filter(|t| shipped.contains(**t)).map(|t| t.to_string()).collect();
        // Whose SHSH is wrapped under the emulated UID, as a restore leaves the NOR: 3.x+ every image; 2.x epoch 1
        // only iBoot; epoch 2+ every image it loads but the LLB (which is GID-keyed and never personalized).
        let wrap: Vec<String> = if major >= 3 {
            nor_types.clone()
        } else if epoch >= 2 {
            nor_types.iter().filter(|t| *t != "illb").cloned().collect()
        } else {
            vec!["ibot".into()]
        };
        i.derived.insert("nor_images".into(), json!(nor_types));
        i.derived.insert("wrap_shsh".into(), json!(major >= 3));
        i.derived.insert("wrap_shsh_types".into(), json!(wrap));
        let nor = n82nor::build(ident, &images, &nor_types, if major >= 3 { None } else { Some(&wrap) })?;
        std::fs::write(c.file("nor.bin"), nor)?;
        // The machine stages this decrypted LLB at 0x22000000 and resets into it (`llb=`).
        std::fs::write(c.file("llb.bin"), &llb)?;
        let (blobs, names) = gid_blobs(&ipsw, &e)?;
        i.derived.insert("gid_blobs".into(), json!(names));
        std::fs::write(c.file("gid-blobs.bin"), blobs)?;
        Ok(())
    }

    /// The system volume: the 2G's (rootfs grown to the recipe, fstab, kernelcache, the bake, owners and dates).
    fn volumes(&mut self, c: &mut Context) -> Result<()> {
        self.inner.volumes(c)
    }

    /// The legacy FTL store, as the 2G writes it: same page directory, same NAND epoch from Restore.plist.
    fn store(&mut self, c: &mut Context) -> Result<()> {
        self.inner.store(c)
    }

    fn keybag(&mut self, c: &mut Context) -> Result<()> {
        self.inner.keybag(c)
    }

    fn lock(&mut self, c: &Context) -> Result<Value> {
        let i = &self.inner;
        let ident = i.ident.as_ref().ok_or_else(|| filled("the identity"))?;
        let Some(mac) = ident.get("wifi-mac") else {
            return Err(crate::internal!("{}: the identity has no Wi-Fi MAC", c.e().id));
        };
        let mut machine: Map<String, Value> = MACHINE.iter().map(|(k, v)| (k.to_string(), json!(v))).collect();
        machine.insert("wifi-mac".into(), json!(mac));
        // Only the options this board's machine defines. It has no "bt-mac" or "ecid" (the unit's Bluetooth
        // address lives in the NOR's syscfg, n82nor), and QEMU refuses the machine before it starts for an
        // option it does not know. No "llb" either: the LLB is the boot strategy's file and the host passes
        // the base's own path (the lock records it under outputs; a machine option here would be relative).
        if let Some(imei) = ident.get("imei") {
            machine.insert("imei".into(), json!(imei));
        }
        Ok(json!({
            "inputs": {"kernelcache": i.kc_member, "llb": "LLB.bin", "all_flash": i.prefix},
            "outputs": {
                "nand": {"pages": c.nand_hashes.len()},
                "nor": file_record(c, "nor.bin")?,
                "llb": file_record(c, "llb.bin")?,
                "gid_blobs": file_record(c, "gid-blobs.bin")?,
            },
            "derived": Value::Object(i.derived.clone()),
            // 2.x-3.1.3 run the NOR's LLB, which loads iBoot from the same NOR: no direct-iboot entry.
            "boot_strategy": "llb",
            "machine": Value::Object(machine),
        }))
    }
}
