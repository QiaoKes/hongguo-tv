#!/usr/bin/env python3
"""Build native Android TV from explicit verified MPV inputs; never publish."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import platform
import re
import shutil
import subprocess
import tempfile
import zipfile

from prepare_native_mpv import ROOT, PINS, fetch, prepare
from release_metadata import metadata
from verify_apks import verify


def source_identity(root=ROOT, environ=None):
    """An archive's declared revision is not evidence of a clean Git checkout."""
    root = Path(root)
    environ = os.environ if environ is None else environ
    requested = environ.get('SOURCE_REVISION')

    def revision(value, origin):
        value = value.strip()
        if not re.fullmatch(r'[0-9a-f]{40}', value):
            raise ValueError(origin + ' must contain one complete 40-character Git revision')
        return value

    if requested is not None:
        requested = revision(requested, 'SOURCE_REVISION')
    if (root / '.git').exists():
        head = revision(subprocess.check_output(['git', 'rev-parse', 'HEAD'], cwd=root, text=True), 'Git HEAD')
        if requested is not None and requested != head:
            raise ValueError('SOURCE_REVISION differs from the actual Git HEAD')
        dirty = bool(subprocess.check_output(['git', 'status', '--porcelain'], cwd=root, text=True).strip())
        return {'source_revision': head, 'source_kind': 'git', 'source_tree_dirty': dirty}
    commit_file = root / 'COMMIT.txt'
    archived = revision(commit_file.read_text(), 'COMMIT.txt') if commit_file.is_file() else None
    if archived is not None and requested is not None and archived != requested:
        raise ValueError('SOURCE_REVISION differs from archive COMMIT.txt')
    selected = requested or archived
    if selected is None:
        raise ValueError('Source archive requires COMMIT.txt or SOURCE_REVISION; Git checkout metadata is absent')
    return {'source_revision': selected, 'source_kind': 'archive', 'source_tree_dirty': None}


def validate_source_boundary(root=ROOT):
    """Only the allowlisted, network-blocked upgrade reader may use Chromium."""
    allowed = 'core/src/main/kotlin/rocks/aston/hongguotv/core/data/migration/ChromiumPreferenceImporter.kt'
    for module in ('app', 'core', 'feature'):
        source = root / module / 'src/main'
        for path in source.rglob('*.kt'):
            text = path.read_text()
            if ('android.webkit' in text or 'WebView(' in text) and path.relative_to(root).as_posix() != allowed:
                raise ValueError('Browser UI outside one-time upgrade reader: ' + str(path.relative_to(root)))
            if 'CoreService' in text or 'libhongguotv.so' in text:
                raise ValueError('Removed Go service reference: ' + str(path.relative_to(root)))
    for path in (root / 'app/src/main/assets').rglob('*'):
        if path.is_file() and path.name in {'app.js', 'index.html', 'app.css'}:
            raise ValueError('Removed application browser bundle: ' + str(path.relative_to(root)))


def fetch_unmodified_abis(cache, output):
    """The primary arm64 input is always the patched build, never the stock archive."""
    pin = PINS['upstream']
    base = f'https://github.com/{pin["repository"]}/releases/download/{pin["release"]}/'
    for abi in ('armeabi-v7a', 'x86_64'):
        archive = fetch(base + f'default-{abi}.jar', pin['archiveSha256'][abi], cache / f'default-{abi}.jar')
        with zipfile.ZipFile(archive) as jar:
            data = jar.read(f'lib/{abi}/libmpv.so')
        if hashlib.sha256(data).hexdigest() != PINS['baseline']['libraries'][abi]:
            raise ValueError('Upstream extracted library differs from pin: ' + abi)
        destination = output / abi / 'libmpv.so'
        destination.parent.mkdir(parents=True, exist_ok=True)
        destination.write_bytes(data)


def prepare_source_build(cache, sdk=None):
    if platform.system() != 'Linux':
        raise RuntimeError('Full MPV source build requires Linux; use --baseline-apk for verified macOS JNI builds')
    from build_patched_mpv import build, build_key
    output = cache / 'patched' / build_key()
    cache.mkdir(parents=True, exist_ok=True)
    # A cache miss gets a fresh builder workspace, including after interrupted builds.
    with tempfile.TemporaryDirectory(prefix='mpv-build-', dir=cache) as temporary:
        build(cache / 'sources', output, Path(temporary), sdk=sdk)
    fetch_unmodified_abis(cache / 'archives', output)
    return output


