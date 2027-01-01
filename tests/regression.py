"""Run with python tests/regression.py from the repository root (JDK 21)."""
import struct
import subprocess
import tempfile
from pathlib import Path


def box(kind, *fields):
    return struct.pack(">I4s" + "I" * len(fields), 8 + 4 * len(fields), kind, *fields)


with tempfile.TemporaryDirectory() as directory:
    work = Path(directory)
    sample = work / "case.mp4"
    subprocess.run(["javac", "-encoding", "UTF-8", "-d", work, "-sourcepath", "src",
                    "src/main/Main.java", "tests/ChunkFailure.java"], check=True)

    def check(data, error=None):
        sample.write_bytes(data)
        with (work / "out").open("wb") as out:
            result = subprocess.run(["java", "-cp", work, "main.Main", sample],
                                    stdout=out, stderr=subprocess.PIPE, timeout=5)
        output = (work / "out").read_bytes().replace(b"\r\n", b"\n")
        if error:
            if not result.returncode or error not in result.stderr or b"Finished" in output:
                raise AssertionError((data, result.stderr))
        elif result.returncode or result.stderr or output.count(b"free\n") != 1 or not output.endswith(b"Finished\n"):
            raise AssertionError((data, result.stderr))

    check(bytes(4) + b"free")
    check(bytes(4) + b"free" + box(b"free"))
    check(struct.pack(">I4sQ", 1, b"free", 16))
    for length in range(1, 8):
        check(box(b"free") + box(b"free")[:length], b"EOFException")
    for size in [2, 3, 4, 5, 6, 7, 9, 0xffffffff]:
        check(struct.pack(">I4s", size, b"free"), b"IOException")
    check(struct.pack(">I4s", 1, b"free"), b"EOFException")
    check(struct.pack(">I4sQ", 1, b"free", 8), b"IOException")
    print("PASS box headers and sizes")

    # A negative sample allocation fails after opening the chunk stream.
    table = (struct.pack(">I4s", 104, b"stbl") + box(b"stsc", 0, 1, 1, 1, 1)
             + box(b"stco", 0, 1, 0) + box(b"stsz", 0, 0, 1, 0xffffffff)
             + box(b"stts", 0, 1, 1, 1))
    for header in [box(b"vmhd", 0, 0, 0), box(b"smhd", 0, 0)]:
        movie = struct.pack(">I4s", 8 + len(header + table), b"moov") + header + table
        for data in [movie + box(b"mdat"), box(b"mdat") + movie]:
            sample.write_bytes(data)
            subprocess.run(["java", "-cp", work, "ChunkFailure", sample],
                           check=True, stdout=subprocess.DEVNULL, timeout=10)
    print("PASS four chunk failure paths")
