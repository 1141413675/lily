#!/usr/bin/env python3
"""对随包中文字体做子集化，保留 GB2312 + Big5 一级常用字 + 工程内文案用字。

用法：python3 scripts/subset-fonts.py [--dry-run]
依赖：fonttools（pip install fonttools）。
- 只处理 Noto Sans SC 两个字重；签名体已自带 7000 字，不再瘦身。
- 字符集之外的生僻字会回落到系统字体，属于预期取舍。
- 可重复执行：对已子集化的字体会得到同样的结果。
"""
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
FONTS = [
    ROOT / "app/src/main/res/font/noto_sans_sc_regular.ttf",
    ROOT / "app/src/main/res/font/noto_sans_sc_semibold.ttf",
]
CHARSET = Path("/tmp/lily-font-charset.txt")


def build_charset() -> int:
    chars = set()
    for start, end in [(0x20, 0x7E), (0xA0, 0xFF), (0x2000, 0x206F), (0x3000, 0x303F), (0xFF00, 0xFFEF)]:
        chars.update(chr(cp) for cp in range(start, end + 1))

    for cp in range(0x4E00, 0xA000):
        char = chr(cp)
        try:
            char.encode("gb2312")
            chars.add(char)
        except UnicodeEncodeError:
            pass

    for high in range(0xA4, 0xC7):
        for low in list(range(0x40, 0x7F)) + list(range(0xA1, 0xFF)):
            try:
                char = bytes([high, low]).decode("big5")
                if 0x4E00 <= ord(char) <= 0x9FFF:
                    chars.add(char)
            except Exception:
                pass

    for pattern in [
        "app/src/main/res/values*/strings.xml",
        "skills/**/*.md",
        "skills/**/*.yaml",
    ]:
        for path in ROOT.glob(pattern):
            try:
                chars.update(path.read_text(encoding="utf-8"))
            except Exception:
                pass

    chars = {c for c in chars if ord(c) >= 0x20 and c not in "\n\r\t"}
    CHARSET.write_text("\n".join(f"U+{ord(c):04X}" for c in sorted(chars)), encoding="utf-8")
    return len(chars)


def main() -> int:
    dry_run = "--dry-run" in sys.argv
    count = build_charset()
    print(f"字符集 {count} 字 -> {CHARSET}")
    if dry_run:
        return 0

    for font in FONTS:
        before = font.stat().st_size
        temp = font.with_suffix(".subset.ttf")
        result = subprocess.run(
            [
                "pyftsubset", str(font),
                f"--unicodes-file={CHARSET}",
                "--layout-features=kern,liga,clig,calt,locl",
                "--symbol-cmap", "--legacy-cmap",
                "--notdef-glyph", "--notdef-outline",
                "--name-IDs=*", "--name-legacy", "--name-languages=*",
                f"--output-file={temp}",
            ],
            capture_output=True,
        )
        if result.returncode != 0:
            print(f"失败 {font.name}: {result.stderr.decode(errors='replace')}", file=sys.stderr)
            temp.unlink(missing_ok=True)
            return 1
        temp.replace(font)
        after = font.stat().st_size
        print(f"{font.name}: {before / 1048576:.1f} MB → {after / 1048576:.1f} MB")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
