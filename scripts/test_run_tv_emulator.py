#!/usr/bin/env python3
"""Regression gates for the hardware-only TV emulator launcher."""
import tempfile
from pathlib import Path
import unittest

import run_tv_emulator as launcher


class TvEmulatorLauncherTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.home = Path(self.temporary.name)
        self.name = 'TV_Test'
        self.content = self.home / (self.name + '.avd')
        self.content.mkdir()
        (self.home / (self.name + '.ini')).write_text('path=' + str(self.content) + '\n')

    def config(self, api=34, tag='android-tv', abi='arm64-v8a'):
        (self.content / 'config.ini').write_text(
            f'target=android-{api}\ntag.id={tag}\nabi.type={abi}\n')

    def test_tv_api34_and_api36_are_accepted(self):
        for api in (34, 36):
            self.config(api=api)
            self.assertEqual(self.content, launcher.avd_config(self.home, self.name))

    def test_phone_and_old_android_are_rejected(self):
        for kwargs in ({'tag': 'google_apis'}, {'api': 33}):
            self.config(**kwargs)
            with self.assertRaises(ValueError):
                launcher.avd_config(self.home, self.name)

    def test_x86_and_path_names_are_rejected(self):
        self.config(abi='x86_64')
        with self.assertRaises(ValueError):
            launcher.avd_config(self.home, self.name)
        with self.assertRaises(ValueError):
            launcher.avd_config(self.home, '../another')

    def test_launch_retains_hvf_host_gpu_and_data(self):
        command, environment = launcher.launch_command(Path('/runtime/emulator'), self.name,
                                                       'kosmickrisp', 5556)
        self.assertEqual('host', command[command.index('-gpu') + 1])
        self.assertEqual('on', command[command.index('-accel') + 1])
        self.assertIn('GuestAngle', command)
        self.assertIn('Vulkan', command)
        self.assertIn('-no-snapshot-load', command)
        self.assertIn('-no-snapshot-save', command)
        self.assertNotIn('-wipe-data', command)
        self.assertEqual('kosmickrisp', environment['ANDROID_EMU_VK_SELECT_ICD'])

    def test_software_driver_and_invalid_port_are_rejected(self):
        for icd, port in (('swiftshader', None), ('moltenvk', 5555)):
            with self.assertRaises(ValueError):
                launcher.launch_command(Path('/runtime/emulator'), self.name, icd, port)

    def test_hardware_angle_report(self):
        report = launcher.parse_graphics('angle\n', '34\n',
                'other data\nGLES: Google Inc. (Apple), ANGLE (Apple, Vulkan 1.3.0 (Apple M5)), OpenGL ES 3.1')
        self.assertEqual(34, report['api'])

    def test_software_angle_cannot_pass(self):
        for name in launcher.SOFTWARE_RENDERERS:
            with self.assertRaises(ValueError):
                launcher.parse_graphics('angle', '36',
                        'GLES: ANGLE (Apple, Vulkan ' + name + ')')

    def test_guest_driver_and_renderer_must_both_match(self):
        for egl, renderer in (('emulation', 'ANGLE Apple Vulkan'),
                              ('angle', 'Android Emulator OpenGL ES Translator (Apple M5)')):
            with self.assertRaises(ValueError):
                launcher.parse_graphics(egl, '34', 'GLES: ' + renderer)


if __name__ == '__main__':
    unittest.main()
