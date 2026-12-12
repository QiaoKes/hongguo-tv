"""Native build/release boundary regressions; no Gradle, network or publication."""
import copy
import hashlib
import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch
import zipfile

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / 'scripts'))
import build_native_android as build
import publish_public_release as publish
import release_metadata
import verify_apks as verify


class NativeDeliveryTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)

    def test_kotlin_dsl_is_the_only_metadata_source(self):
        path = self.root / 'app/build.gradle.kts'
        path.parent.mkdir()
        path.write_text('versionName = "0.2.205"\nversionCode = 155\nminSdk = 34\n')
        self.assertEqual(('0.2.205',155,34), release_metadata.metadata(self.root))
        path.write_text(path.read_text() + 'versionName = "0.3.0"')
        with self.assertRaises(ValueError): release_metadata.metadata(self.root)

    def test_apk_requires_tv_without_requiring_touch(self):
        valid = "uses-feature: name='android.software.leanback'\n  uses-feature-not-required: name='android.hardware.touchscreen'\n"
        verify.verify_tv_features(valid)
        for invalid in [valid.replace("uses-feature: name='android.software.leanback'", "uses-feature-not-required: name='android.software.leanback'"),
                        valid.replace("uses-feature-not-required: name='android.hardware.touchscreen'", "uses-feature: name='android.hardware.touchscreen'"), ""]:
            with self.subTest(badging=invalid), self.assertRaises(ValueError):
                verify.verify_tv_features(invalid)

    def test_metadata_rejects_downgrade_or_old_android(self):
        path = self.root / 'app/build.gradle.kts'; path.parent.mkdir()
        for code, sdk in [(154,34),(155,33)]:
            path.write_text(f'versionName = "0.2.205"\nversionCode = {code}\nminSdk = {sdk}')
            with self.assertRaises(ValueError): release_metadata.metadata(self.root)

    def test_git_identity_uses_actual_head_and_reports_clean_or_dirty(self):
        (self.root / '.git').mkdir()
        head = 'a' * 40
        for status, dirty in [('', False), (' M app/build.gradle.kts\n?? new.kt\n', True)]:
            with patch.object(build.subprocess, 'check_output', side_effect=[head + '\n', status]):
                self.assertEqual({'source_revision':head, 'source_kind':'git', 'source_tree_dirty':dirty},
                                 build.source_identity(self.root, {'SOURCE_REVISION':head}))

    def test_git_identity_rejects_revision_override_and_never_falls_back(self):
        (self.root / '.git').write_text('gitdir: /outside/worktree\n')
        (self.root / 'COMMIT.txt').write_text('b' * 40 + '\n')
        with patch.object(build.subprocess, 'check_output', return_value='a' * 40 + '\n'):
            with self.assertRaisesRegex(ValueError, 'actual Git HEAD'):
                build.source_identity(self.root, {'SOURCE_REVISION':'b' * 40})
        with patch.object(build.subprocess, 'check_output', side_effect=build.subprocess.CalledProcessError(128, 'git')):
            with self.assertRaises(build.subprocess.CalledProcessError):
                build.source_identity(self.root, {})

    def test_archive_identity_accepts_matching_commit_or_environment_without_claiming_clean(self):
        head = 'a' * 40
        with patch.object(build.subprocess, 'check_output', side_effect=AssertionError('Archive must not consult parent Git')):
            expected = {'source_revision':head, 'source_kind':'archive', 'source_tree_dirty':None}
            self.assertEqual(expected, build.source_identity(self.root, {'SOURCE_REVISION':head}))
            (self.root / 'COMMIT.txt').write_text(head + '\n')
            self.assertEqual(expected, build.source_identity(self.root, {}))
            self.assertEqual(expected, build.source_identity(self.root, {'SOURCE_REVISION':head}))
            self.assertIsNone(json.loads(json.dumps(expected))['source_tree_dirty'])

    def test_archive_identity_rejects_missing_malformed_or_conflicting_revisions(self):
        with self.assertRaisesRegex(ValueError, 'requires COMMIT.txt or SOURCE_REVISION'):
            build.source_identity(self.root, {})
        invalid = ['', 'a' * 39, 'a' * 41, 'A' * 40, 'g' * 40, 'a' * 20 + '\n' + 'b' * 20, 'main']
        for value in invalid:
            with self.subTest(value=value), self.assertRaises(ValueError):
                build.source_identity(self.root, {'SOURCE_REVISION':value})
            (self.root / 'COMMIT.txt').write_text(value)
            with self.subTest(commit=value), self.assertRaises(ValueError):
                build.source_identity(self.root, {'SOURCE_REVISION':'a' * 40})
        (self.root / 'COMMIT.txt').write_text('b' * 40 + '\n')
        with self.assertRaisesRegex(ValueError, 'archive COMMIT.txt'):
            build.source_identity(self.root, {'SOURCE_REVISION':'a' * 40})

    def test_source_archive_does_not_borrow_an_ancestor_git_checkout(self):
        (self.root / '.git').mkdir()
        extracted = self.root / 'extracted'; extracted.mkdir()
        with patch.object(build.subprocess, 'check_output', side_effect=AssertionError('Unrelated checkout must not be inspected')):
            with self.assertRaisesRegex(ValueError, 'metadata is absent'):
                build.source_identity(extracted, {})
            (extracted / 'COMMIT.txt').write_text('a' * 40 + '\n')
            self.assertEqual('archive', build.source_identity(extracted, {})['source_kind'])

    def names(self):
        return {f'lib/{abi}/{name}' for abi in verify.ABIS for name in ['libmpv.so','libhongguompv.so','libandroidx.graphics.path.so']} | {'assets/licenses/mpv-notices.txt','assets/rules/profile.json'}

    def test_native_profile_is_required_and_scripts_are_rejected(self):
        with self.assertRaisesRegex(ValueError, 'Missing embedded'):
            verify.verify_native_libraries(self.names() - {'assets/rules/profile.json'})
        for script in ('resolver.js', 'vendor/buffer.js', 'repair.mjs'):
            with self.assertRaisesRegex(ValueError, 'Executable playback'):
                verify.verify_native_libraries(self.names() | {'assets/rules/' + script})

    def test_native_libraries_allow_compose_but_reject_go_and_old_browser(self):
        names = self.names(); verify.verify_native_libraries(names)
        for forbidden in ['lib/arm64-v8a/libhongguotv.so','lib/x86_64/libmedia3ext.so','assets/app.js','assets/index.html']:
            with self.assertRaises(ValueError): verify.verify_native_libraries(names | {forbidden})
        with self.assertRaises(ValueError): verify.verify_native_libraries(names - {'lib/arm64-v8a/libmpv.so'})

    def test_signature_requires_exact_pinned_cert_and_all_schemes(self):
        digest = 'a' * 64
        text = 'Signer #1 certificate SHA-256 digest: ' + digest + '\n'
        self.assertEqual([digest], verify.verify_signer(text, digest))
        with self.assertRaises(ValueError): verify.verify_signer(text, 'b'*64)
        with self.assertRaises(ValueError): verify.verify_signer(text + text, digest)
        text = '\n'.join(f'Verified using v{v} scheme (APK Signature Scheme v{v}): true' for v in [1,2,3])
        verify.verify_signature_schemes(text)
        with self.assertRaises(ValueError): verify.verify_signature_schemes(text.replace('v3): true','v3): false'))

    def elf(self, abi, markers=b''):
        kind, machine = {'arm64-v8a':(2,183),'armeabi-v7a':(1,40),'x86_64':(2,62)}[abi]
        data = bytearray(64); data[:6] = b'\x7fELF' + bytes([kind,1]); data[18:20] = machine.to_bytes(2,'little')
        return bytes(data) + markers

    def native_fixture(self):
        from prepare_native_mpv import PINS
        pins = copy.deepcopy(PINS)
        data = {}
        manifest = {'schema':1,'jniToolchain':pins['jni'],'libraries':{},'bridgeSourceSha256':hashlib.sha256((ROOT/'native/mpv/jni/bridge.cpp').read_bytes()).hexdigest(),
                    'input':{'kind':'verified-baseline','apkSha256':pins['baseline']['apkSha256']}}
        for abi in verify.ABIS:
            markers = ' '.join(pins['baseline']['arm64RequiredMarkers']).encode() if abi == 'arm64-v8a' else b''
            native = self.elf(abi, markers)
            bridge = self.elf(abi, b'Java_rocks_aston_hongguotv_MPVLib_nativeCreate')
            data[f'lib/{abi}/libmpv.so'] = native
            data[f'lib/{abi}/libhongguompv.so'] = bridge
            pins['baseline']['libraries'][abi] = hashlib.sha256(native).hexdigest()
            manifest['libraries'][abi] = {'libmpv.so':hashlib.sha256(native).hexdigest(),'libhongguompv.so':hashlib.sha256(bridge).hexdigest()}
        return pins, manifest, data

    def test_prepared_provenance_compares_actual_apk_library_bytes(self):
        import prepare_native_mpv
        pins, manifest, data = self.native_fixture()
        archive = type('Archive', (), {'read':lambda self,name:data[name]})()
        with patch.object(prepare_native_mpv,'PINS',pins):
            verify.verify_prepared_inputs(archive, manifest)
            data['lib/x86_64/libmpv.so'] += b'tampered'
            with self.assertRaisesRegex(ValueError,'differs from prepared'): verify.verify_prepared_inputs(archive, manifest)

    def test_native_provenance_rejects_unsupported_origin_or_stock_arm64(self):
        import prepare_native_mpv
        pins, manifest, data = self.native_fixture()
        archive = type('Archive', (), {'read':lambda self,name:data[name]})()
        with patch.object(prepare_native_mpv,'PINS',pins):
            manifest['input']['kind']='unverified'
            with self.assertRaises(ValueError): verify.verify_prepared_inputs(archive,manifest)
            manifest['input']['kind']='verified-baseline'
            data['lib/arm64-v8a/libmpv.so'] = self.elf('arm64-v8a')
            manifest['libraries']['arm64-v8a']['libmpv.so'] = hashlib.sha256(data['lib/arm64-v8a/libmpv.so']).hexdigest()
            with self.assertRaisesRegex(ValueError,'safety marker'): verify.verify_prepared_inputs(archive,manifest)

    def test_only_explicit_verified_build_input_is_accepted(self):
        import contextlib, io
        with contextlib.redirect_stderr(io.StringIO()):
            with self.assertRaises(SystemExit): build.arguments(['--output',str(self.root)])
            with self.assertRaises(SystemExit): build.arguments(['--output',str(self.root),'--source-build','--baseline-apk','baseline.apk'])
        args = build.arguments(['--output',str(self.root),'--baseline-apk','baseline.apk'])
        self.assertEqual(Path('baseline.apk'),args.baseline_apk)
        self.assertFalse(args.source_build)

    def test_source_boundary_allows_upgrade_reader_but_no_browser_ui(self):
        allowed = self.root / 'core/src/main/kotlin/rocks/aston/hongguotv/core/data/migration/ChromiumPreferenceImporter.kt'
        allowed.parent.mkdir(parents=True); allowed.write_text('import android.webkit.*\n')
        build.validate_source_boundary(self.root)
        forbidden = self.root / 'feature/src/main/kotlin/Browser.kt'
        forbidden.parent.mkdir(parents=True); forbidden.write_text('import android.webkit.WebView')
        with self.assertRaises(ValueError): build.validate_source_boundary(self.root)

    def test_full_source_builder_refuses_unsupported_host(self):
        with patch.object(build.platform,'system',return_value='Darwin'):
            with self.assertRaisesRegex(RuntimeError,'requires Linux'): build.prepare_source_build(self.root)

    def test_full_source_builder_receives_explicit_sdk(self):
        import build_patched_mpv
        selected_sdk = self.root / 'explicit-sdk'
        with patch.object(build.platform,'system',return_value='Linux'), \
             patch.object(build_patched_mpv,'build') as source_build, \
             patch.object(build,'fetch_unmodified_abis'), \
             patch.dict(build.os.environ, {'ANDROID_HOME':str(self.root / 'unrelated-sdk')}):
            build.prepare_source_build(self.root / 'cache', selected_sdk)
        self.assertEqual(selected_sdk, source_build.call_args.kwargs['sdk'])

    def test_full_builder_uses_explicit_sdk_without_android_home(self):
        import build_patched_mpv
        selected_sdk = self.root / 'explicit-sdk'
        selected_ndk = selected_sdk / 'ndk' / build_patched_mpv.NDK_VERSION
        selected_ndk.mkdir(parents=True)
        work = self.root / 'work'; work.mkdir()
        source = work / 'builder'
        scripts = source / 'buildscripts'; scripts.mkdir(parents=True)
        # Stop at the first external command: SDK selection and builder link have
        # already happened, while this regression never builds or downloads MPV.
        with patch.dict(build_patched_mpv.os.environ, {}, clear=True), \
             patch.object(build_patched_mpv.os,'uname',return_value=type('Host',(),{'sysname':'Linux'})()), \
             patch.object(build_patched_mpv,'fetch',side_effect=lambda url,digest,path:path), \
             patch.object(build_patched_mpv,'rebuild'), \
             patch.object(build_patched_mpv.subprocess,'run',side_effect=RuntimeError('stopped before native build')) as run:
            with self.assertRaisesRegex(RuntimeError,'stopped before native build'):
                build_patched_mpv.build(self.root / 'cache',self.root / 'output',work,sdk=selected_sdk)
        self.assertEqual(selected_sdk.resolve(),(scripts / 'sdk/android-sdk-linux').resolve())
        self.assertEqual(str(selected_sdk.resolve()),run.call_args.kwargs['env']['ANDROID_HOME'])

    def test_public_source_kit_is_preserved_with_exact_checksum(self):
        apk = self.root / 'hongguo-tv-mpv-0.2.205.apk'; apk.write_bytes(b'apk')
        kit = self.root / 'hongguo-tv-mpv-library-source-0.2.205.zip'; kit.write_bytes(b'source')
        manifest = {'download_url':'https://example/'+apk.name,'library_source':{'name':kit.name}}
        def verified(folder):
            if folder == self.root: return {'update-mpv.json':manifest}, ()
            return {}, ()
        out = self.root / 'public'
        with patch.object(publish,'verify_bundle',side_effect=verified): publish.stage_public_bundle(self.root,out)
        self.assertEqual(kit.read_bytes(),(out/kit.name).read_bytes())
        self.assertEqual(manifest,json.loads((out/'update-mpv.json').read_text()))
        sums = publish.parse_sums((out/'SHA256SUMS.txt').read_text())
        self.assertEqual({apk.name,kit.name},set(sums))
        self.assertEqual(hashlib.sha256(kit.read_bytes()).hexdigest(),sums[kit.name])

    def test_publisher_never_replaces_bytes_for_existing_version_code(self):
        with self.assertRaises(ValueError): publish.may_update({'version_code':155,'sha256':'old'},{'version_code':155,'sha256':'changed'})
        self.assertFalse(publish.may_update({'version_code':156},{'version_code':155}))


if __name__ == '__main__': unittest.main()
