"""Prints the current proot packages (aarch64) of the official Termux repo, with their SHA256,
to update the prootPackages list in app/build.gradle. The build downloads and unpacks them
(task downloadProot); no binary is kept in git.

Usage: python scripts/fetch_proot.py [--save DIR]
  --save DIR  also downloads the .deb files (checked) into DIR, to upload them unchanged to the
              "proot-deps" release, the mirror the build uses when Termux has removed them.
"""
import hashlib
import sys
import urllib.request
from pathlib import Path

REPO = "https://packages.termux.dev/apt/termux-main"
ARCH = "aarch64"
PACKAGES = ["proot", "libtalloc", "libandroid-shmem"]


def get(url):
    with urllib.request.urlopen(url, timeout=60) as r:
        return r.read()


def packages_index():
    raw = get(f"{REPO}/dists/stable/main/binary-{ARCH}/Packages")
    entries = {}
    for block in raw.decode().split("\n\n"):
        fields = dict(line.split(": ", 1) for line in block.splitlines() if ": " in line and not line.startswith(" "))
        if "Package" in fields:
            entries[fields["Package"]] = fields
    return entries


def main():
    save = Path(sys.argv[2]) if len(sys.argv) > 2 and sys.argv[1] == "--save" else None
    index = packages_index()
    for pkg in PACKAGES:
        info = index[pkg]
        path = info["Filename"].removeprefix("pool/main/")
        print(f'{pkg} {info["Version"]}\n  file: "{path}"\n  sha256: "{info["SHA256"]}"')
        if save:
            deb = get(f"{REPO}/{info['Filename']}")
            if hashlib.sha256(deb).hexdigest() != info["SHA256"]:
                raise SystemExit(f"SHA256 mismatch for {pkg}")
            save.mkdir(parents=True, exist_ok=True)
            (save / Path(path).name).write_bytes(deb)


if __name__ == "__main__":
    main()
