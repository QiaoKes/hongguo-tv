#!/usr/bin/env python3
"""Verify retained libmpv inputs and compile the original JNI bridge on macOS/Linux."""
import argparse
import hashlib
import json
import os
import platform
from pathlib import Path
import shutil
import subprocess
import tempfile
import urllib.request
import zipfile

ROOT = Path(__file__).resolve().parents[1]
PINS = json.loads((ROOT / 'native/mpv/binary-pins.json').read_text())
TRIPLES = {'arm64-v8a': 'aarch64-linux-android', 'armeabi-v7a': 'armv7a-linux-androideabi', 'x86_64': 'x86_64-linux-android'}
ELF_MACHINES = {'arm64-v8a': (2, 183), 'armeabi-v7a': (1, 40), 'x86_64': (2, 62)}


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def fetch(url, digest, path):
    path = Path(path)
    if path.is_file() and sha256(path.read_bytes()) == digest:
        return path
    path.parent.mkdir(parents=True, exist_ok=True)
    with urllib.request.urlopen(url, timeout=90) as response:
        data = response.read(64 * 1024 * 1024 + 1)
    if sha256(data) != digest:
        raise ValueError('Dependency SHA256 mismatch: ' + path.name)
    temporary = path.with_suffix(path.suffix + '.partial')
    temporary.write_bytes(data)
    temporary.replace(path)
    return path


def toolchain(sdk):
    ndk_version = PINS['jni']['ndk']
    candidates = [Path(os.environ[n]) for n in ('ANDROID_NDK_HOME', 'ANDROID_NDK_ROOT') if os.environ.get(n)]
    candidates.append(sdk / 'ndk' / ndk_version)
    host = {'Darwin': 'darwin-x86_64', 'Linux': 'linux-x86_64'}.get(platform.system())
    if host is None:
        raise RuntimeError('JNI preparation supports macOS and Linux; use Linux for full MPV rebuilds')
    for ndk in candidates:
        properties = ndk / 'source.properties'
        if not properties.is_file() or f'Pkg.Revision = {ndk_version}' not in properties.read_text():
            continue
        binary = ndk / 'toolchains/llvm/prebuilt' / host / 'bin'
        if all((binary / (triple + '34-clang++')).is_file() for triple in TRIPLES.values()):
            return binary
    raise RuntimeError(f'Install exact Android NDK {ndk_version}; set ANDROID_HOME or ANDROID_NDK_HOME')


def verify_elf(data, abi, markers=()):
    elf_class, machine = ELF_MACHINES[abi]
    if len(data) < 64 or data[:6] != b'\x7fELF' + bytes([elf_class, 1]) or int.from_bytes(data[18:20], 'little') != machine:
        raise ValueError('Invalid ELF architecture: ' + abi)
    if any(symbol.encode() not in data for symbol in markers):
        raise ValueError('Missing retained MPV safety marker: ' + abi)


def libraries(baseline_apk, rebuilt):
    if baseline_apk:
        if sha256(baseline_apk.read_bytes()) != PINS['baseline']['apkSha256']:
            raise ValueError('Baseline APK SHA256 differs; input must be the recorded 0.2.204 release')
        with zipfile.ZipFile(baseline_apk) as apk:
            result = {abi: apk.read(f'lib/{abi}/libmpv.so') for abi in TRIPLES}
        for abi, data in result.items():
            if sha256(data) != PINS['baseline']['libraries'][abi]:
                raise ValueError('Baseline libmpv SHA256 differs: ' + abi)
        return result, {'kind': 'verified-baseline', 'apkSha256': PINS['baseline']['apkSha256']}
    # Source builds remain verifiable against the pinned source/patch build key.
    from build_patched_mpv import verify_cached
    arm64 = verify_cached(rebuilt)
    result = {abi: (rebuilt / abi / 'libmpv.so').read_bytes() for abi in TRIPLES if abi != 'arm64-v8a'}
    result['arm64-v8a'] = arm64.read_bytes()
    for abi in ('armeabi-v7a', 'x86_64'):
        if sha256(result[abi]) != PINS['baseline']['libraries'][abi]:
            raise ValueError('Unmodified ABI differs from pinned upstream binary: ' + abi)
    return result, {'kind': 'verified-source-build', 'manifest': json.loads((rebuilt / 'manifest.json').read_text())}


def prepare(baseline_apk, rebuilt, sdk, cache):
    sources, provenance = libraries(baseline_apk, rebuilt)
    tools = toolchain(sdk)
    pin = PINS['clientHeader']
    header = fetch(f'https://raw.githubusercontent.com/mpv-player/mpv/{pin["commit"]}/{pin["path"]}', pin['sha256'], cache / 'include/mpv/client.h')
    destination = ROOT / 'native/mpv/staged'
    destination.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix='mpv-stage-', dir=destination.parent) as temporary:
        stage = Path(temporary)
        hashes = {}
        for abi, triple in TRIPLES.items():
            markers = PINS['baseline']['arm64RequiredMarkers'] if abi == 'arm64-v8a' else ()
            verify_elf(sources[abi], abi, markers)
            output = stage / 'jniLibs' / abi
            output.mkdir(parents=True)
            (output / 'libmpv.so').write_bytes(sources[abi])
            bridge = output / 'libhongguompv.so'
            subprocess.run([str(tools / (triple + '34-clang++')), '-std=c++17', '-O2', '-fPIC', '-shared', '-static-libstdc++',
                            '-Wl,--no-undefined', '-Wl,-z,max-page-size=16384', '-I' + str(header.parent.parent),
                            str(ROOT / 'native/mpv/jni/bridge.cpp'), '-L' + str(output), '-lmpv', '-ldl', '-o', str(bridge)], check=True)
            subprocess.run([str(tools / 'llvm-strip'), '--strip-unneeded', str(bridge)], check=True)
            verify_elf(bridge.read_bytes(), abi)
            symbols = subprocess.check_output([str(tools / 'llvm-nm'), '-D', '--defined-only', str(bridge)], text=True)
            if 'Java_rocks_aston_hongguotv_MPVLib_nativeCreate' not in symbols:
                raise ValueError('JNI ABI export is missing: ' + abi)
            hashes[abi] = {f.name: sha256(f.read_bytes()) for f in output.iterdir()}
        manifest = {'schema': 1, 'input': provenance, 'jniToolchain': PINS['jni'], 'libraries': hashes,
                    'bridgeSourceSha256': sha256((ROOT / 'native/mpv/jni/bridge.cpp').read_bytes())}
        (stage / 'manifest.json').write_text(json.dumps(manifest, indent=2) + '\n')
        if destination.exists():
            shutil.rmtree(destination)
        shutil.copytree(stage, destination)
    print('Verified libmpv and rebuilt JNI for ' + ', '.join(TRIPLES))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    inputs = parser.add_mutually_exclusive_group(required=True)
    inputs.add_argument('--baseline-apk', type=Path, help='External hash-pinned 0.2.204 release APK')
    inputs.add_argument('--rebuilt', type=Path, help='Verified Linux source-build directory, plus pinned other ABI libraries')
    parser.add_argument('--sdk', type=Path, default=Path(os.environ.get('ANDROID_HOME', str(Path.home() / 'Library/Android/sdk'))))
    parser.add_argument('--cache', type=Path, default=Path.home() / '.cache/hongguo-tv/native')
    arguments = parser.parse_args()
    prepare(arguments.baseline_apk, arguments.rebuilt, arguments.sdk, arguments.cache)
