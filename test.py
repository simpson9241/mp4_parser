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


    def test_external(self):
        data = bytearray(Path("fixtures/classic.mp4").read_bytes())
        for pos in (32, 148, 284, 369, 397, 405, 421, *range(1334, 1354, 4)):
            data[pos:pos+4] = words(struct.unpack_from(">I", data, pos)[0] + 6)
        data[429:433] = words(0) + b"v.mp4\0"
        for offset in (1540, 0xffffffff):
            data[765:769] = words(offset)
            result = self.synthetic(data)
            self.assertIn("location=v.mp4", result)
            self.assertIn("preview skipped: external", result)
            self.assertNotIn("sample=1 offset=1540", result)
            self.assertIn("sample=1 offset=1527", result)

    def test_late_reference(self):
        data = Path("fixtures/classic.mp4").read_bytes()
        table = data[433:775]
        for entry in (box(b"urn ", words(0) + b"name\0file.mp4\0"), box(b"abcd")):
            references = box(b"dinf", box(b"dref", words(0, 1) + entry))
            result = self.synthetic(box(b"minf", table + references))
            self.assertIn("preview skipped", result)
            self.assertNotIn("sample=1 offset=", result)

    def test_tfra(self):
        self.assertIn("rows=0/796/1/1/1", cli("fixtures/fragmented.mp4"))
        row = words(5, 7) + bytes.fromhex("0102 010203 81020304")
        result = self.synthetic(box(b"tfra", words(0, 1, 0x1b, 1) + row))
        self.assertIn("rows=5/7/258/66051/2164392708", result)

    def test_sidx(self):
        result = self.synthetic(box(b"sidx", words(0, 5, 1000, 0, 0, 2,
                                                   105212, 6708334, 0x80000000,
                                                   0x80000001, 2, 0xb0000004)))
        self.assertIn("reference_type=0 referenced_size=105212 duration=6708334 "
                      "starts_with_SAP=1 SAP_type=0 SAP_delta_time=0", result)
        self.assertIn("reference_type=1 referenced_size=1 duration=2 "
                      "starts_with_SAP=1 SAP_type=3 SAP_delta_time=4", result)

    def test_audio_v2(self):
        data = bytearray(64)
        struct.pack_into(">H", data, 8, 2)
        struct.pack_into(">H", data, 16, 3)
        struct.pack_into(">IIdI", data, 24, 65536, 72, 48000.0, 6)
        self.assertIn("channels=6 rate=48000", self.synthetic(box(b"mp4a", data)))
        self.synthetic(box(b"mp4a", data[:-1]), status=1)

    def test_unsigned(self):
        result = self.synthetic(box(b"tfdt", words(1 << 24, 0x80000000, 0))
                                + box(b"elst", words(1 << 24, 1) + b"\xff"*16 + words(65536)))
        self.assertIn("decodeTime=9223372036854775808", result)
        self.assertIn("rows=18446744073709551615/-1/1.0", result)

    def test_urn(self):
        for length in (128, 200):
            data = words(0) + b"A"*length + b"\0file.mp4\0"
            self.assertIn("name=" + "A"*128 + " location=file.mp4", self.synthetic(box(b"urn ", data)))

    def test_invalid_sync(self):
        for pair in [(0, 3), (1, 1), (3, 2), (1, 5)]:
            data = bytearray(Path("fixtures/classic.mp4").read_bytes())
            data[671:679] = words(*pair)
            self.synthetic(data, status=1)

    def test_uuid(self):
        for header in (words(8) + b"uuid", struct.pack(">I4sQ", 1, b"uuid", 16)):
            self.synthetic(header, status=1)
        self.synthetic(box(b"uuid", bytes(15)), status=1)
        self.synthetic(box(b"uuid", bytes(16)) + struct.pack(">I4sQ", 1, b"uuid", 32) + bytes(16))

    def test_sparse_co64(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "wide.mp4"
            offset = (1 << 32) + 16
            with path.open("wb") as f:
                if os.name == "nt":
                    import ctypes
                    import msvcrt
                    kernel = ctypes.WinDLL("kernel32", use_last_error=True)
                    handle = ctypes.c_void_p(msvcrt.get_osfhandle(f.fileno()))
                    # FSCTL_SET_SPARSE must succeed before seeking across the hole.
                    if not kernel.DeviceIoControl(handle, 0x900c4, None, 0, None, 0,
                                                  ctypes.byref(ctypes.c_ulong()), None):
                        raise ctypes.WinError(ctypes.get_last_error())
                f.write(struct.pack(">I4sQ", 1, b"mdat", offset + 2))
                f.seek(offset)
                f.write(b"ab")
                table = (box(b"co64", words(0, 1, 1, 16)) + box(b"stsc", words(0, 1, 1, 1, 1))
                         + box(b"stsz", words(0, 2, 1)) + box(b"stts", words(0, 1, 1, 9)))
                f.write(box(b"stbl", table))
            stat = path.stat()
            self.assertGreater(stat.st_size, 1 << 32)
            if os.name == "nt":
                high = ctypes.c_ulong()
                kernel.GetCompressedFileSizeW.restype = ctypes.c_ulong
                low = kernel.GetCompressedFileSizeW(str(path), ctypes.byref(high))
                allocated = (high.value << 32) + low
            else:
                allocated = stat.st_blocks * 512
            print(f"Sparse fixture: {stat.st_size} logical bytes, {allocated} allocated")
            self.assertLess(allocated, 1024 * 1024)
            self.assertIn(f"offset={offset} size=2 duration=9 sync=true data=6162", cli(path))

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
