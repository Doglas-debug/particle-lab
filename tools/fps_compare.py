#!/usr/bin/env python3
"""量 engine range 的单帧收益。

前提：游戏在跑、DebugServer 开着（默认 127.0.0.1:25580）、玩家在一个空世界里。
做法：把生成中心放到眼位正前方 40 格，铺 nebula 2048（=16384 颗，等于 cap），
只改 engine range，逐档采 frameMs 的中位。

为什么用 frameMs 不用 fps：窗口失焦（比如锁屏）时 Minecraft 把帧率压到 30，
fps 被上限吃平，而 frameMs（mc.getFrameTimeNs）量的是构帧本身的工作量。

用法：python tools/fps_compare.py
"""

import json
import statistics
import time
import urllib.request

BASE = "http://127.0.0.1:25580"


def http(path, data=None, method=None):
    r = urllib.request.Request(BASE + path, data=data, method=method)
    with urllib.request.urlopen(r, timeout=10) as x:
        return x.read().decode("utf-8", "replace")


def stats():
    return json.loads(http("/stats"))


def cmd(cmds):
    return http("/cmd", "\n".join(cmds).encode("utf-8"), "POST")


def sample(n=10, gap=0.35):
    fm = []
    last = None
    for _ in range(n):
        last = stats()
        fm.append(last["frameMs"])
        time.sleep(gap)
    return statistics.median(fm), min(fm), max(fm), last["suspended"], last["engineParticles"]


def apply(cmdline, wait=1.2):
    cmd(["particlex " + cmdline])
    time.sleep(wait)


print("清场", cmd(["particlex engine clear all"]))
time.sleep(1.2)
print("空场基线:", ["%.2f" % x for x in sample()[:1]])

print("\n铺星云 2048（=16384 颗）:", cmd(["particlex engine nebula 2048 3"]))
time.sleep(2.5)
print("BBOX:", cmd(["particlex engine bbox"]))
time.sleep(0.6)

levels = ["off", "38 39", "42 43", "46 47", "52 53", "20 21"]
rows = []
for rnd in range(2):
    for lv in levels:
        apply("engine range " + lv)
        med, lo, hi, susp, eng = sample()
        rows.append((lv, med, lo, hi, susp, eng))
        print("第%d轮 range %-6s frameMs %5.2f (%4.2f~%4.2f) 挂起 %6d / %6d  %5.1f%%"
              % (rnd + 1, lv, med, lo, hi, susp, eng, 100.0 * susp / max(eng, 1)))

apply("engine range off")
apply("engine clear all")
print("\n=== 中位 ===")
seen = {}
for lv, med, lo, hi, susp, eng in rows:
    seen.setdefault(lv, []).append((med, susp, eng))
for lv, vs in seen.items():
    med = statistics.median([v[0] for v in vs])
    susp = vs[-1][1]
    eng = vs[-1][2]
    print("range %-6s frameMs %5.2f   挂起 %6d/%6d (%5.1f%%)"
          % (lv, med, susp, eng, 100.0 * susp / max(eng, 1)))