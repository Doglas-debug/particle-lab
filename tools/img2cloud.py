"""把一张图转成 3D 点云，喂给 `particlex engine cloud`。

单目图没有真三维。深度模型给的是**相对深度**（视差），所以这里做的是
"把平面立起来"——前表面能算出来，背面和侧面是它猜不到的。
想要能绕着走，只有两条路：多视角重建（要一圈照片），或者人工建模（Blender）。

四种模式，按"巨构读得出来"的优先级排：

    edge       只留边缘线。最省粒子，也最好读——建筑的棱、窗格、结构线都在边缘上。
    layer      按深度切成 N 层剪纸，层与层之间留空隙。侧着看有厚度，正面看还是原图。
    relief     连续曲面，深度直接当 z。最"立体"，但正面看就是原图本身。
    silhouette 只取前景剪影，沿 z 挤出成一块实体。适合楼、塔这类块状物。

用法：

    python tools/img2cloud.py 输入图.png -o 输出.txt --mode edge --points 8000
    python tools/img2cloud.py 输入图.png -o 输出.txt --mode layer --layers 5

输出直接丢进 `<实例根>/particleClouds/`，游戏里 `engine cloud 输出.txt`。
"""

import argparse
import os
import sys

import numpy as np
from PIL import Image

DEFAULT_MODEL = r"E:/Minecraft-Particle/_tools/models/da2-small"

# 预设色。都按"发光粒子"挑的：饱和度高、偏亮，因为渲染是加法混合，暗色叠两下就没了。
PALETTE = {
    "white":   (255, 255, 255),
    "warm":    (255, 235, 200),
    "red":     (255,  80,  80),
    "orange":  (255, 150,  60),
    "gold":    (255, 200,  90),
    "yellow":  (255, 240, 120),
    "green":   (120, 255, 140),
    "mint":    (140, 255, 210),
    "cyan":    (100, 240, 255),
    "ice":     (150, 210, 255),
    "blue":    (110, 150, 255),
    "purple":  (190, 130, 255),
    "pink":    (255, 150, 220),
    "ember":   (255, 110,  50),
    "soul":    ( 90, 200, 230),
    "amethyst":(180, 140, 255),
    "ender":   (140,  80, 255),
}


def color_name(hexish):
    """找个最近的名字，给日志用。"""
    best, dist = "?", 1e9
    for k, v in PALETTE.items():
        d = sum((a - b) ** 2 for a, b in zip(v, hexish))
        if d < dist:
            best, dist = k, d
    return best


def parse_palette(spec):
    """把 --color 解析成 (kind, a, b)。

    orig            原图颜色
    <名字>          单色
    <名字>,<名字>   按深度从 a 渐变到 b
    heat            黑 → 红 → 黄 → 白 的热图
    """
    if not spec or spec == "orig":
        return ("orig", None, None)
    if spec == "heat":
        return ("heat", None, None)
    parts = [p.strip() for p in spec.replace("/", ",").split(",") if p.strip()]

    def one(p):
        if p in PALETTE:
            return np.asarray(PALETTE[p], dtype=np.float32)
        if p.startswith("#"):
            p = p[1:]
            if len(p) != 6:
                sys.exit(f"颜色 {p} 要 6 位十六进制，如 #ff8040")
            return np.asarray([int(p[i:i + 2], 16) for i in (0, 2, 4)], dtype=np.float32)
        if p.count(":") == 2:  # 兼容 120:200:255 这种写法
            p = p.replace(":", ",")
        bits = p.split()
        if len(bits) == 3:
            return np.asarray([float(v) for v in bits], dtype=np.float32)
        sys.exit(f"不认识的颜色 {p!r}：用 --list-colors 看预设，或写 r,g,b / #rrggbb")

    if len(parts) == 1:
        return ("solid", one(parts[0]), None)
    if len(parts) == 2:
        return ("grad", one(parts[0]), one(parts[1]))
    sys.exit("--color 最多两个颜色（按深度渐变）")


