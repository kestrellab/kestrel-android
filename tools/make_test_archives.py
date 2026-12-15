"""Writes the few archives the unit tests can't make themselves: zips and 7z files with a password, and a 7z packed with
PPMd, which Apache Commons Compress can't write. What is inside is made here (the same text ArchivesTest makes), nothing
from any game. Needs 7-Zip's 7z program. Usage: python tools/make_test_archives.py [path to 7z]

The archives go to app/src/test/resources/archives, where they are kept in the repository."""
import os
import shutil
import subprocess
import sys
import tempfile

PASSWORD = "kestrel"
HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "..", "app", "src", "test", "resources", "archives")


def content(number: int) -> bytes:
    """Kept the same as ArchivesTest.content."""
    return "".join(f"Kestrel Lab test file {number}, line {line}\n" for line in range(2000)).encode("ascii")


def main() -> None:
    seven = sys.argv[1] if len(sys.argv) > 1 else shutil.which("7z") or r"C:\Program Files\7-Zip\7z.exe"
    os.makedirs(OUT, exist_ok=True)
    # Beside the archives, so nothing is written anywhere else.
    with tempfile.TemporaryDirectory(dir=os.path.dirname(OUT)) as work:
        os.makedirs(os.path.join(work, "Copper Wings"))
        with open(os.path.join(work, "Copper Wings", "Copper Wings.gba"), "wb") as f:
            f.write(content(1))
        with open(os.path.join(work, "notes.txt"), "wb") as f:
            f.write(content(2))
        made = {
            "locked-zipcrypto.zip": ["-tzip", f"-p{PASSWORD}", "-mem=ZipCrypto"],
            "locked-aes.zip": ["-tzip", f"-p{PASSWORD}", "-mem=AES256"],
            "locked.7z": ["-t7z", f"-p{PASSWORD}"],
            "locked-names.7z": ["-t7z", f"-p{PASSWORD}", "-mhe=on"],
            "ppmd.7z": ["-t7z", "-m0=PPMd"],
        }
        for name, switches in made.items():
            target = os.path.join(OUT, name)
            if os.path.exists(target):
                os.remove(target)
            subprocess.run([seven, "a", "-bd", "-bso0", *switches, target, "Copper Wings", "notes.txt"], cwd=work, check=True)
            print(name, os.path.getsize(target))


if __name__ == "__main__":
    main()
