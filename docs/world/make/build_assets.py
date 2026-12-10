#!/usr/bin/env python3
"""把 AI 原图处理成 32px/米 的可用素材（Task 0.5 的流水线）。

步骤与规格文档一致：
  1. 按 alpha 裁掉空白
  2. 最近邻缩放到目标尺寸（整数缩放，不插值）
  3. 映射到 24 色调色板（欧氏最近色，不抖动）
  4. alpha 二值化（>=128 保留，其余透明）
"""
import sys
from PIL import Image

PALETTE = [
    (0x2B, 0x21, 0x29), (0x4A, 0x53, 0x64), (0x7F, 0xAE, 0x5C), (0x79, 0xA8, 0x58),
    (0x8B, 0x87, 0x80), (0x76, 0x72, 0x68), (0xCD, 0xC2, 0xAC), (0xAE, 0xA3, 0x91),
    (0xF0, 0xE6, 0xCE), (0xD3, 0xC4, 0xA6), (0xB2, 0xA3, 0x8A),
    (0xA7, 0x5C, 0x46), (0xC4, 0x80, 0x5E), (0x86, 0x48, 0x3A),
    (0x8A, 0x5A, 0x3C), (0x6A, 0x42, 0x2A), (0xA8, 0x77, 0x52),
    (0x7F, 0xA4, 0xB8), (0x57, 0x45, 0x3A), (0x4A, 0x4D, 0x57),
    (0x4E, 0x84, 0x48), (0x3C, 0x6A, 0x3B), (0x8F, 0xBD, 0xC6),
    (0xF0, 0xC9, 0xA8), (0xD3, 0xA9, 0x84), (0x7A, 0x4B, 0x33), (0x9C, 0x66, 0x47),
    (0x6E, 0x8F, 0xA8), (0x54, 0x73, 0x8C), (0x4C, 0x4A, 0x5A), (0x3A, 0x32, 0x30),
]

# 目标：32px/米。宽 = (w+d)*16，高 = (w+d)*8 + h*32
JOBS = {
    "bed":   (54, 50),
    "table": (32, 40),
    "sofa":  (43, 49),
}


def nearest(rgb):
    r, g, b = rgb
    best, bd = PALETTE[0], 1 << 30
    for p in PALETTE:
        d = (r - p[0]) ** 2 + (g - p[1]) ** 2 + (b - p[2]) ** 2
        if d < bd:
            best, bd = p, d
    return best


def process(src, dst, size):
    im = Image.open(src).convert("RGBA")
    alpha = im.getchannel("A").point(lambda a: 255 if a > 8 else 0)
    box = alpha.getbbox()
    im = im.crop(box)
    im = im.resize(size, Image.NEAREST)
    w, h = im.size
    out = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    sp, op = im.load(), out.load()
    for y in range(h):
        for x in range(w):
            r, g, b, a = sp[x, y]
            if a < 128:
                continue
            pr, pg, pb = nearest((r, g, b))
            op[x, y] = (pr, pg, pb, 255)
    out.save(dst)
    colors = len({p for p in out.getdata() if p[3] > 0})
    print(f"{dst}  {w}x{h}  色数 {colors}")


if __name__ == "__main__":
    raw = sys.argv[1] if len(sys.argv) > 1 else "."
    out = sys.argv[2] if len(sys.argv) > 2 else "."
    for name, size in JOBS.items():
        process(f"{raw}/{name}.png", f"{out}/{name}.png", size)