//! The iPod touch 2G board through `create`'s Board trait: the create steps it fills (identity, boot files, the
//! system volume and its bake, the NAND store, the 4.x keybag boot) and the lock it writes. The recipe's readers and
//! tables stay in n72_recipe.rs / n72_helpers.rs.

use crate::create::{filled, Board, Context};
use crate::error::Result;
use crate::hfs::{Editor, Volume};
use crate::identity::{UnitIdentity, IPAD_REGION};
use crate::fitcheck;
use crate::n72_helpers::{bootrom_path, gid_blobs, iboot_version, kernel_version, kernelcache_path, read};
use crate::n72_recipe::{file_record, AMFI_ARGS, FSTAB_RW, MACHINE, N72Board};
use crate::system_edits;
use crate::{n72nand, n72nor};
use plist::Value as Plist;
use serde_json::{json, Map, Value};
use std::collections::{BTreeMap, BTreeSet, HashSet};
use std::path::Path;

impl Board for N72Board {
    fn arch(&self) -> &str {
        "armv6"
    }
    fn seed_prefix(&self) -> String {
        "ipod2g".into()
    }
    fn boot_step(&self) -> String {
        "Writing the identity, NOR and boot files".into()
    }
    fn volumes_step(&self) -> String {
        "Building the system volume".into()
    }
    fn keybag_step(&self) -> String {
        "Booting the restore ramdisk".into()
    }
    fn data_protection(&self) -> bool {
        self.data_protection
    }
    fn needs_seal(&self) -> bool {
        false
    }
    fn shipped(&self) -> Vec<String> {
        let mut v = vec!["nor.bin".to_string(), "gid-blobs.bin".to_string()];
        if self.major >= 3 {
            v.push("iBoot.bin".into());
        }
        v
    }

    fn check(&mut self, c: &mut Context) -> Result<()> {
        // Cydia's first boot installs Substrate, whose launchd hook (cynject from /etc/launchd.conf) then hangs
        // launchctl on every later boot of this machine (docs/TODO.md): no jailbreak on the 2G until that is solved.
        if self.recipe.option("jailbreak") == Some(true) {
            return Err(crate::unsupported!("{}: no jailbreak on the iPod touch 2G yet", c.e().id));
        }
        self.bootrom = bootrom_path(c.o.bootrom.as_deref(), &c.o.helper_path);
        if self.data_protection {
            if self.bootrom.is_none() {
                return Err(crate::internal!(
                    "the keybag boot needs the iPod touch 2G's boot ROM (iBoot-240.4): --bootrom, or bootrom_240_4 next to the helper"
                ));
            }
            let kb = self.it_keybag();
            if !c.o.guest_tools.join(&kb).is_file() {
                return Err(crate::internal!("guest helper {kb} missing from {}", c.o.guest_tools.display()));
            }
        }
        Ok(())
    }

    /// Restore.plist: the NAND epoch (DeviceMap SCEP) and the iOS major.
    fn inspect(&mut self, c: &mut Context) -> Result<()> {
        let rp: Plist = plist::from_bytes(&c.ipsw()?.read("Restore.plist")?)
            .map_err(|e| crate::unsupported!("Restore.plist: {e}"))?;
        let epoch = rp
            .as_dictionary()
            .and_then(|d| d.get("DeviceMap"))
            .and_then(Plist::as_array)
            .and_then(|a| a.first())
            .and_then(Plist::as_dictionary)
            .and_then(|d| d.get("SCEP"))
            .and_then(|v| v.as_unsigned_integer().or_else(|| v.as_signed_integer().map(|i| i as u64)));
        let major = c.restore.as_ref().and_then(|r| r.product_version.split('.').next().and_then(|m| m.parse().ok()));
        let (Some(epoch), Some(major)) = (epoch, major) else {
            return Err(crate::unsupported!("Restore.plist has no DeviceMap SCEP (NAND epoch)"));
        };
        self.epoch = epoch as u32;
        self.major = major;
        Ok(())
    }

    fn identity(&mut self, _c: &mut Context, seed: &str, path: &Path) -> Result<Option<String>> {
        let ident = UnitIdentity::synthesize_ipod(seed, self.model, IPAD_REGION, true)?;
        ident.write(path)?;
        let udid = ident.udid().map(str::to_string);
        self.ident = Some(ident);
        Ok(udid)
    }

