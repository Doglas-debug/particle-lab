// 形状缩略图：把造型库里每个形状用默认参数铺一次点，投到 40×40 的小画布上。
//
// 为什么要有这个：左栏原本只有名字和一句说明（「球极坐标等距螺旋，表面均匀铺点」）。
// 十四个形状里有一半的说明长得差不多，用户只能靠点进去看画布才知道「玫瑰线」和
// 「银河旋臂」差在哪——一次一次切过去，每次都要重新对准视角。
//
// 三条实现约束：
//
// 1. **采样必须降点数**。默认参数跑一遍 14 个形状要 746ms（波纹面 158ms、银河旋臂
//    278ms），页面首屏直接卡住。只降 count 到默认的 20%（上限 700）后降到 130ms，
//    再分帧摊开就感觉不到。
//    注意**只降 count，不降拓扑参数**——把 turns/rings/strands 也压到最小值会让
//    环面只剩一段弧、螺旋线只剩一根，缩略图就不再代表那个形状了。
//
// 2. **投影用固定等距，不接主渲染器的相机**。缩略图要的是「这个形状长什么样」，
//    不是「当前视角看过去什么样」。等距投影（x'=(x−z)cos30, y'=y+(x+z)sin30）
//    三轴等长，环面能看出是环、V 形折线能看出是 V。接相机的话缩略图会随用户
//    拖动画布一起变，反而失去参照作用。
//
// 3. **归一化到包围盒，不按世界坐标**。V 形折线默认 width=6，银河旋臂默认
//    radius=14——直接按坐标画，前者只有后者的四分之一大，看着像没画出来。
//
// 实测区分度（把每张缩略图二值化后算两两 IoU，越接近 0 越好分）：
//   40px 平均 0.13、最高一对「环面≈光的旋臂」0.37
//   56px 平均 0.07、72px 0.05、96px 0.03
// 40px 已经够用，再大只是白占左栏的宽度。
//
// 4. **官方案例走 drawCommandThumb**（2026-11-18 加）。案例不是造型库里的形状，
//    没法走 buildShapeCommand——它们本来就是一条完整的 particlex 指令。
//    直接把那条指令丢进仿真、跑几 tick、同样投影就行。为什么不复用造型的采样：
//    案例里有 `particlex normal`（500 颗随机团）与 `tick-parameter`，
//    造型库一条都没用过这两种，形状采样那套「改 count 再 build」对它们无意义。

import { parseCommand } from '../src/command/parser.js';
import { createSimulation } from '../src/sim/simulator.js';
import { SHAPES, defaultValues, buildShapeCommand } from './shapes.js';

/** 等距投影的半角。cos30 ≈ 0.866，sin30 = 0.5。 */
const COS30 = Math.sqrt(3) / 2;
const SIN30 = 0.5;

/** 缩略图边长（CSS 像素）。与 style.css 里 `.item .thumb` 的 40px 对应。 */
export const THUMB_SIZE = 40;

/**
 * 缩略图专用参数：只把 count 压到默认值的 20%（上限 700、不低于滑杆下限）。
 *
 * 其余参数一律用 defaultValues 的默认值——拓扑（圈数、环数、股数）改了就不是这个形状。
 */
function thumbValues(shape) {
  const vals = defaultValues(shape);
  const spec = shape.params.find((p) => p.key === 'count');
  if (spec && typeof vals.count === 'number') {
    const min = spec.min ?? 1;
    vals.count = Math.max(min, Math.min(spec.value, Math.round(spec.value * 0.2), 700));
  }
  return vals;
}

/**
 * 跑一次仿真，返回铺点稳定后的粒子位置。
 *
 * 推进的 tick 数取「粒子数不再明显增长」而不是固定值：有的形状第一个 tick 就铺完
 * （cube 一次出 271 点），有的要三四 tick 才长起来（银河旋臂有流入速度）。
 * 上限 6 是实测出来的——再多一个 tick 也看不出差别，只是多花时间。
 */
function sampleShape(shape) {
  return sampleCommand(buildShapeCommand(shape.id, thumbValues(shape)).command);
}

