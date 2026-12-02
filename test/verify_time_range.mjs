// 「运动在时间上可变」与「粒子视野」的回归检查。对应 engine/19-时变运动、游戏内编辑与粒子视野.md，配方原文以那个文档为准。
//
// 验证的是「不改引擎代码，现有指令能做到什么」，以及视野方案里用到的几条几何关系：
//   A. 老通道一条 /particlex parameter：圆环半径 0.6 → 3.0（100 tick）后固定。
//      生成按 ParticleRunner.parameter 的真实循环（t 从 begin 加到 end，step 只有六位小数），
//      运动按 ParticleMixin.customMove 的字段语义逐 tick 推进（dx dy dz 是出生量，t 每 tick 加 speedStep）。
//   B. 新引擎 engine expr 做同一件事。中心手填，按 EngineParticle.applyExpression 的字段语义
//      （cx cy cz 是出生位置本身，x y z 是相对出生位置的偏移，实际位置 = cx+x）。
//      起始半径由 engine ring 360 0.05 决定，最小档 1.5254 格 —— 做不出老通道的 0.6。
//   C. 引力捕获后炸开：attract 0 + 两条径向表达式（速度按离球心距离 / 等速）。
//      捕获落点按 EngineParticle.stepForces 的终态分布（r = capture·cbrt(u)，方向均匀）。
//      径向式子必须写 cx+x：只写 cx 拿到的是「引力点 → 出生点」，不是「引力点 → 捕获点」。
//   D. 视野的几何关系：投影尺寸 ∝ 1/d、保持像素大小所需颗数 ∝ 1/d²、淡入曲线两端、现有距离衰减。
//   E. 新引擎 expr 不能带引号：greedyString 原样交给表达式，表达式不认双引号。
//
// 用法：node test/verify_time_range.mjs
//   依赖：node。除了重写同目录的 verify_time_range_report.txt，不碰仓库里别的文件。
//   退出码：全部通过 0，否则 1。
//   自检：node test/verify_time_range.mjs --selftest 把参照半径和参照速度各转错 0.1%，
//         A / B / C1 / C2 必须报失败并退出 1 —— 检查「这个检查会不会失败」。
//
// 这里只证明式子对不对、几何关系成立不成立，证明不了游戏里的观感和帧率。

import fs from 'node:fs';

import { ParticleStruct, parseAndCompile } from '../src/engine/eval.js';

const SELFTEST = process.argv.includes('--selftest');
const startedAt = Date.now();
const problems = [];
const lines = [];
const log = (...a) => { const s = a.join(' '); lines.push(s); console.log(s); };

// 报告文件入库，控制台只给人看。耗时每次都不一样，写进文件会让每次跑完都 dirty 一份跟踪文件，
// 所以落盘前把它摘掉 —— 结论、各项数值照旧。
const forFile = (ls) => ls.map((l) => l.replace(/，耗时 [\d.]+ 秒 ===$/, ' ==='));
const fmt6 = n => { let s = n.toFixed(6); if (s.includes('.')) s = s.replace(/0+$/, '').replace(/\.$/, ''); return s === '-0' ? '0' : s; };
const compile = (src) => { try { return parseAndCompile(src) || null; } catch { return null; } };
const newStruct = () => { const st = new ParticleStruct(); st.cr = st.cg = st.cb = 1; st.alpha = 1; st.size = 1; return st; };
// JS 移植版只认旧拼写 destory（游戏里是 destroy），这里每 tick 调用前都把它清回 0
const DESTROY = 'destory';
// 自检时把参照半径、参照速度各转错 0.1%
const EXPECT = SELFTEST ? 1.001 : 1.0;
const R_TOL = 1e-6;      // ParticleStruct 的字段是单精度量级，半径 3 时的舍入误差约 2e-7

