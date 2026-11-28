import importlib.util
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch


ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location('prepare_mpv', ROOT / 'scripts/prepare_mpv.py')
prepare = importlib.util.module_from_spec(spec)
spec.loader.exec_module(prepare)


class AndroidToolchainTests(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)

    def toolchain(self, ndk):
        directory = ndk / 'toolchains/llvm/prebuilt/linux-x86_64/bin'
        directory.mkdir(parents=True)
        for name in [triple + '34-clang++' for triple in prepare.ANDROID_TRIPLES.values()] + ['llvm-strip']:
            path = directory / name
            path.write_text('#!/bin/sh\n')
            path.chmod(0o755)
        return directory

    def test_ndk_home_is_preferred_without_an_sdk_or_pinned_version(self):
        home = self.root / '27.3'
        expected = self.toolchain(home)
        root = self.root / 'other'
        self.toolchain(root)
        with patch.dict(os.environ, {'ANDROID_NDK_HOME': str(home), 'ANDROID_NDK_ROOT': str(root)}, clear=True):
            self.assertEqual(prepare.android_toolchain(), expected)

    def test_invalid_home_uses_valid_ndk_root(self):
        root = self.root / '27.3'
        expected = self.toolchain(root)
        with patch.dict(os.environ, {'ANDROID_NDK_HOME': str(self.root / 'missing'), 'ANDROID_NDK_ROOT': str(root)}, clear=True):
            self.assertEqual(prepare.android_toolchain(), expected)

    def test_missing_environment_uses_the_existing_sdk_version_fallback(self):
        sdk = self.root / 'sdk'
        expected = self.toolchain(sdk / 'ndk' / prepare.NDK_VERSION)
        with patch.dict(os.environ, {'ANDROID_HOME': str(sdk)}, clear=True):
            self.assertEqual(prepare.android_toolchain(), expected)

    def test_incomplete_or_non_executable_toolchain_is_not_selected(self):
        home = self.root / 'incomplete'
        invalid = self.toolchain(home)
        (invalid / 'armv7a-linux-androideabi34-clang++').unlink()
        root = self.root / 'not-executable'
        invalid = self.toolchain(root)
        (invalid / 'llvm-strip').chmod(0o644)
        with patch.dict(os.environ, {'ANDROID_NDK_HOME': str(home), 'ANDROID_NDK_ROOT': str(root)}, clear=True):
            with self.assertRaisesRegex(RuntimeError, 'No valid Linux Android NDK toolchain'):
                prepare.android_toolchain()


if __name__ == '__main__':
    unittest.main()
