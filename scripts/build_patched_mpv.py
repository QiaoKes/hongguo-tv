#!/usr/bin/env python3
"""Build/cache the C3 arm64 MPV fixes from the supplied pinned LGPL sources."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess

from prepare_native_mpv import ROOT, fetch
from rebuild_mpv_libraries import rebuild

NDK_VERSION = '25.2.9519653'
MARKER = 'mpv_hongguo_audiotrack_instance_safe'
REQUIRED_EXPORTS = (MARKER, 'mpv_lavc_set_java_vm', 'mpv_hongguo_mediacodec_reuse_safe')

def build_key():
    paths = [ROOT/'native/mpv/mpv_sources.json', ROOT/'scripts/build_patched_mpv.py',
             ROOT/'scripts/rebuild_mpv_libraries.py']
    paths += sorted((ROOT/'native/mpv/patches').glob('*.patch'))
    digest = hashlib.sha256()
    for path in paths:
        digest.update(str(path.relative_to(ROOT)).encode())
        digest.update(path.read_bytes())
    return digest.hexdigest()

def verify_cached(directory):
    library = directory/'arm64-v8a/libmpv.so'
    manifest = json.loads((directory/'manifest.json').read_text())
    data = library.read_bytes()
    if (manifest.get('build_key') != build_key() or
        manifest.get('sha256') != hashlib.sha256(data).hexdigest() or
        len(data) < 20 or data[:6] != b'\x7fELF\x02\x01' or
        int.from_bytes(data[18:20], 'little') != 183 or
        any(symbol.encode() not in data for symbol in REQUIRED_EXPORTS)):
        raise ValueError('Patched MPV cache identity, architecture or required symbols differ')
    return library

def build(cache, output, work, sdk=None):
    if os.uname().sysname != 'Linux':
        raise RuntimeError('The pinned full MPV builder requires Linux; JNI-only preparation also supports macOS')
    try:
        library = verify_cached(output)
        print('Reusing verified patched arm64 MPV:', library)
        return
    except (OSError, ValueError):
        pass
    pins = json.loads((ROOT/'native/mpv/mpv_sources.json').read_text())
    kit = work/'kit'
    (kit/'sources').mkdir(parents=True, exist_ok=False)
    for name, pin in pins.items():
        url = f'https://codeload.github.com/{pin["repo"]}/tar.gz/{pin["commit"]}'
        archive = fetch(url, pin['sha256'], cache/(name+'.tar.gz'))
        (kit/'sources'/(name+'.tar.gz')).symlink_to(archive.resolve())
    (kit/'native/mpv').mkdir(parents=True)
    shutil.copytree(ROOT/'native/mpv/patches', kit/'native/mpv/patches')
    source = work/'builder'
    rebuild(kit, source)
    scripts = source/'buildscripts'
    sdk = Path(sdk if sdk is not None else os.environ['ANDROID_HOME']).resolve()
    ndk = sdk/'ndk'/NDK_VERSION
    if not ndk.is_dir():
        raise RuntimeError('Install Android NDK '+NDK_VERSION+' before building patched MPV')
    (scripts/'sdk').mkdir()
    (scripts/'sdk/android-sdk-linux').symlink_to(sdk)
    env = dict(os.environ, ANDROID_HOME=str(sdk), cores=str(min(os.cpu_count() or 2, 4)))
    subprocess.run(['bash', 'build.sh', '--arch', 'arm64'], cwd=scripts, env=env, check=True)
    built = scripts/'prefix/arm64-v8a/lib/libmpv.so'
    tools = ndk/'toolchains/llvm/prebuilt/linux-x86_64/bin'
    symbols = subprocess.check_output([str(tools/'llvm-nm'), '-D', '--defined-only', str(built)], text=True)
    exported = {line.split()[-1] for line in symbols.splitlines() if line.split()}
    missing = set(REQUIRED_EXPORTS)-exported
    if missing:
        raise RuntimeError('Required MPV symbols are not exported: '+', '.join(sorted(missing)))
    destination = output/'arm64-v8a/libmpv.so'
    destination.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(built, destination)
    subprocess.run([str(tools/'llvm-strip'), '--strip-unneeded', str(destination)], check=True)
    manifest = {'abi': 'arm64-v8a', 'build_key': build_key(), 'safety_marker': MARKER,
                'decoder_reuse_marker': 'mpv_hongguo_mediacodec_reuse_safe',
                'sha256': hashlib.sha256(destination.read_bytes()).hexdigest(),
                'mpv_commit': pins['mpv']['commit'], 'ndk': NDK_VERSION,
                'upstream_fix': '46fe3cded03a0505ad92830a5de7a98f1c5a592d',
                'patches': {p.name: hashlib.sha256(p.read_bytes()).hexdigest()
                            for p in sorted((ROOT/'native/mpv/patches').glob('*.patch'))}}
    (output/'manifest.json').write_text(json.dumps(manifest, indent=2)+'\n')
    verify_cached(output)

if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--cache', type=Path, default=ROOT/'tmp/mpv-sources')
    parser.add_argument('--out', type=Path, default=ROOT/'tmp/mpv-patched')
    parser.add_argument('--work', type=Path, default=ROOT/'tmp/mpv-build')
    parser.add_argument('--verify-only', action='store_true')
    args = parser.parse_args()
    if args.verify_only:
        print(verify_cached(args.out))
    else:
        build(args.cache, args.out, args.work)
