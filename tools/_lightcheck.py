"""光点判据：从一张游戏截图里量出「光点像不像光」。

判据（都是可测量的，不靠嘴说）：

1. 无暗环  ring_violation —— 单个孤立光点，从中心往外采样亮度，必须单调不增。
   出现「亮-暗-亮」就是 alpha 混合留下的灰圈，分数越高越糟（0 最好）。
2. 不过曝  white_frac —— 亮部里接近纯白且几乎无饱和的像素占比。越高说明越像一坨白漆。
3. 有层次  falloff —— 从峰值降到 10% 所需的半径跨度（以峰值的半高半径为单位）。
   太小 = 硬边圆点，太大 = 糊。
4. 大小一致 size_cv —— 孤立光点半高直径的变异系数（标准差/均值）。
5. 圆度    roundness —— 孤立光点半高面积与外接框面积之比，1.0 = 正方形，0.785 = 正圆。

用法: python tools/_lightcheck.py 截图.png [截图2.png ...]
"""
import sys
import math
from PIL import Image

THRESH_RATIO = 0.30      # 相对画面峰值亮度取阈值找光点
MIN_AREA = 12
MAX_AREA = 900
MAX_ASPECT = 2.2


def lum(px):
    return 0.299 * px[0] + 0.587 * px[1] + 0.114 * px[2]


def analyse(path):
    im = Image.open(path).convert("RGB")
    w, h = im.size
    # 只取画面中心 70%，避开快捷栏和边缘 HUD
    x0, y0 = int(w * 0.15), int(h * 0.12)
    x1, y1 = int(w * 0.85), int(h * 0.82)
    crop = im.crop((x0, y0, x1, y1))
    cw, ch = crop.size
    px = crop.load()

    L = [[lum(px[x, y]) for x in range(cw)] for y in range(ch)]
    peak = max(max(row) for row in L)
    if peak < 20:
        return {"peak": peak, "blobs": 0}

    thr = peak * THRESH_RATIO
    seen = [[False] * cw for _ in range(ch)]
    blobs = []
    for sy in range(ch):
        for sx in range(cw):
            if seen[sy][sx] or L[sy][sx] < thr:
                continue
            stack = [(sx, sy)]
            seen[sy][sx] = True
            pts = []
            while stack:
                cx, cy = stack.pop()
                pts.append((cx, cy))
                for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
                    nx, ny = cx + dx, cy + dy
                    if 0 <= nx < cw and 0 <= ny < ch and not seen[ny][nx] and L[ny][nx] >= thr:
                        seen[ny][nx] = True
                        stack.append((nx, ny))
            if MIN_AREA <= len(pts) <= MAX_AREA:
                xs = [p[0] for p in pts]
                ys = [p[1] for p in pts]
                bw = max(xs) - min(xs) + 1
                bh = max(ys) - min(ys) + 1
                if max(bw, bh) / max(1, min(bw, bh)) <= MAX_ASPECT:
                    blobs.append(pts)

    # 亮部统计
    bright = []
    white = 0
    for y in range(ch):
        for x in range(cw):
            if L[y][x] >= 180:
                bright.append((x, y))
                r, g, b = px[x, y]
                if min(r, g, b) >= 235:
                    white += 1

    results = []
    for pts in blobs[:80]:
        cx = sum(p[0] for p in pts) / len(pts)
        cy = sum(p[1] for p in pts) / len(pts)
        maxr = int(max(math.hypot(p[0] - cx, p[1] - cy) for p in pts)) + 4
        profile = []
        for r in range(maxr + 1):
            vals = []
            for y in range(max(0, int(cy - r - 1)), min(ch, int(cy + r + 2))):
                for x in range(max(0, int(cx - r - 1)), min(cw, int(cx + r + 2))):
                    d = math.hypot(x - cx, y - cy)
                    if r - 0.5 <= d < r + 0.5:
                        vals.append(L[y][x])
            profile.append(sum(vals) / len(vals) if vals else 0.0)
        p0 = profile[0]
        if p0 < thr:
            continue
        # 单调性：允许 ±2 的噪声
        viol = 0
        worst = 0.0
        run_min = p0
        for i in range(1, len(profile)):
            if profile[i] > run_min + 2.0:
                viol += 1
                worst = max(worst, profile[i] - run_min)
            run_min = min(run_min, profile[i])
        # 半高半径
        half = p0 * 0.5
        r50 = 0
        for i in range(1, len(profile)):
            if profile[i] < half:
                r50 = i
                break
        r10 = len(profile) - 1
        for i in range(r50 + 1, len(profile)):
            if profile[i] < p0 * 0.10:
                r10 = i
                break
        # 阈值半径（找光点用的那个阈值），用来算圆度
        rthr = len(profile) - 1
        for i in range(1, len(profile)):
            if profile[i] < thr:
                rthr = i
                break
        results.append({
            "peak": p0,
            "r50": r50,
            "falloff": (r10 - r50) / max(1, r50),
            "viol": viol,
            "worst": worst,
            "round": len(pts) / max(1.0, math.pi * rthr * rthr),
        })

    if not results:
        return {"peak": peak, "blobs": 0}

    def med(key):
        vals = sorted(r[key] for r in results)
        return vals[len(vals) // 2]

    d50 = [r["r50"] * 2 for r in results]
    mean = sum(d50) / len(d50)
    var = sum((d - mean) ** 2 for d in d50) / len(d50)
    return {
        "peak": round(peak, 1),
        "blobs": len(results),
        "radius": round(med("r50"), 1),
        "ring": round(med("viol"), 2),
        "ring_worst": round(med("worst"), 1),
        "falloff": round(med("falloff"), 2),
        "round": round(med("round"), 2),
        "size_cv": round(math.sqrt(var) / mean, 2) if mean else 0,
        "white_frac": round(white / len(bright), 3) if bright else 0,
        "bright_px": len(bright),
    }


for path in sys.argv[1:]:
    print(path.split("/")[-1], analyse(path))