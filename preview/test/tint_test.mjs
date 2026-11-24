// 色调（engine color）判据：量的是「最终给渲染器的 RGB」，不是内部中间量。
// 与 Java 端 EngineParticle.retint() 同一套 HSV 公式，两边任何一边改了都要改另一边。
import { tintPixel } from '../sim.js';
import { buildShape } from '../forces.js';
import { Sim } from '../sim.js';

let pass = 0;
let fail = 0;
function check(name, ok, detail) {
  if (ok) {
    pass++;
    console.log(`  PASS  ${name}  ${detail ?? ''}`);
  } else {
    fail++;
    console.log(`  FAIL  ${name}  ${detail ?? ''}`);
  }
}
const near = (a, b, tol = 1e-6) => Math.abs(a - b) <= tol;

function tint(r, g, b, hue, sat) {
  const arr = Float32Array.from([r, g, b]);
  tintPixel(arr, 0, hue, sat);
  return [arr[0], arr[1], arr[2]];
}

console.log('=== 纯色标的（公式自身的性质）===');
{
  const [r, g, b] = tint(1, 0, 0, 0, 1);
  check('色相 0 / 饱和度 100% 时原样返回', near(r, 1) && near(g, 0) && near(b, 0),
    `(${r.toFixed(4)}, ${g.toFixed(4)}, ${b.toFixed(4)})`);
}
{
  const [r, g, b] = tint(1, 0, 0, 120, 1);
  check('红 + 120° = 绿', near(r, 0, 1e-3) && near(g, 1, 1e-3) && near(b, 0, 1e-3),
    `(${r.toFixed(4)}, ${g.toFixed(4)}, ${b.toFixed(4)})`);
}
{
  const [r, g, b] = tint(1, 0, 0, 180, 1);
  check('红 + 180° = 青', near(r, 0, 1e-3) && near(g, 1, 1e-3) && near(b, 1, 1e-3),
    `(${r.toFixed(4)}, ${g.toFixed(4)}, ${b.toFixed(4)})`);
}
{
  const [r, g, b] = tint(0.2, 0.6, 0.9, 0, 0);
  check('饱和度 0 = 灰（三通道相等）', near(r, g, 1e-6) && near(g, b, 1e-6),
    `(${r.toFixed(4)}, ${g.toFixed(4)}, ${b.toFixed(4)})`);
}
{
  const base = [0.2, 0.6, 0.9];
  const dim = tint(...base, 0, 0.5);
  const spread = (c) => Math.max(...c) - Math.min(...c);
  check('饱和度 50% 时色差减半', Math.abs(spread(dim) / spread(base) - 0.5) < 1e-3,
    `原 ${spread(base).toFixed(4)} → ${spread(dim).toFixed(4)}`);
}
{
  const base = [0.3, 0.5, 0.7];
  const bright = tint(...base, 0, 2.0);
  check('饱和度 200% 不会溢出 [0,1]', bright.every((v) => v >= -1e-6 && v <= 1 + 1e-6),
    `(${bright.map((v) => v.toFixed(3)).join(', ')})`);
}
{
  // 幂等：从同一个基准色出发，连续十次 120° 结果必须一样（不是"在上次结果上再转"）
  const once = tint(1, 0, 0, 120, 1);
  let same = true;
  for (let i = 0; i < 10; i++) {
    const again = tint(1, 0, 0, 120, 1);
    if (!again.every((v, k) => near(v, once[k], 1e-9))) same = false;
  }
  check('同一色相反复设置结果不变（幂等）', same, '10 次一致');
}
{
  const fwd = tint(1, 0, 0, 60, 1);
  const back = tint(...fwd, -60, 1);
  check('+60° 再 -60° 回到原色', near(back[0], 1, 1e-3) && near(back[1], 0, 1e-3) && near(back[2], 0, 1e-3),
    `(${back.map((v) => v.toFixed(4)).join(', ')})`);
}

