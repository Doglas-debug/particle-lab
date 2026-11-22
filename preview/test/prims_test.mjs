import { buildShape, SHAPES } from '../forces.js';

// 图元层的判据脚本。
//
// 老六种形状的逐位保真由 `_tools/tmp/cmp_old_new.mjs` 对 git HEAD 的旧副本做
// 514680 个浮点比对（那是一次性检查，依赖 _tools/tmp，不进仓库）。这个文件只管
// **新图元**：每种图元的几何特征能不能被测出来，换一种写法会不会被抓住。
//
// 判据都写成"外部可验证的几何性质"，不读实现里的常量 —— 否则实现改坏、判据
// 跟着改坏，两边一起错还是 PASS。

const R = 9;
const N = 3600;
let pass = 0;
let fail = 0;

function ok(name, cond, detail) {
  if (cond) {
    pass++;
    console.log(`  PASS  ${name}${detail ? `  ${detail}` : ''}`);
  } else {
    fail++;
    console.log(`  FAIL  ${name}${detail ? `  ${detail}` : ''}`);
  }
}

const at = (g, i) => [g.base[i * 3], g.base[i * 3 + 1], g.base[i * 3 + 2]];
const dist3 = (a, b) => Math.hypot(a[0] - b[0], a[1] - b[1], a[2] - b[2]);

function segDist(p, a, b) {
  const ab = [b[0] - a[0], b[1] - a[1], b[2] - a[2]];
  const ap = [p[0] - a[0], p[1] - a[1], p[2] - a[2]];
  const len2 = ab[0] ** 2 + ab[1] ** 2 + ab[2] ** 2;
  let t = len2 > 0 ? (ap[0] * ab[0] + ap[1] * ab[1] + ap[2] * ab[2]) / len2 : 0;
  t = Math.max(0, Math.min(1, t));
  return dist3(p, [a[0] + ab[0] * t, a[1] + ab[1] * t, a[2] + ab[2] * t]);
}

function frameDist(p, verts, edges, scale) {
  const v = verts.map((q) => [q[0] * scale, q[1] * scale, q[2] * scale]);
  let m = 1e9;
  for (const [ia, ib] of edges) {
    const d = segDist(p, v[ia], v[ib]);
    if (d < m) m = d;
  }
  return m;
}

/** 正多边形（外接圆半径 R，在 x-y 平面）的顶点表。 */
function polyVerts(sides, radius) {
  const v = [];
  for (let k = 0; k < sides; k++) {
    const a = (k / sides) * Math.PI * 2;
    v.push([Math.cos(a) * radius, Math.sin(a) * radius, 0]);
  }
  return v;
}

function polyOutlineDist(x, y, sides, radius) {
  const v = polyVerts(sides, radius);
  let m = 1e9;
  for (let k = 0; k < sides; k++) {
    m = Math.min(m, segDist([x, y, 0], v[k], v[(k + 1) % sides]));
  }
  return m;
}

/**
 * 边数：按角度分桶取最大半径，再数"高于阈值的连续段"。
 *
 * 阈值取中位数与最大值的**中点**，不能取"中位数 ×1.02" —— 正多边形边的中点半径
 * 只有顶点的一半（三角形）到 0.81 倍（五边形），阈值压太低会把噪声全算成峰。
 */
function sidesOf(g, n, radius) {
  const B = 720;
  const maxR = new Float64Array(B);
  for (let i = 0; i < n; i++) {
    const [x, y] = at(g, i);
    const ang = Math.atan2(y, x);
    const r = Math.hypot(x, y);
    let k = Math.floor(((ang + Math.PI) / (Math.PI * 2)) * B);
    if (k < 0) k = 0;
    if (k >= B) k = B - 1;
    if (r > maxR[k]) maxR[k] = r;
  }
  // 平滑：0.5 度一桶，单点上采样的桶可能刚好落空。
  const sm = new Float64Array(B);
  for (let k = 0; k < B; k++) {
    let m = 0;
    for (let j = -4; j <= 4; j++) {
      const v = maxR[(k + j + B) % B];
      if (v > m) m = v;
    }
    sm[k] = m;
  }
  const sorted = Array.from(sm).sort((a, b) => a - b);
  const med = sorted[B >> 1];
  const hi = sorted[B - 1];
  const thresh = med + 0.5 * (hi - med);
  const above = Array.from(sm, (v) => v >= thresh);
  let runs = 0;
  for (let k = 0; k < B; k++) {
    if (above[k] && !above[(k - 1 + B) % B]) runs++;
  }
  const marked = above.filter((v) => v).length;
  return { runs, marked, med, hi, ripple: med / hi };
}

