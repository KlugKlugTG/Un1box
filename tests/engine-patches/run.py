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


RETRY = 'guest-package-retry.yml'
CAPACITY_NOTE = 'not acquired by Runner of type hosted'


def retry_policy(workflows):
    """The guest build asks for another machine only when it never got one.

    GitHub reports the capacity case as `cancelled`, not `failure`: the job is cancelled after fifteen
    minutes without a machine, and the run with it. Gating the retry job on `failure` alone therefore
    skipped exactly the case the workflow exists for (seen on 2026-12-26: two builds cancelled by
    GitHub's queue in fifteen minutes, both retries skipped), so both conclusions must admit the job
    while the annotation is what decides the re-run.
    """
    text = (workflows / RETRY).read_text()
    assert 'workflows: ["Build iOS guest packages"]' in text, f'{RETRY} no longer follows the guest build'
    condition = text.split('if: >-', 1)[1].split('runs-on:', 1)[0] if 'if: >-' in text else ''
    for conclusion in ('failure', 'cancelled'):
        assert f"conclusion == '{conclusion}'" in condition, \
            f'{RETRY} does not retry a run that concluded {conclusion}'
    assert 'run_attempt < 10' in condition, f'{RETRY} has no attempt limit'
    assert CAPACITY_NOTE in text, f'{RETRY} no longer checks that the job never got a machine'
    return f'{RETRY} retries a cancelled (no machine) build and leaves a real failure alone'


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--engine', type=Path)
    args = parser.parse_args()
    workflows = ROOT / '.github/workflows'
    # android-perf-apk.yml pins the engine twice on purpose: the APK job and the Windows job each build from
    # it, and both must name the same commit -- a count keeps a third, different pin from sneaking in.
    for name, count in [('android-perf-apk.yml', 4), ('guest-package.yml', 2),
                        ('jailbreak-apk.yml', 1)]:
        text = (workflows / name).read_text()
        assert text.count(PIN) == count, f'{name}: inconsistent engine pin'
        assert not re.search(r"(?:default: perf\b|\|\| 'perf')", text), name
    assert '+serial 59\n' in PATCHES[0].read_text()
    assert FIXUPS, 'no engine fixups'
    print('workflow defaults and guest serial agree')
    print(retry_policy(workflows))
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