# ---------------------------------------------------------------- 深度估计

def estimate_depth(image_path, model_dir=DEFAULT_MODEL, device=None):
    """返回 (rgb float32 [H,W,3] 0..1, disparity float32 [H,W]，越大越近, alpha 或 None)。"""
    import torch
    from transformers import AutoImageProcessor, AutoModelForDepthEstimation

    img = Image.open(image_path)
    # 透明背景要单独留一份：convert("RGB") 会把透明区变成纯黑，
    # 铺成粒子就是一片漆黑的光点——占着点数配额，夜里还什么都看不见。
    alpha = None
    if img.mode in ("RGBA", "LA") or (img.mode == "P" and "transparency" in img.info):
        alpha = np.asarray(img.convert("RGBA"))[..., 3].astype(np.float32) / 255.0
    img = img.convert("RGB")
    proc = AutoImageProcessor.from_pretrained(model_dir)
    model = AutoModelForDepthEstimation.from_pretrained(model_dir)

    if device is None:
        device = "cuda" if torch.cuda.is_available() else "cpu"
    model = model.to(device).eval()

    inputs = proc(images=img, return_tensors="pt").to(device)
    with torch.no_grad():
        out = model(**inputs)
    pred = torch.nn.functional.interpolate(
        out.predicted_depth.unsqueeze(1),
        size=img.size[::-1],  # PIL 是 (w,h)，torch 要 (h,w)
        mode="bicubic",
        align_corners=False,
    ).squeeze().cpu().numpy()

    rgb = np.asarray(img, dtype=np.float32) / 255.0
    return rgb, pred.astype(np.float32), alpha


def normalize01(a, lo_pct=1.0, hi_pct=99.0):
    """按分位数截断再归一化 —— 极端值会把整张图压扁成一个平面。"""
    lo, hi = np.percentile(a, [lo_pct, hi_pct])
    if hi - lo < 1e-6:
        return np.zeros_like(a)
    return np.clip((a - lo) / (hi - lo), 0.0, 1.0)


def load_depth_map(path):
    """读一张外部的深度图：白 = 近。返回 (H,W) float32。

    模型给的是"猜"的视差，深度图给的是"量"的——有真数据就该用真数据。
    8 位和 16 位都收（16 位才能存住 0.9/0.95 这种细微高差）。
    """
    img = Image.open(path)
    if img.mode in ("RGBA", "LA"):
        bg = Image.new("RGBA", img.size, (0, 0, 0, 255))
        img = Image.alpha_composite(bg, img.convert("RGBA"))
    if img.mode in ("I;16", "I;16B", "I;16L", "I"):
        # 16 位灰度：PIL 给的是 0..65535，别再除 255
        arr = np.asarray(img, dtype=np.float32) / 65535.0
    else:
        arr = np.asarray(img.convert("L"), dtype=np.float32) / 255.0
    return np.clip(arr, 0.0, 1.0)


def save_depth_map(path, disp):
    """把视差存成 16 位灰度 PNG（白 = 近），拿去别的软件里编辑或复用。"""
    d = normalize01(disp)
    out = Image.fromarray((d * 65535.0).round().astype(np.uint16), mode="I;16")
    out.save(path)


# ---------------------------------------------------------------- 采样