console.log('=== 正多边形：边数 ===');
{
  for (const [id, want, label] of [['triangle', 3, '三角形'], ['pentagon', 5, '五边形']]) {
    const g = buildShape(id, N, R);
    const s = sidesOf(g, N, R);
    ok(`${label} 边数 = ${want}`, s.runs === want,
      `实测 ${s.runs} 段 · med=${s.med.toFixed(2)} peak=${s.hi.toFixed(2)}`);
  }
  // 圆形是 48 边形：边中点/顶点 = cos(π/48) = 0.99786，所以"读成圆"要判
  // 边数够多 + 起伏够小，两条一起。
  const g = buildShape('circle', N, R);
  const s = sidesOf(g, N, R);
  ok('圆形 边中点/顶点 > 0.99（读成圆）', s.ripple > 0.99, `ripple=${s.ripple.toFixed(5)}`);
  // 不判"边数 ≥ 24" —— 48 边形的边中点/顶点只差 0.2%，桶阈值正好落在这条细带上，
  // 数出来的段数由噪声决定（实测 16~48 之间飘）。判"它真的是 48 边形"更有意义：
  // 每个点到 48 边形轮廓的距离都要很小，换个更粗的边数就会失败。
  {
    // 只查压轮廓那 75%。它们的半径落在 [0.97R, R]，面内那 25% 最多到 0.95R，
    // 所以拿 0.96R 当分界 —— 这是从两段的定义推出来的，不是从实现里抄的常数。
    let worst = 0;
    let checked = 0;
    for (let i = 0; i < N; i++) {
      const [x, y] = at(g, i);
      if (Math.hypot(x, y) < R * 0.96) continue;
      checked++;
      worst = Math.max(worst, polyOutlineDist(x, y, 48, R));
    }
    ok('圆形 ≡ 48 边形（到 48 边轮廓 max 距离 < 3% R）', worst < R * 0.03,
      `${checked} 颗，最大 ${worst.toFixed(3)}（改 16 边会是 ${(R * (1 - Math.cos(Math.PI / 16))).toFixed(2)}）`);
  }
}

