#!/usr/bin/env python3
"""Package allowlisted corresponding MPV sources, provenance and relink tools."""
import argparse
import hashlib
import json
from pathlib import Path
import tarfile
import tempfile
import zipfile
from prepare_native_mpv import ROOT, PINS, fetch

SOURCE_FILES = (
    'native/mpv/README.md', 'native/mpv/binary-pins.json', 'native/mpv/mpv_sources.json',
    'native/mpv/jni/bridge.cpp', 'native/mpv/jni/media_codec_layout_parser.h', 'native/mpv/jni/LICENSE',
    'native/mpv/tests/run_tests.py', 'native/mpv/tests/mpv_mediacodec_layout_parser_test.cpp',
    'native/mpv/tests/mpv_mediacodec_reuse_test.c',
    'core/src/main/kotlin/rocks/aston/hongguotv/MPVLib.kt',
    'scripts/prepare_native_mpv.py', 'scripts/package_mpv_sources.py',
    'scripts/replace_mpv_library.py', 'scripts/rebuild_mpv_libraries.py',
    'scripts/build_patched_mpv.py',
    'docs/mpv-library-source.md',
)
PATCH_FILES = (
    'native/mpv/patches/0001-audiotrack-multi-instance.patch',
    'native/mpv/patches/0002-mediacodec-primary-decoder-reuse.patch',
)
HEADER_FILE = 'native/mpv/jni/include/mpv/client.h'
GENERATED_FILES = (HEADER_FILE, 'NOTICE.txt', 'BINARY-PINS.json', 'KIT-SHA256SUMS.txt')
DEFAULT_NOTICES = ROOT / 'app/src/main/assets/licenses/mpv-notices.txt'


def expected_entries(source_pins):
    """The publisher uses this exact allowlist, never a checkout-wide glob."""
    return set(SOURCE_FILES + PATCH_FILES + GENERATED_FILES) | {
        'sources/' + name + '.tar.gz' for name in source_pins
    }


def member_bytes(archive, relative):
    with tarfile.open(archive) as source:
        matches = [m for m in source.getmembers()
                   if m.isfile() and m.name.split('/', 1)[-1] == relative]
        if len(matches) != 1:
            raise ValueError(f'Missing or duplicate source member: {archive.name}/{relative}')
        return source.extractfile(matches[0]).read()


def staged_provenance():
    """Record the actual prepared inputs when packaging next to an APK build."""
    stage = ROOT / 'native/mpv/staged'
    path = stage / 'manifest.json'
    if not path.is_file():
        return None
    manifest = json.loads(path.read_text())
    expected = {'libmpv.so', 'libhongguompv.so'}
    if (manifest.get('schema') != 1 or manifest.get('jniToolchain') != PINS['jni']
            or set(manifest.get('libraries', {})) != set(PINS['baseline']['libraries'])
            or manifest.get('bridgeSourceSha256') != hashlib.sha256(
                (ROOT / 'native/mpv/jni/bridge.cpp').read_bytes()).hexdigest()):
        raise ValueError('Prepared MPV provenance differs; rerun prepare_native_mpv.py')
    for abi, libraries in manifest['libraries'].items():
        if set(libraries) != expected:
            raise ValueError('Unexpected prepared library set: ' + abi)
        for name, digest in libraries.items():
            if hashlib.sha256((stage / 'jniLibs' / abi / name).read_bytes()).hexdigest() != digest:
                raise ValueError('Prepared library differs from provenance: ' + abi + '/' + name)
    origin = manifest.get('input', {})
    if origin.get('kind') == 'verified-baseline':
        if origin.get('apkSha256') != PINS['baseline']['apkSha256']:
            raise ValueError('Prepared baseline provenance differs from current pins')
    elif origin.get('kind') == 'verified-source-build':
        from build_patched_mpv import build_key
        source = origin.get('manifest', {})
        if (source.get('build_key') != build_key()
                or source.get('sha256') != manifest['libraries']['arm64-v8a']['libmpv.so']):
            raise ValueError('Prepared source-build provenance differs from current inputs')
    else:
        raise ValueError('Unrecognized prepared MPV input provenance')
    for abi, digest in PINS['baseline']['libraries'].items():
        if abi == 'arm64-v8a' and origin['kind'] == 'verified-source-build':
            continue
        if manifest['libraries'][abi]['libmpv.so'] != digest:
            raise ValueError('Prepared upstream library differs from current pins: ' + abi)
    return manifest


