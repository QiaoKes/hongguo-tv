#!/usr/bin/env python3
"""Verify the MPV APK identity, signature and bundled libraries."""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import zipfile

def verify_native_libraries(names, variant="mpv"):
    assert variant == "mpv", "Only MPV APKs are supported"
    for abi in ('arm64-v8a', 'armeabi-v7a', 'x86_64'):
        assert f'lib/{abi}/libhongguotv.so' in names
        for library in ('libmpv.so', 'libhongguompv.so'):
            assert f'lib/{abi}/{library}' in names
    # FFmpeg is embedded in libmpv; no standalone Media3 extensions are packaged.
    ffmpeg = ('libavcodec', 'libavutil', 'libswresample', 'libswscale', 'libmedia3ext', 'libffmpeg', 'libnextlib')
    assert not any(name.startswith('lib/') and Path(name).name.lower().startswith(ffmpeg) and name.endswith('.so')
                   for name in names), 'Unexpected standalone FFmpeg/NextLib library'
    assert not any('media_kit' in name or 'fftools' in name for name in names)
    assert 'assets/mpv-notices.txt' in names
    assert 'assets/media3-ffmpeg-notices.txt' not in names

def verify_signer(signature, expected_cert=None):
    signers = sorted(re.findall(r'Signer #\d+ certificate SHA-256 digest: ([0-9a-f]+)', signature))
    assert signers, 'APK has no signing certificate'
    if expected_cert is not None:
        assert re.fullmatch(r'[0-9a-f]{64}', expected_cert), 'Invalid pinned release certificate'
        assert signers == [expected_cert], 'APK signing certificate differs from the fixed release key'
    return signers

def verify_signature_schemes(signature):
    schemes = dict(re.findall(r'^Verified using (v[123]) scheme .*: (true|false)$', signature, re.MULTILINE))
    for scheme in ('v1', 'v2', 'v3'):
        assert schemes.get(scheme) == 'true', f'APK is missing a valid {scheme} signature'
    return {scheme: True for scheme in ('v1', 'v2', 'v3')}

def verify(apk, variant, version, code, debug=False, expected_cert=None):
    tools = Path(os.environ['ANDROID_HOME']) / 'build-tools/35.0.0'
    badging = subprocess.check_output([str(tools / 'aapt'), 'dump', 'badging', str(apk)], text=True)
    suffix = '.mpv' if variant == 'mpv' else ''
    package = 'rocks.aston.hongguotv' + suffix + ('.debug' if debug else '')
    assert f"name='{package}'" in badging
    assert f"versionCode='{code}'" in badging
    assert f"versionName='{version}{'-debug' if debug else ''}'" in badging
    assert "sdkVersion:'34'" in badging
    assert debug == ('application-debuggable' in badging)
    assert "application-label:'红果短剧'" in badging
    signature_command = [str(tools / 'apksigner'), 'verify', '--verbose', '--print-certs']
    if not debug:
        # Check v1 as well as modern schemes, even though the app requires API 34.
        signature_command += ['--min-sdk-version', '21']
    signature = subprocess.check_output(signature_command + [str(apk)], text=True)
    signer = verify_signer(signature, expected_cert)
    schemes = verify_signature_schemes(signature) if not debug else None
    with zipfile.ZipFile(apk) as archive:
        names = archive.namelist()
        verify_native_libraries(names, variant)
    assert 0 < apk.stat().st_size <= 100 * 1024 * 1024
    return {'variant': variant, 'package': package, 'version': version, 'version_code': code,
            'size': apk.stat().st_size, 'signers': sorted(signer), 'signature_schemes': schemes}

if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--mpv', type=Path, required=True)
    parser.add_argument('--version', required=True)
    parser.add_argument('--mpv-code', type=int, required=True)
    parser.add_argument('--debug', action='store_true')
    parser.add_argument('--expected-cert-sha256', help='Require the fixed release signing certificate')
    args = parser.parse_args()
    results = [verify(args.mpv, 'mpv', args.version, args.mpv_code, args.debug, args.expected_cert_sha256)]
    print(json.dumps(results, ensure_ascii=False, indent=2))
