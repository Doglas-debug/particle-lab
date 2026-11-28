# -*- coding: utf-8 -*-
"""生成器方块贴图：32×256 的八帧竖条（cutout，透明度必须二值）。

环带部分与 v3（.tmp/make_block_texture_v3.py）逐像素相同；这里只多画「环心那块透明处」。
用法：

    python tools/make_block_texture.py                    # 只出候选稿到 .tmp/textures，不动游戏里的贴图
    python tools/make_block_texture.py --apply sparks     # 把指定候选写进 mod 的资源目录（旧的先备份）
    python tools/make_block_texture.py --check            # 关掉环心装饰后，与游戏里现在的贴图逐像素比对

候选（环带都不动）：
    none     只有环（v3 原样），环心整块透空
    sparks   环心光点：三颗亮点绕环心转、亮度轮流变，中心仍然透空
    star     星芒：环心一个四角星，主臂与斜角交替变亮
    both     小星芒 + 两颗环绕的光点

透明是二值的（cutout）：要么全透、要么全实。「变暗」只能换颜色，不能降透明度；
「消失」只能是那一帧这个像素 alpha=0。
"""
import argparse
import math
import os
import random
import shutil

from PIL import Image

S = 32
FRAMES = 8
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
TEX_PATH = os.path.join(ROOT, "mod", "src", "main", "resources", "assets", "particle-lab",
                        "textures", "block", "particle_block.png")
PREVIEW_DIR = os.path.join(ROOT, ".tmp", "textures")
PREVIEW_BG = (70, 70, 74)
PREVIEW_BG_ALT = (76, 76, 80)

CLEAR = (0, 0, 0, 0)
DEEP = (26, 20, 38)
MID = (78, 62, 108)
LIGHT = (140, 118, 182)
EDGE = (12, 9, 18)
CX = CY = 15.5

# 环心的光点：亮 → 暗 四档，都在环带那套紫 / 冷白里取色
SPARK_LEVELS = ((236, 246, 255), (168, 206, 255), (132, 146, 222), (96, 88, 164))
SPARK_TAIL = (104, 92, 170)

VARIANTS = ("none", "sparks", "star", "both")


def lerp(a, b, t):
    return a + (b - a) * t


def mix(c1, c2, t):
    return tuple(int(round(lerp(a, b, t))) for a, b in zip(c1, c2))


def ring_radius(x, y):
    return math.hypot(x - CX, y - CY)


def slot_mask(angle, r):
    """环上四个径向开槽（每 90° 一个），位置固定 —— 那是「机器」的结构，不该跟着动。"""
    a = angle % (math.pi / 2)
    if abs(a - math.pi / 4) < math.radians(7.0) and 9.2 < r < 12.8:
        return False
    return True


def ring_frame(idx):
    """v3 的环，原样搬过来（去掉了没用的 ImageDraw）。"""
    img = Image.new("RGBA", (S, S), CLEAR)
    px = img.load()
    phase = idx / FRAMES

    for y in range(S):
        for x in range(S):
            cx = min(x, S - 1 - x)
            cy = min(y, S - 1 - y)
            if cx + cy < 3.4:
                continue
            r = ring_radius(x, y)
            if r < 8.6 or r > 13.4:
                continue
            ang = math.atan2(y - CY, x - CX)
            if not slot_mask(ang, r):
                continue
            t = (r - 8.6) / (13.4 - 8.6)
            shade = math.sin(t * math.pi) * 0.85 + 0.15
            stripe = 0.5 + 0.5 * math.sin(ang * 12.0 + phase * math.pi * 2)
            lum = 0.35 + 0.45 * shade + 0.12 * stripe
            px[x, y] = mix(DEEP, LIGHT, max(0.0, min(1.0, lum))) + (255,)

    for y in range(S):
        for x in range(S):
            if px[x, y][3] == 0:
                continue
            edge = False
            for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
                nx, ny = x + dx, y + dy
                if 0 <= nx < S and 0 <= ny < S and px[nx, ny][3] == 0:
                    edge = True
                    break
            if edge:
                px[x, y] = EDGE + (255,)

    start = phase * 2 * math.pi
    for y in range(S):
        for x in range(S):
            if px[x, y][3] == 0:
                continue
            ang = math.atan2(y - CY, x - CX)
            delta = (ang - start + math.pi) % (2 * math.pi) - math.pi
            if abs(delta) < math.radians(24):
                k = 0.65 * (1.0 - abs(delta) / math.radians(24))
                r0, g0, b0, a0 = px[x, y]
                px[x, y] = (int(min(255, r0 + 150 * k)),
                            int(min(255, g0 + 168 * k)),
                            int(min(255, b0 + 205 * k)), a0)

    for k in range(4):
        ang = phase * 2 * math.pi + k * math.pi / 2
        gx = CX + math.cos(ang) * 11.2
        gy = CY + math.sin(ang) * 11.2
        for dx, dy, col in ((0, 0, (225, 240, 255)), (1, 0, (150, 200, 255)), (0, 1, (150, 200, 255))):
            xx, yy = round(gx) + dx, round(gy) + dy
            if 0 <= xx < S and 0 <= yy < S and px[xx, yy][3] != 0:
                px[xx, yy] = col + (255,)

    rng = random.Random(idx * 7 + 3)
    for _ in range(10):
        a = rng.random() * 2 * math.pi
        rr = 9.4 + rng.random() * 3.4
        xx, yy = round(CX + math.cos(a) * rr), round(CY + math.sin(a) * rr)
        if 0 <= xx < S and 0 <= yy < S and px[xx, yy][3] != 0:
            r0, g0, b0, _ = px[xx, yy]
            px[xx, yy] = (min(255, r0 + 60), min(255, g0 + 70), min(255, b0 + 90), 255)

    return img