console.log('\n=== 端到端：sim.toRenderState() 交出去的 rgb ===');
function makeSim() {
  const sim = new Sim();
  sim.load(buildShape('shell', 600, 9), 'shell', 9);
  sim.field.gravity = 0;
  sim.field.collideOn = false;
  sim.spinEnabled = false;
  sim.breathe.amp = 0;
  sim.pulse.amp = 0;
  return sim;
}
function meanRgb(sim) {
  const st = sim.toRenderState();
  const n = st.count;
  let r = 0, g = 0, b = 0;
  for (let i = 0; i < n; i++) {
    r += st.rgb[i * 3];
    g += st.rgb[i * 3 + 1];
    b += st.rgb[i * 3 + 2];
  }
  return [r / n, g / n, b / n];
}
{
  const sim = makeSim();
  const a = meanRgb(sim);
  sim.hue = 0;
  sim.sat = 1;
  const b = meanRgb(sim);
  check('默认（色相 0 / 饱和 100%）不改动颜色',
    a.every((v, k) => near(v, b[k], 1e-9)), `均值 (${a.map((v) => v.toFixed(4)).join(', ')})`);
}
{
  const sim = makeSim();
  const a = meanRgb(sim);
  sim.hue = 120;
  const b = meanRgb(sim);
  check('色相 +120° 会让三通道均值都变',
    !near(a[0], b[0], 1e-3) && !near(a[1], b[1], 1e-3) && !near(a[2], b[2], 1e-3),
    `(${a.map((v) => v.toFixed(3)).join(', ')}) → (${b.map((v) => v.toFixed(3)).join(', ')})`);
}
{
  const sim = makeSim();
  sim.sat = 0;
  const st = sim.toRenderState();
  let maxDelta = 0;
  for (let i = 0; i < st.count; i++) {
    const d = Math.max(st.rgb[i * 3], st.rgb[i * 3 + 1], st.rgb[i * 3 + 2])
      - Math.min(st.rgb[i * 3], st.rgb[i * 3 + 1], st.rgb[i * 3 + 2]);
    maxDelta = Math.max(maxDelta, d);
  }
  check('饱和度 0 时每颗都是灰（通道差 0）', maxDelta < 1e-6, `最大通道差 ${maxDelta.toExponential(2)}`);
}
{
  const sim = makeSim();
  sim.sat = 2;
  const st = sim.toRenderState();
  let bad = 0;
  for (let i = 0; i < st.count * 3; i++) if (st.rgb[i] > 1 + 1e-6 || st.rgb[i] < -1e-6) bad++;
  check('饱和度 200% 时所有通道仍在 [0,1]', bad === 0, `越界 ${bad} 个`);
}
{
  // 这条判据曾经是假绿的：它把 hue 设成 120 又立刻设回 0，中间一次都没取帧，
  // 于是"有没有累积"根本没被观测到。真正的错误形态是——
  // 取帧时把色相原地叠加到**上一帧的结果**上，60fps 下 hue=30 一秒就绕色环一圈。
  const sim = makeSim();
  const ref = meanRgb(makeSim());
  sim.hue = 120;
  meanRgb(sim);              // 必须真的取一帧，让污染有机会发生
  sim.hue = 0;
  const back = meanRgb(sim);
  check('调过去（真的取帧）再调回来 = 原色（无累积）',
    back.every((v, k) => near(v, ref[k], 1e-4)),
    `(${back.map((v) => v.toFixed(4)).join(', ')}) vs 原色 (${ref.map((v) => v.toFixed(4)).join(', ')})`);
}
{
  // 同一组参数连取多帧必须一模一样。色相是**绝对角度**（h += hue/60 作用在基准色上），
  // 不是每帧增量——累积就会表现为"太闪了"。
  const sim = makeSim();
  sim.hue = 30;
  const first = meanRgb(sim);
  let drift = 0;
  for (let k = 0; k < 8; k++) {
    const now = meanRgb(sim);
    for (let c = 0; c < 3; c++) drift = Math.max(drift, Math.abs(now[c] - first[c]));
  }
  check('色相固定时连取 9 帧不漂移（色相是绝对角度）', drift < 1e-6,
    `最大漂移 ${drift.toExponential(2)}`);
}
{
  // 饱和度同理：sat=0.5 连取多帧，"越漂越灰"是同一个 bug 的另一种表现。
  const sim = makeSim();
  sim.sat = 0.5;
  const first = meanRgb(sim);
  let drift = 0;
  for (let k = 0; k < 8; k++) {
    const now = meanRgb(sim);
    for (let c = 0; c < 3; c++) drift = Math.max(drift, Math.abs(now[c] - first[c]));
  }
  check('饱和度固定时连取 9 帧不漂移', drift < 1e-6, `最大漂移 ${drift.toExponential(2)}`);
}
{
  // 换形状后不能带着上一个形状的污染：每帧都从自己的 shape.color 重算。
  const ringSim = makeSim();
  ringSim.load(buildShape('ring', 600, 9), 'ring', 9);
  ringSim.hue = 90;
  meanRgb(ringSim);
  ringSim.load(buildShape('shell', 600, 9), 'shell', 9);
  const after = meanRgb(ringSim);
  const fresh = makeSim();
  fresh.hue = 90;
  const ref = meanRgb(fresh);
  check('换形状后颜色从新形状的基准色重算（无残留）',
    after.every((v, k) => near(v, ref[k], 1e-6)),
    `(${after.map((v) => v.toFixed(4)).join(', ')}) vs (${ref.map((v) => v.toFixed(4)).join(', ')})`);
}

console.log(`\n通过 ${pass} / 失败 ${fail}`);
process.exit(fail === 0 ? 0 : 1);