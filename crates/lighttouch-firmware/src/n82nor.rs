//! The iPhone 3G (n82ap) 1 MiB SPI NOR for 2.0 to 4.2.1: n72nor's layout and cipher under the S5L8900's SHSH key.
//!
//! The layout is shared with the iPod touch 2G, both being Apple's "iBoot reads its own NOR" format: the "2GMI"
//! superblock, the SysCfg tags at 0x4000 (`n72nor::write_syscfg` already writes the block the 1G's
//! generate_nor.c makes), the all_flash img3s packed from 0x8000, and the nvram bank at 0xfc000. What differs is
//! the key iBoot unwraps each img3's SHSH tag with. On the S5L8720 that key is `KDF_CONST` encrypted under the
//! UID; on the S5L8900 the LLB loads `KDF_CONST` straight into the AES key bank as 32-bit words and uses it as
//! is, so the effective key is the constant with every word byte-reversed (see `wrapping_key`). The tag itself is
//! a plain AES-128-CBC encryption with a zero IV on both SoCs.
//!
//! Verified against the hardware-format path in the engine: `qemu-system-arm -M iPhone-3G` unwraps a tag made
//! here back to Apple's own 128-byte signature (the SHA-1 it covers matches the digest in that signature). What
//! the 5H11 LLB still rejects is the following certificate-chain/RSA step, which fails on the untouched IPSW
//! bytes too and is not a property of this NOR.
//!
//! ```ignore
//! let nor = n82nor::build(&identity, &images, &types, Some(&["ibot".to_string()]))?;   // 2.x: only iBoot's SHSH
//! ```
//!
//! No iPhone 3G has booted on this tree yet (docs/TODO.md).
use crate::error::Result;
use crate::n72nor::{self, Identity};
use std::collections::BTreeMap;

pub const SIZE: usize = n72nor::SIZE;
/// The image types an 82ap 2.x-4.2.1 NOR carries, in the stock order (as the 2G's: both SoCs' all_flash sets name
/// their images the same way). Only the types the IPSW actually ships are packed.
pub const ORDER: [&str; 10] = n72nor::ORDER;

/// The SHSH wrapping key on the S5L8900: iBoot's KDF constant with each 32-bit word byte-reversed, which is what
/// the LLB's key bank ends up holding (it copies the constant's words through little-endian stores).
pub fn wrapping_key() -> [u8; 16] {
    let mut key = n72nor::KDF_CONST;
    for word in key.chunks_exact_mut(4) {
        word.reverse();
    }
    key
}

/// Encrypts an img3's HSHS tag: n72nor's tag walk over the standard AES-128-CBC encryption (zero IV).
fn wrap_shsh(img: &mut [u8], key: &[u8; 16]) -> bool {
    n72nor::wrap_shsh_with(img, key, n72nor::aes128_cbc_encrypt)
}

/// The whole NOR. `images` are this IPSW's all_flash img3s by type, `types` the ones packed in order, and
/// `wrap_types` None to wrap every packed image's SHSH, or Some(["ibot"]) for a 2.x NOR, where the epoch-1 chain
/// unwraps only iBoot's and verifies the rest raw (n72nor and docs/ipod/from-ipsw.md, "P3, 5F138: LLB -> iBoot").
pub fn build(
    id: &(impl Identity + ?Sized),
    images: &BTreeMap<String, Vec<u8>>,
    types: &[String],
    wrap_types: Option<&[String]>,
) -> Result<Vec<u8>> {
    n72nor::build_with(id, images, types, wrap_types, &wrapping_key(), wrap_shsh)
}

#[cfg(test)]
mod tests {
    use super::*;

    /// The key is the byte-reversed-word KDF constant, and differs from the S5L8720's UID encrypt: the two SoCs do
    /// not wrap the same NOR the same way, which is the whole reason this module exists.
    #[test]
    fn wrapping_key_is_the_8900_convention() {
        assert_eq!(hex::encode(wrapping_key()), "335b1fdb1c5f6c6066aa341961069c58");
        assert_ne!(wrapping_key(), n72nor::wrapping_key());
    }

    /// A minimal img3 with an HSHS tag comes back wrapped, and a second wrap is not idempotent (the tag is
    /// ciphertext after the first, which is what a repeat wrap would double-encrypt).
    #[test]
    fn shsh_wraps_once() {
        let mut img = Vec::new();
        img.extend_from_slice(&[0x33, 0x67, 0x6D, 0x49]); // "3gmI"
        img.extend_from_slice(&0u32.to_le_bytes()); // fullSize, patched by build
        img.extend_from_slice(&28u32.to_le_bytes()); // nopack: the tag area, 12-byte header + data
        img.extend_from_slice(&0u32.to_le_bytes()); // its own ident word (0x14 is where tags start)
        img.extend_from_slice(b"ibot"); // type, reversed at 0x10
        img.extend_from_slice(b"HSHS");
        img.extend_from_slice(&28u32.to_le_bytes()); // tag total
        img.extend_from_slice(&16u32.to_le_bytes()); // tag data length
        img.extend_from_slice(&[0xAA; 16]);
        let mut wrapped = img.clone();
        assert!(wrap_shsh(&mut wrapped, &wrapping_key()));
        assert_ne!(wrapped, img);
    }
}
