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


# ---------------------------------------------------------------- 深度估计

def estimate_depth(image_path, model_dir=DEFAULT_MODEL, device=None):
    """返回 (rgb float32 [H,W,3] 0..1, disparity float32 [H,W]，越大越近)。"""
    import torch
    from transformers import AutoImageProcessor, AutoModelForDepthEstimation

    img = Image.open(image_path).convert("RGB")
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
    return rgb, pred.astype(np.float32)


def normalize01(a, lo_pct=1.0, hi_pct=99.0):
    """按分位数截断再归一化 —— 极端值会把整张图压扁成一个平面。"""
    lo, hi = np.percentile(a, [lo_pct, hi_pct])
    if hi - lo < 1e-6:
        return np.zeros_like(a)
    return np.clip((a - lo) / (hi - lo), 0.0, 1.0)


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
                 bg_cut, edge_pct, tint, brightness, invert_depth,
                 depth_ratio=0.30):
    """返回 (N,3) 坐标（米/格）、(N,3) 颜色 0..255、可选的 (N,) size 倍率。

    坐标约定与 `engine cloud` 对齐：x 右、y 上、z 朝观众；
    调用方不需要自己居中——CloudUtil 会按外接盒居中、把 y 落到地面上。
    """
    h, w = disp.shape
    d = 1.0 - normalize01(disp) if invert_depth else normalize01(disp)
    # 深度单独缩放：把图铺成一堵和它一样厚的墙没有意义，浮雕只要薄薄一层起伏
    thick = depth_range * depth_ratio

    # 背景剪裁：远处（视差小）的部分直接不要
    keep = np.ones((h, w), dtype=bool)
    if bg_cut > 0.0:
        keep &= d > bg_cut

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

    # 颜色：取原图，可选染成单色
    cols = (rgb[yy, xx] * 255.0)
    if tint is not None:
        lum = cols.mean(axis=1, keepdims=True) / 255.0
        cols = np.asarray(tint, dtype=np.float32)[None, :] * lum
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
    ap.add_argument("--tint", default=None, help="统一染色，如 120,200,255")
    ap.add_argument("--brightness", type=float, default=1.0)
    ap.add_argument("--invert-depth", action="store_true",
                    help="深度图是近白远黑时加这个")
    ap.add_argument("--model", default=DEFAULT_MODEL)
    args = ap.parse_args()

    if not os.path.exists(args.image):
        sys.exit(f"找不到图片：{args.image}")

    tint = None
    if args.tint:
        tint = [float(v) for v in args.tint.split(",")]
        if len(tint) != 3:
            sys.exit("--tint 要三个数，如 120,200,255")

    print(f"读 {args.image} …")
    rgb, disp = estimate_depth(args.image, args.model)
    print(f"  {disp.shape[1]}×{disp.shape[0]}，视差 {disp.min():.2f}..{disp.max():.2f}")

    coords, cols, sizes = build_points(
        rgb, disp, args.mode, args.points, args.depth_range, args.layers,
        args.bg_cut, args.edge_pct, tint, args.brightness, args.invert_depth,
        args.depth_ratio,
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