// ------------------------------------------------------------------ A. 老通道
log('=== A. 老通道一条指令：圆环半径 0.6 → 3.0（100 tick）后固定 ===');
const N_RING = 360, R0 = 0.6, GROW_TICKS = 100, RUN_TICKS = 260;
const targetR = tick => R0 * (1 + 4 * Math.min(tick / GROW_TICKS, 1));
// 新引擎的环半径由指令算出来：EngineParticles.shellRadius(n)·√size·1.6（size 下限 0.05）
const shellRadius = count => 3.5 + 0.9 * Math.sqrt(Math.max(1, count) / 500);
const ENGINE_SIZE = 0.05;
const R0_B = shellRadius(N_RING) * Math.sqrt(ENGINE_SIZE) * 1.6;   // ≈ 1.5255
const targetRB = tick => R0_B * (1 + 4 * Math.min(tick / GROW_TICKS, 1));
const STEP6 = fmt6(1 / (N_RING - 1));      // 指令里的 step 只有六位小数
const STEP_NUM = Number(STEP6);
const GEN_A = `a=t*6.283185;x=cos(a)*${fmt6(R0)};y=0;z=sin(a)*${fmt6(R0)}`;
const SPD_A = `k=min(t*${fmt6(1 / GROW_TICKS)},1);s=1+4*k;vx=dx*s-x;vy=dy*s-y;vz=dz*s-z`;
{
  const gen = compile(GEN_A), spd = compile(SPD_A);
  if (!gen || !spd) {
    problems.push('[A] 表达式编译失败');
  } else {
    const st = newStruct(), ps = [];
    for (let t = 0; t <= 1; t += STEP_NUM) {        // ParticleRunner.parameter：for (t = begin; t <= end; t += step)
      st.t = t; gen.invoke(st);
      ps.push({ b: [st.x, st.y, st.z], p: [st.x, st.y, st.z] });
    }
    let maxDev = 0, maxStep = 0, holdMin = Infinity, holdMax = -Infinity;
    const samples = [];
    for (let tick = 0; tick <= RUN_TICKS; tick++) {
      let rMin = Infinity, rMax = -Infinity;
      for (const q of ps) {
        st.x = q.p[0]; st.y = q.p[1]; st.z = q.p[2];
        st.dx = q.b[0]; st.dy = q.b[1]; st.dz = q.b[2]; st.t = tick; st.destory = 0;
        spd.invoke(st);
        maxStep = Math.max(maxStep, Math.hypot(st.vx, st.vy, st.vz));
        q.p = [q.p[0] + st.vx, q.p[1] + st.vy, q.p[2] + st.vz];
        const r = Math.hypot(...q.p);
        rMin = Math.min(rMin, r); rMax = Math.max(rMax, r);
        maxDev = Math.max(maxDev, Math.abs(r - EXPECT * targetR(tick)));
        if (tick > GROW_TICKS) { holdMin = Math.min(holdMin, r); holdMax = Math.max(holdMax, r); }
      }
      if ([0, 20, 50, 99, 100, 101, 200, 260].includes(tick)) samples.push(`t=${tick}: ${rMin.toFixed(4)}..${rMax.toFixed(4)}`);
    }
    const cmd = `/particlex parameter minecraft:end_rod ~ ~ ~ 1 1 1 1 0 0 0 0 1 "${GEN_A}" ${STEP6} -1 "${SPD_A}" 1.0 gring`;
    log(`按 parameter 的循环实际生成 ${ps.length} 颗（step ${STEP6}）；生成式 ${GEN_A.length} 字符，速度式 ${SPD_A.length} 字符，整条指令 ${cmd.length} 字符`);
    log(cmd);
    log(`半径（各 tick 最小..最大）: ${samples.join(' | ')}`);
    log(`与目标半径 R0·(1+4·min(t/100,1)) 的最大偏差 ${maxDev.toExponential(2)}；单 tick 最大位移 ${maxStep.toFixed(4)} 格（等速长，每 tick ${fmt6(4 * R0 / GROW_TICKS)} 格）；t>100 后半径 ${holdMin.toFixed(6)}..${holdMax.toFixed(6)}`);
    if (maxDev > R_TOL) problems.push(`[A] 圆环半径与目标曲线偏差 ${maxDev.toExponential(2)}，超过 ${R_TOL}`);
    if (maxStep > 4 * R0 / GROW_TICKS + R_TOL) problems.push(`[A] 单 tick 位移 ${maxStep.toFixed(4)} 格，超过每 tick 应走的 ${fmt6(4 * R0 / GROW_TICKS)} 格（有跳变）`);
    if (holdMax - holdMin > R_TOL) problems.push(`[A] t>100 后半径仍在变：${holdMin.toFixed(6)}..${holdMax.toFixed(6)}`);
    if (cmd.length > 256) problems.push(`[A] 整条指令 ${cmd.length} 字符，超过聊天栏的 256`);
  }
}

