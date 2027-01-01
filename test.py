"""Run after build.py from the repository root."""
import json
import os
from pathlib import Path
import re
import shutil
import struct
import subprocess
import tempfile
import unittest


def box(kind, data=b""):
    return struct.pack(">I4s", 8 + len(data), kind) + data


def words(*values):
    return struct.pack(">" + "I" * len(values), *values)


def cli(*args, status=0):
    result = subprocess.run(["java", "-Xmx64m", "-jar", "build/mp4.jar", *args],
                            text=True, capture_output=True, timeout=10)
    if result.returncode != status or "Exception" in result.stderr or (status and not result.stderr):
        raise AssertionError((args, result.returncode, result.stdout, result.stderr))
    return result.stdout


class Inspector(unittest.TestCase):
    def synthetic(self, data, status=0):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "input with spaces.mp4"
            path.write_bytes(data)
            return cli(path, status=status)

    def test_cli(self):
        self.assertIn("Usage", cli("--help"))
        cli(status=2)
        cli("--samples", "-1", "file", status=2)
        cli("missing.mp4", status=1)
        self.assertNotIn("sample=", cli("--samples", "0", "fixtures/classic.mp4"))

    def test_short_reads(self):
        subprocess.run(["javac", "-cp", "build/mp4.jar", "-d", "build/test",
                        "test/main/PartialRead.java"], check=True)
        subprocess.run(["java", "-cp", os.pathsep.join(["build/mp4.jar", "build/test"]),
                        "main.PartialRead"], check=True, timeout=10)

    def test_sizes(self):
        result = self.synthetic(struct.pack(">I4sQ", 1, b"moov", 24) + box(b"abcd")
                                + words(0) + b"mdat123")
        self.assertIn("  abcd @16 size=8", result)
        self.assertIn("mdat @24 size=11", result)

    def test_invalid(self):
        nested = b""
        for _ in range(34):
            nested = box(b"moov", nested)
        for data in [b"", b"abc", words(7) + b"free", words(1) + b"free",
                     words(1) + b"free" + b"\xff" * 8, box(b"moov", words(9) + b"free") + box(b"free"),
                     box(b"ftyp", b"iso"), box(b"stsz", words(0, 0, 0xffffffff)),
                     box(b"trun", words(512, 0xffffffff)), box(b"tfdt", words(1 << 24, 1)),
                     box(b"avcC", b"\x01\x64\x00\x0a\xff\xe1\xff\xff"), nested,
                     Path("fixtures/classic.mp4").read_bytes()[:-1]]:
            with self.subTest(data=data[:24]):
                self.synthetic(data, status=1)

    def test_mdat_first_and_constant_size(self):
        table = (box(b"co64", words(0, 1, 0, 8)) + box(b"stsc", words(0, 1, 1, 2, 1))
                 + box(b"stsz", words(0, 2, 2)) + box(b"stts", words(0, 2, 1, 5, 1, 9)))
        result = self.synthetic(box(b"mdat", b"abcd") + box(b"stbl", table))
        self.assertIn("sample=2 offset=10 size=2 duration=9 sync=true data=6364", result)

    def test_fragment_fields(self):
        result = self.synthetic(box(b"trun", words(0x1000801, 1, 0xfffffffc, 0xffffffff)))
        self.assertIn("dataOffset=-4", result)
        self.assertIn("cto=-1", result)
        result = cli("fixtures/fragmented.mp4")
        self.assertEqual(result.count("moof @"), 2)
        self.assertIn("decodeTime=8192", result)
        self.assertIn("sequence=2", result)
        self.assertEqual(result.count("runSample="), 4)

    def test_classic(self):
        result = cli("fixtures/classic.mp4")
        self.assertIn("width=64 height=48", result)
        self.assertIn("handler=soun", result)
        self.assertEqual(result.count("sample="), 9)
        self.assertIn("sample=2 offset=2213 size=14 duration=4096 sync=false", result)

    @unittest.skipUnless(shutil.which("ffprobe"), "ffprobe unavailable")
    def test_ffprobe(self):
        for kind in ["classic", "fragmented"]:
            path = f"fixtures/{kind}.mp4"
            packets = json.loads(subprocess.check_output([
                "ffprobe", "-v", "error", "-show_packets", "-of", "json", path]))["packets"]
            result = cli("--samples", "100", path)
            if kind == "classic":
                rows = re.findall(r"sample=\d+ offset=(\d+) size=(\d+) duration=(\d+) sync=(\w+)", result)
                expected = [(p["pos"], p["size"], str(p["duration"]), str("K" in p["flags"]).lower())
                            for p in packets]
                self.assertCountEqual(rows, expected)
            else:
                self.assertEqual(re.findall(r"runSample=\d+ size=(\d+)", result), [p["size"] for p in packets])
                self.assertEqual(re.findall(r"decodeTime=(\d+)", result),
                                 [str(p["dts"]) for p in packets if "K" in p["flags"]])


if __name__ == "__main__":
    unittest.main(verbosity=2)
