import hashlib
import importlib.util
import json
from pathlib import Path
import sys
import subprocess
import tempfile
import shlex
import shutil
import unittest
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT/'scripts'))
import build_patched_mpv as builder
from rebuild_mpv_libraries import apply_source_patch


class PatchedMpvCacheTests(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        self.library = self.root/'arm64-v8a/libmpv.so'
        self.library.parent.mkdir()
        data = bytearray(64)
        data[:6] = b'\x7fELF\x02\x01'
        data[18:20] = (183).to_bytes(2, 'little')
        for symbol in builder.REQUIRED_EXPORTS:
            data.extend(symbol.encode()+b'\0')
        self.library.write_bytes(data)
        self.manifest = {'build_key': builder.build_key(),
                         'sha256': hashlib.sha256(data).hexdigest()}
        self.write_manifest()

    def write_manifest(self):
        (self.root/'manifest.json').write_text(json.dumps(self.manifest))

    def test_exact_patched_build_can_be_reused(self):
        self.assertEqual(builder.verify_cached(self.root), self.library)

    def test_changed_build_inputs_do_not_reuse_old_cache(self):
        with patch.object(builder, 'build_key', return_value='changed'):
            with self.assertRaises(ValueError):
                builder.verify_cached(self.root)

    def test_corrupt_library_is_rejected(self):
        self.library.write_bytes(self.library.read_bytes()+b'corruption')
        with self.assertRaises(ValueError):
            builder.verify_cached(self.root)

    def test_wrong_architecture_or_missing_safety_marker_is_rejected(self):
        original = self.library.read_bytes()
        for data in (original[:18]+(62).to_bytes(2, 'little')+original[20:], original[:64]):
            self.library.write_bytes(data)
            self.manifest['sha256'] = hashlib.sha256(data).hexdigest()
            self.write_manifest()
            with self.assertRaises(ValueError):
                builder.verify_cached(self.root)

    def test_missing_java_vm_registration_is_rejected(self):
        data = self.library.read_bytes().replace(b'mpv_lavc_set_java_vm', b'not_exported')
        self.library.write_bytes(data)
        self.manifest['sha256'] = hashlib.sha256(data).hexdigest()
        self.write_manifest()
        with self.assertRaises(ValueError):
            builder.verify_cached(self.root)

    def test_native_build_is_not_run_locally(self):
        with patch.dict('os.environ', {}, clear=True):
            with self.assertRaisesRegex(RuntimeError, 'only in GitHub Actions'):
                builder.build(self.root, self.root, self.root/'work')


class SourcePatchTests(unittest.TestCase):
    def test_mediacodec_stream_compatibility(self):
        if not shutil.which('pkg-config') or not shutil.which('cc'):
            self.skipTest('C compiler / pkg-config unavailable')
        flags = subprocess.run(['pkg-config', '--cflags', '--libs', 'libavcodec', 'libavutil'],
                               capture_output=True, text=True)
        if flags.returncode:
            self.skipTest('libavcodec / libavutil development libraries unavailable')
        # Compile the actual added upstream header, rather than a test copy.
        patch = (ROOT/'scripts/mpv-patches/0002-mediacodec-primary-decoder-reuse.patch').read_text()
        section = patch.split('+++ b/video/decode/mediacodec_reuse.h\n', 1)[1].split('\n--- ', 1)[0]
        header = '\n'.join(line[1:] for line in section.splitlines() if line.startswith('+'))+'\n'
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            target = root/'video/decode/mediacodec_reuse.h'
            target.parent.mkdir(parents=True)
            target.write_text(header)
            executable = root/'reuse-test'
            subprocess.run(['cc', '-Wall', '-Wextra', '-Werror', '-I'+str(root),
                            str(ROOT/'tests/native/mpv_mediacodec_reuse_test.c'),
                            *shlex.split(flags.stdout), '-o', str(executable)], check=True)
            subprocess.run([str(executable)], check=True)

    def test_upstream_patch_is_applied_inside_app_git_checkout(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            subprocess.run(['git', 'init', '-q', str(root)], check=True)
            source = root/'tmp/build/deps/mpv'
            (source/'player').mkdir(parents=True)
            target = source/'player/client.c'
            target.write_text('int original(void) { return 0; }\n')
            patch = root/'export.patch'
            patch.write_text('diff --git a/player/client.c b/player/client.c\n'
                             '--- a/player/client.c\n+++ b/player/client.c\n'
                             '@@ -1 +1 @@\n'
                             '-int original(void) { return 0; }\n'
                             '+int mpv_lavc_set_java_vm(void *vm) { return 0; }\n')
            apply_source_patch(source, patch)
            self.assertIn('mpv_lavc_set_java_vm', target.read_text())


if __name__ == '__main__':
    unittest.main()