# ------------------------------------------------------------------ 环心

def put(px, x, y, rgb):
    if 0 <= x < S and 0 <= y < S:
        px[x, y] = rgb + (255,)


def block2(px, gx, gy, rgb):
    """以 (gx, gy) 为中心的 2×2 实心点。2 像素是刻意的：1 像素的点在远处一级 mipmap
    里 alpha 被摊到 1/16，低于 cutout 的阈值，直接消失。"""
    x0, y0 = math.floor(gx - 0.5), math.floor(gy - 0.5)
    for x in (x0, x0 + 1):
        for y in (y0, y0 + 1):
            put(px, x, y, rgb)


def draw_sparks(px, idx, count, radius):
    """几颗光点绕环心转：一个循环转半圈（每帧 22.5°，步子小，插值时不会拖成两个影子），
    身后留一像素的尾，亮度四档轮流 —— 看起来是「有东西在环心里飘」。"""
    phase = idx / FRAMES
    for k in range(count):
        ang = phase * math.pi + k * 2 * math.pi / count
        tail = ang - math.pi / 6
        put(px, round(CX + math.cos(tail) * radius), round(CY + math.sin(tail) * radius), SPARK_TAIL)
        block2(px, CX + math.cos(ang) * radius, CY + math.sin(ang) * radius,
               SPARK_LEVELS[(idx + k) % len(SPARK_LEVELS)])


def draw_star(px, idx, arm, bulge=True):
    """四角星（粒子图标那种 ✦）。

    贴图是 32 像素，中心落在四个像素的交界上。主臂占两列 / 两行，其中一列两头各短一格：
    尖端于是收成一个像素，整体是「转 90° 不变」的斜刃星 —— 两列等长的话就是一个医疗十字。
    arm 是长的那一臂从中心数出去几格（半像素计）。四个斜角的鼓包与末端交替变亮，四帧一个来回。
    """
    tip_hi = idx % 4 in (1, 2)
    bulge_hi = idx % 4 in (2, 3)

    def color(off):
        if off <= 0.5:
            return (250, 252, 255)
        if off <= 1.5:
            return (214, 232, 255)
        if off <= arm - 1.0:
            return (168, 150, 224)
        return (196, 180, 240) if tip_hi else (116, 98, 176)

    # 长的一列 x=15、短的一列 x=16；长的一行 y=15、短的一行 y=16。转 90° 后互相对应。
    for y in range(15 - arm, 17 + arm):
        put(px, 15, y, color(abs(y - CY)))
        put(px, y, 15, color(abs(y - CY)))
    for y in range(16 - arm, 16 + arm):
        put(px, 16, y, color(abs(y - CY)))
        put(px, y, 16, color(abs(y - CY)))

    if bulge:
        bcol = (214, 232, 255) if bulge_hi else (96, 80, 160)
        for x, y in ((13, 14), (14, 13), (18, 14), (17, 13), (13, 17), (14, 18), (18, 17), (17, 18)):
            put(px, x, y, bcol)


