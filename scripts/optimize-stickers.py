#!/usr/bin/env python3
"""把随包贴纸从 PNG 转成无损 WebP，并同步 catalog.json 里的 asset 路径。

用法：python3 scripts/optimize-stickers.py [--dry-run]
依赖：cwebp（brew install webp）。已经是 WebP 的文件会跳过，可重复执行。
只有 WebP 确实更小时才替换，其余保留 PNG。
"""
import json
import os
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
STICKERS = ROOT / "app/src/main/assets/stickers/fluent"
CATALOG = STICKERS / "catalog.json"


def convert(png: Path) -> bool:
    webp = png.with_suffix(".webp")
    if webp.is_file() and webp.stat().st_mtime >= png.stat().st_mtime:
        return True
    result = subprocess.run(
        ["cwebp", "-quiet", "-lossless", "-z", "9", "-m", "6", "-mt", str(png), "-o", str(webp)],
        capture_output=True,
    )
    if result.returncode != 0:
        print(f"失败 {png.name}: {result.stderr.decode(errors='replace')}", file=sys.stderr)
        webp.unlink(missing_ok=True)
        return False
    if webp.stat().st_size >= png.stat().st_size:
        webp.unlink()
        return False
    png.unlink()
    return True


def main() -> int:
    dry_run = "--dry-run" in sys.argv
    pngs = sorted(STICKERS.rglob("*.png"))
    before = sum(p.stat().st_size for p in pngs)
    if dry_run:
        print(f"待处理 {len(pngs)} 张，当前 {before / 1048576:.1f} MB")
        return 0

    with_cwebp = subprocess.run(["cwebp", "-version"], capture_output=True).returncode == 0
    if not with_cwebp:
        print("找不到 cwebp，请先安装：brew install webp", file=sys.stderr)
        return 1

    converted = 0
    for png in pngs:
        if convert(png):
            converted += 1
    after = sum(p.stat().st_size for p in STICKERS.rglob("*.png"))
    after += sum(p.stat().st_size for p in STICKERS.rglob("*.webp"))
    print(f"转换 {converted}/{len(pngs)} 张：{before / 1048576:.1f} MB → {after / 1048576:.1f} MB")

    catalog = json.loads(CATALOG.read_text(encoding="utf-8"))
    changed = 0
    for sticker in catalog["stickers"]:
        asset = sticker["asset"]
        webp = ROOT / "app/src/main/assets" / Path(asset).with_suffix(".webp")
        if webp.is_file():
            sticker["asset"] = str(Path(asset).with_suffix(".webp"))
            changed += 1
    CATALOG.write_text(
        json.dumps(catalog, ensure_ascii=False, separators=(",", ":")),
        encoding="utf-8",
    )
    print(f"catalog.json 更新 {changed} 条 asset 路径")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