console.log('\n=== 正多边形：75% 压轮廓 / 25% 面内 ===');
{
  for (const [id, sides, label] of [['triangle', 3, '三角形'], ['pentagon', 5, '五边形'], ['circle', 48, '圆形']]) {
    const g = buildShape(id, N, R);
    let onEdge = 0;
    for (let i = 0; i < N; i++) {
      const [x, y] = at(g, i);
      if (polyOutlineDist(x, y, sides, R) < R * 0.03) onEdge++;
    }
    ok(`${label} 压轮廓段 ≈ 75%`, Math.abs(onEdge / N - 0.75) < 0.05,
      `实测 ${((onEdge / N) * 100).toFixed(1)}%`);
  }
  // 面内那部分必须真的在图形内部，不能跑到轮廓外面。
  {
    const g = buildShape('pentagon', N, R);
    let outside = 0;
    let maxOut = 0;
    for (let i = 0; i < N; i++) {
      const [x, y] = at(g, i);
      const d = polyOutlineDist(x, y, 5, R);
      // 点到轮廓的距离 > 0 且点在多边形外：用"到中心的射线穿出点"判断太绕，
      // 改用简单判据 —— 面内的点半径一定小于该方向上的边界半径。
      const ang = Math.atan2(y, x);
      // 五边形边界半径：min over 边
      let rB = 1e9;
      for (let k = 0; k < 5; k++) {
        const a1 = (k / 5) * Math.PI * 2;
        const a2 = ((k + 1) / 5) * Math.PI * 2;
        const p1 = [Math.cos(a1) * R, Math.sin(a1) * R];
        const p2 = [Math.cos(a2) * R, Math.sin(a2) * R];
        // 射线 (0,0)+(cos,sin)t 与线段交点
        const dx = p2[0] - p1[0];
        const dy = p2[1] - p1[1];
        const den = Math.cos(ang) * dy - Math.sin(ang) * dx;
        if (Math.abs(den) < 1e-12) continue;
        const t = (p1[0] * dy - p1[1] * dx) / den;
        const u = (Math.cos(ang) * p1[1] - Math.sin(ang) * p1[0]) / den;
        if (t > 0 && u >= -1e-9 && u <= 1 + 1e-9 && t < rB) rB = t;
      }
      const r = Math.hypot(x, y);
      if (r > rB * 1.02) {
        outside++;
        maxOut = Math.max(maxOut, r - rB);
      }
      void d;
    }
    ok('五边形 无点跑到轮廓外', outside === 0, `越界 ${outside} 颗，最大超出 ${maxOut.toFixed(3)}`);
  }
}

console.log('\n=== 立方体 / 三棱锥：每一点都落在线框上 ===');
{
  const half = 1 / Math.sqrt(3);
  const cubeV = [];
  for (let k = 0; k < 8; k++) {
    cubeV.push([(k & 1 ? 1 : -1) * half, (k & 2 ? 1 : -1) * half, (k & 4 ? 1 : -1) * half]);
  }
  const cubeE = [
    [0, 1], [0, 2], [0, 4], [1, 3], [1, 5], [2, 3], [2, 6],
    [3, 7], [4, 5], [4, 6], [5, 7], [6, 7],
  ];
  const g = buildShape('cube', N, R);
  let worst = 0;
  for (let i = 0; i < N; i++) worst = Math.max(worst, frameDist(at(g, i), cubeV, cubeE, R));
  ok('cube 全部点 ≡ 12 条棱上', worst < R * 0.02, `最近棱距离最大 ${worst.toFixed(3)}`);

  let lo = [1e9, 1e9, 1e9];
  let hi = [-1e9, -1e9, -1e9];
  for (let i = 0; i < N; i++) {
    const p = at(g, i);
    for (let a = 0; a < 3; a++) {
      lo[a] = Math.min(lo[a], p[a]);
      hi[a] = Math.max(hi[a], p[a]);
    }
  }
  const thin = Math.min(hi[0] - lo[0], hi[1] - lo[1], hi[2] - lo[2])
    / Math.max(hi[0] - lo[0], hi[1] - lo[1], hi[2] - lo[2]);
  ok('cube 三轴等宽', thin > 0.97, `thin=${thin.toFixed(3)}`);

  const tetraV = [[1, 1, 1], [1, -1, -1], [-1, 1, -1], [-1, -1, 1]].map((v) => v.map((c) => c * half));
  const tetraE = [[0, 1], [0, 2], [0, 3], [1, 2], [1, 3], [2, 3]];
  const t = buildShape('tetra', N, R);
  let tw = 0;
  for (let i = 0; i < N; i++) tw = Math.max(tw, frameDist(at(t, i), tetraV, tetraE, R));
  ok('tetra 全部点 ≡ 6 条棱上', tw < R * 0.02, `最近棱距离最大 ${tw.toFixed(3)}`);
}

console.log('\n=== 圆环：中间有洞、管厚正确 ===');
{
  const g = buildShape('torus', N, R);
  const major = R * 0.74;
  const minor = R * 0.17;
  let inner = 0;
  for (let i = 0; i < N; i++) {
    const [x, , z] = at(g, i);
    if (Math.hypot(x, z) < major - minor * 1.15) inner++;
  }
  ok('洞内无点', inner === 0, `inner=${inner}`);
  let yMax = 0;
  for (let i = 0; i < N; i++) yMax = Math.max(yMax, Math.abs(g.base[i * 3 + 1]));
  ok('管半厚 ≈ minor', Math.abs(yMax - minor) < minor * 0.05,
    `ymax=${yMax.toFixed(3)} minor=${minor.toFixed(3)}`);
}