// ------------------------------------------------------------------ B. 新引擎
log('');
log('=== B. 新引擎 engine expr：同一效果，中心手填 ===');
const CENTER = [100, 64, 200];
const EXPR_B = `k=min(t*${fmt6(1 / GROW_TICKS)},1);s=4*k;bx=cx-${CENTER[0]};by=cy-${CENTER[1]};bz=cz-${CENTER[2]};vx=bx*s-x;vy=by*s-y;vz=bz*s-z`;
// 写错的样子：把 s 当成「目标半径倍数」直接乘出生位置，忘了 x 是相对出生位置的偏移
const EXPR_B_WRONG = `k=min(t*${fmt6(1 / GROW_TICKS)},1);s=1+4*k;bx=cx-${CENTER[0]};by=cy-${CENTER[1]};bz=cz-${CENTER[2]};vx=bx*s-x;vy=by*s-y;vz=bz*s-z`;
function simEngine(expr) {
  const blk = compile(expr);
  if (!blk) return null;
  const st = newStruct(), ps = [];
  for (let i = 0; i < N_RING; i++) {
    const a = i * 2 * Math.PI / N_RING;
    ps.push({ b: [Math.cos(a) * R0_B, 0, Math.sin(a) * R0_B], o: [0, 0, 0] });   // b = 出生位置相对环心
  }
  let maxDev = 0, maxStep = 0, holdMin = Infinity, holdMax = -Infinity, lastMin = Infinity, lastMax = -Infinity;
  for (let tick = 0; tick <= RUN_TICKS; tick++) {
    lastMin = Infinity; lastMax = -Infinity;
    for (const q of ps) {
      // applyExpression：首次调用时 cx cy cz = 基准位置；x y z = 当前位置减它；t 从 0 起、每次调用后加 step
      st.x = q.o[0]; st.y = q.o[1]; st.z = q.o[2];
      st.cx = q.b[0] + CENTER[0]; st.cy = q.b[1] + CENTER[1]; st.cz = q.b[2] + CENTER[2];
      st.t = tick; st.vx = 0; st.vy = 0; st.vz = 0; st.destory = 0;
      blk.invoke(st);
      maxStep = Math.max(maxStep, Math.hypot(st.vx, st.vy, st.vz));
      q.o[0] += st.vx; q.o[1] += st.vy; q.o[2] += st.vz;          // stepForces：无力场、drag 1 时只做速度 → 位移
      const r = Math.hypot(q.b[0] + q.o[0], q.b[1] + q.o[1], q.b[2] + q.o[2]);
      lastMin = Math.min(lastMin, r); lastMax = Math.max(lastMax, r);
      maxDev = Math.max(maxDev, Math.abs(r - EXPECT * targetRB(tick)));
      if (tick > GROW_TICKS) { holdMin = Math.min(holdMin, r); holdMax = Math.max(holdMax, r); }
    }
  }
  return { maxDev, maxStep, holdMin, holdMax, lastMin, lastMax };
}
{
  const r = simEngine(EXPR_B);
  if (!r) {
    problems.push('[B] 表达式编译失败');
  } else {
    log(`表达式 ${EXPR_B.length} 字符：${EXPR_B}`);
    log(`起始半径 ${R0_B.toFixed(4)} 格（engine ring ${N_RING} ${ENGINE_SIZE}），目标曲线是同比例放大 5 倍；与目标半径的最大偏差 ${r.maxDev.toExponential(2)}；单 tick 最大位移 ${r.maxStep.toFixed(4)} 格；t>100 后半径 ${r.holdMin.toFixed(6)}..${r.holdMax.toFixed(6)}；t=260 时 ${r.lastMin.toFixed(4)}..${r.lastMax.toFixed(4)}`);
    if (r.maxDev > R_TOL) problems.push(`[B] 圆环半径与目标曲线偏差 ${r.maxDev.toExponential(2)}，超过 ${R_TOL}`);
    if (r.maxStep > 4 * R0_B / GROW_TICKS + R_TOL) problems.push(`[B] 单 tick 位移 ${r.maxStep.toFixed(4)} 格，超过每 tick 应走的 ${fmt6(4 * R0_B / GROW_TICKS)} 格（有跳变）`);
    if (r.holdMax - r.holdMin > R_TOL) problems.push(`[B] t>100 后半径仍在变：${r.holdMin.toFixed(6)}..${r.holdMax.toFixed(6)}`);
    if (EXPR_B.length > 256) problems.push(`[B] 表达式 ${EXPR_B.length} 字符，超过聊天栏的 256`);
    const w = simEngine(EXPR_B_WRONG);
    if (w) log(`对照（只作说明，不判）：把 s 写成 1+4*k 直接乘出生位置（忘了减出生位置）→ t=260 时半径 ${w.lastMin.toFixed(4)}..${w.lastMax.toFixed(4)}，是目标的 ${(w.lastMax / targetRB(RUN_TICKS)).toFixed(1)} 倍（起始半径的 6 倍 vs 5 倍）`);
  }
}

