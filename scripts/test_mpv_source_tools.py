#!/usr/bin/env python3
"""Source-kit isolation and modified-library relinking regressions."""
import contextlib
import hashlib
import io
import json
from pathlib import Path
import shutil
import subprocess
import sys
import tarfile
import tempfile
import unittest
from unittest import mock
import zipfile

import package_mpv_sources as source_kit
import replace_mpv_library as relink


def archive(path, members):
    with tarfile.open(path, 'w:gz') as output:
        for name, data in members:
            member = tarfile.TarInfo('pinned-root/' + name)
            member.size = len(data)
            output.addfile(member, io.BytesIO(data))


def elf(abi):
    cls, machine = {'arm64-v8a': (2, 183), 'armeabi-v7a': (1, 40), 'x86_64': (2, 62)}[abi]
    data = bytearray(64)
    data[:6] = b'\x7fELF' + bytes([cls, 1])
    data[16:18] = (3).to_bytes(2, 'little')
    data[18:20] = machine.to_bytes(2, 'little')
    return bytes(data)


class SourceKitTests(unittest.TestCase):
    def test_allowlist_notices_hashes_and_clean_kit_import(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary) / 'checkout'
            cache = Path(temporary) / 'cache'
            cache.mkdir()
            for name in source_kit.SOURCE_FILES + source_kit.PATCH_FILES:
                destination = root / name
                destination.parent.mkdir(parents=True, exist_ok=True)
                shutil.copyfile(source_kit.ROOT / name, destination)
            # An unrelated file/patch must never enter the corresponding-source kit.
            (root / 'account.go').write_text('private application business source')
            (root / 'native/mpv/patches/unapproved.patch').write_text('unapproved')
            pins = {}
            for name in ('builder', 'mpv', 'ffmpeg', 'freetype'):
                members = [('LICENSE', (name + ' license').encode())]
                extras = {'mpv': ('Copyright',), 'ffmpeg': ('COPYING.GPLv3',),
                          'freetype': ('docs/FTL.TXT',)}.get(name, ())
                members += [(extra, (name + '/' + extra + ' text').encode()) for extra in extras]
                source = cache / (name + '.tar.gz')
                archive(source, members)
                pins[name] = {'repo': 'example/' + name, 'commit': 'pinned', 'license': 'LICENSE',
                              'sha256': hashlib.sha256(source.read_bytes()).hexdigest()}
            (root / 'native/mpv/mpv_sources.json').write_text(json.dumps(pins))
            header = b'/* pinned client header */'
            (cache / 'client.h').write_bytes(header)
            binary_pins = json.loads(json.dumps(source_kit.PINS))
            binary_pins['clientHeader']['sha256'] = hashlib.sha256(header).hexdigest()
            notice = Path(temporary) / 'runtime-notices.txt'
            first, second = Path(temporary) / 'first.zip', Path(temporary) / 'second.zip'
            with mock.patch.object(source_kit, 'ROOT', root), mock.patch.object(source_kit, 'PINS', binary_pins), \
                    mock.patch('urllib.request.urlopen', side_effect=AssertionError('No network expected')), \
                    contextlib.redirect_stdout(io.StringIO()):
                source_kit.package(cache, first, notice)
                source_kit.package(cache, second, notice)
            self.assertEqual(first.read_bytes(), second.read_bytes())
            with zipfile.ZipFile(first) as kit:
                self.assertEqual(set(kit.namelist()), source_kit.expected_entries(pins))
                self.assertEqual(kit.read('NOTICE.txt'), notice.read_bytes())
                for name in ('mpv/Copyright text', 'ffmpeg/COPYING.GPLv3 text', 'freetype/docs/FTL.TXT text'):
                    self.assertIn(name, notice.read_text())
                sums = dict(line.split('  ', 1)[::-1] for line in kit.read('KIT-SHA256SUMS.txt').decode().splitlines())
                self.assertEqual(set(sums), set(kit.namelist()) - {'KIT-SHA256SUMS.txt'})
                for name, digest in sums.items():
                    self.assertEqual(hashlib.sha256(kit.read(name)).hexdigest(), digest)
                clean = Path(temporary) / 'clean-kit'
                kit.extractall(clean)
            # No original checkout, prepare_mpv.py or installed third-party module is needed.
            for script in ('package_mpv_sources.py', 'prepare_native_mpv.py', 'build_patched_mpv.py',
                           'rebuild_mpv_libraries.py', 'replace_mpv_library.py'):
                subprocess.run([sys.executable, str(clean / 'scripts' / script), '--help'], cwd=clean,
                               stdout=subprocess.DEVNULL, check=True)

    def test_license_member_must_be_unique_and_present(self):
        with tempfile.TemporaryDirectory() as temporary:
            source = Path(temporary) / 'source.tar.gz'
            archive(source, [('LICENSE', b'first'), ('LICENSE', b'second')])
            with self.assertRaisesRegex(ValueError, 'duplicate'):
                source_kit.member_bytes(source, 'LICENSE')
            with self.assertRaisesRegex(ValueError, 'Missing'):
                source_kit.member_bytes(source, 'COPYING')

    def test_staged_provenance_rejects_library_changed_after_preparation(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            stage = root / 'native/mpv/staged'
            bridge = root / 'native/mpv/jni/bridge.cpp'
            bridge.parent.mkdir(parents=True)
            bridge.write_bytes(b'bridge')
            manifest = {'schema': 1, 'jniToolchain': source_kit.PINS['jni'],
                        'input': {'kind': 'verified-baseline', 'apkSha256': source_kit.PINS['baseline']['apkSha256']},
                        'bridgeSourceSha256': hashlib.sha256(b'bridge').hexdigest(), 'libraries': {}}
            binary_pins = json.loads(json.dumps(source_kit.PINS))
            for abi in source_kit.PINS['baseline']['libraries']:
                directory = stage / 'jniLibs' / abi
                directory.mkdir(parents=True)
                manifest['libraries'][abi] = {}
                for name in ('libmpv.so', 'libhongguompv.so'):
                    (directory / name).write_bytes(elf(abi))
                    manifest['libraries'][abi][name] = hashlib.sha256(elf(abi)).hexdigest()
                binary_pins['baseline']['libraries'][abi] = hashlib.sha256(elf(abi)).hexdigest()
            (stage / 'manifest.json').write_text(json.dumps(manifest))
            with mock.patch.object(source_kit, 'ROOT', root), mock.patch.object(source_kit, 'PINS', binary_pins):
                self.assertEqual(source_kit.staged_provenance(), manifest)
                (stage / 'jniLibs/arm64-v8a/libmpv.so').write_bytes(b'changed')
                with self.assertRaisesRegex(ValueError, 'differs from provenance'):
                    source_kit.staged_provenance()


class RelinkTests(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)
        self.libraries = self.root / 'libraries'
        self.apk = self.root / 'original.apk'
        self.output = self.root / 'modified.apk'
        self.entries = {'classes.dex': b'dex', 'AndroidManifest.xml': b'manifest',
                        'assets/licenses/mpv-notices.txt': b'notices',
                        'assets/rules/profile.json': b'{}',
                        'META-INF/native.kotlin_module': b'kotlin module',
                        'META-INF/androidx.core_core.version': b'version',
                        'META-INF/services/provider': b'provider',
                        'META-INF/MANIFEST.MF': b'old manifest', 'META-INF/CERT.SF': b'old sf',
                        'META-INF/CERT.RSA': b'old rsa', 'META-INF/SIG-OLD': b'old signature'}
        for abi in relink.ABIS:
            directory = self.libraries / abi
            directory.mkdir(parents=True)
            (directory / 'libmpv.so').write_bytes(elf(abi))
            self.entries[f'lib/{abi}/libmpv.so'] = b'old MPV'
            self.entries[f'lib/{abi}/libhongguompv.so'] = b'original JNI'
        self.write_apk()

    def write_apk(self):
        with zipfile.ZipFile(self.apk, 'w') as apk:
            for name, value in self.entries.items():
                apk.writestr(name, value)

    def test_replaces_only_mpv_and_signature_entries(self):
        relink.replace(self.apk, self.libraries, self.output)
        with zipfile.ZipFile(self.output) as changed:
            self.assertEqual(set(changed.namelist()), {n for n in self.entries if not relink.is_signature(n)})
            for name in changed.namelist():
                expected = elf(name.split('/')[1]) if name.endswith('/libmpv.so') else self.entries[name]
                self.assertEqual(changed.read(name), expected)

    def test_wrong_architecture_and_incomplete_apk_do_not_create_output(self):
        (self.libraries / 'arm64-v8a/libmpv.so').write_bytes(elf('x86_64'))
        with self.assertRaisesRegex(ValueError, 'architecture'):
            relink.replace(self.apk, self.libraries, self.output)
        self.assertFalse(self.output.exists())
        (self.libraries / 'arm64-v8a/libmpv.so').write_bytes(elf('arm64-v8a'))
        del self.entries['lib/x86_64/libhongguompv.so']
        self.write_apk()
        with self.assertRaisesRegex(ValueError, 'complete native MPV'):
            relink.replace(self.apk, self.libraries, self.output)
        self.assertFalse(self.output.exists())

    def test_existing_output_is_preserved(self):
        self.output.write_bytes(b'existing')
        with self.assertRaisesRegex(ValueError, 'new output'):
            relink.replace(self.apk, self.libraries, self.output)
        self.assertEqual(self.output.read_bytes(), b'existing')

    def test_sign_and_alignment_verified_before_output_is_published(self):
        calls = []

        def run(command, check):
            calls.append(command)
            self.assertFalse(self.output.exists())
            if command[1] == '-P':
                shutil.copyfile(command[-2], command[-1])
            elif command[1] == 'sign':
                shutil.copyfile(command[-1], command[command.index('--out') + 1])

        with mock.patch.object(relink.subprocess, 'run', side_effect=run):
            relink.sign_replacement(self.apk, self.libraries, self.output, self.root, self.root / 'own.keystore', 'own')
        self.assertTrue(self.output.is_file())
        self.assertEqual(calls[0][1:5], ['-P', '16', '-f', '4'])
        self.assertEqual(calls[-1][1:5], ['-c', '-P', '16', '4'])
        self.assertEqual(calls[-2][1], 'verify')

    def test_failed_verification_does_not_publish_output(self):
        def run(command, check):
            if command[1] == '-P':
                shutil.copyfile(command[-2], command[-1])
            elif command[1] == 'sign':
                shutil.copyfile(command[-1], command[command.index('--out') + 1])
            else:
                raise subprocess.CalledProcessError(1, command)

        with mock.patch.object(relink.subprocess, 'run', side_effect=run), self.assertRaises(subprocess.CalledProcessError):
            relink.sign_replacement(self.apk, self.libraries, self.output, self.root, self.root / 'own.keystore', 'own')
        self.assertFalse(self.output.exists())


if __name__ == '__main__':
    unittest.main()