console.log('\n=== 实心球：体积均匀（r³ 均匀） ===');
{
  const g = buildShape('ball', N, R);
  const rs = [];
  for (let i = 0; i < N; i++) {
    const [x, y, z] = at(g, i);
    rs.push(Math.hypot(x, y, z));
  }
  rs.sort((a, b) => a - b);
  ok('半径中位数 ≈ 0.794R', Math.abs(rs[N >> 1] / R - 0.7937) < 0.03, (rs[N >> 1] / R).toFixed(4));
  let half = 0;
  for (const r of rs) if (r < R * 0.5) half++;
  ok('r < 0.5R 的点占 12.5%', Math.abs(half / N - 0.125) < 0.02, `${((half / N) * 100).toFixed(2)}%`);
  ok('外缘到 R', rs[N - 1] / R > 0.98, `rmax=${(rs[N - 1] / R).toFixed(4)}R`);
}

console.log('\n=== 正弦 / 波面：y 严格由相位决定 ===');
{
  const g = buildShape('sine', N, R);
  let maxErr = 0;
  for (let i = 0; i < N; i++) {
    const [x, y] = at(g, i);
    const u = (x / R + 1) / 2;
    maxErr = Math.max(maxErr, Math.abs(y - Math.sin(u * Math.PI * 4) * R * 0.42));
  }
  ok('sine 的 y 与 x 严格正弦对应', maxErr < R * 0.02, `最大偏差 ${maxErr.toFixed(3)}`);
}
{
  const g = buildShape('wave', N, R);
  let maxErr = 0;
  for (let i = 0; i < N; i++) {
    const [x, y, z] = at(g, i);
    maxErr = Math.max(maxErr,
      Math.abs(y - Math.sin((Math.hypot(x, z) / R) * Math.PI * 2) * R * 0.22));
  }
  ok('wave 的 y 与到中心距离严格正弦对应', maxErr < R * 0.02, `最大偏差 ${maxErr.toFixed(3)}`);
}

console.log('\n=== 水晶：份额切片切得准 ===');
{
  // 直接验切片本身：前 60% 落在立方体棱上、后 40% 落在三棱锥棱上。
  // 这比"数比例"强 —— 前者能抓住边界错一格，后者只是统计。
  const half = 1 / Math.sqrt(3);
  const cubeV = [];
  for (let k = 0; k < 8; k++) {
    cubeV.push([(k & 1 ? 1 : -1) * half, (k & 2 ? 1 : -1) * half, (k & 4 ? 1 : -1) * half]);
  }
  const cubeE = [
    [0, 1], [0, 2], [0, 4], [1, 3], [1, 5], [2, 3], [2, 6],
    [3, 7], [4, 5], [4, 6], [5, 7], [6, 7],
  ];
  const tetraV = [[1, 1, 1], [1, -1, -1], [-1, 1, -1], [-1, -1, 1]].map((v) => v.map((c) => c * half));
  const tetraE = [[0, 1], [0, 2], [0, 3], [1, 2], [1, 3], [2, 3]];

  const n = 10000;
  const g = buildShape('crystal', n, R);
  const split = Math.round(0.6 * n);
  let cubeWorst = 0;
  let tetraWorst = 0;
  for (let i = 0; i < n; i++) {
    const p = at(g, i);
    if (i < split) cubeWorst = Math.max(cubeWorst, frameDist(p, cubeV, cubeE, R));
    else tetraWorst = Math.max(tetraWorst, frameDist(p, tetraV, tetraE, R));
  }
  ok(`前 ${split} 颗（60%）全在立方体棱上`, cubeWorst < R * 0.02, `最大偏离 ${cubeWorst.toFixed(3)}`);
  ok(`后 ${n - split} 颗（40%）全在三棱锥棱上`, tetraWorst < R * 0.02, `最大偏离 ${tetraWorst.toFixed(3)}`);
}

