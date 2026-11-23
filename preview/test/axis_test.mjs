// 自转轴判据：能不能绕任意轴转，且不破坏「到轴距离 / 沿轴分量」这两个不变量。
//
// 为什么用这两个量：绕某轴 A 旋转时，任一点 p 可以分解成 along = p·A（不动）
// 与 perp = p − A·along（只改方向、不改长度）。这两条一旦成立，轨迹就一定是
// 「以 A 为轴的圆」，而不是别的什么形状。轴取 Y 时还要与旧实现逐位对齐，
// 否则老形状的观感会悄悄改变。
//
// 全部走 Step 后的 rbase（基准位置），不读 sim 内部的角度累加，避免判据跟着实现错。
import { buildShape } from '../forces.js';
import { Sim } from '../sim.js';

const RADIUS = 9;
let pass = 0;
let fail = 0;
function check(name, ok, detail) {
  if (ok) {
    pass++;
    console.log(`  PASS  ${name}  ${detail}`);
  } else {
    fail++;
    console.log(`  FAIL  ${name}  ${detail}`);
  }
}
const near = (a, b, eps) => Math.abs(a - b) <= eps;

function make(kind, count) {
  const sim = new Sim();
  sim.load(buildShape(kind, count, RADIUS), kind, RADIUS);
  // 只留自转：力场、呼吸、脉动、世界自转全关，否则量到的位移不是旋转产生的。
  sim.field.gravity = 0;
  sim.field.drag = 1;
  sim.field.waveAmp = 0;
  sim.field.collideOn = false;
  sim.field.groundY = -1e9;
  sim.breathe.amp = 0;
  sim.pulse.amp = 0;
  sim.worldSpinOn = false;
  sim.worldSpin = 0;
  sim.spinEnabled = true;
  // 转速现在是全局设置（对应 engine spin），形状自带的 spinSpeed 不再驱动角度
  sim.spinSpeed = 0.01;
  return sim;
}

function step(sim, ticks) {
  for (let t = 0; t < ticks; t++) sim.step();
}

// ---------------------------------------------------------------- 1. 轴 Y：与旧公式逐位一致
{
  const sim = make('cube', 900);
  sim.spinAxis = { x: 0, y: 1, z: 0 };
  step(sim, 40);
  const n = sim.count;
  let worst = 0;
  let worstAt = -1;
  for (let i = 0; i < n; i++) {
    const i3 = i * 3;
    // 旧实现：bx = cos(a0+spin)*r、bz = sin(a0+spin)*r、by 不动
    const r = sim.shape.spinRadius[i];
    const ang = sim.shape.spinAngle[i] + sim.spin[i];
    const ex = Math.cos(ang) * r;
    const ey = sim.base[i3 + 1];
    const ez = Math.sin(ang) * r;
    const d = Math.max(
      Math.abs(sim.rbase[i3] - ex),
      Math.abs(sim.rbase[i3 + 1] - ey),
      Math.abs(sim.rbase[i3 + 2] - ez)
    );
    if (d > worst) {
      worst = d;
      worstAt = i;
    }
  }
  // 容差取 4e-6：base / spinRadius / spinAngle / spin 全是 Float32Array，坐标量级 9 时
  // 一个 ulp 就是 9.5e-7，cos/sin 各过一遍 float32 之后 1~2 ulp 的差是表示精度，不是公式差。
  // 真正的公式错（符号反、轴搞错）会差到 1e-1 量级，这个阈值足以分开两者。
  check('轴 Y · 与旧公式一致（float32 精度内）  max|差|=', worst < 4e-6, `${worst.toExponential(2)}（第 ${worstAt} 颗）`);
}

