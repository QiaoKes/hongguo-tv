#!/usr/bin/env python3
"""Exercise the retained parser and actual decoder-compatibility patch without Android."""
from pathlib import Path
import shlex
import shutil
import subprocess
import tempfile
import unittest

MPV = Path(__file__).resolve().parents[1]


class NativePlaybackTests(unittest.TestCase):
    def test_bounded_media_codec_layout_parser(self):
        compiler = shutil.which("c++")
        if not compiler:
            self.skipTest("C++17 compiler unavailable")
        with tempfile.TemporaryDirectory() as temporary:
            executable = Path(temporary) / "layout-test"
            subprocess.run([compiler, "-std=c++17", "-Wall", "-Wextra", "-pedantic",
                            str(MPV / "tests/mpv_mediacodec_layout_parser_test.cpp"),
                            "-o", str(executable)], check=True)
            subprocess.run([str(executable)], check=True)

    def test_actual_primary_decoder_compatibility_patch(self):
        if not shutil.which("cc") or not shutil.which("pkg-config"):
            self.skipTest("C compiler/pkg-config unavailable")
        flags = subprocess.run(["pkg-config", "--cflags", "--libs", "libavcodec", "libavutil"],
                               capture_output=True, text=True)
        if flags.returncode:
            self.skipTest("libavcodec/libavutil development libraries unavailable")
        patch = (MPV / "patches/0002-mediacodec-primary-decoder-reuse.patch").read_text()
        section = patch.split("+++ b/video/decode/mediacodec_reuse.h\n", 1)[1].split("\n--- ", 1)[0]
        header = "\n".join(line[1:] for line in section.splitlines() if line.startswith("+")) + "\n"
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            target = root / "video/decode/mediacodec_reuse.h"
            target.parent.mkdir(parents=True)
            target.write_text(header)
            executable = root / "reuse-test"
            subprocess.run(["cc", "-Wall", "-Wextra", "-Werror", "-I" + str(root),
                            str(MPV / "tests/mpv_mediacodec_reuse_test.c"),
                            *shlex.split(flags.stdout), "-o", str(executable)], check=True)
            subprocess.run([str(executable)], check=True)


if __name__ == "__main__":
    unittest.main(verbosity=2)