console.log('=== 立体心形 / 立体星形 ===');
{
  const g = buildShape('heart3d', N, R);
  let x0 = 1e9, x1 = -1e9, y1 = -1e9, z0 = 1e9, z1 = -1e9;
  for (let i = 0; i < N; i++) {
    const [x, y, z] = at(g, i);
    x0 = Math.min(x0, x); x1 = Math.max(x1, x);
    y1 = Math.max(y1, y);
    z0 = Math.min(z0, z); z1 = Math.max(z1, z);
  }
  // 设计值：厚度 = 0.40R·√(1−s²)，最厚处 s≈0.45 → z 跨度 ≈ 0.72R，对 x 跨度 ≈ 2R 得 0.36。
  // 判据给区间而不是精确值：换采样密度时 z 跨度会有几个百分点的抖动。
  const ratio = (z1 - z0) / (x1 - x0);
  ok('立体心形 有厚度（z/x ∈ [0.26, 0.44]）', ratio > 0.26 && ratio < 0.44, `实测 ${ratio.toFixed(3)}`);

  // 正视图仍是心形：顶部中间凹下去、两侧瓣更高。
  // 这一步是**旋转体做不到的** —— 旋转体每个 y 只剩最大半径，凹口会被抹平。
  const topOf = (lo, hi) => {
    let m = -1e9;
    for (let i = 0; i < N; i++) {
      const [x, y] = at(g, i);
      const ax = Math.abs(x);
      if (ax >= lo && ax <= hi) m = Math.max(m, y);
    }
    return m;
  };
  const mid = topOf(0, 0.12 * R);
  const lobe = topOf(0.18 * R, 0.32 * R);
  ok('立体心形 顶部凹口仍在（中缝低于两瓣）', lobe - mid > 0.10 * R,
    `中缝 ${mid.toFixed(2)} 两瓣 ${lobe.toFixed(2)}`);

  let lowY = 1e9, lowX = 0;
  for (let i = 0; i < N; i++) {
    const [x, y] = at(g, i);
    if (y < lowY) { lowY = y; lowX = Math.abs(x); }
  }
  ok('立体心形 底尖在中轴上', lowX < 0.12 * R, `|x|=${lowX.toFixed(2)}`);

  let inner = 0;
  for (let i = 0; i < N; i++) {
    const [x, y, z] = at(g, i);
    if (Math.hypot(x, y, z) < 0.55 * R) inner++;
  }
  ok('立体心形 内部有填充', inner / N > 0.06, `半径<0.55R 占 ${((inner / N) * 100).toFixed(1)}%`);

  let mz = 0;
  for (let i = 0; i < N; i++) mz += at(g, i)[2];
  mz /= N;
  ok('立体心形 z 方向对称', Math.abs(mz) < 0.02 * R, `均值 ${mz.toFixed(4)}`);
}

