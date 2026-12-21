"""Builds the Wujie IME Windows x64 setup.exe (the self-extracting installer released since v1.0.0).

Layout of the output: wujie-setup-stub.exe (a .NET launcher that extracts payload.zip to %TEMP% and runs install.ps1),
then payload.zip, then the zip's length as little-endian int64, then the magic b"WJIME001".

    python -I windows/wujie-setup/build_setup.py --version 1.0.1 --bin <folder> --out <setup.exe>

--bin is the binaries folder of `scripts/windows/build-msi.ps1 binaries` (release identity): it must hold shanjie_tip.dll,
shanjie-host.exe, lexicon-core.sjlx, english-auto.sjea, predidx-core.sjpi and bigram.sjli. The commercial Liu table (liu.cin) is never packed.
"""
import argparse
import pathlib
import re
import struct
import sys
import zipfile

HERE = pathlib.Path(__file__).resolve().parent
REPO = HERE.parents[1]
MAGIC = b"WJIME001"
STUB_VERSION = " v1.0.0".encode("utf-16-le")  # the window-title version baked into the stub
FROM_BIN = {
    "payload/shanjie_tip.dll": "shanjie_tip.dll",
    "payload/shanjie-host.exe": "shanjie-host.exe",
    "payload/data/lexicon/lexicon-core.sjlx": "lexicon-core.sjlx",
    "payload/data/lexicon/english-auto.sjea": "english-auto.sjea",
    "payload/data/lexicon/predidx-core.sjpi": "predidx-core.sjpi",
    "payload/data/lm/bigram.sjli": "bigram.sjli",
}


def source(entry: str, bin_dir: pathlib.Path) -> pathlib.Path:
    if entry in FROM_BIN:
        return bin_dir / FROM_BIN[entry]
    if entry.startswith("payload/data/"):
        return REPO / "data" / entry[len("payload/data/"):]
    if entry.startswith("payload/"):
        return REPO / entry[len("payload/"):]
    return HERE / entry


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--version", required=True)
    ap.add_argument("--bin", required=True, type=pathlib.Path)
    ap.add_argument("--out", required=True, type=pathlib.Path)
    a = ap.parse_args()
    if not re.fullmatch(r"\d\.\d\.\d", a.version):
        sys.exit("version must be d.d.d: the stub's title holds exactly that many characters")
    stub = (HERE / "wujie-setup-stub.exe").read_bytes()
    if stub.count(STUB_VERSION) != 1:
        sys.exit("stub version string not found exactly once")
    stub = stub.replace(STUB_VERSION, f" v{a.version}".encode("utf-16-le"))
    install = (HERE / "install.ps1").read_bytes()
    install, n = re.subn(rb'\$Version = "[^"]*"', f'$Version = "{a.version}"'.encode(), install)
    if n != 1:
        sys.exit("install.ps1 version line not found exactly once")
    entries = [l for l in (HERE / "payload-manifest.txt").read_text(encoding="utf-8").splitlines() if l and not l.startswith("#")]
    missing = [e for e in entries if not e.endswith("/") and not source(e, a.bin).is_file()]
    if missing:
        sys.exit("missing sources:\n" + "\n".join(f"  {e} <- {source(e, a.bin)}" for e in missing))
    zpath = a.out.with_suffix(".payload.zip")
    with zipfile.ZipFile(zpath, "w", zipfile.ZIP_DEFLATED, compresslevel=6) as z:
        for e in entries:
            if e.endswith("/"):
                z.writestr(e, "")
            elif e == "install.ps1":
                z.writestr(e, install)
            else:
                z.write(source(e, a.bin), e)
    zb = zpath.read_bytes()
    zpath.unlink()
    a.out.write_bytes(stub + zb + struct.pack("<q", len(zb)) + MAGIC)
    with zipfile.ZipFile(a.out) as z:
        if z.testzip() is not None or any("\\" in i.filename for i in z.infolist()):
            sys.exit("payload check failed")
    print(f"{a.out} {a.out.stat().st_size} bytes, {len(entries)} entries")
    return 0


if __name__ == "__main__":
    sys.exit(main())