// ------------------------------------------------------------------ C. 捕获后炸开
log('');
log('=== C. 引力捕获后炸开：attract 0 + 径向表达式 ===');
const ATTRACTOR = [100, 64, 200], CAPTURE = 1.0, BURST = 0.2, N_CAP = 400, FLY_TICKS = 100;
// C1：速度 = 0.2 × min(到球心距离, 1)。那个 max(r,1) 是封顶，写成 ax/r 会每 tick 复算、指数发散。
const EXPR_C1 = `ax=cx+x-${ATTRACTOR[0]};ay=cy+y-${ATTRACTOR[1]};az=cz+z-${ATTRACTOR[2]};`
  + `r=max(sqrt(ax*ax+ay*ay+az*az),0.05);vx=ax*${BURST}/max(r,1);vy=ay*${BURST}/max(r,1);vz=az*${BURST}/max(r,1)`;
const EXPR_C2 = `ax=cx+x-${ATTRACTOR[0]};ay=cy+y-${ATTRACTOR[1]};az=cz+z-${ATTRACTOR[2]};`
  + `r=max(sqrt(ax*ax+ay*ay+az*az),0.05);vx=ax/r*${BURST};vy=ay/r*${BURST};vz=az/r*${BURST}`;
// 每颗粒子返回 { cap: 捕获点, birth: 出生位置 }。cx 是出生位置本身，x 是相对它的偏移，两者相加才是当前位置。
function capturedPoints() {
  let seed = 20261125;
  const rnd = () => (seed = (seed * 1103515245 + 12345) % 2147483648) / 2147483648;
  const out = [];
  for (let i = 0; i < N_CAP; i++) {
    // EngineParticle.stepForces：cr = capture·cbrt(u1)，cc = 1-2u2，ph = 2π·u3
    const cr = CAPTURE * Math.cbrt(rnd()), cc = 1 - 2 * rnd(), ss = Math.sqrt(Math.max(0, 1 - cc * cc)), ph = 2 * Math.PI * rnd();
    const cap = [ATTRACTOR[0] + cr * ss * Math.cos(ph), ATTRACTOR[1] + cr * cc, ATTRACTOR[2] + cr * ss * Math.sin(ph)];
    // 出生位置取在半径 R0_B 的环上（和 B 段同一个环）；离捕获点越远，x y z 越大
    const ba = i * 2 * Math.PI / N_CAP;
    const birth = [ATTRACTOR[0] + Math.cos(ba) * R0_B, ATTRACTOR[1], ATTRACTOR[2] + Math.sin(ba) * R0_B];
    out.push({ cap, birth });
  }
  return out;
}
const crossLen = (u, v) => Math.hypot(u[1] * v[2] - u[2] * v[1], u[2] * v[0] - u[0] * v[2], u[0] * v[1] - u[1] * v[0]);
function simBurst(tag, label, expr, speedOf, steady) {
  const blk = compile(expr);
  if (!blk) { problems.push(`[${tag}] 表达式编译失败`); return; }
  const st = newStruct();
  let maxSpeedErr = 0, maxSpeedErr0 = 0, maxOffRay = 0;
  let minSpd = Infinity, maxSpd = 0, minSpd0 = Infinity, maxSpd0 = 0, maxDist = 0;
  for (const { cap, birth } of capturedPoints()) {
    const ray = cap.map((v, k) => v - ATTRACTOR[k]);
    const want = speedOf(ray);
    const off = [0, 0, 0];
    for (let tick = 0; tick < FLY_TICKS; tick++) {
      // attract 0 之后：captured 标记在 stepForces 里清掉，速度由表达式给，off 每 tick 累加
      // cx cy cz = 出生位置，x y z = 相对出生位置的偏移；cx+x 必须等于当前（捕获点 + 已飞出）
      st.x = cap[0] - birth[0] + off[0]; st.y = cap[1] - birth[1] + off[1]; st.z = cap[2] - birth[2] + off[2];
      st.cx = birth[0]; st.cy = birth[1]; st.cz = birth[2]; st.t = tick;
      st.vx = 0; st.vy = 0; st.vz = 0; st.destory = 0;
      blk.invoke(st);
      const spd = Math.hypot(st.vx, st.vy, st.vz);
      minSpd = Math.min(minSpd, spd); maxSpd = Math.max(maxSpd, spd);
      if (tick === 0) {
        minSpd0 = Math.min(minSpd0, spd); maxSpd0 = Math.max(maxSpd0, spd);
        maxSpeedErr0 = Math.max(maxSpeedErr0, Math.abs(spd - EXPECT * want));
      }
      maxSpeedErr = Math.max(maxSpeedErr, Math.abs(spd - EXPECT * want));
      maxOffRay = Math.max(maxOffRay, crossLen([st.vx, st.vy, st.vz], ray) / (spd || 1));
      off[0] += st.vx; off[1] += st.vy; off[2] += st.vz;
    }
    const moved = off.map((v, k) => cap[k] + v - ATTRACTOR[k]);
    maxOffRay = Math.max(maxOffRay, crossLen(moved, ray) / (Math.hypot(...moved) || 1));
    maxDist = Math.max(maxDist, Math.hypot(...off));
  }
  log(`${tag} ${label}（${expr.length} 字符）：${N_CAP} 颗 × ${FLY_TICKS} tick，初速 ${minSpd0.toFixed(4)}..${maxSpd0.toFixed(4)} 格/tick，`
    + `末速 ${minSpd.toFixed(4)}..${maxSpd.toFixed(4)}，离「引力点 → 捕获点」射线的最大偏离 ${maxOffRay.toExponential(2)}（归一化），`
    + `${FLY_TICKS} tick 后最远飞出 ${maxDist.toFixed(2)} 格`);
  log(`    ${expr}`);
  if (maxSpeedErr0 > 1e-6) problems.push(`[${tag}] 初速与参照差 ${maxSpeedErr0.toExponential(2)}`);
  if (steady && maxSpeedErr > 1e-6) problems.push(`[${tag}] 速度在飞的过程中与参照不符 ${maxSpeedErr.toExponential(2)}`);
  if (maxSpd > BURST + 1e-6) problems.push(`[${tag}] 速度发散了：最大 ${maxSpd.toFixed(4)} 格/tick，超过封顶 ${BURST}`);
  if (maxOffRay > 1e-6) problems.push(`[${tag}] 有粒子偏离射线，最大 ${maxOffRay.toExponential(2)}`);
}
// C1：速度随距离、但封顶在 1 格。初速 = 0.2·min(d0,1)，之后随外飞涨到封顶 0.2，所以只判初速 + 不发散。
simBurst('C1', '速度 = 0.2 × min(到球心距离, 1)（封顶，不发散）', EXPR_C1, ray => BURST * Math.min(Math.hypot(...ray), 1), false);
// C2 归一化后方向固定、速度恒定，整段都判
simBurst('C2', '速度 = 0.2（等速）', EXPR_C2, () => BURST, true);