/**
 * 跑一条完整指令，返回铺点稳定后的粒子位置。
 *
 * 抽出来给官方案例用：案例本身就是一条 particlex 指令，不需要经过造型库，
 * 但「推进几 tick 直到点数不再增长」的判据完全一样。
 *
 * `maxTicks` 默认 6：实测造型库最多四五 tick 就铺完。案例里有些形状带流入速度
 * （`粒子缠绕`、`银河`），跑太少会只看到中心一团——所以案例那边传 10。
 */
function sampleCommand(command, maxTicks = 6) {
  const sim = createSimulation(parseCommand(command), { origin: [0, 0, 0], seed: 1 });
  let guard = 0;
  let last = 0;
  while (guard < maxTicks) {
    sim.step();
    guard++;
    const n = sim.particles.reduce((s, p) => s + (p.dead ? 0 : 1), 0);
    // 数量翻不动了就停（第三 tick 起常常一个点都不加）
    if (n > 0 && n === last) break;
    last = n;
  }
  const pts = [];
  for (const p of sim.particles) {
    if (p.dead) continue;
    pts.push([p.x, p.y, p.z]);
  }
  return pts;
}

/**
 * 把一组世界坐标投到 size×size 的方框里。
 *
 * 先等距投影到二维，再按包围盒的最大边长等比缩放并居中——两个轴用**同一个**
 * 缩放系数，否则球面会被拉成椭圆。
 */
function layout(pts, size) {
  const pad = size * 0.1;
  const inner = size - pad * 2;
  let mnx = Infinity; let mxx = -Infinity;
  let mny = Infinity; let mxy = -Infinity;
  const flat = [];
  for (const [x, y, z] of pts) {
    const px = (x - z) * COS30;
    const py = y + (x + z) * SIN30;
    flat.push([px, py]);
    if (px < mnx) mnx = px;
    if (px > mxx) mxx = px;
    if (py < mny) mny = py;
    if (py > mxy) mxy = py;
  }
  if (!flat.length) return [];
  const spanX = mxx - mnx;
  const spanY = mxy - mny;
  const span = Math.max(spanX, spanY, 1e-6);
  const k = inner / span;
  // 居中：短的那个轴两侧留同样的空
  const offX = pad + (inner - spanX * k) / 2;
  const offY = pad + (inner - spanY * k) / 2;
  return flat.map(([px, py]) => [offX + (px - mnx) * k, offY + (py - mny) * k]);
}

/**
 * 把一个形状画到 canvas 上。
 *
 * **尺寸不能问布局**。第一版写的是 `canvas.getBoundingClientRect().width || canvas.width`，
 * 而 canvas 的默认 width 是 300——于是 `#shape-list` 还没显示（rect 宽 0）时，
 * 它静默地画到了 300×300 上，14 张缩略图分别只点亮 90,000 个像素里的 394 个，
 * 缩成 40px 显示时淡得像坏了。这里把尺寸当参数传，不再猜。
 *
 * 用 1×1 的点而不是把点画大：40px 里画几百个点，点一变大就糊成实心色块。
 * 实测 40px 下 1px 点的两两 IoU 平均 0.148、最高 0.411（好区分）；
 * 加到半径 1 的方块后平均 IoU 跳到 0.49、最高 0.95（「球面」与「球壳」几乎重合）。
 *
 * 亮度随深度变：靠后的点暗一些，能看出体积——否则环面正视图和两个同心圆一样。
 */
export function drawThumb(canvas, shape, size = THUMB_SIZE) {
  return paintPoints(canvas, () => sampleShape(shape), size);
}

/**
 * 画一条 particlex 指令的缩略图（官方案例用）。
 *
 * 与 drawThumb 共用投影与绘制，只是采样来源不同。指向不合法或解析失败的
 * 指令返回 { count: 0 } 并留下空白方块——案例是历史存档，不能因为其中一条
 * 现在解析不了就让整条左栏挂掉。
 */
export function drawCommandThumb(canvas, command, size = THUMB_SIZE) {
  return paintPoints(canvas, () => sampleCommand(command, 10), size);
}

