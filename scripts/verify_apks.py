#!/usr/bin/env python3
"""Verify native TV identity, signatures, assets and the exact prepared MPV inputs."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import zipfile

ROOT = Path(__file__).resolve().parents[1]
ABIS = ('arm64-v8a', 'armeabi-v7a', 'x86_64')


def require(condition, message):
    if not condition:
        raise ValueError(message)


def verify_native_libraries(names, variant='mpv'):
    require(variant == 'mpv', 'Only MPV APKs are supported')
    names = set(names)
    expected = {f'lib/{abi}/{library}' for abi in ABIS
                for library in ('libmpv.so', 'libhongguompv.so', 'libandroidx.graphics.path.so')}
    actual = {name for name in names if name.startswith('lib/') and name.endswith('.so')}
    require(actual == expected, 'Unexpected or missing native libraries: ' + ', '.join(sorted(actual ^ expected)))
    require('assets/licenses/mpv-notices.txt' in names, 'Missing corresponding-library notices')
    require('assets/rules/profile.json' in names, 'Missing embedded playback profile')
    require(not any(n.startswith('assets/rules/') and n.lower().endswith(('.js', '.mjs'))
                    for n in names), 'Executable playback rule is packaged')
    forbidden = {'assets/index.html', 'assets/app.js', 'assets/app.css', 'assets/mpv-notices.txt',
                 'assets/media3-ffmpeg-notices.txt'}
    require(not names & forbidden, 'Obsolete browser UI or notices are packaged')
    require(not any('libhongguotv' in name or 'media_kit' in name or 'fftools' in name for name in names),
            'Removed Go/player runtime is packaged')


def verify_signer(signature, expected_cert=None):
    signers = sorted(re.findall(r'Signer #\d+ certificate SHA-256 digest: ([0-9a-f]+)', signature))
    require(bool(signers), 'APK has no signing certificate')
    if expected_cert is not None:
        require(bool(re.fullmatch(r'[0-9a-f]{64}', expected_cert)), 'Invalid pinned release certificate')
        require(signers == [expected_cert], 'APK signing certificate differs from the fixed release key')
    return signers


def verify_signature_schemes(signature):
    schemes = dict(re.findall(r'^Verified using (v[123]) scheme .*: (true|false)$', signature, re.MULTILINE))
    for scheme in ('v1', 'v2', 'v3'):
        require(schemes.get(scheme) == 'true', f'APK is missing a valid {scheme} signature')
    return {scheme: True for scheme in ('v1', 'v2', 'v3')}


def verify_prepared_inputs(archive, manifest):
    from prepare_native_mpv import PINS, verify_elf
    require(manifest.get('schema') == 1 and manifest.get('jniToolchain') == PINS['jni'], 'Invalid native provenance schema/toolchain')
    require(set(manifest.get('libraries', {})) == set(ABIS), 'Invalid native provenance ABI set')
    bridge = ROOT / 'native/mpv/jni/bridge.cpp'
    require(manifest.get('bridgeSourceSha256') == hashlib.sha256(bridge.read_bytes()).hexdigest(), 'JNI source differs from prepared inputs')
    origin = manifest.get('input', {})
    if origin.get('kind') == 'verified-baseline':
        require(origin.get('apkSha256') == PINS['baseline']['apkSha256'], 'Wrong baseline APK provenance')
    elif origin.get('kind') == 'verified-source-build':
        from build_patched_mpv import build_key
        source = origin.get('manifest', {})
        require(source.get('build_key') == build_key(), 'Native source build key differs')
        require(source.get('sha256') == manifest['libraries']['arm64-v8a'].get('libmpv.so'), 'Source build hash differs')
    else:
        raise ValueError('Missing verified baseline/source native provenance')
    for abi in ABIS:
        libraries = manifest['libraries'][abi]
        require(set(libraries) == {'libmpv.so', 'libhongguompv.so'}, 'Invalid native provenance library set')
        for name, expected in libraries.items():
            data = archive.read(f'lib/{abi}/{name}')
            require(hashlib.sha256(data).hexdigest() == expected, 'Packaged library differs from prepared input: ' + abi + '/' + name)
            verify_elf(data, abi, PINS['baseline']['arm64RequiredMarkers'] if abi == 'arm64-v8a' and name == 'libmpv.so' else ())
            if name == 'libhongguompv.so':
                require(b'Java_rocks_aston_hongguotv_MPVLib_nativeCreate' in data, 'Missing JNI ABI export')
        if abi != 'arm64-v8a' or origin['kind'] == 'verified-baseline':
            require(libraries['libmpv.so'] == PINS['baseline']['libraries'][abi], 'Unmodified/pinned library differs: ' + abi)
    return {'input': origin, 'libraries': manifest['libraries'], 'jniToolchain': manifest['jniToolchain']}


def verify_tv_features(badging):
    require(re.search(r"(?m)^\s*uses-feature: name='android\.software\.leanback'", badging),
            'Android TV must be required by the APK')
    require(re.search(r"(?m)^\s*uses-feature-not-required: name='android\.hardware\.touchscreen'", badging),
            'Touchscreen must remain optional')


def verify(apk, variant, version, code, debug=False, expected_cert=None, native_manifest=None):
    tools = Path(os.environ['ANDROID_HOME']) / 'build-tools/35.0.0'
    badging = subprocess.check_output([str(tools / 'aapt'), 'dump', 'badging', str(apk)], text=True)
    verify_tv_features(badging)
    package = 'rocks.aston.hongguotv.mpv' + ('.debug' if debug else '')
    for text in (f"name='{package}'", f"versionCode='{code}'", f"versionName='{version}{'-native-dev' if debug else ''}'", "sdkVersion:'34'", "application-label:'红果短剧'"):
        require(text in badging, 'APK badging differs: ' + text)
    require(debug == ('application-debuggable' in badging), 'Debuggable state differs')
    manifest_text = subprocess.check_output([str(tools / 'aapt'), 'dump', 'xmltree', str(apk), 'AndroidManifest.xml'], text=True)
    require('android.intent.category.LEANBACK_LAUNCHER' in manifest_text, 'TV launcher is missing')
    require('CoreService' not in manifest_text and 'RecommendedApp' not in manifest_text, 'Removed Android component is registered')
    signature_command = [str(tools / 'apksigner'), 'verify', '--verbose', '--print-certs']
    if not debug:
        signature_command += ['--min-sdk-version', '21']
        expected_cert = expected_cert or (ROOT / 'licenses/release-signing-cert.sha256').read_text().strip()
    signature = subprocess.check_output(signature_command + [str(apk)], text=True)
    signer = verify_signer(signature, expected_cert)
    schemes = verify_signature_schemes(signature) if not debug else None
    subprocess.run([str(tools / 'zipalign'), '-c', '-P', '16', '4', str(apk)], check=True, capture_output=True)
    with zipfile.ZipFile(apk) as archive:
        require(len(archive.namelist()) == len(set(archive.namelist())), 'APK has duplicate entries')
        require(archive.testzip() is None, 'APK has corrupt entries')
        verify_native_libraries(archive.namelist(), variant)
        manifest_path = native_manifest or ROOT / 'native/mpv/staged/manifest.json'
        native = verify_prepared_inputs(archive, json.loads(Path(manifest_path).read_text()))
        dex = [archive.read(name) for name in archive.namelist() if re.fullmatch(r'classes\d*\.dex', name)]
        require(bool(dex), 'Application classes are missing')
        require(not any(b'Lrocks/aston/hongguotv/CoreService;' in data for data in dex), 'Go service class remains in DEX')
    require(0 < apk.stat().st_size <= 100 * 1024 * 1024, 'APK exceeds updater size limit')
    return {'variant': variant, 'package': package, 'version': version, 'version_code': code,
            'sha256': hashlib.sha256(apk.read_bytes()).hexdigest(), 'size': apk.stat().st_size,
            'signers': signer, 'signature_schemes': schemes, 'zip_alignment_16k': True, 'native': native}


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--mpv', type=Path, required=True)
    parser.add_argument('--version', required=True)
    parser.add_argument('--mpv-code', type=int, required=True)
    parser.add_argument('--debug', action='store_true')
    parser.add_argument('--expected-cert-sha256')
    parser.add_argument('--native-manifest', type=Path)
    args = parser.parse_args()
    print(json.dumps([verify(args.mpv, 'mpv', args.version, args.mpv_code, args.debug,
                             args.expected_cert_sha256, args.native_manifest)], ensure_ascii=False, indent=2))
