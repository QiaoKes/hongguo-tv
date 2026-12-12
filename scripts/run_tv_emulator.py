#!/usr/bin/env python3
"""Launch an Apple Silicon TV test AVD with HVF and hardware guest ANGLE.

This is a development environment workaround for the API 34 guest EGL driver.
It neither changes production playback options nor wipes or edits an AVD.
"""
import argparse
import json
import os
from pathlib import Path
import platform
import re
import shlex
import subprocess


SOFTWARE_RENDERERS = ('swiftshader', 'lavapipe', 'llvmpipe', 'softpipe')


def avd_config(avd_home, name):
    if not re.fullmatch(r'[A-Za-z0-9_.-]+', name) or name in ('.', '..'):
        raise ValueError('AVD name must be a simple name, not a path')
    pointer = avd_home / (name + '.ini')
    values = read_properties(pointer)
    content = Path(values.get('path', str(avd_home / (name + '.avd'))))
    config = read_properties(content / 'config.ini')
    tags = (config.get('tag.id', '') + ',' + config.get('tag.ids', '')).split(',')
    if not any(tag in ('android-tv', 'google-tv', 'google-tv-ps16k') for tag in tags):
        raise ValueError('Use an Android TV or Google TV AVD')
    target = re.fullmatch(r'android-(\d+)', config.get('target', ''))
    if not target or int(target.group(1)) < 34:
        raise ValueError('The TV AVD must run Android 14 / API 34 or newer')
    if config.get('abi.type') != 'arm64-v8a':
        raise ValueError('Apple Silicon HVF requires an arm64-v8a AVD')
    return content


def read_properties(path):
    if not path.is_file():
        raise ValueError('Missing AVD configuration: ' + str(path))
    return dict(line.strip().split('=', 1) for line in path.read_text().splitlines()
                if '=' in line and not line.lstrip().startswith(('#', ';')))


def launch_command(emulator, avd, icd, port=None):
    command = [str(emulator), '-avd', avd, '-gpu', 'host', '-accel', 'on',
               '-feature', 'Vulkan', '-feature', 'GuestAngle',
               '-no-snapshot-load', '-no-snapshot-save']
    if port is not None:
        if port < 5554 or port > 5682 or port % 2:
            raise ValueError('Emulator console port must be even and in 5554..5682')
        command.extend(['-port', str(port)])
    if icd not in ('moltenvk', 'kosmickrisp'):
        raise ValueError('Only hardware Metal Vulkan drivers are allowed')
    environment = os.environ.copy()
    # SELECT_ICD is the explicit renderer override on recent emulator runtimes;
    # ICD alone can be replaced by emuglConfig_setupEnv for -gpu host.
    environment['ANDROID_EMU_VK_SELECT_ICD'] = icd
    environment['ANDROID_EMU_VK_ICD'] = icd
    return command, environment


def check_acceleration(emulator):
    if platform.system() != 'Darwin' or platform.machine() not in ('arm64', 'aarch64'):
        raise ValueError('This graphics workaround is for Apple Silicon macOS test hosts')
    result = subprocess.run([str(emulator), '-accel-check'], capture_output=True,
                            text=True, check=True, timeout=30)
    output = result.stdout + result.stderr
    if not re.search(r'^0\s*$', output, re.MULTILINE) or not any(
            name in output.lower() for name in ('hypervisor.framework', 'hvf')):
        raise ValueError('HVF is unavailable; this launcher never selects software CPU emulation')
    return output.strip()


def parse_graphics(egl_driver, api, surface_flinger):
    renderer = next((line.strip() for line in surface_flinger.splitlines()
                     if line.strip().startswith('GLES:')), '')
    lower = renderer.lower()
    if egl_driver.strip() != 'angle':
        raise ValueError('Guest ANGLE is not active')
    if not api.strip().isdigit() or int(api.strip()) < 34:
        raise ValueError('Guest Android API is below 34')
    if any(name in lower for name in SOFTWARE_RENDERERS):
        raise ValueError('Software GPU renderer detected: ' + renderer)
    if not all(name in lower for name in ('angle', 'vulkan', 'apple')):
        raise ValueError('Expected ANGLE over hardware Apple Vulkan: ' + renderer)
    return {'api': int(api.strip()), 'eglDriver': egl_driver.strip(), 'renderer': renderer}


def verify_graphics(adb, serial, avd):
    def query(*args):
        return subprocess.check_output([str(adb), '-s', serial, *args], text=True, timeout=30)
    current = query('emu', 'avd', 'name').splitlines()
    if not current or current[0].strip() != avd:
        raise ValueError('Connected emulator is a different AVD')
    report = parse_graphics(query('shell', 'getprop', 'ro.hardware.egl'),
                            query('shell', 'getprop', 'ro.build.version.sdk'),
                            query('shell', 'dumpsys', 'SurfaceFlinger'))
    report.update({'avd': avd, 'serial': serial})
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sdk = Path(os.environ.get('ANDROID_HOME', os.environ.get('ANDROID_SDK_ROOT',
                    str(Path.home() / 'Library/Android/sdk'))))
    parser.add_argument('--avd', required=True)
    parser.add_argument('--emulator', type=Path,
                        help='Explicit runtime executable, including external verified SDK releases')
    parser.add_argument('--avd-home', type=Path, default=Path(os.environ.get(
                        'ANDROID_AVD_HOME', str(Path.home() / '.android/avd'))))
    parser.add_argument('--icd', choices=('moltenvk', 'kosmickrisp'))
    parser.add_argument('--port', type=int)
    parser.add_argument('--dry-run', action='store_true', help='Print the command without launching')
    parser.add_argument('--verify-graphics', metavar='SERIAL',
                        help='Read an already booted AVD and reject software graphics; never launches it')
    parser.add_argument('--adb', type=Path, default=sdk / 'platform-tools/adb')
    arguments = parser.parse_args()
    try:
        avd_config(arguments.avd_home, arguments.avd)
        if arguments.verify_graphics:
            print(json.dumps(verify_graphics(arguments.adb, arguments.verify_graphics,
                                            arguments.avd), ensure_ascii=False, indent=2))
            return
        if arguments.emulator is None or arguments.icd is None:
            raise ValueError('Launch requires explicit --emulator and --icd; see the verified environment documentation')
        if not arguments.emulator.is_file():
            raise ValueError('Emulator executable is missing: ' + str(arguments.emulator))
        command, environment = launch_command(arguments.emulator, arguments.avd,
                                              arguments.icd, arguments.port)
        print('ANDROID_EMU_VK_SELECT_ICD=' + arguments.icd + ' ANDROID_EMU_VK_ICD=' +
              arguments.icd + ' ' + shlex.join(command), flush=True)
        if not arguments.dry_run:
            print(check_acceleration(arguments.emulator), flush=True)
            os.execvpe(command[0], command, environment)
    except (ValueError, subprocess.SubprocessError, OSError) as error:
        parser.exit(1, str(error) + '\n')


if __name__ == '__main__':
    main()
