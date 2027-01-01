"""Compare complete sample output with the original parser at c331469."""
import argparse
import hashlib
from pathlib import Path
import shutil
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
DEFAULT = "video_960_30.mp4"
EXPECTED = {
    DEFAULT: "c0f8affd7d005479bf64fa738f7f29082eb3a233e796bf7959dc4443c750dca3",
    "BigBuckBunny.mp4": "e82dfef46c2389c29880c01c4e95344bcc637e13db88bdcd1ebebc4b6e20bd4d",
    "output.mp4": "fa287b268987343a691b169065101c5be6895bfc45da47dba7f68a84a9afc2e9",
}

parser = argparse.ArgumentParser()
parser.add_argument("--paths", action="store_true", help="pass non-default samples by path")
args = parser.parse_args()

with tempfile.TemporaryDirectory() as directory:
    work = Path(directory)
    subprocess.run(["javac", "-encoding", "UTF-8", "-d", work, "-sourcepath", "src",
                    "src/main/Main.java"], cwd=ROOT, check=True)
    for name, expected in EXPECTED.items():
        command = ["java", "-Duser.timezone=UTC", "-Duser.language=en",
                   "-Dfile.encoding=UTF-8", "-cp", work, "main.Main"]
        if args.paths and name != DEFAULT:
            command.append(ROOT / name)
        else:
            # The original main always reads this name from the working directory.
            shutil.copyfile(ROOT / name, work / DEFAULT)
        result = subprocess.run(command, cwd=work, capture_output=True, timeout=180)
        if result.returncode or result.stderr:
            raise SystemExit(f"{name}: exit {result.returncode}, stderr {result.stderr!r}")
        output = result.stdout.replace(b"\r\n", b"\n")
        actual = hashlib.sha256(output).hexdigest()
        if actual != expected:
            raise SystemExit(f"{name}: expected {expected}, got {actual}")
        print(f"PASS {name} ({len(output)} bytes)", flush=True)