def build(args):
    validate_source_boundary()
    provenance = source_identity()
    args.output.mkdir(parents=True, exist_ok=True)
    cache = args.cache.resolve()
    rebuilt = prepare_source_build(cache, args.sdk) if args.source_build else args.rebuilt
    prepare(args.baseline_apk, rebuilt, args.sdk, cache / 'jni')
    version, code, sdk = metadata(ROOT)
    from package_mpv_sources import package
    kit = args.output / f'hongguo-tv-mpv-library-source-{version}.zip'
    package(cache / 'sources', kit)
    if args.prepare_only:
        print('Verified native inputs and corresponding source prepared; Gradle was not run')
        return
    env = dict(os.environ, ANDROID_HOME=str(args.sdk))
    revision = provenance['source_revision']
    env['SOURCE_REVISION'] = revision
    variant = args.variant.capitalize()
    tasks = [':core:testDebugUnitTest', ':feature:testDebugUnitTest', ':app:testDebugUnitTest',
             ':core:lint' + variant, ':feature:lint' + variant, ':app:lint' + variant, ':app:assemble' + variant]
    subprocess.run([str(ROOT / 'gradlew'), '--no-daemon', '--build-cache', '--max-workers=2', *tasks], cwd=ROOT, env=env, check=True)
    apk = args.output / f'hongguo-tv-mpv-{version}{"-native-dev" if args.variant == "debug" else ""}.apk'
    shutil.copyfile(ROOT / f'app/build/outputs/apk/{args.variant}/app-{args.variant}.apk', apk)
    # Verification reads build-tools from the same explicit SDK passed to preparation/Gradle.
    old_sdk = os.environ.get('ANDROID_HOME')
    os.environ['ANDROID_HOME'] = str(args.sdk)
    try:
        report = verify(apk, 'mpv', version, code, args.variant == 'debug')
    finally:
        if old_sdk is None:
            os.environ.pop('ANDROID_HOME', None)
        else:
            os.environ['ANDROID_HOME'] = old_sdk
    report.update(provenance)
    report['min_sdk'] = sdk
    report['source_kit'] = {'name': kit.name, 'sha256': hashlib.sha256(kit.read_bytes()).hexdigest(), 'size': kit.stat().st_size}
    (args.output / 'apk-verification.json').write_text(json.dumps(report, indent=2, ensure_ascii=False) + '\n')
    shutil.copyfile(ROOT / 'native/mpv/staged/manifest.json', args.output / 'mpv-library-build.json')
    shutil.copyfile(ROOT / 'licenses/release-signing-cert.sha256', args.output / 'release-signing-cert.sha256')
    (args.output / 'COMMIT.txt').write_text(revision + '\n')
    (args.output / 'SHA256SUMS.txt').write_text(''.join(hashlib.sha256(p.read_bytes()).hexdigest() + '  ' + p.name + '\n' for p in (apk, kit)))
    print('Built and verified ' + str(apk))


def arguments(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    inputs = parser.add_mutually_exclusive_group(required=True)
    inputs.add_argument('--baseline-apk', type=Path, help='External recorded 0.2.204 APK, checked by complete SHA256')
    inputs.add_argument('--source-build', action='store_true', help='Linux: build pinned patched arm64, fetch pinned other ABIs')
    inputs.add_argument('--rebuilt', type=Path, help='Existing verified source-build output, including other pinned ABIs')
    parser.add_argument('--sdk', type=Path, default=Path(os.environ.get('ANDROID_HOME', str(Path.home() / 'Library/Android/sdk'))))
    parser.add_argument('--cache', type=Path, default=Path.home() / '.cache/hongguo-tv/native-build')
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--variant', choices=['debug', 'release'], default='debug')
    parser.add_argument('--prepare-only', action='store_true')
    return parser.parse_args(argv)


if __name__ == '__main__':
    build(arguments())
