"""Descarga proot y libtalloc (aarch64) del repo oficial de Termux y los deja en
app/src/main/assets/proot/. Verifica el SHA256 que publica el índice del repo.

Uso: python scripts/fetch_proot.py   (solo hace falta al actualizar proot)
"""
import hashlib
import io
import lzma
import posixpath
import tarfile
import urllib.request
from pathlib import Path

REPO = "https://packages.termux.dev/apt/termux-main"
ARCH = "aarch64"
ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "app/src/main/assets/proot"
PREFIX = "./data/data/com.termux/files/usr/"
# paquete -> {ruta dentro del .deb: nombre en assets}
WANTED = {
    "proot": {"bin/proot": "proot", "libexec/proot/loader": "loader"},
    "libtalloc": {"lib/libtalloc.so.2": "libtalloc.so.2"},
    "libandroid-shmem": {"lib/libandroid-shmem.so": "libandroid-shmem.so"},
}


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


def deb_data_tar(deb):
    """Un .deb es un archivo 'ar'; devuelve el data.tar.* que contiene."""
    assert deb[:8] == b"!<arch>\n"
    pos = 8
    while pos < len(deb):
        name = deb[pos:pos + 16].decode().strip().rstrip("/")
        size = int(deb[pos + 48:pos + 58].decode().strip())
        data = deb[pos + 60:pos + 60 + size]
        if name.startswith("data.tar"):
            if name.endswith(".xz"):
                data = lzma.decompress(data)
            return tarfile.open(fileobj=io.BytesIO(data))
        pos += 60 + size + (size % 2)
    raise ValueError("data.tar no encontrado")


def main():
    index = packages_index()
    OUT.mkdir(parents=True, exist_ok=True)
    for pkg, files in WANTED.items():
        info = index[pkg]
        deb = get(f"{REPO}/{info['Filename']}")
        if hashlib.sha256(deb).hexdigest() != info["SHA256"]:
            raise SystemExit(f"SHA256 no coincide para {pkg}")
        tar = deb_data_tar(deb)
        for src, dst in files.items():
            member = tar.getmember(PREFIX + src)
            if member.issym():
                member = tar.getmember(posixpath.join(posixpath.dirname(PREFIX + src), member.linkname))
            (OUT / dst).write_bytes(tar.extractfile(member).read())
        print(f"{pkg} {info['Version']}: ok")
    (OUT / "VERSION").write_text("".join(f"{p} {index[p]['Version']}\n" for p in WANTED))


if __name__ == "__main__":
    main()