// ------------------------------------------------------------------ D. 视野的几何关系
log('');
log('=== D. 视野的几何关系（1080p，FOV 70） ===');
const FOV = 70, WIN_H = 1080;
const focal = 0.5 * WIN_H / Math.tan(FOV * Math.PI / 360);
// EngineParticleRenderState：投影直径 = (size × lookSizeMul) × 2 / 深度 × 焦距
const LOOK_SIZE_MUL = 2.2;
const apparent = (size, d) => size * LOOK_SIZE_MUL * 2 * focal / d;
log(`焦距 ${focal.toFixed(1)} 像素；一颗 size 的光点在 d 格外的投影直径：`);
for (const size of [0.35, 1.4]) {
  log(`  size ${size}: ` + [16, 32, 64, 128, 256, 512].map(d => `${d} 格 ${apparent(size, d).toFixed(2)} px`).join(' | ')
    + `；降到 1 像素要 ${fmt6(size * LOOK_SIZE_MUL * 2 * focal)} 格，2 像素 ${fmt6(size * LOOK_SIZE_MUL * focal)} 格`);
}
{
  let bad = false;
  for (const size of [0.35, 1.4]) for (const d of [16, 64, 256]) {
    if (Math.abs(apparent(size, d) * d / (size * LOOK_SIZE_MUL * 2 * focal) - 1) > 1e-9) bad = true;
  }
  if (bad) problems.push('[D] 投影尺寸不是 ∝ 1/d');
}
// 保持每颗约 P 像素时盖住半径 R 的形状所需的颗数（按 2 倍重叠估）：N = 8·(R·focal/(d·P))²
const R_SHAPE = 10, P_KEEP = 4;
const need = d => 8 * Math.pow(R_SHAPE * focal / (d * P_KEEP), 2);
log(`盖住半径 ${R_SHAPE} 格的形状、每颗保持约 ${P_KEEP} 像素（按 2 倍重叠估，不是实测）：`
  + [64, 128, 256, 512].map(d => `${d} 格 ${Math.round(need(d))} 颗`).join(' | '));
