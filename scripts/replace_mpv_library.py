#!/usr/bin/env python3
"""Replace ABI-matched libmpv.so, then align/sign with the user's own key."""
import argparse
from pathlib import Path
import shutil
import subprocess
import tempfile
import zipfile

ABIS = ('arm64-v8a', 'armeabi-v7a', 'x86_64')


def is_signature(name):
    parts = name.upper().split('/')
    # Retain Kotlin modules, AndroidX versions, service descriptors and notices.
    if len(parts) != 2 or parts[0] != 'META-INF':
        return False
    return (parts[1] == 'MANIFEST.MF' or parts[1].startswith('SIG-')
            or parts[1].endswith(('.SF', '.RSA', '.DSA', '.EC')))


def replace(apk, libraries, output):
    apk, libraries, output = Path(apk), Path(libraries), Path(output)
    if output.exists() or apk.resolve() == output.resolve():
        raise ValueError('Use a new output path')
    replacements = {}
    for abi, elf_class, machine in [('arm64-v8a', 2, 183), ('armeabi-v7a', 1, 40), ('x86_64', 2, 62)]:
        data = (libraries / abi / 'libmpv.so').read_bytes()
        if (len(data) < 64 or data[:6] != b'\x7fELF' + bytes([elf_class, 1])
                or int.from_bytes(data[16:18], 'little') != 3
                or int.from_bytes(data[18:20], 'little') != machine):
            raise ValueError('Replacement ELF architecture differs: ' + abi)
        replacements[f'lib/{abi}/libmpv.so'] = data
    with zipfile.ZipFile(apk) as original:
        names = original.namelist()
        bridges = {f'lib/{abi}/libhongguompv.so' for abi in ABIS}
        if len(names) != len(set(names)) or not (set(replacements) | bridges).issubset(names):
            raise ValueError('APK is not a complete native MPV application')
        with zipfile.ZipFile(output, 'x') as changed:
            for info in original.infolist():
                if is_signature(info.filename):
                    continue
                changed.writestr(info, replacements.get(info.filename, original.read(info.filename)))


def sign_replacement(apk, libraries, output, build_tools, keystore, alias):
    if output.exists() or apk.resolve() == output.resolve():
        raise ValueError('Use a new output path')
    with tempfile.TemporaryDirectory(prefix='mpv-relink-') as folder:
        unsigned = Path(folder) / 'unsigned.apk'
        aligned = Path(folder) / 'aligned.apk'
        signed = Path(folder) / 'signed.apk'
        replace(apk, libraries, unsigned)
        subprocess.run([str(build_tools / 'zipalign'), '-P', '16', '-f', '4', str(unsigned), str(aligned)], check=True)
        # apksigner prompts for passwords; no private key/password is included.
        subprocess.run([str(build_tools / 'apksigner'), 'sign', '--ks', str(keystore),
                        '--ks-key-alias', alias, '--out', str(signed), str(aligned)], check=True)
        subprocess.run([str(build_tools / 'apksigner'), 'verify', '--verbose', str(signed)], check=True)
        subprocess.run([str(build_tools / 'zipalign'), '-c', '-P', '16', '4', str(signed)], check=True)
        output.parent.mkdir(parents=True, exist_ok=True)
        with output.open('xb') as destination, signed.open('rb') as source:
            shutil.copyfileobj(source, destination)

if __name__ == '__main__':
    p = argparse.ArgumentParser()
    p.add_argument('--apk', type=Path, required=True); p.add_argument('--libraries', type=Path, required=True)
    p.add_argument('--out', type=Path, required=True); p.add_argument('--build-tools', type=Path, required=True)
    p.add_argument('--keystore', type=Path, required=True); p.add_argument('--alias', required=True)
    a = p.parse_args()
    sign_replacement(a.apk, a.libraries, a.out, a.build_tools, a.keystore, a.alias)
