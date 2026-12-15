"""M3 色板重算脚本。

Lily 是「灰阶 + 四处语义色」的体系，所以用官方的单色方案
（SchemeMonochrome）而不是默认的 tonal spot —— 后者会把种子色饱和化，
黑种子 #111111 会变成青绿 #1C6872。

依赖：pip3 install materialyoucolor

用法：
    python3 tools/m3_palette.py            # 打印与 DesignTokens 的对照
    python3 tools/m3_palette.py 0xFF6E6459 # 换种子色试一版

改色时的约定：
- 只采纳层级关系（surface 五档、outline 与 outlineVariant 分工），
  不采纳彩色方案，accent 仍然是黑/白。
- line2 对应 M3 的 outline，但 Lily 用 hairline（0.5dp），
  照抄官方的 #777777 会显得又黑又粗；取等视觉重量的 #B0B0B0。
- 改完跑 :app:testDebugUnitTest。SnapshotTest 的十二张基准图要先重拍。
"""

from materialyoucolor.hct import Hct
from materialyoucolor.scheme.scheme_monochrome import SchemeMonochrome
from materialyoucolor.dynamiccolor.material_dynamic_colors import MaterialDynamicColors as M

SEED = 0xFF111111

# role -> DesignTokens 里的字段名
MAP = {
    "primary": "accent",
    "surface": "surface",
    "surfaceContainerLowest": "surface",
    "surfaceContainerLow": "surface2",
    "surfaceContainer": "surface3",
    "surfaceContainerHigh": "surface4",
    "surfaceContainerHighest": "surface4",
    "onSurface": "ink",
    "onSurfaceVariant": "ink2",
    "outlineVariant": "line",
    "outline": "line2",
}

if __name__ == "__main__":
    import sys

    seed = int(sys.argv[1], 16) if len(sys.argv) > 1 else SEED
    print("seed #%06X" % (seed & 0xFFFFFF))
    for dark in (False, True):
        scheme = SchemeMonochrome(Hct.from_int(seed), dark, 0.0)
        print("\n=== %s ===" % ("DARK" if dark else "LIGHT"))
        print("%-24s %-10s %s" % ("role", "M3", "DesignTokens"))
        for role, field in MAP.items():
            color = getattr(M, role).get_hct(scheme).to_int() & 0xFFFFFF
            print("%-24s %-10s %s" % (role, "#%06X" % color, field))