"""Build with a JDK and Python's standard library only."""
import pathlib
import subprocess
import zipfile

root = pathlib.Path(__file__).resolve().parent
build = root / "build"
classes = build / "classes"
classes.mkdir(parents=True, exist_ok=True)
for old in classes.rglob("*.class"):
    old.unlink()
sources = sorted((root / "src").rglob("*.java"))
subprocess.run(["javac", "--release", "21", "-encoding", "UTF-8", "-d", classes, *sources], check=True)
with zipfile.ZipFile(build / "mp4.jar", "w") as jar:
    jar.writestr(zipfile.ZipInfo("META-INF/MANIFEST.MF"),
                 "Manifest-Version: 1.0\r\nMain-Class: main.Main\r\n\r\n")
    for path in sorted(classes.rglob("*.class")):
        jar.writestr(zipfile.ZipInfo(path.relative_to(classes).as_posix()), path.read_bytes())