def draw_center(px, idx, variant):
    if variant == "sparks":
        draw_sparks(px, idx, 3, 5.0)
    elif variant == "star":
        draw_star(px, idx, 5)
    elif variant == "both":
        draw_star(px, idx, 3, bulge=False)
        draw_sparks(px, idx, 2, 6.2)


def frame(idx, variant):
    img = ring_frame(idx)
    draw_center(img.load(), idx, variant)
    return img


def frames_of(variant):
    return [frame(i, variant) for i in range(FRAMES)]


def strip_of(variant):
    strip = Image.new("RGBA", (S, S * FRAMES), CLEAR)
    for i, f in enumerate(frames_of(variant)):
        strip.paste(f, (0, i * S))
    return strip


def sheet_of(variant, scale=8):
    """八帧横排、放大、衬在石头灰上：透明处看得到底色，才是游戏里的样子。"""
    sheet = Image.new("RGBA", (S * scale * FRAMES, S * scale), PREVIEW_BG + (255,))
    px = sheet.load()
    for y in range(S * scale):
        for x in range(S * scale * FRAMES):
            if ((x // (scale * 2)) + (y // (scale * 2))) % 2 == 0:
                px[x, y] = PREVIEW_BG_ALT + (255,)
    for i, f in enumerate(frames_of(variant)):
        big = f.resize((S * scale, S * scale), Image.NEAREST)
        sheet.paste(big, (i * S * scale, 0), big)
    return sheet


def gif_of(variant, scale=6):
    """动图：每帧 300 毫秒，等于 .mcmeta 里 frametime=6 tick。"""
    out = []
    for f in frames_of(variant):
        bg = Image.new("RGBA", (S * scale, S * scale), PREVIEW_BG + (255,))
        big = f.resize((S * scale, S * scale), Image.NEAREST)
        bg.paste(big, (0, 0), big)
        out.append(bg.convert("P", palette=Image.ADAPTIVE, colors=64))
    path = os.path.join(PREVIEW_DIR, "v4_%s.gif" % variant)
    out[0].save(path, save_all=True, append_images=out[1:], duration=300, loop=0)
    return path


def alpha_bytes(img):
    """逐像素的 alpha（字节串）。不用 getdata：Pillow 14 起会删掉它。"""
    return img.getchannel("A").tobytes()


def same_pixels(a, b):
    return a.mode == b.mode and a.size == b.size and a.tobytes() == b.tobytes()


def main():
    ap = argparse.ArgumentParser(description="生成器方块贴图")
    ap.add_argument("--apply", choices=VARIANTS, help="把这个候选写进 mod 的资源目录")
    ap.add_argument("--check", action="store_true", help="环带与游戏里现在的贴图逐像素比对")
    args = ap.parse_args()

    os.makedirs(PREVIEW_DIR, exist_ok=True)

    for v in VARIANTS:
        strip_of(v).save(os.path.join(PREVIEW_DIR, "v4_%s_strip.png" % v))
        sheet_of(v).save(os.path.join(PREVIEW_DIR, "v4_%s_sheet.png" % v))
        if v != "none":
            gif_of(v)

    if args.check:
        live = Image.open(TEX_PATH).convert("RGBA")
        ok = all(same_pixels(live.crop((0, i * S, S, (i + 1) * S)), f)
                 for i, f in enumerate(frames_of("none")))
        print("环带与现有贴图逐像素一致:" , ok)
        return

    for v in VARIANTS:
        alphas = set()
        for f in frames_of(v):
            alphas.update(alpha_bytes(f))
        assert alphas <= {0, 255}, (v, alphas)
        covered = alpha_bytes(frame(0, v)).count(255)
        print("%-7s 覆盖率 %.1f%%  候选稿 .tmp/textures/v4_%s_sheet.png" % (v, covered * 100.0 / (S * S), v))

    if args.apply:
        if os.path.exists(TEX_PATH):
            shutil.copyfile(TEX_PATH, os.path.join(PREVIEW_DIR, "particle_block_prev.png"))
        strip_of(args.apply).save(TEX_PATH)
        print("已写入", TEX_PATH, "（候选", args.apply, "；旧图备份在 .tmp/textures/particle_block_prev.png）")


if __name__ == "__main__":
    main()
