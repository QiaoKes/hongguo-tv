#!/usr/bin/env python3
"""Read the APK version once so builds, filenames and update manifests agree."""
import argparse
import os
from pathlib import Path
import re
import subprocess

def metadata(root):
    source = (root / 'app/build.gradle.kts').read_text()
    patterns = (r'\bversionName\s*=\s*"([0-9]+\.[0-9]+\.[0-9]+)"',
                r'\bversionCode\s*=\s*(\d+)\b', r'\bminSdk\s*=\s*(\d+)\b')
    matches = [re.findall(pattern, source) for pattern in patterns]
    if any(len(values) != 1 for values in matches):
        raise ValueError('Expected one literal versionName/versionCode/minSdk in app/build.gradle.kts')
    version, code, sdk = matches[0][0], int(matches[1][0]), int(matches[2][0])
    if code <= 154 or sdk < 34:
        raise ValueError('Native version must upgrade baseline 154 and require Android 14+')
    return version, code, sdk

if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--github-env', type=Path)
    args = parser.parse_args()
    root = Path(__file__).resolve().parents[1]
    version, code, sdk = metadata(root)
    sha = os.environ.get('GITHUB_SHA') or subprocess.check_output(['git', 'rev-parse', 'HEAD'], cwd=root, text=True).strip()
    if not re.fullmatch(r'[a-f0-9]{40}', sha):
        raise ValueError('Invalid source revision')
    if args.github_env:
        with args.github_env.open('a') as output:
            output.write(f'APP_VERSION={version}\nAPP_VERSION_CODE={code}\nAPP_MIN_SDK={sdk}\nSOURCE_REVISION={sha}\n')
            output.write(f'MPV_VERSION_CODE={code}\nMPV_MIN_SDK={sdk}\n')
    print(f'Build version {version}, code {code}, minimum SDK {sdk}')