def package(cache, output, notices_out=DEFAULT_NOTICES):
    cache, output = Path(cache), Path(output)
    sources = json.loads((ROOT / 'native/mpv/mpv_sources.json').read_text())
    entries = {path: (ROOT / path).read_bytes() for path in SOURCE_FILES + PATCH_FILES}
    notices = ['红果短剧 MPV — 第三方库与许可\n'
        'libmpv: LGPL 构建；FFmpeg: LGPLv3（disable-gpl / disable-nonfree / enable-version3）。\n'
        'FreeType 选择 FTL 许可。各依赖的原始版权、许可和完整源码归档随对应源码包保留。\n'
        '这些库动态链接到应用。对应版本的库源码、补丁、构建及替换工具随 MPV 发布提供。\n'
        '允许为调试修改后的 LGPL 库进行必要的逆向工程和库替换；不提供原发行签名密钥。\n'
        '源码附件用于满足许可及便于研究，不承诺源码答疑或修改版支持。\n']
    archives = {}
    for name, pin in sources.items():
        url = f'https://codeload.github.com/{pin["repo"]}/tar.gz/{pin["commit"]}'
        archive = fetch(url, pin['sha256'], cache / (name + '.tar.gz'))
        archives[name] = archive
        entries['sources/' + name + '.tar.gz'] = archive.read_bytes()
        license_text = member_bytes(archive, pin['license']).decode('utf-8', 'replace')
        notices.append(f'\n=== {name} — https://github.com/{pin["repo"]} @ {pin["commit"]} ===\n' + license_text)
    # Full effective LGPLv3/GPLv3 text and the alternative FreeType license.
    for name, path in [('ffmpeg','COPYING.GPLv3'), ('mpv','Copyright'), ('freetype','docs/FTL.TXT')]:
        notices.append('\n=== ' + name + '/' + path + ' ===\n' + member_bytes(archives[name], path).decode('utf-8', 'replace'))
    notices.append('\n=== Hongguo JNI bridge — MIT ===\n' + (ROOT / 'native/mpv/jni/LICENSE').read_text())
    notice = '\n'.join(notices).encode('utf-8')
    entries['NOTICE.txt'] = notice
    header_pin = PINS['clientHeader']
    header_url = f'https://raw.githubusercontent.com/mpv-player/mpv/{header_pin["commit"]}/{header_pin["path"]}'
    entries[HEADER_FILE] = fetch(header_url, header_pin['sha256'], cache / 'client.h').read_bytes()
    binary_pins = dict(PINS)
    prepared = staged_provenance()
    if prepared is not None:
        binary_pins['prepared'] = prepared
    entries['BINARY-PINS.json'] = (json.dumps(binary_pins, indent=2) + '\n').encode('utf-8')
    entries['KIT-SHA256SUMS.txt'] = ''.join(
        hashlib.sha256(value).hexdigest() + '  ' + key + '\n' for key, value in sorted(entries.items())
    ).encode('utf-8')
    if set(entries) != expected_entries(sources):
        raise ValueError('Missing or unapproved source-kit entry')
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix='mpv-kit-', dir=output.parent) as temporary:
        staged = Path(temporary) / 'source.zip'
        with zipfile.ZipFile(staged, 'w') as kit:
            for name, value in sorted(entries.items()):
                info = zipfile.ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0))
                info.create_system = 3
                info.external_attr = 0o100644 << 16
                info.compress_type = zipfile.ZIP_STORED if name.endswith('.tar.gz') else zipfile.ZIP_DEFLATED
                kit.writestr(info, value)
        staged.replace(output)
    notices_out = Path(notices_out)
    notices_out.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=notices_out.parent, delete=False) as temporary:
        temporary.write(notice)
        notice_temp = Path(temporary.name)
    notice_temp.replace(notices_out)
    print(f'Library source kit: {output.name}, {output.stat().st_size} bytes; {len(sources)} pinned source archives')

if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--cache', type=Path, default=Path.home() / '.cache/hongguo-tv/mpv-sources')
    parser.add_argument('--out', type=Path, required=True)
    parser.add_argument('--notices-out', type=Path, default=DEFAULT_NOTICES)
    args = parser.parse_args()
    package(args.cache, args.out, args.notices_out)
