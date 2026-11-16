// WebGL 投影矩阵与 CPU 侧投影公式对拍。
//
// 为什么需要这道关：`web/webgl_points.js` 里的 mvp() 写错时**什么都不报**。
// 已经踩过两次：
//   1. w 行写成 (0,0,0,1)       → 所有点被裁掉，画面全空，getError() 还是 0
//   2. 基向量按行摆（矩阵转置）→ 整个点云被压扁成平面，有像素、有颜色，看不出坏
// 第 2 个尤其阴险：它只是让 z 不再参与屏幕坐标，绕 y 转一圈看起来"还是在转"，
// 只有拿数值对拍才抓得住。所以这里不测 GL，只测纯函数的矩阵。

import { mvp } from '../web/webgl_points.js';

const cross = (a, b) => [a[1]*b[2]-a[2]*b[1], a[2]*b[0]-a[0]*b[2], a[0]*b[1]-a[1]*b[0]];
const norm = (v) => { const l = Math.hypot(v[0], v[1], v[2]); return [v[0]/l, v[1]/l, v[2]/l]; };

/** canvas 2D 那条路用的投影公式（renderer.draw 里的剔除判据）。 */
function cpuProject(p, eye, right, up, dir, focal, cx, cy) {
  const rx = p[0]-eye[0], ry = p[1]-eye[1], rz = p[2]-eye[2];
  const depth = -(rx*dir[0] + ry*dir[1] + rz*dir[2]);
  return [cx + focal*(rx*right[0]+ry*right[1]+rz*right[2])/depth,
          cy - focal*(rx*up[0]+ry*up[1]+rz*up[2])/depth];
}

/** 列主序矩阵 × 齐次点。 */
function apply(m, p) {
  const [x, y, z] = p;
  return [m[0]*x+m[4]*y+m[8]*z+m[12],
          m[1]*x+m[5]*y+m[9]*z+m[13],
          m[2]*x+m[6]*y+m[10]*z+m[14],
          m[3]*x+m[7]*y+m[11]*z+m[15]];
}

let pass = 0, fail = 0;
const cases = [];
for (const yaw of [0, 0.6, 1.9, 3.1]) {
  for (const pitch of [-0.5, 0, 0.35, 0.9]) {
    for (const dist of [6, 12, 30]) cases.push({ yaw, pitch, dist });
  }
}

const W = 1094, H = 532;
const cx = W/2, cy = H/2;
const focal = H/2/Math.tan(Math.PI/3/2);

let worst = 0, worstCase = null;
for (const c of cases) {
  const cp = Math.cos(c.pitch), sp = Math.sin(c.pitch);
  const dir = norm([cp*Math.sin(c.yaw), sp, cp*Math.cos(c.yaw)]);
  const eye = [dir[0]*c.dist, dir[1]*c.dist, dir[2]*c.dist];
  let right = cross([0,1,0], dir);
  if (Math.hypot(right[0], right[1], right[2]) < 1e-6) right = [1,0,0];
  right = norm(right);
  const up = norm(cross(dir, right));
  const m = mvp(eye, right, up, dir, focal, W, H);

  // 一批覆盖三个方向、含负坐标的点。注意判据用**相对误差**：
  // 点几乎贴着相机平面时投影坐标是几千 px 量级（本测试里出现过 -19346），
  // float32 存矩阵本身的精度就只剩 ~0.03px，拿绝对误差比会误报。
  // 起作用的是量级——矩阵转置时误差是几百 px，比 0.1% 大三个数量级。
  const pts = [[3,0,0],[0,3,0],[0,0,3],[-2,1,1],[1,-2,0.5],[0.3,0.7,-2.4],[5,5,5]];
  for (const p of pts) {
    const clip = apply(m, p);
    const gx = cx + (clip[0]/clip[3])*cx;
    const gy = cy - (clip[1]/clip[3])*cy;
    const [ex, ey] = cpuProject(p, eye, right, up, dir, focal, cx, cy);
    const scale = Math.max(1, Math.abs(ex), Math.abs(ey));
    const err = Math.max(Math.abs(gx-ex), Math.abs(gy-ey)) / scale;
    if (err > worst) { worst = err; worstCase = { ...c, p, gpu:[+gx.toFixed(2),+gy.toFixed(2)], cpu:[+ex.toFixed(2),+ey.toFixed(2)] }; }
  }
}

if (worst < 1e-4) { pass++; console.log(`✔ 矩阵投影与 CPU 公式一致（${cases.length} 组相机 × 7 点，最大相对偏差 ${(worst*100).toFixed(4)}%）`); }
else { fail++; console.log(`✗ 矩阵投影偏移 ${(worst*100).toFixed(2)}%`, JSON.stringify(worstCase)); }

// 独立判据：z 必须参与屏幕坐标。两个只在 z 上不同的点必须落在不同位置。
{
  const dir = norm([Math.sin(0.9)*Math.cos(0.4), Math.sin(0.4), Math.cos(0.9)*Math.cos(0.4)]);
  const eye = [dir[0]*12, dir[1]*12, dir[2]*12];
  let right = norm(cross([0,1,0], dir));
  const up = norm(cross(dir, right));
  const m = mvp(eye, right, up, dir, focal, W, H);
  const proj = (p) => { const c = apply(m, p); return [c[0]/c[3]*cx, -c[1]/c[3]*cy]; };
  const a = proj([0,0,-3]), b = proj([0,0,3]);
  const gap = Math.hypot(a[0]-b[0], a[1]-b[1]);
  if (gap > 1) { pass++; console.log(`✔ z 参与投影（两点屏距 ${gap.toFixed(1)} px）`); }
  else { fail++; console.log(`✗ z 没有参与屏幕坐标（两点屏距 ${gap.toFixed(2)} px）—— 矩阵被转置了`); }
}

// 独立判据：世界 +x 与 +y 必须投到屏幕的不同方向，不能互相串位。
{
  const dir = norm([0.4, 0.3, 0.86]);
  const eye = [dir[0]*10, dir[1]*10, dir[2]*10];
  let right = norm(cross([0,1,0], dir));
  const up = norm(cross(dir, right));
  const m = mvp(eye, right, up, dir, focal, W, H);
  // 只有 +x 位移，屏幕位移应主要在水平方向
  const p0 = apply(m, [0,0,0]), p1 = apply(m, [2,0,0]);
  const dx = p1[0]/p1[3]*cx - p0[0]/p0[3]*cx;
  const dy = -(p1[1]/p1[3]*cy - p0[1]/p0[3]*cy);
  // 只有 +y 位移，屏幕位移应主要在竖直方向
  const q1 = apply(m, [0,2,0]);
  const qx = q1[0]/q1[3]*cx - p0[0]/p0[3]*cx;
  const qy = -(q1[1]/q1[3]*cy - p0[1]/p0[3]*cy);
  const ok = Math.abs(dx) > Math.abs(dy) && Math.abs(qy) > Math.abs(qx);
  if (ok) { pass++; console.log(`✔ 世界轴不串位（+x → 屏幕 Δ(${dx.toFixed(0)},${dy.toFixed(0)})，+y → Δ(${qx.toFixed(0)},${qy.toFixed(0)})）`); }
  else { fail++; console.log(`✗ 世界轴串位：+x → Δ(${dx.toFixed(0)},${dy.toFixed(0)})，+y → Δ(${qx.toFixed(0)},${qy.toFixed(0)})`); }
}

console.log(`\nWebGL 投影矩阵：${pass} 通过 / ${fail} 失败`);
process.exit(fail ? 1 : 0);