// 颗数只跟「几像素一颗」有关，与 size 无关；反过来，要每颗 P 像素，size 得多大
const sizeForPx = (d, px) => px * d / (LOOK_SIZE_MUL * 2 * focal);
log(`  同样 ${P_KEEP} 像素下反推 size：` + [64, 128, 256, 512].map(d => `${d} 格 ${sizeForPx(d, P_KEEP).toFixed(3)}`).join(' | '));
if (Math.abs(apparent(sizeForPx(64, P_KEEP), 64) - P_KEEP) > 1e-9) problems.push('[D] 反推 size 与投影公式不自洽');
if (Math.abs(need(64) / need(256) - 16) > 1e-9) problems.push('[D] 等像素所需颗数不是 ∝ 1/d²');
const FAR = 48, BAND = 16;
const fade = d => { const f = Math.max(0, Math.min(1, (FAR - d) / BAND)); return f * f * (3 - 2 * f); };
log(`淡入带 far=${FAR}、band=${BAND}：` + [24, 32, 36, 40, 44, 48].map(d => `${d} 格 ${fade(d).toFixed(2)}`).join(' | '));
if (fade(FAR) !== 0 || fade(FAR - BAND) !== 1) problems.push('[D] 淡入曲线两端不是 0 / 1');
for (let d = 0; d <= 64; d += 0.25) if (fade(d + 0.25) > fade(d) + 1e-12) { problems.push('[D] 淡入曲线不是单调的'); break; }
// EngineParticleRenderState.depthAtten：1/(1+d/ref)²
const atten = (d, ref) => ref <= 0 ? 1 : 1 / Math.pow(1 + d / ref, 2);
for (const ref of [60, 200, 0]) {
  log(`现有距离衰减 atten=${ref}: ` + [32, 64, 128, 256].map(d => `${d} 格 ${atten(d, ref).toFixed(3)}`).join(' | '));
}
if (atten(64, 60) !== 1 / Math.pow(1 + 64 / 60, 2)) problems.push('[D] 距离衰减公式与源码不一致');
// 成本估算用的是 06-路线与验证 的回归常数：tick 72.2 ns/颗（原版基线）.. 287 ns/颗（最重的真实效果）；
// 光影下渲染边际约 135..220 ns/颗（30000 颗 8.69 ms、100000 颗 26.5 ms，扣掉约 4.65 ms 的 0 颗基线）
log(`一万颗远处粒子每帧白花的估算：${(10000 * (72.2 + 135) / 1e6).toFixed(1)}..${(10000 * (287 + 220) / 1e6).toFixed(1)} ms（估算，未实测）`);

