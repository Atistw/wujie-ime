#!/usr/bin/env python3
"""Pack minimal Boshiamy (嘸蝦米) data bundle for Android (AND-001).

Builds precompiled `lexicon/lexicon-core.sjlx` (and optionally `predidx-core.sjpi`)
via `shanjie-eval` (`cli` crate), and copies only files needed by Liu mode.
"""

import argparse
import shutil
import subprocess
import sys
from pathlib import Path

LEXICON_KEEP = [
    # Required by lexicon-core.sjlx source freshness verification (core/src/lexbin.rs SOURCES)
    "mcbpmf-data.txt",
    "overlay-add.tsv",
    "sandhi-add.tsv",
    "names-add.tsv",
    "variant-order.tsv",
    "digits.tsv",
    # Runtime tables
    "demote.tsv",
    "word-boost.tsv",
    "english.tsv",
    "mixed-words.tsv",
    "chewing-symbols.dat",
    "rerank-protect.tsv",
    "std-exempt.tsv",
]

LM_KEEP = [
    "bigram.sjlm",
    "tinylm.sjtl",
    "kn.sjkn",
    "classes.sjc",
]

ROOT_KEEP = [
    "bigram.sjlm.sha256",
    "tinylm.sjtl.sha256",
    "kn.sjkn.sha256",
    "classes.sjc.sha256",
    "models.tsv",
    "english-brands.txt",
    "english-extra.txt",
    "english-nopredict.txt",
    "english-programming.txt",
]


def copy_if_exists(src: Path, dst: Path) -> int:
    if not src.exists():
        return 0
    dst.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(src, dst)
    return src.stat().st_size


def main() -> int:
    ap = argparse.ArgumentParser(description="Pack minimal Android data bundle for Shanjie Liu")
    ap.add_argument("--src", default=r"C:\Program Files\shanjie-dev\data", help="Source data directory")
    ap.add_argument("--out", default="android/dist/data", help="Output bundle directory")
    ap.add_argument("--repo", default=".", help="bopomola-liu repo root (for cargo run -p cli)")
    ap.add_argument("--skip-lexbin", action="store_true", help="Skip building lexicon-core.sjlx if already present")
    args = ap.parse_args()

    src = Path(args.src)
    out = Path(args.out)
    repo = Path(args.repo).resolve()
    if not src.is_dir():
        print(f"ERROR: source data dir not found: {src}", file=sys.stderr)
        return 1

    out_lex = out / "lexicon"
    out_liu = out / "liu"
    out_lm = out / "lm"
    out_packs = out / "packs"
    for d in (out_lex, out_liu, out_lm, out_packs):
        d.mkdir(parents=True, exist_ok=True)

    sjlx = out_lex / "lexicon-core.sjlx"
    if not args.skip_lexbin or not sjlx.exists():
        print("Building lexicon-core.sjlx via shanjie-eval lexbin build...")
        cmd = [
            "cargo", "run", "--release", "-p", "cli", "--bin", "shanjie-eval", "--",
            "lexbin", "build",
            "--lexicon", str(src / "lexicon"),
            "--out", str(sjlx),
        ]
        r = subprocess.run(cmd, cwd=str(repo))
        if r.returncode != 0:
            return r.returncode

    total = sjlx.stat().st_size if sjlx.exists() else 0

    for name in LEXICON_KEEP:
        total += copy_if_exists(src / "lexicon" / name, out_lex / name)

    # english-auto.sjea (upstream CORE-HEAP-SLIM-1): the mapped English auto table. Optional: when it is missing the core falls
    # back to english.tsv on the heap, so a failed build only costs memory, never correctness.
    engauto = out_lex / "english-auto.sjea"
    if not args.skip_lexbin or not engauto.exists():
        print("Building english-auto.sjea via shanjie-eval engauto build...")
        cmd = [
            "cargo", "run", "--release", "-p", "cli", "--bin", "shanjie-eval", "--",
            "engauto", "build",
            "--lexicon", str(src / "lexicon"),
            "--out", str(engauto),
        ]
        r = subprocess.run(cmd, cwd=str(repo))
        if r.returncode != 0:
            print("WARNING: engauto build failed; the core falls back to english.tsv", file=sys.stderr)
    if engauto.exists():
        total += engauto.stat().st_size

    # Also build predidx-core.sjpi if bigram.sjlm exists so load_lm needs neither overlay-add.tsv nor names-add.tsv
    bigram = src / "lm" / "bigram.sjlm"
    sjpi = out_lex / "predidx-core.sjpi"
    if bigram.exists() and (not args.skip_lexbin or not sjpi.exists()):
        print("Building predidx-core.sjpi via shanjie-eval predidx build...")
        cmd = [
            "cargo", "run", "--release", "-p", "cli", "--bin", "shanjie-eval", "--",
            "predidx", "build",
            "--lexicon", str(out_lex),
            "--lm", str(bigram),
            "--out", str(sjpi),
        ]
        r = subprocess.run(cmd, cwd=str(repo))
        if r.returncode != 0:
            print("WARNING: predidx build failed; falling back to copying overlay-add.tsv & names-add.tsv", file=sys.stderr)
            total += copy_if_exists(src / "lexicon" / "overlay-add.tsv", out_lex / "overlay-add.tsv")
            total += copy_if_exists(src / "lexicon" / "names-add.tsv", out_lex / "names-add.tsv")
        else:
            total += sjpi.stat().st_size
    elif sjpi.exists():
        total += sjpi.stat().st_size

    # liu.cin
    total += copy_if_exists(src / "liu" / "liu.cin", out_liu / "liu.cin")

    # packs (runtime files only: *-add.tsv, *-boost.tsv, *-protect.tsv, *-allow.tsv, *-exclude.tsv, *.json)
    if (src / "packs").is_dir():
        for f in (src / "packs").iterdir():
            if f.is_file() and (
                f.name.endswith("-add.tsv")
                or f.name.endswith("-boost.tsv")
                or f.name.endswith("-protect.tsv")
                or f.name.endswith("-allow.tsv")
                or f.name.endswith(".json")
            ):
                total += copy_if_exists(f, out_packs / f.name)

    # lm
    for name in LM_KEEP:
        total += copy_if_exists(src / "lm" / name, out_lm / name)

    # root metadata / sha256 / english lists
    for name in ROOT_KEEP:
        total += copy_if_exists(src / name, out / name)

    print(f"Packed Android data bundle -> {out} ({total / (1024 * 1024):.1f} MB)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
