#!/usr/bin/env python3
"""iPhone OS 2.x iPod touch 2G stays on "Connect to iTunes": seed lockdown's first-connection flag.

Run from the root of the Un1box-Extended checkout:

    python3 apply_brickstate.py

It edits crates/lighttouch-firmware/src/n72_recipe.rs with one exact-match insertion (and writes nothing if the
anchor is missing or ambiguous). Running it twice is harmless.

What it adds: when the iPod touch 2G's iOS major is below 3, the system volume gets
/private/var/root/Library/Lockdown/data_ark.plist with "-BrickState" = false. The iPod touch 1G recipe
(n45_recipe.rs) already does this for iPhone OS 1.x, for the reason its comment gives: an iPod's first iTunes
handshake clears BrickState independently of activation, and a fresh data volume says it has happened.
Preparation is where this is baked, so it takes effect on a device prepared after the app is rebuilt with it.
"""
import pathlib
import sys

PATH = pathlib.Path("crates/lighttouch-firmware/src/n72_recipe.rs")

ANCHOR = """        c.activation = Some(activation);
        owners.push((0, LOCKDOWND.into()));
"""

INSERT = """        // iPhone OS 2.x: lockdownd keeps -BrickState, the "connect to iTunes once" state, in its data ark, apart from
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
"""


def main():
    if not PATH.is_file():
        sys.exit(f"{PATH} not found. Run this from the root of the Un1box-Extended checkout.")
    text = PATH.read_text(encoding="utf-8")
    if "-BrickState" in text:
        print("n72_recipe.rs already seeds -BrickState; left alone")
        return
    count = text.count(ANCHOR)
    if count != 1:
        sys.exit(f"expected the activation lines exactly once in {PATH} but found {count}; nothing was written.\n"
                 "The file has changed since this was made: add the block from this script by hand, "
                 "after 'owners.push((0, LOCKDOWND.into()));' in N72Board::bake.")
    PATH.write_text(text.replace(ANCHOR, ANCHOR + INSERT, 1), encoding="utf-8")
    print(f"edited {PATH}")
    print("Not built: run `cargo check -p lighttouch-firmware`, then rebuild the app and prepare a NEW iPhone OS 2 device.")


if __name__ == "__main__":
    main()
