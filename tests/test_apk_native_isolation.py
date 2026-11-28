import importlib.util
from pathlib import Path
import unittest

spec = importlib.util.spec_from_file_location('verify_apks', Path(__file__).parents[1] / 'scripts/verify_apks.py')
verify_apks = importlib.util.module_from_spec(spec)
spec.loader.exec_module(verify_apks)


class ReleaseSigningTests(unittest.TestCase):
    def test_release_requires_all_three_verified_signature_schemes(self):
        signature = '\n'.join(f'Verified using {scheme} scheme (test): true' for scheme in ('v1', 'v2', 'v3'))
        self.assertEqual(verify_apks.verify_signature_schemes(signature), {'v1': True, 'v2': True, 'v3': True})
        for scheme in ('v1', 'v2', 'v3'):
            with self.subTest(scheme=scheme), self.assertRaises(AssertionError):
                verify_apks.verify_signature_schemes(signature.replace(f'{scheme} scheme (test): true', f'{scheme} scheme (test): false'))
            with self.subTest(missing=scheme), self.assertRaises(AssertionError):
                verify_apks.verify_signature_schemes('\n'.join(line for line in signature.splitlines() if f'{scheme} scheme' not in line))

    def test_v3_1_output_does_not_substitute_for_v3(self):
        signature = '\n'.join(f'Verified using {scheme} scheme (test): true' for scheme in ('v1', 'v2', 'v3.1'))
        with self.assertRaises(AssertionError):
            verify_apks.verify_signature_schemes(signature)

    def test_release_certificate_must_match_the_pinned_key(self):
        expected = 'a' * 64
        signature = 'Signer #1 certificate SHA-256 digest: ' + expected
        self.assertEqual(verify_apks.verify_signer(signature, expected), [expected])
        for actual in ['', 'Signer #1 certificate SHA-256 digest: ' + 'b' * 64,
                       signature + '\nSigner #2 certificate SHA-256 digest: ' + 'b' * 64]:
            with self.assertRaises(AssertionError):
                verify_apks.verify_signer(actual, expected)
        with self.assertRaises(AssertionError):
            verify_apks.verify_signer(signature, 'invalid fingerprint')


class NativeLibraryIsolationTest(unittest.TestCase):
    def names(self, variant):
        names = [f'lib/{abi}/libhongguotv.so' for abi in ('arm64-v8a', 'armeabi-v7a', 'x86_64')]
        if variant == 'mpv':
            names += [f'lib/{abi}/{lib}' for abi in ('arm64-v8a', 'armeabi-v7a', 'x86_64')
                      for lib in ('libmpv.so', 'libhongguompv.so')]
            names += ['assets/mpv-notices.txt']
        return names

    def test_mpv_keeps_its_own_libraries(self):
        for variant in ('mpv',):
            with self.subTest(variant=variant):
                verify_apks.verify_native_libraries(self.names(variant), variant)

    def test_nextlib_cannot_return_in_any_abi_or_under_a_versioned_name(self):
        for library in ('libavcodec.so', 'libavcodec63.so', 'libmedia3ext.so', 'libffmpeg.so'):
            with self.subTest(library=library), self.assertRaises(AssertionError):
                verify_apks.verify_native_libraries(self.names('mpv') + ['lib/armeabi-v7a/' + library], 'mpv')

    def test_mpv_libraries_cannot_leak_into_standard_and_all_abis_remain_required(self):
        with self.assertRaises(AssertionError):
            verify_apks.verify_native_libraries(self.names('mpv'), 'standard')
        with self.assertRaises(AssertionError):
            verify_apks.verify_native_libraries(self.names('mpv')[1:], 'mpv')
        with self.assertRaises(AssertionError):
            verify_apks.verify_native_libraries(self.names('mpv') + ['assets/media3-ffmpeg-notices.txt'], 'mpv')
