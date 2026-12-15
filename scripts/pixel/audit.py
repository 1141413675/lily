import numpy as np, sys
from PIL import Image
from pixgrid import PAL, RGB
SET = set(RGB.values())

def audit(path):
    a = np.array(Image.open(path).convert("RGBA"))
    m = a[:,:,3] > 0
    cols = set(map(tuple, a[:,:,:3][m].tolist()))
    bad = cols - SET
    # 抗锯齿检测：任意两个相邻像素的颜色差是否落在色板之外（这里色板约束已保证）
    # 斜边步进统计：逐行取 mask 左/右边界，看水平位移分布
    runs = []
    prev = None
    for y in range(m.shape[0]):
        xs = np.flatnonzero(m[y])
        if not len(xs): prev = None; continue
        cur = (xs[0], xs[-1])
        if prev:
            for d in (cur[0]-prev[0], cur[1]-prev[1]):
                if d: runs.append(abs(d))
        prev = cur
    from collections import Counter
    c = Counter(runs)
    print(f"{path}")
    print(f"  尺寸 {a.shape[1]}x{a.shape[0]}  不透明像素 {m.sum()}")
    print(f"  用色 {len(cols)} / 色板上限 24")
    print(f"  越界色 {len(bad)} 个 {sorted(bad)[:4]}")
    ok2 = c.get(2,0)
    tot = sum(c.values())
    print(f"  斜边水平位移分布 {dict(sorted(c.items())[:6])}")
    print(f"  其中 2px/1行（标准 2:1 阶梯）占比 {ok2}/{tot} = {ok2/tot*100:.1f}%")

for p in sys.argv[1:]:
    audit(p)