def grid_indices(h, w, target, coverage=1.0):
    """按目标点数挑格子步长，返回 (ys, xs)。

    coverage 是"有效像素占比"的估计：背景被剪掉后真正铺点的只是一部分，
    不预先除一下，剪完背景会比目标少一大截。
    """
    coverage = max(0.02, min(1.0, coverage))
    need = max(1.0, target / coverage)
    step = max(1, int(round(np.sqrt(h * w / need))))
    ys = np.arange(step // 2, h, step)
    xs = np.arange(step // 2, w, step)
    return ys, xs, step


def build_points(rgb, disp, mode, target, depth_range, layers,
                 bg_cut, edge_pct, color, brightness, invert_depth,
                 depth_ratio=0.30, min_lum=0.0, sat=1.0, alpha=None):
    """返回 (N,3) 坐标（米/格）、(N,3) 颜色 0..255、可选的 (N,) size 倍率。

    坐标约定与 `engine cloud` 对齐：x 右、y 上、z 朝观众；
    调用方不需要自己居中——CloudUtil 会按外接盒居中、把 y 落到地面上。
    """
    h, w = disp.shape
    # 外部深度图已经归一化过（白=近），再走一遍分位数截断会把有意留的细微高差抹平
    d = (1.0 - disp) if invert_depth else disp
    # 深度单独缩放：把图铺成一堵和它一样厚的墙没有意义，浮雕只要薄薄一层起伏
    thick = depth_range * depth_ratio

    # 背景剪裁：远处（视差小）的部分直接不要
    keep = np.ones((h, w), dtype=bool)
    if bg_cut > 0.0:
        keep &= d > bg_cut
    # 透明像素不是"背景"，是"没有东西"：留着就是一堆黑点
    if alpha is not None:
        keep &= alpha > 0.5

    if mode == "edge":
        # Sobel 梯度幅值：建筑的结构线全在梯度大的地方
        gy, gx = np.gradient(d)
        mag = np.hypot(gx * w, gy * h)  # 按像素数归一，免得宽高比影响阈值
        thresh = np.percentile(mag[keep], edge_pct) if keep.any() else 0.0
        keep &= mag >= max(thresh, 1e-6)
    elif mode == "silhouette":
        # 前景 = 深度靠前的部分，阈值取中位往上
        if keep.any():
            fg = d[keep]
            cut = np.percentile(fg, max(0.0, min(100.0, 100.0 - edge_pct)))
            keep &= d >= cut

    coverage = keep.mean()
    ys, xs, step = grid_indices(h, w, target, coverage)

    yy, xx = np.meshgrid(ys, xs, indexing="ij")
    mask = keep[yy, xx]
    yy, xx = yy[mask], xx[mask]
    if yy.size == 0:
        return np.zeros((0, 3)), np.zeros((0, 3)), None

    # 图像坐标 → 世界坐标。图像 v 向下，世界 y 向上，所以要翻。
    # 宽度归一成 depth_range 的量级，免得一张图铺成几百格宽。
    aspect = w / h
    height = depth_range
    width = height * aspect

    px = (xx / max(1, w - 1) - 0.5) * width
    py = (0.5 - yy / max(1, h - 1)) * height
    pz = d[yy, xx] * thick

    if mode == "layer":
        # 切成 N 层剪纸：每层自己的深度压平，层间拉开间隙
        lv = np.clip((d[yy, xx] * layers).astype(np.int32), 0, layers - 1)
        gap = thick * 1.2 / max(1, layers - 1)
        pz = lv.astype(np.float32) * gap
    elif mode == "silhouette":
        # 剪影挤出：同一深度的点共用同一个 z，从侧面看是一块有厚度的实体
        pz = np.round(d[yy, xx] * 3.0) / 3.0 * thick

    coords = np.stack([px, py, pz], axis=1).astype(np.float32)

    # 颜色：原图 / 单色 / 深度渐变 / 热图
    cols = rgb[yy, xx] * 255.0
    depth01 = d[yy, xx]  # 0 = 远，1 = 近
    kind, ca, cb = color
    if kind == "solid":
        # 保留原图明暗，只换色相 —— 全平涂会丢掉立体感
        lum = cols.mean(axis=1, keepdims=True) / 255.0
        cols = ca[None, :] * (0.25 + 0.75 * lum)
    elif kind == "grad":
        t = depth01[:, None]
        cols = ca[None, :] * (1.0 - t) + cb[None, :] * t
    elif kind == "heat":
        # 近 = 白热，中 = 黄，远 = 暗红
        stops = [(0.0, (60, 0, 0)), (0.45, (200, 40, 20)), (0.75, (255, 170, 40)), (1.0, (255, 255, 230))]
        cols = np.zeros((len(depth01), 3), dtype=np.float32)
        for (p0, c0), (p1, c1) in zip(stops, stops[1:]):
            m = (depth01 >= p0) & (depth01 <= p1)
            if not m.any():
                continue
            t = ((depth01[m] - p0) / max(1e-6, p1 - p0))[:, None]
            cols[m] = np.asarray(c0, np.float32)[None, :] * (1 - t) + np.asarray(c1, np.float32)[None, :] * t

    # 亮度保底：原图里的暗部（深色衣服、阴影、夜色背景）在夜里根本看不见。
    # 等比放大三通道 —— 只提亮度、不动色相和饱和度；上限 3 倍，再高就是拿噪声当颜色。
    if min_lum > 0:
        lum = cols.mean(axis=1, keepdims=True)
        need = np.clip(min_lum / np.maximum(lum, 1e-3), 1.0, 3.0)
        cols = cols * need

    # 饱和度：很多图（尤其是柔光、冷白调）整体饱和度只有 50/255，
    # 铺成光点后每一颗都在向白混，看着就是一片白。这里绕灰度轴往外推。
    # 只对"有颜色"的模式做 —— 单色和渐变本来就是设计好的颜色。
    if sat != 1.0 and kind == "orig":
        gray = cols.mean(axis=1, keepdims=True)
        cols = np.clip(gray + (cols - gray) * sat, 0, 255)

    cols = np.clip(cols * brightness, 0, 255).astype(np.uint8)

    return coords, cols, None


# ---------------------------------------------------------------- 输出

def write_cloud(path, coords, cols, sizes=None):
    """写 particleClouds 格式。不给 size —— 让游戏按实测点距自动推。"""
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        f.write("# 由 tools/img2cloud.py 生成：单目深度 → 点云\n")
        f.write(f"# {len(coords)} 个点\n")
        if sizes is None:
            for (x, y, z), (r, g, b) in zip(coords, cols):
                f.write(f"{x:.3f} {y:.3f} {z:.3f} {r} {g} {b}\n")
        else:
            for (x, y, z), (r, g, b), s in zip(coords, cols, sizes):
                f.write(f"{x:.3f} {y:.3f} {z:.3f} {r} {g} {b} {s:.3f}\n")


def main():
    if "--list-colors" in sys.argv:  # 不带图片也能查色名
        for k, v in PALETTE.items():
            print(f"  {k:<9} #{v[0]:02x}{v[1]:02x}{v[2]:02x}")
        print("  还有：orig（原图，默认）、heat（深度热图）、两个色名渐变（如 gold,purple）")
        return

    ap = argparse.ArgumentParser(description="图片 → 3D 点云（particleClouds 格式）")
    ap.add_argument("image")
    ap.add_argument("-o", "--out", required=True)
    ap.add_argument("--mode", default="edge",
                    choices=["edge", "layer", "relief", "silhouette"])
    ap.add_argument("--points", type=int, default=8000, help="目标点数（默认 8000）")
    ap.add_argument("--depth-range", type=float, default=24.0,
                    help="模型总高度（格）。巨构给 40~80，小物件给 4~8")
    ap.add_argument("--layers", type=int, default=5, help="layer 模式切几层")
    ap.add_argument("--depth-ratio", type=float, default=0.30,
                    help="厚度占高度的比例（默认 0.30）。0.05 = 薄浮雕，1.0 = 和高度一样厚")
    ap.add_argument("--bg-cut", type=float, default=0.0,
                    help="视差低于这个值的算背景丢掉（0..1，0 = 不剪）")
    ap.add_argument("--edge-pct", type=float, default=88.0,
                    help="edge 模式保留梯度最强的百分之多少")
    ap.add_argument("--color", default="orig",
                    help="染色：orig=原图（默认）/ 单色名 / 两个色名按深度渐变（如 gold,purple）/ "
                         "heat=热图 / 也可写 #ff8040 或 \"120 200 255\"。--list-colors 看全部预设")
    ap.add_argument("--list-colors", action="store_true", help="列出预设颜色名后退出")
    ap.add_argument("--tint", default=None, help="旧参数，等同 --color \"r g b\"")
    ap.add_argument("--brightness", type=float, default=1.0)
    ap.add_argument("--sat", type=float, default=1.0,
                    help="饱和度倍率（只对 --color orig 生效）。原图偏白、铺成光点后看不出颜色时给 1.5~2.5")
    ap.add_argument("--min-lum", type=float, default=0.0,
                    help="亮度保底（0..1，0 = 不动）。原图暗部太多、夜里看不见时给 0.35~0.5，"
                         "会等比提亮但不改色相，最多 3 倍")
    ap.add_argument("--invert-depth", action="store_true",
                    help="深度图是近白远黑时加这个")
    ap.add_argument("--depth", default=None,
                    help="外部深度图（白=近）。给了就不跑深度模型，直接拿它当 z。")
    ap.add_argument("--save-depth", default=None,
                    help="把估出来的深度另存成 16 位灰度 PNG（白=近），可复用或拿去修")
    ap.add_argument("--model", default=DEFAULT_MODEL)
    args = ap.parse_args()

    if args.list_colors:
        for k, v in PALETTE.items():
            print(f"  {k:<9} #{v[0]:02x}{v[1]:02x}{v[2]:02x}")
        return

    if not os.path.exists(args.image):
        sys.exit(f"找不到图片：{args.image}")

    color = parse_palette(args.tint.replace(",", " ") if args.tint else args.color)

    print(f"读 {args.image} …")
    if args.depth:
        # 外部深度图：不跑模型，颜色照原图取
        img = Image.open(args.image)
        alpha = None
        if img.mode in ("RGBA", "LA") or (img.mode == "P" and "transparency" in img.info):
            alpha = np.asarray(img.convert("RGBA"))[..., 3].astype(np.float32) / 255.0
        rgb = np.asarray(img.convert("RGB"), dtype=np.float32) / 255.0
        disp = load_depth_map(args.depth)
        if disp.shape != rgb.shape[:2]:
            sys.exit(f"深度图尺寸 {disp.shape[::-1]} 和图片 {rgb.shape[1::-1]} 不一致，"
                     f"先把深度图缩放到图片尺寸")
        # 外部深度图已经是 0..1 的白=近，上面 build_points 不再归一化
        disp = np.clip(disp, 0.0, 1.0)
        print(f"  {rgb.shape[1]}×{rgb.shape[0]}，深度来自 {args.depth}")
    else:
        rgb, disp, alpha = estimate_depth(args.image, args.model)
        print(f"  {disp.shape[1]}×{disp.shape[0]}，视差 {disp.min():.2f}..{disp.max():.2f}"
              + ("，有透明通道（透明像素丢掉）" if alpha is not None else ""))
        if args.save_depth:
            save_depth_map(args.save_depth, disp)
            print(f"  深度图另存 {args.save_depth}")
        # 模型出的是原始视差，数值范围随图变；按分位数拉成 0..1 再交给 build_points
        disp = normalize01(disp)

    coords, cols, sizes = build_points(
        rgb, disp, args.mode, args.points, args.depth_range, args.layers,
        args.bg_cut, args.edge_pct, color, args.brightness, args.invert_depth,
        args.depth_ratio, args.min_lum, args.sat, alpha,
    )
    if len(coords) == 0:
        sys.exit("一个点都没留下 —— 把 --bg-cut 调小，或换 --mode")

    write_cloud(args.out, coords, cols, sizes)

    w = coords[:, 0].ptp() if len(coords) > 1 else 0
    h = coords[:, 1].ptp() if len(coords) > 1 else 0
    d = coords[:, 2].ptp() if len(coords) > 1 else 0
    print(f"写 {args.out}：{len(coords)} 点，外接 {w:.1f}×{h:.1f}×{d:.1f} 格")


if __name__ == "__main__":
    main()