// ------------------------------------------------------------------ E. 引号
log('');
log('=== E. 新引擎 expr 不能带引号 ===');
const QUOTED = '"vx=0.5"';
const quoted = compile(QUOTED), plain = compile('vx=0.5');
log(`${QUOTED} → ${quoted ? '能编译' : '编译失败'}；vx=0.5 → ${plain ? '能编译' : '编译失败'}；`
  + `手册写法 vx=x/dis*0.3;vz=z/dis*0.3 → ${compile('vx=x/dis*0.3;vz=z/dis*0.3') ? '能编译' : '编译失败'}`);
if (quoted) problems.push('[E] 带双引号的表达式居然能编译，本节结论要改');
if (!plain) problems.push('[E] 不带引号的表达式编译失败，本节结论要改');

// ------------------------------------------------------------------ 结论
log('');
if (SELFTEST) {
  const tags = ['A', 'B', 'C1', 'C2'];
  const missing = tags.filter(t => !problems.some(p => p.startsWith(`[${t}]`)));
  log(`=== 自检：参照转错 0.1% 后 ${problems.length} 项报失败${missing.length ? `；但 ${missing.join(' ')} 没报，检查失效` : '（A B C1 C2 都报了）'}，退出码 1 ===`);
  for (const p of problems) log(`  [未通过] ${p}`);
  if (missing.length) problems.push(`[自检] ${missing.join(' ')} 在参照转错后没有报失败`);
} else {
  log(`=== 结论：${problems.length ? `${problems.length} 项未通过` : '全部通过'}，耗时 ${((Date.now() - startedAt) / 1000).toFixed(1)} 秒 ===`);
  for (const p of problems) log(`  [未通过] ${p}`);
}

fs.writeFileSync(new URL('./verify_time_range_report.txt', import.meta.url), forFile(lines).join('\n') + '\n', 'utf8');
if (problems.length > 0 || SELFTEST) process.exitCode = 1;
