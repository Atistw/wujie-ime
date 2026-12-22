"""嘸界 Windows 更新清單（windows-update.txt）的金鑰與簽章工具。

設定程式每天讀一次 `updater::PROD_FEED_URL` 指的清單，用 `PROD_PUBKEY_B64` 驗 Ed25519 簽章，
版本比已安裝的新才提示，點下去開 `https://github.com/Atistw/wujie-ime/releases/tag/v<版號>`。
清單放在 GitHub `Atistw/wujie-ime` 的 `update-feed` 分支根目錄；Gitea 與 GitHub main 的同步不碰這條分支。

私鑰（32 位元組 Ed25519 種子）只存在本機 Windows 認證管理員（keyring 服務名 `wujie-ime-update-feed`），
不寫進任何檔案。私鑰遺失就簽不出已安裝版本認得的清單，只能發新公鑰的版本請使用者手動安裝。

用法：
  python tools/wujie_update_feed.py init                       # 產生金鑰（已有就拒絕），印出公鑰
  python tools/wujie_update_feed.py pubkey                     # 印出公鑰
  python tools/wujie_update_feed.py sign --version 1.1.1 \\
      --setup <wujie-ime-v1.1.1-windows-x64-setup.exe> --out windows-update.txt
簽完用用戶端自己的驗證程式再驗一次（見 docs/upstream-sync.md「嘸界的 Windows 更新清單」）。
"""

from __future__ import annotations

import argparse
import base64
import hashlib
import re
import sys
from pathlib import Path

import keyring
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey

SERVICE = "wujie-ime-update-feed"
ACCOUNT = "ed25519-seed"
FORMAT_LINE = "format=shanjie-windows-update-v1"
VERSION_RE = re.compile(r"(0|[1-9][0-9]{0,4})\.(0|[1-9][0-9]{0,4})\.(0|[1-9][0-9]{0,4})")
SETUP_RE = re.compile(r"wujie-ime-v(\d+\.\d+\.\d+)-windows-x64-setup\.exe")


def _load_key() -> Ed25519PrivateKey:
    seed_b64 = keyring.get_password(SERVICE, ACCOUNT)
    if not seed_b64:
        sys.exit(f"error: 認證管理員沒有 {SERVICE} 的金鑰，先跑 init")
    seed = base64.b64decode(seed_b64, validate=True)
    if len(seed) != 32:
        sys.exit("error: 存的金鑰不是 32 位元組 Ed25519 種子")
    return Ed25519PrivateKey.from_private_bytes(seed)


def _pub_b64(key: Ed25519PrivateKey) -> str:
    raw = key.public_key().public_bytes(serialization.Encoding.Raw, serialization.PublicFormat.Raw)
    return base64.b64encode(raw).decode("ascii")


def cmd_init(_: argparse.Namespace) -> None:
    if keyring.get_password(SERVICE, ACCOUNT):
        sys.exit("error: 金鑰已存在，拒絕覆蓋（覆蓋會讓已安裝版本收不到更新）")
    key = Ed25519PrivateKey.generate()
    seed = key.private_bytes(serialization.Encoding.Raw, serialization.PrivateFormat.Raw, serialization.NoEncryption())
    keyring.set_password(SERVICE, ACCOUNT, base64.b64encode(seed).decode("ascii"))
    print(_pub_b64(_load_key()))


def cmd_pubkey(_: argparse.Namespace) -> None:
    print(_pub_b64(_load_key()))


def build_body(version: str, sha256_hex: str) -> bytes:
    if not VERSION_RE.fullmatch(version):
        raise ValueError("version 不是 M.m.p")
    if not re.fullmatch(r"[0-9a-f]{64}", sha256_hex):
        raise ValueError("sha256 不是 64 位小寫十六進位")
    return f"{FORMAT_LINE}\nversion={version}\nsha256_x64={sha256_hex}\n".encode("ascii")


def sign_manifest(key: Ed25519PrivateKey, body: bytes) -> bytes:
    sig = base64.b64encode(key.sign(body)).decode("ascii")
    assert len(sig) == 88
    return body + f"ed25519={sig}\n".encode("ascii")


def cmd_sign(args: argparse.Namespace) -> None:
    setup = Path(args.setup)
    m = SETUP_RE.fullmatch(setup.name)
    if not m or m.group(1) != args.version:
        sys.exit(f"error: 安裝檔名要是 wujie-ime-v{args.version}-windows-x64-setup.exe")
    sha = hashlib.sha256(setup.read_bytes()).hexdigest()
    out = sign_manifest(_load_key(), build_body(args.version, sha))
    Path(args.out).write_bytes(out)
    print(f"version={args.version}\nsha256_x64={sha}\nwrote {args.out}")


def main() -> None:
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = p.add_subparsers(required=True)
    sub.add_parser("init").set_defaults(fn=cmd_init)
    sub.add_parser("pubkey").set_defaults(fn=cmd_pubkey)
    s = sub.add_parser("sign")
    s.add_argument("--version", required=True)
    s.add_argument("--setup", required=True)
    s.add_argument("--out", required=True)
    s.set_defaults(fn=cmd_sign)
    args = p.parse_args()
    args.fn(args)


if __name__ == "__main__":
    main()