    /// nor.bin, gid-blobs.bin, iBoot.bin (3.x+), and the derived facts the lock records.
    fn boot_files(&mut self, c: &mut Context) -> Result<()> {
        let ident = self.ident.as_ref().ok_or_else(|| filled("the identity"))?;
        let e = c.e().clone();
        let ipsw = c.ipsw()?;
        let iboot = read(&c.dec_file("iBoot.bin")?)?;
        self.kc_path = kernelcache_path(&iboot)?;
        let components = crate::ipsw::build_components(&ipsw, &e.board)?;
        self.kc_member =
            components.get("KernelCache").cloned().ok_or_else(|| crate::unsupported!("{}: the IPSW names no KernelCache", e.id))?;
        // the machine boots every n72 device with the AMFI pair (qemu-ios ipod_touch_2g.c)
        let kernel = read(&c.dec_file("kernelcache.mach")?)?;
        fitcheck::check_boot_args(&c.fit, Some(&kernel), AMFI_ARGS)?;
        let major = self.major;
        let d = &mut self.derived;
        d.insert("storage_layout".into(), json!("n72-generated-v1"));
        d.insert("nand_epoch".into(), json!(self.epoch));
        d.insert("wrap_shsh".into(), json!(major >= 3));
        d.insert("kernelcache_path".into(), json!(self.kc_path));
        d.insert("kernelcache_member".into(), json!(self.kc_member));
        d.insert("kernel".into(), kernel_version(&kernel).map(Value::String).unwrap_or(Value::Null));
        d.insert("iboot".into(), json!(iboot_version(&iboot).unwrap_or_else(|| "?".into())));
        d.insert("direct_iboot".into(), json!(major >= 3));
        self.prefix = format!("Firmware/all_flash/all_flash.{}.production/", e.board);
        let mut images: BTreeMap<String, Vec<u8>> = BTreeMap::new();
        for n in ipsw.names()?.into_iter().filter(|n| n.starts_with(&self.prefix) && n.ends_with(".img3")) {
            let data = ipsw.read(&n)?;
            let t = n72nor::img3_type(&data)?;
            if images.contains_key(&t) {
                return Err(crate::unsupported!("duplicate img3 type {t} in all_flash"));
            }
            images.insert(t, data);
        }
        let manifest = String::from_utf8_lossy(&ipsw.read(&format!("{}manifest", self.prefix))?).into_owned();
        let mut shipped = HashSet::new();
        for m in manifest.split_whitespace() {
            shipped.insert(n72nor::img3_type(&ipsw.read(&format!("{}{m}", self.prefix))?)?);
        }
        let nor_types: Vec<String> = n72nor::ORDER.iter().filter(|t| shipped.contains(**t)).map(|t| t.to_string()).collect();
        // Whose SHSH is wrapped under the emulated UID, as a restore leaves the NOR: 3.x+ every image (the machine
        // enters iBoot directly). 2.x boots SecureROM -> LLB -> iBoot: the epoch-1 chain (iBoot-385.22, 2.1.1)
        // unwraps only iBoot, the epoch-2 chain (385.49, 2.2/2.2.1) every image it loads but the LLB.
        let wrap: Vec<String> = if major >= 3 {
            nor_types.clone()
        } else if self.epoch >= 2 {
            nor_types.iter().filter(|t| *t != "illb").cloned().collect()
        } else {
            vec!["ibot".into()]
        };
        self.derived.insert("nor_images".into(), json!(nor_types));
        self.derived.insert("wrap_shsh_types".into(), json!(wrap));
        let nor = n72nor::build(ident, &images, &nor_types, if major >= 3 { None } else { Some(&wrap) })?;
        std::fs::write(c.file("nor.bin"), nor)?;
        // Stock DFU/recovery also decrypts the restore ramdisks and boot images: their GID inputs, same table.
        let (blobs, names) = gid_blobs(&ipsw, &e)?;
        self.derived.insert("gid_blobs".into(), json!(names));
        std::fs::write(c.file("gid-blobs.bin"), blobs)?;
        if major >= 3 {
            std::fs::write(c.file("iBoot.bin"), &iboot)?;
        }
        Ok(())
    }

