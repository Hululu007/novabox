"""Download a GitHub Release asset through a mirror and verify its SHA-256.

Public repositories need no credentials: the release assets are reachable
anonymously. Direct GitHub downloads are often throttled from mainland China,
so several public GitHub mirrors are tried first and the direct URL is kept as
the final fallback.

Usage:
    python scripts/fetch_release_asset.py v1.2.02 NovaBox-1.2.02-android-tv.apk
    python scripts/fetch_release_asset.py v1.2.02 --all --dest dist/cloud
"""
from __future__ import annotations

import argparse
import hashlib
import json
import sys
import urllib.request
from pathlib import Path

REPO = "YangG93/novabox"
# Ordered by measured throughput; each entry is a prefix that is put in front of
# the raw github.com release URL.
MIRRORS = (
    "https://gh-proxy.cc/",
    "https://gh-proxy.com/",
    "https://ghproxy.net/",
    "https://ghfast.top/",
)
API = "https://api.github.com/repos/" + REPO


def api_json(path: str) -> dict:
    req = urllib.request.Request(
        API + path,
        headers={"Accept": "application/vnd.github+json", "User-Agent": "novabox-fetch"},
    )
    with urllib.request.urlopen(req, timeout=60) as resp:
        return json.load(resp)


def release_assets(tag: str) -> dict:
    release = api_json(f"/releases/tags/{tag}")
    return {item["name"]: item for item in release["assets"]}


def download(url: str, target: Path, expected_size: int) -> str:
    digest = hashlib.sha256()
    total = 0
    req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0", "Accept": "*/*"})
    with urllib.request.urlopen(req, timeout=120) as resp, open(target, "wb") as out:
        while True:
            chunk = resp.read(1 << 20)
            if not chunk:
                break
            out.write(chunk)
            digest.update(chunk)
            total += len(chunk)
            if total % (8 << 20) < (1 << 20):
                print(f"    {total}/{expected_size} bytes", flush=True)
    return digest.hexdigest()


def fetch(tag: str, name: str, asset: dict, dest: Path) -> bool:
    direct = f"https://github.com/{REPO}/releases/download/{tag}/{name}"
    expected = (asset.get("digest") or "").split(":", 1)[-1]
    target = dest / name
    for source in [m + direct for m in MIRRORS] + [direct]:
        label = source.split("/")[2]
        print(f"  trying {label} …", flush=True)
        try:
            got = download(source, target, asset["size"])
        except Exception as exc:  # noqa: BLE001 - any transport failure means "try the next one"
            print(f"    failed: {exc}", flush=True)
            continue
        if expected and got != expected:
            print(f"    digest mismatch ({got[:16]}… != {expected[:16]}…), trying next source", flush=True)
            continue
        print(f"    OK via {label} | sha256={got}", flush=True)
        return True
    return False


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("tag", help="release tag, e.g. v1.2.02")
    parser.add_argument("filename", nargs="?", help="asset file name; omit with --all")
    parser.add_argument("--all", action="store_true", help="download every .apk asset")
    parser.add_argument("--dest", default="dist/cloud", help="output directory")
    args = parser.parse_args()

    dest = Path(args.dest)
    dest.mkdir(parents=True, exist_ok=True)
    assets = release_assets(args.tag)
    if args.all:
        targets = {k: v for k, v in assets.items() if k.endswith(".apk")}
    else:
        if args.filename not in assets:
            print(f"unknown asset: {args.filename}", file=sys.stderr)
            print("available:", ", ".join(sorted(assets)), file=sys.stderr)
            return 2
        targets = {args.filename: assets[args.filename]}

    failed = []
    for name, asset in targets.items():
        print(f"{name} ({asset['size']} bytes)", flush=True)
        if not fetch(args.tag, name, asset, dest):
            failed.append(name)
    if failed:
        print("failed:", ", ".join(failed), file=sys.stderr)
        return 1
    print(f"all assets verified in {dest}", flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