/** drawThumb / drawCommandThumb 的公共骨架：清画布 → 取点 → 投影 → 画点。 */
function paintPoints(canvas, getPoints, size) {
  const dpr = Math.min(globalThis.devicePixelRatio || 1, 2);
  canvas.width = Math.round(size * dpr);
  canvas.height = Math.round(size * dpr);
  const g = canvas.getContext('2d');
  g.setTransform(dpr, 0, 0, dpr, 0, 0);
  g.clearRect(0, 0, size, size);

  let pts;
  try {
    pts = getPoints();
  } catch (e) {
    return { count: 0, error: e.message };
  }
  if (!pts.length) return { count: 0 };
  const flat = layout(pts, size);

  // 深度：等距投影下 (x+z) 越大越靠前。映射到 [0.25, 1] 的透明度，
  // 靠后的点不再降——再暗就跟背景分不开了。
  let dmn = Infinity; let dmx = -Infinity;
  for (const [x, , z] of pts) { const d = x + z; if (d < dmn) dmn = d; if (d > dmx) dmx = d; }
  const dr = dmx - dmn || 1;

  g.fillStyle = '#7fd0ff';
  for (let i = 0; i < flat.length; i++) {
    const [px, py] = flat[i];
    const t = (pts[i][0] + pts[i][2] - dmn) / dr;
    g.globalAlpha = 0.25 + 0.75 * t;
    g.fillRect(Math.round(px), Math.round(py), 1, 1);
  }
  g.globalAlpha = 1;
  return { count: flat.length };
}

/**
 * 下一个可用帧的调度器。
 *
 * **不能只用 requestAnimationFrame**：它在后台标签页里根本不会触发
 * （实测 `document.visibilityState === 'hidden'` 时 500ms 内一次都不回调），
 * 于是用户在别的标签页里打开编辑器时，左栏会是一列空白方块。
 *
 * 但隐藏时换 setTimeout 也不够——后台标签页的定时器被节流到 1 秒一次，
 * 十四个形状要十四秒才长完（实测 500ms 时只画完 6 个）。所以隐藏时干脆
 * **一次画完**：反正没人看着，130ms 的阻塞不会有人感知到，而节流会让
 * 用户切回来时正撞上一半空白。
 */
function isHidden() {
  return globalThis.document?.visibilityState === 'hidden';
}

/**
 * 给列表里全部形状画缩略图。
 *
 * 可见时分帧摊开：一次性画完要 130ms，首屏会卡一下；每帧一个形状（实测 5~16ms），
 * 用户看到的是缩略图从左栏逐格「长出来」，而不是页面停半秒才响应鼠标。
 * 隐藏时（见上）一次性画完。
 *
 * 返回一个 cancel 函数：列表被重建时调用，避免旧的一轮还在往已经脱离文档的
 * canvas 上画。
 */
export function paintThumbs(map, onDone, commands) {
  const entries = Object.entries(map);
  const done = [];
  let cancelled = false;
  let handle = null;
  let i = 0;

  const paintOne = (id, canvas) => {
    if (!canvas) return;
    // 造型库的形状走 drawThumb（能用 thumbValues 压点数），
    // 其余（官方案例）走 commands 表里的原文。
    const shape = commands ? null : SHAPES.find((s) => s.id === id);
    const cmd = commands ? commands[id] : null;
    if (!shape && !cmd) return;
    try {
      done.push({ id, ...(shape ? drawThumb(canvas, shape) : drawCommandThumb(canvas, cmd)) });
    } catch (e) {
      // 缩略图失败不该让整条左栏不显示——形状名和说明都还在。
      done.push({ id, error: e.message });
    }
  };

  const finish = () => {
    if (cancelled) return;
    onDone?.(done);
  };

  const step = () => {
    if (cancelled) return;
    if (i >= entries.length) { finish(); return; }
    if (isHidden()) {
      // 中途切到后台：剩下的直接画完，别再等一个每秒才来一次的定时器。
      while (i < entries.length) { const [id, c] = entries[i++]; paintOne(id, c); }
      finish();
      return;
    }
    const [id, canvas] = entries[i++];
    paintOne(id, canvas);
    // 先排下一帧再画下一张，这样某一张画崩了（catch 已兜住）也不会卡住整轮。
    handle = { kind: 'raf', id: requestAnimationFrame(step) };
  };

  if (isHidden()) {
    while (i < entries.length) { const [id, c] = entries[i++]; paintOne(id, c); }
    finish();
  } else {
    handle = { kind: 'raf', id: requestAnimationFrame(step) };
  }

  return () => {
    cancelled = true;
    if (!handle) return;
    if (handle.kind === 'raf') cancelAnimationFrame(handle.id);
    else clearTimeout(handle.id);
  };
}