    /// The system volume: IPSW rootfs grown to the recipe, fstab, kernelcache, the bake; owners and dates patched.
    fn volumes(&mut self, c: &mut Context) -> Result<()> {
        let volume = c.work.join("volume.img");
        self.volume = Some(volume.clone());
        crate::udif::extract_rootfs(&c.dec_file("rootfs.dmg")?, &volume)?;
        Editor::grow(&volume, (self.blocks * 4096) as u64)?;
        // the IPSW's newest file: everything the recipe writes gets dated as of it
        let newest = {
            let v = Volume::open(&volume, false)?;
            c.log(&format!(
                "{} blocksize={} total={} free={}",
                v.signature, v.block_size, v.total_blocks, v.free_blocks
            ));
            if v.total_blocks as usize != self.blocks || v.block_size != 4096 {
                return Err(crate::internal!(
                    "resize produced {} x {} B blocks, wanted {} x 4096",
                    v.total_blocks,
                    v.block_size,
                    self.blocks
                ));
            }
            v.newest_date()?
        };
        let mut owners: Vec<(u32, String)> = vec![(0, self.kc_path.clone())];
        let mut ed = Editor::open(&volume)?;
        ed.now = c.now;
        ed.write(system_edits::FSTAB, FSTAB_RW.as_bytes().to_vec(), None)?;
        if let Some((dir, _)) = self.kc_path.rsplit_once('/') {
            ed.mkdirs(dir)?;
        }
        ed.write(&self.kc_path, c.ipsw()?.read(&self.kc_member)?, None)?;
        let (report, modes) = self.bake(&mut ed, c, &mut owners)?;
        system_edits::remove_junk(&mut ed)?;
        ed.commit()?;
        for (k, v) in report {
            self.derived.insert(k, v);
        }
        let hfs = Volume::open(&volume, true)?;
        let uids: BTreeSet<u32> = owners.iter().map(|(u, _)| *u).collect();
        for uid in uids {
            let paths: Vec<&str> = owners.iter().filter(|(u, _)| *u == uid).map(|(_, p)| p.as_str()).collect();
            let n = hfs.set_owner(&paths, uid, uid, None, None)?;
            c.log(&format!("{uid}:{uid} patched {n} catalog record(s)"));
        }
        for (path, mode) in &modes {
            hfs.set_owner(&[path.as_str()], 0, 0, Some(*mode), None)?;
        }
        let n = hfs.normalize(newest, newest, None)?;
        c.log(&format!("{n} catalog records dated as of the IPSW's newest file"));
        Ok(())
    }

    fn store(&mut self, c: &mut Context) -> Result<()> {
        let volume = self.volume.clone().ok_or_else(|| filled("the system volume"))?;
        let (written, meta) = n72nand::write(&volume, self.blocks, self.epoch, &c.nand)?;
        c.log(&format!("{written} filesystem pages, {meta} metadata pages generated (epoch {})", self.epoch));
        std::fs::remove_file(&volume)?;
        Ok(())
    }

    /// 4.x data protection: effaceable + system keybag from the IPSW's own Update ramdisk.
    fn keybag(&mut self, c: &mut Context) -> Result<()> {
        let (source, name) = crate::k48_recipe::keybag_ramdisk(c)?;
        let bootrom = self.bootrom.clone().ok_or_else(|| filled("the iPod bootrom"))?;
        let machine: BTreeMap<String, String> = MACHINE.iter().map(|(k, v)| (k.to_string(), v.to_string())).collect();
        let log = |l: &str| c.log(l);
        crate::n72keybag::run(
            &c.o.out,
            c.decrypted()?,
            &source,
            &c.o.guest_tools.join(self.it_keybag()),
            &bootrom,
            &c.o.helper,
            &machine,
            &c.work,
            &log,
        )?;
        self.derived.insert("keybag_ramdisk".into(), json!(name));
        Ok(())
    }

    fn lock(&mut self, c: &Context) -> Result<Value> {
        let ident = self.ident.as_ref().ok_or_else(|| filled("the identity"))?;
        let (Some(mac), Some(bt), Some(ecid)) = (ident.get("wifi-mac"), ident.get("bt-mac"), ident.get("unique-chip-id")) else {
            return Err(crate::internal!("{}: the identity has no Wi-Fi MAC, Bluetooth MAC or ECID", c.e().id));
        };
        let mut machine: Map<String, Value> = MACHINE.iter().map(|(k, v)| (k.to_string(), json!(v))).collect();
        machine.insert("wifi-mac".into(), json!(mac));
        machine.insert("bt-mac".into(), json!(bt));
        machine.insert("ecid".into(), json!(ecid));
        Ok(json!({
            "inputs": {"kernelcache": self.kc_member, "iboot": "iBoot.bin", "all_flash": self.prefix},
            "outputs": {
                "nand": {"pages": c.nand_hashes.len()},
                "nor": file_record(c, "nor.bin")?,
                "iboot": if self.major >= 3 { file_record(c, "iBoot.bin")? } else { Value::Null },
                "gid_blobs": file_record(c, "gid-blobs.bin")?,
            },
            "derived": Value::Object(self.derived.clone()),
            // 3.x+ enters its decrypted iBoot directly (the bootrom rejects a personalized LLB); 2.x runs the real
            // bootrom -> NOR LLB -> iBoot chain and ships no iBoot.bin
            "boot_strategy": if self.major >= 3 { "iboot" } else { "bootrom" },
            // The BCM4325 CIS and NOR wifiaddr belong to the same unit.
            "machine": Value::Object(machine),
        }))
    }
}

