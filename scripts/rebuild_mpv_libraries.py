#!/usr/bin/env python3
"""Unpack supplied sources and apply default-flavor patches without network clones."""
import argparse
import os
from pathlib import Path
import shutil
import subprocess
import tarfile

def apply_source_patch(source, patch):
    # Sources are unpacked below the app's checkout, without their own .git.
    # Otherwise git discovers the app repository and silently skips upstream
    # diff --git paths which are outside that repository-relative subdirectory.
    env = dict(os.environ, GIT_CEILING_DIRECTORIES=str(source.resolve().parent))
    for name in ('GIT_DIR', 'GIT_WORK_TREE', 'GIT_INDEX_FILE', 'GIT_COMMON_DIR'):
        env.pop(name, None)
    command = ['git', 'apply', str(patch.resolve())]
    subprocess.run(command+['--check'], cwd=source, env=env, check=True)
    subprocess.run(command, cwd=source, env=env, check=True)
    subprocess.run(command+['--reverse', '--check'], cwd=source, env=env, check=True)

def extract(archive, destination):
    destination.mkdir(parents=True, exist_ok=False)
    with tarfile.open(archive) as source:
        # Python 3.12+ data filter rejects traversal and escaping links.
        source.extractall(destination, filter='data')
    children = list(destination.iterdir())
    if len(children) != 1 or not children[0].is_dir(): raise ValueError('Unexpected source archive root')
    root = children[0]
    for item in root.iterdir(): shutil.move(str(item), destination / item.name)
    root.rmdir()

def rebuild(kit, out):
    extract(kit/'sources/builder.tar.gz', out)
    scripts = out/'buildscripts'; deps = scripts/'deps'; deps.mkdir()
    for archive in sorted((kit/'sources').glob('*.tar.gz')):
        if archive.stem == 'builder.tar': continue
        name = archive.name.removesuffix('.tar.gz')
        if name == 'dlg': continue
        extract(archive, deps/name)
    # Included for the optional FreeType logging implementation.
    dlg = deps/'freetype/subprojects/dlg'
    if dlg.exists(): dlg.rmdir()
    extract(kit/'sources/dlg.tar.gz', dlg)
    for folder in sorted((scripts/'patches').iterdir()):
        if folder.name not in ('ffmpeg','mpv'): continue
        for patch in sorted(folder.glob('*.patch')):
            apply_source_patch(deps/folder.name, patch)
    for patch in sorted((kit/'scripts/mpv-patches').glob('*.patch')):
        apply_source_patch(deps/'mpv', patch)
    shutil.copyfile(scripts/'flavors/default.sh', scripts/'scripts/ffmpeg.sh')
    print('Prepared exact sources/default patches. See docs/mpv-library-source.md for toolchain and build commands.')

if __name__ == '__main__':
    p = argparse.ArgumentParser()
    p.add_argument('--kit', type=Path, required=True, help='Unzipped source kit root')
    p.add_argument('--out', type=Path, required=True)
    a = p.parse_args()
    rebuild(a.kit, a.out)