{
  const g = buildShape('star3d', N, R);
  const s = sidesOf(g, N, R);
  ok('立体星形 尖数 = 5', s.runs === 5, `实测 ${s.runs} 段 · med=${s.med.toFixed(2)} peak=${s.hi.toFixed(2)}`);

  // 厚度随半径收：分 6 个环带量 z 跨度，必须单调递减，且尖端不到最厚处的三分之一。
  // （椭圆透镜 profile 在 r→R 处衰减得比线性慢，所以「尖部很薄」要看好几个带，
  //  只看 0.85R 以上会把 0.9R 处仍有 44% 厚度的情况算成失败。）
  const zSpread = (lo, hi) => {
    let a = 1e9, b = -1e9, n = 0;
    for (let i = 0; i < N; i++) {
      const [x, y, z] = at(g, i);
      const r = Math.hypot(x, y);
      if (r >= lo * R && r < hi * R) { a = Math.min(a, z); b = Math.max(b, z); n++; }
    }
    return n ? b - a : NaN;
  };
  const bands = [[0.2, 0.4], [0.4, 0.6], [0.6, 0.8], [0.8, 0.9], [0.9, 0.95], [0.95, 1.01]];
  const spreads = bands.map(([lo, hi]) => zSpread(lo, hi));
  let monotone = true;
  for (let k = 1; k < spreads.length; k++) {
    if (!(spreads[k] <= spreads[k - 1] + 0.05)) monotone = false;
  }
  ok('立体星形 厚度随半径单调递减', monotone, spreads.map((v) => v.toFixed(2)).join(' → '));
  ok('立体星形 尖端不到最厚处的三分之一',
    spreads[spreads.length - 1] < spreads[0] * 0.35,
    `尖端 ${spreads[spreads.length - 1].toFixed(2)} / 最厚 ${spreads[0].toFixed(2)}`);

  let mz = 0, zmax = 0;
  for (let i = 0; i < N; i++) {
    const z = at(g, i)[2];
    mz += z;
    zmax = Math.max(zmax, Math.abs(z));
  }
  mz /= N;
  ok('立体星形 z 方向对称', Math.abs(mz) < 0.02 * R, `均值 ${mz.toFixed(4)}`);
  ok('立体星形 有实际厚度', zmax > 0.12 * R, `半厚 ${zmax.toFixed(2)}`);
}

console.log('\n=== 种子隔离 ===');
{
  const a = buildShape('cube', 500, R);
  const b = buildShape('crystal', 500, R);
  let same = 0;
  for (let i = 0; i < 500 * 3; i++) if (a.base[i] === b.base[i]) same++;
  ok('cube 与 crystal 的 base 不逐位相同', same < 500 * 3 * 0.2, `相同分量 ${same}/1500`);
}

console.log('\n=== 通用性质：无坏值、radius 线性、粒子数稳定 ===');
{
  let bad = 0;
  for (const s of SHAPES) {
    const g = buildShape(s.id, 500, R);
    for (let i = 0; i < 500; i++) {
      for (let a = 0; a < 3; a++) if (!Number.isFinite(g.base[i * 3 + a])) bad++;
      for (const f of ['size', 'spinRadius', 'spinAngle', 'spinSpeed']) {
        if (!Number.isFinite(g[f][i])) bad++;
      }
    }
  }
  ok(`${SHAPES.length} 种形状全部无 NaN/Infinity`, bad === 0, `坏值 ${bad}`);
}
{
  let worst = 0;
  for (const s of SHAPES) {
    const a = buildShape(s.id, 400, R);
    const b = buildShape(s.id, 400, R * 2);
    for (let i = 0; i < 400 * 3; i++) {
      const want = a.base[i] * 2;
      const got = b.base[i];
      if (Math.abs(want) < 1e-9) {
        if (Math.abs(got) > 1e-9) worst = 1;
        continue;
      }
      worst = Math.max(worst, Math.abs(got - want) / Math.abs(want));
    }
  }
  ok('radius 加倍 → 坐标严格加倍', worst < 1e-6, `最大相对误差 ${worst.toExponential(2)}`);
}
{
  let worst = 0;
  for (const s of ['circle', 'triangle', 'cube', 'torus', 'ball', 'wave', 'crystal']) {
    const gauge = (n) => {
      const g = buildShape(s, n, R);
      let hi = 0;
      for (let i = 0; i < n; i++) {
        hi = Math.max(hi, Math.hypot(g.base[i * 3], g.base[i * 3 + 1], g.base[i * 3 + 2]));
      }
      return hi;
    };
    const a = gauge(3000);
    const b = gauge(6000);
    worst = Math.max(worst, Math.abs(a - b) / a);
  }
  ok('粒子数翻倍时最大半径稳定', worst < 0.03, `最大相对差异 ${(worst * 100).toFixed(2)}%`);
}

console.log(`\n通过 ${pass} / 失败 ${fail}`);
if (fail > 0) process.exit(1);
