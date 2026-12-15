# 按 docs/world/pixel-spec.md 的硬规则画像素：128px/米、2:1、24 色、1px 线、无渐变
import math, numpy as np
from PIL import Image

PAL = {
 "墨":"2B2129","影":"4A5364","草":"7FAE5C","草暗":"79A858",
 "路":"8B8780","路暗":"767268","砖":"CDC2AC","砖暗":"AEA391",
 "墙":"F0E6CE","墙j":"D3C4A6","墙i":"B2A38A",
 "屋顶":"A75C46","顶j":"C4805E","顶i":"86483A",
 "木":"8A5A3C","木暗":"6A422A","木亮":"A87752",
 "玻":"7FA4B8","框":"57453A","金属":"4A4D57",
 "叶":"4E8448","叶暗":"3C6A3B","水":"8FBDC6",
 "肤":"F0C9A8","肤暗":"D3A984","发":"7A4B33","发亮":"9C6647",
 "衣":"6E8FA8","衣暗":"54738C","裤":"4C4A5A","鞋":"3A3230",
}
RGB = {k: tuple(int(v[i:i+2], 16) for i in (0, 2, 4)) for k, v in PAL.items()}
SET = set(RGB.values())

PX = 128          # 1 米 = 128 px
TX, TY = PX, PX//2  # 1 米格投影 128 x 64
class Grid:
    def __init__(s, w, h, ox, oy):
        s.a = np.zeros((h, w, 4), np.uint8); s.OX, s.OY = ox, oy
        s.w, s.h = w, h
    def p(s, i, j, z=0.0):
        return (round(s.OX + (i-j)*TX/2), round(s.OY + (i+j)*TY/2 - z*PX))
    def poly(s, pts, col):
        a = s.a; ys = [p[1] for p in pts]
        for y in range(int(min(ys)), int(max(ys))+1):
            xs = []
            for k in range(len(pts)):
                (x1,y1),(x2,y2) = pts[k], pts[(k+1) % len(pts)]
                if y1 == y2: continue
                lo, hi = min(y1,y2), max(y1,y2)
                if lo <= y+0.5 < hi:
                    xs.append(x1 + (y+0.5-y1)/(y2-y1)*(x2-x1))
            xs.sort()
            for m in range(0, len(xs)-1, 2):
                a[y, int(round(xs[m])):int(round(xs[m+1])), :3] = col
                a[y, int(round(xs[m])):int(round(xs[m+1])), 3] = 255
    def box(s, i, j, w, d, h, z=0.0, top=None, left=None, right=None, line=None):
        top = top or RGB["木亮"]; left = left or RGB["木"]; right = right or RGB["木暗"]
        # 远面先画：j 面（左前）、i 面（右前）、顶面
        s.poly([s.p(i,j+d,z), s.p(i+w,j+d,z), s.p(i+w,j+d,z+h), s.p(i,j+d,z+h)], left)
        s.poly([s.p(i+w,j,z), s.p(i+w,j+d,z), s.p(i+w,j+d,z+h), s.p(i+w,j,z+h)], right)
        s.poly([s.p(i,j,z+h), s.p(i+w,j,z+h), s.p(i+w,j+d,z+h), s.p(i,j+d,z+h)], top)
        if line:
            for pts in ([s.p(i,j+d,z), s.p(i+w,j+d,z)], [s.p(i+w,j,z), s.p(i+w,j+d,z)]):
                s.line2to1(pts[0], pts[1], line)
    def line2to1(s, p1, p2, col):
        # 只允许 (2,1) 或 (0,1) 步进
        x1,y1 = p1; x2,y2 = p2
        dx, dy = x2-x1, y2-y1
        if dx == 0:
            for y in range(min(y1,y2), max(y1,y2)): s.a[y, x1, :3] = col; s.a[y, x1, 3] = 255
            return
        n = abs(dx)//2
        for k in range(n+1):
            x = x1 + (2*k if dx > 0 else -2*k)
            y = round(y1 + dy*k/n)
            for xx in (x, x-1 if dx>0 else x+1):
                if 0 <= xx < s.w: s.a[y, xx, :3] = col; s.a[y, xx, 3] = 255
    def outline(s, col=RGB["墨"]):
        m = s.a[:,:,3] > 0
        n = np.zeros_like(m)
        for ax, sh in ((0,1),(0,-1),(1,1),(1,-1)):
            n |= np.roll(m, sh, axis=ax)
        edge = m & ~n
        s.a[edge] = (*col, 255)
    def shadow(s, i, j, w, d, col=None, dz=0.0):
        col = col or RGB["墨"]
        s.poly([s.p(i+0.18,j+0.30,dz), s.p(i+w+0.18,j+0.30,dz), s.p(i+w+0.18,j+d+0.30,dz), s.p(i+0.18,j+d+0.30,dz)], col)
    def save(s, path, x4=True):
        im = Image.fromarray(s.a)
        im.save(path)
        if x4: im.resize((im.width*4, im.height*4), Image.NEAREST).save(path.replace(".png","@4x.png"))
        return im