// ---------------------------------------------------------------- 2. 轴 X：y-z 半径守恒、x 不变
{
  const sim = make('cube', 900);
  sim.spinAxis = { x: 1, y: 0, z: 0 };
  const n = sim.count;
  const r0 = new Float64Array(n);
  const x0 = new Float64Array(n);
  for (let i = 0; i < n; i++) {
    r0[i] = Math.hypot(sim.rbase[i * 3 + 1], sim.rbase[i * 3 + 2]);
    x0[i] = sim.rbase[i * 3];
  }
  step(sim, 60);
  let dR = 0;
  let dX = 0;
  let moved = 0;
  for (let i = 0; i < n; i++) {
    const i3 = i * 3;
    dR = Math.max(dR, Math.abs(Math.hypot(sim.rbase[i3 + 1], sim.rbase[i3 + 2]) - r0[i]));
    dX = Math.max(dX, Math.abs(sim.rbase[i3] - x0[i]));
    if (Math.abs(sim.rbase[i3 + 1] - r0[i] * 0) > 0) moved++;
  }
  check('轴 X · 到轴距离守恒  max|dr|=', dR < 1e-5, dR.toExponential(2));
  check('轴 X · 沿轴分量不变  max|dx|=', dX < 1e-6, dX.toExponential(2));
  // 补充：确实转了（否则"守恒"是躺出来的）
  let turned = 0;
  for (let i = 0; i < n; i++) {
    const i3 = i * 3;
    const a0 = Math.atan2(sim.base[i3 + 2], sim.base[i3 + 1]);
    const a1 = Math.atan2(sim.rbase[i3 + 2], sim.rbase[i3 + 1]);
    if (Math.abs(a1 - a0) > 1e-3) turned++;
  }
  check('轴 X · 确实在转（不是没动） 转了', turned >= n * 0.95, `${turned}/${n} 颗`);
}

// ---------------------------------------------------------------- 3. 斜轴 (1,1,0)：两个不变量都成立
{
  const sim = make('torus', 1200);
  const A = { x: 1, y: 1, z: 0 };
  const la = Math.hypot(A.x, A.y, A.z);
  const ax = A.x / la;
  const ay = A.y / la;
  const az = A.z / la;
  sim.spinAxis = A;
  const n = sim.count;
  const along0 = new Float64Array(n);
  const perp0 = new Float64Array(n);
  for (let i = 0; i < n; i++) {
    const i3 = i * 3;
    const bx = sim.rbase[i3];
    const by = sim.rbase[i3 + 1];
    const bz = sim.rbase[i3 + 2];
    const along = bx * ax + by * ay + bz * az;
    along0[i] = along;
    perp0[i] = Math.hypot(bx - ax * along, by - ay * along, bz - az * along);
  }
  step(sim, 80);
  let dPerp = 0;
  let dAlong = 0;
  for (let i = 0; i < n; i++) {
    const i3 = i * 3;
    const bx = sim.rbase[i3];
    const by = sim.rbase[i3 + 1];
    const bz = sim.rbase[i3 + 2];
    const along = bx * ax + by * ay + bz * az;
    const perp = Math.hypot(bx - ax * along, by - ay * along, bz - az * along);
    dPerp = Math.max(dPerp, Math.abs(perp - perp0[i]));
    dAlong = Math.max(dAlong, Math.abs(along - along0[i]));
  }
  check('斜轴 (1,1,0) · 到轴距离守恒  max|dp|=', dPerp < 1e-5, dPerp.toExponential(2));
  check('斜轴 (1,1,0) · 沿轴分量不变  max|da|=', dAlong < 1e-5, dAlong.toExponential(2));
}

// ---------------------------------------------------------------- 4. 整圈回位
// 把每颗的转速冻成 0，再直接给角度赋值 —— 这样"转 2π"是精确的，不会被 tick 速率污染。
{
  const sim = make('cube', 600);
  sim.spinAxis = { x: 0, y: 0, z: 1 };
  const n = sim.count;
  sim.spinSpeed = 0;
  sim.spin.fill(0);
  sim.step();
  const p0 = sim.rbase.slice();
  sim.spin.fill(Math.PI * 2);
  sim.step();
  let worst = 0;
  for (let i = 0; i < n * 3; i++) worst = Math.max(worst, Math.abs(sim.rbase[i] - p0[i]));
  check('整圈 2π 回到原位  max|差|=', worst < 1e-5, worst.toExponential(2));
}

// ---------------------------------------------------------------- 5. 轴 Y 的默认值没被改
{
  const sim = make('cube', 10);
  check('默认轴是 (0,1,0)', sim.spinAxis.x === 0 && sim.spinAxis.y === 1 && sim.spinAxis.z === 0,
    `(${sim.spinAxis.x},${sim.spinAxis.y},${sim.spinAxis.z})`);
}

console.log(`\n通过 ${pass} / 失败 ${fail}`);
process.exit(fail === 0 ? 0 : 1);