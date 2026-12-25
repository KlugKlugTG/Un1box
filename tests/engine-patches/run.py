#!/usr/bin/env python3
"""Check the workflow pins and, with --engine, apply the stack to the pinned tree.

The supplied engine checkout must contain the pinned commit; its worktree is not changed.
"""
import argparse
import re
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
PIN = '7d0501f050b1e6ae69ffafc75b477335347eb567'
PATCHES = sorted((ROOT / 'ci/engine-patches').glob('*.patch'))
FIXUPS = sorted((ROOT / 'ci/engine-fixups').glob('*.patch'))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--engine', type=Path)
    args = parser.parse_args()
    workflows = ROOT / '.github/workflows'
    for name, count in [('android-perf-apk.yml', 3), ('guest-package.yml', 2),
                        ('jailbreak-apk.yml', 1), ('guest-package-linux.yml', 2)]:
        text = (workflows / name).read_text()
        assert text.count(PIN) == count, f'{name}: inconsistent engine pin'
        assert not re.search(r"(?:default: perf\b|\|\| 'perf')", text), name
    assert '+serial 59\n' in PATCHES[0].read_text()
    assert FIXUPS, 'no engine fixups'
    print('workflow defaults and guest serial agree')
    if args.engine:
        with tempfile.TemporaryDirectory() as temp:
            archive = subprocess.Popen(['git', '-C', str(args.engine), 'archive', PIN],
                                       stdout=subprocess.PIPE)
            unpack = subprocess.run(['tar', '-x', '-C', temp], stdin=archive.stdout)
            archive.stdout.close()
            if archive.wait() or unpack.returncode:
                raise SystemExit('could not archive pinned engine commit')
            subprocess.run(['git', '-C', temp, 'apply', *map(str, PATCHES)], check=True)
            version = (Path(temp) / 'contrib/guest-package/VERSION').read_text()
            assert re.search(r'^serial 61$', version, re.MULTILINE), version
            subprocess.run(['git', '-C', temp, 'apply', *map(str, FIXUPS)], check=True)
            ui = (Path(temp) / 'contrib/ios-app/qemu-ios-ui.c').read_text()
            assert ui.count('{') == ui.count('}'), 'the engine UI file is unbalanced after the fixups'
            print(f'{len(PATCHES)} patches and {len(FIXUPS)} fixups apply to pinned engine; '
                  f'guest serial is 61; the engine UI file is balanced')


if __name__ == '__main__':
    main()
