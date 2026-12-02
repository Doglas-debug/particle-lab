// 4D 形体配方的回归检查。对应 engine/18-四维形体实现路径.md，配方原文以那个文档为准。
//
// 验证的是「不改引擎代码，只靠表达式能不能做出 4D 旋转 / w 分带」。做法：
//   A1.  生成表达式（/particlex parameter 的第一段）铺出来的点是否落在真实棱 / 面上。
//   A1b. 同上，但按 ParticleRunner.parameter 的真实循环（t 从 0 加到 1，step 只有六位小数）。
//   A2.  老通道速度表达式逐 tick 仿真（ParticleMixin.customMove 的字段语义），与真实 4D 坐标旋转后的
//        正向投影比对。出生位置是正向算出来的，表达式必须自己反解 —— 所以这里量的是「式子对不对」。
//   A4.  整体放大 4 倍的写法，并把整条指令原文打印出来。
//   B.   同一批表达式抽样送进 Java 参考实现（ref/classes），和 JS 移植版逐字段比对。
//        这一段只能证明「两端算的是同一个式子」，证明不了式子对；A 段才是几何参照。
//   C.   新引擎（EngineParticle.applyExpression 的语义）下同一套反解能否跟踪目标位置。
//   D.   几种 4D 形体沿 w 的切片数值。
//   E.   表达式与整条指令的长度。
//
// 用法：node test/verify_4d.mjs
//   依赖：node；B 段另需 ref/classes 与 ref/lib/asm.jar（编译产物，未入库），java 先取 JAVA_HOME，没有再取 PATH。
//   缺任一项时跳过 B 段并照常给出结论，不算失败。
//   退出码：全部通过 0，否则 1。除了重写同目录的 verify_4d_report.txt，不碰仓库里别的文件。

import { spawn, spawnSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';

import { ParticleStruct, parseAndCompile, runCase, PROTOCOL_FIELDS } from '../src/engine/eval.js';

const ROOT = path.resolve(import.meta.dirname, '..');
const startedAt = Date.now();
const problems = [];

const F = PROTOCOL_FIELDS;
const K = 0.25;        // 4D 透视系数：s = 1/(1 + K*w')
const OMEGA = 0.04;    // 每 tick 转的弧度（x–w 平面）
const TICKS = 160;     // 约 0.9 圈
const lines = [];
const log = (...a) => { const s = a.join(' '); lines.push(s); console.log(s); };

// 报告文件入库，控制台只给人看。耗时每次都不一样，写进文件会让每次跑完都 dirty 一份跟踪文件，
// 所以落盘前把它摘掉 —— 结论、各项数值照旧。
const forFile = (ls) => ls.map((l) => l.replace(/，耗时 [\d.]+ 秒 ===$/, ' ==='));
const hyp = (x, y, z) => Math.sqrt(x * x + y * y + z * z);
const fmt6 = n => { let s = n.toFixed(6); if (s.includes('.')) s = s.replace(/0+$/, '').replace(/\.$/, ''); return s === '-0' ? '0' : s; };

// ------------------------------------------------------------------ 表达式
const H_IN = 0.8;        // 内立方体半边长 = 1/(1+K)
const H_OUT = 4 / 3;     // 外立方体半边长 = 1/(1-K)，指令里只能写 6 位小数

// 生成表达式（parameter 模式，t 从 0 到 1）。写法照抄 web/shapes.js 立方体棱：
// 整数下标 + floor/min 分解，比较结果当 0/1 权重，不用三元（网页 JS 引擎没有 ?:）。
function genCube(h, total) {
  const I = total - 1;
  return `k=min(floor(t*${I}+0.5),${I});e=min(floor(k*12*1.0/${I + 1}),11);`
    + `f=min(max(k*12*1.0/${I + 1}-e,0),1);ax=floor(e*0.25);m=e-ax*4;u=m-2*floor(m*0.5);v=floor(m*0.5);`
    + `pp=(2*f-1)*${h};qq=(2*u-1)*${h};rr=(2*v-1)*${h};X0=(ax<1);Y0=(ax>0)*(ax<2);Z0=(ax>1);`
    + `x=X0*pp+(1-X0)*qq;y=Y0*pp+(1-Y0)*(X0*qq+Z0*rr);z=Z0*pp+(1-Z0)*rr`;
}
function genLink(total) {
  const J = total - 1;
  return `k=min(floor(t*${J}+0.5),${J});e=min(floor(k*8*1.0/${J + 1}),7);a=k*8*1.0/${J + 1}-e;`
    + `u=e-2*floor(e*0.5);v=floor(e*0.5)-2*floor(e*0.25);w=floor(e*0.25);`
    + `r=0.8+a*${fmt6(H_OUT - H_IN)};x=(1-2*u)*r;y=(1-2*v)*r;z=(1-2*w)*r`;
}
// 速度表达式（speedExpression，t 是 moveT，每 tick 加 speedStep=1）。
// 内/外立方体：w0 = +1 / -1 是已知常量，X = dx/s0。
// 连接棱：棱上点满足 |(X,Y,Z)| = sqrt(3)，所以 s0 = ddis/sqrt(3)，w0 = (1/s0 - 1)/K = (g-1)/K。
const spIn = `ca=cos(t*${OMEGA});sb=sin(t*${OMEGA});px=dx*${fmt6(1 / H_IN)};py=dy*${fmt6(1 / H_IN)};`
  + `pz=dz*${fmt6(1 / H_IN)};u=px*ca-sb;w=px*sb+ca;q=1/(1+${K}*w);vx=u*q-x;vy=py*q-y;vz=pz*q-z`;
const spOut = `ca=cos(t*${OMEGA});sb=sin(t*${OMEGA});px=dx*${fmt6(1 / H_OUT)};py=dy*${fmt6(1 / H_OUT)};`
  + `pz=dz*${fmt6(1 / H_OUT)};u=px*ca+sb;w=px*sb-ca;q=1/(1+${K}*w);vx=u*q-x;vy=py*q-y;vz=pz*q-z`;
const spLink = `ca=cos(t*${OMEGA});sb=sin(t*${OMEGA});g=1.7320508/ddis;w=(g-1)*${1 / K};`
  + `px=dx*g;py=dy*g;pz=dz*g;u=px*ca-w*sb;w=px*sb+w*ca;q=1/(1+${K}*w);vx=u*q-x;vy=py*q-y;vz=pz*q-z`;
// 把 w 编码进大小和颜色（想法 3），接在速度表达式后面。
const wCue = ';size=1-0.4*w;cr=0.5+0.5*w;cg=0.6-0.4*abs(w);cb=1-0.5*w;alpha=1';
// w 分带（想法 2/4 的机制）：只让 w' 落在窄带里的粒子可见。
//   scan：带的中心 c 随时间来回扫（模拟 4D 物体沿 w 穿过三维空间）
//   bands：5 条固定的等 w 带（等高线）
const scan = ';c=sin(t*0.02);b=abs(w-c)<0.04;size=0.02+b*0.6;alpha=0.05+b*0.95;cr=0.5+0.5*w;cg=0.6-0.4*abs(w);cb=1-0.5*w';
const scanW = ';c=sin(t*0.02);b=abs(w-c)<0.1;size=0.02+b*0.6;alpha=0.05+b*0.95';
const bands = ';b=(abs(w+0.8)<0.03)+(abs(w+0.4)<0.03)+(abs(w)<0.03)+(abs(w-0.4)<0.03)+(abs(w-0.8)<0.03);size=0.02+b*0.6;alpha=0.05+b*0.95';
// 面采样组：超立方体边界里「X 与 w 变化、Y/Z 固定为 ±1」的 4 个正方形面（棱被连接棱扫出来的那类面）。
// 出生位置 p0 = (X, sy, sz)·s(w0)，Y、Z 是已知常量 ±1，所以 s0 = |dy|，w0 = (1/s0 - 1)/K。
//   注意与连接棱的区别：连接棱里 g = sqrt(3)/ddis 是 1/s0，这里 g = |dy| 是 s0 本身，反解式差一个倒数。
// 除法一律写 *1.0/整数：预先算好的六位小数倒数（如 0.083333）在格点边界上会 floor 错一格。
const R_FACE = 12, N_FACE = 4 * R_FACE * R_FACE;
const genFace = `k=min(floor(t*${N_FACE - 1}+0.5),${N_FACE - 1});f=min(floor(k*1.0/${R_FACE * R_FACE}),3);m=k-f*${R_FACE * R_FACE};`
  + `i=floor(m*1.0/${R_FACE});j=m-i*${R_FACE};u=2*(i+0.5)*1.0/${R_FACE}-1;v=(j+0.5)*1.0/${R_FACE};`
  + `s=0.8+v*${fmt6(H_OUT - H_IN)};sy=1-2*(f-2*floor(f*0.5));sz=1-2*floor(f*0.5);x=u*s;y=sy*s;z=sz*s`;
const spFace = `ca=cos(t*${OMEGA});sb=sin(t*${OMEGA});g=abs(dy);w=(1/g-1)*${1 / K};`
  + `px=dx/g;py=dy/g;pz=dz/g;u=px*ca-w*sb;w=px*sb+w*ca;q=1/(1+${K}*w);vx=u*q-x;vy=py*q-y;vz=pz*q-z`;
// 其余四组面。内/外立方体的 6 个面 w0 是常量，直接复用 spIn / spOut。
// Y-w / Z-w 面有两个固定坐标（都是 ±1），所以 s0 = hyp(两个固定分量)/sqrt(2)。
function genCubeFace(h, R) {
  const N = 6 * R * R, I = N - 1;
  return `k=min(floor(t*${I}+0.5),${I});f=min(floor(k*1.0/${R * R}),5);m=k-f*${R * R};i=floor(m*1.0/${R});j=m-i*${R};`
    + `ub=2*(i+0.5)*1.0/${R}-1;vc=2*(j+0.5)*1.0/${R}-1;a=floor(f*0.5);sg=1-2*(f-2*a);X0=(a<1);Y0=(a>0)*(a<2);Z0=(a>1);`
    + `x=X0*sg*${h}+(1-X0)*ub*${h};y=Y0*sg*${h}+(1-Y0)*(X0*ub+Z0*vc)*${h};z=Z0*sg*${h}+(1-Z0)*vc*${h}`;
}
function genLatFace(axis, R) {
  const N = 4 * R * R, I = N - 1;
  const perm = ['x=u*s;y=s1*s;z=s2*s', 'x=s1*s;y=u*s;z=s2*s', 'x=s1*s;y=s2*s;z=u*s'];
  return `k=min(floor(t*${I}+0.5),${I});f=min(floor(k*1.0/${R * R}),3);m=k-f*${R * R};i=floor(m*1.0/${R});j=m-i*${R};`
    + `u=2*(i+0.5)*1.0/${R}-1;v=(j+0.5)*1.0/${R};s=0.8+v*${fmt6(H_OUT - H_IN)};s1=1-2*(f-2*floor(f*0.5));s2=1-2*floor(f*0.5);`
    + perm[axis];
}
const spFaceY = `ca=cos(t*${OMEGA});sb=sin(t*${OMEGA});g=sqrt(dx*dx+dz*dz)/1.4142136;w=(1/g-1)*${1 / K};`
  + `px=dx/g;py=dy/g;pz=dz/g;u=py*ca-w*sb;w=py*sb+w*ca;q=1/(1+${K}*w);vx=px*q-x;vy=u*q-y;vz=pz*q-z`;
const spFaceZ = `ca=cos(t*${OMEGA});sb=sin(t*${OMEGA});g=sqrt(dx*dx+dy*dy)/1.4142136;w=(1/g-1)*${1 / K};`
  + `px=dx/g;py=dy/g;pz=dz/g;u=pz*ca-w*sb;w=pz*sb+w*ca;q=1/(1+${K}*w);vx=px*q-x;vy=py*q-y;vz=u*q-z`;
const genFaceIn = genCubeFace(fmt6(H_IN), R_FACE), genFaceOut = genCubeFace(fmt6(H_OUT), R_FACE);
const genFaceY = genLatFace(1, R_FACE), genFaceZ = genLatFace(2, R_FACE);

const PER_EDGE = 60;
const N_CUBE = 12 * PER_EDGE, N_LINK = 8 * PER_EDGE;
const EXPR = {
  genIn: genCube(fmt6(H_IN), N_CUBE), genOut: genCube(fmt6(H_OUT), N_CUBE), genLink: genLink(N_LINK),
  spIn, spOut, spLink, spLinkCue: spLink + wCue, spInCue: spIn + wCue, spLinkScan: spLink + scan, spInBands: spIn + bands,
  genFace, spFace, spFaceScan: spFace + scan, spFaceScanW: spFace + scanW,
  genFaceIn, genFaceOut, genFaceY, genFaceZ, spFaceY, spFaceZ, spInFaceScanW: spIn + scanW,
};

// ------------------------------------------------------------------ 真实 4D 点与出生位置
const CUBE_EDGES = [[0, 1], [0, 2], [0, 4], [1, 3], [1, 5], [2, 3], [2, 6], [3, 7], [4, 5], [4, 6], [5, 7], [6, 7]];
const sgn = (v, b) => (v & b ? 1 : -1);
function cubeQ4(w0, per) {
  const out = [];
  for (const [a, b] of CUBE_EDGES) {
    const va = [sgn(a, 1), sgn(a, 2), sgn(a, 4)], vb = [sgn(b, 1), sgn(b, 2), sgn(b, 4)];
    for (let i = 0; i < per; i++) { const f = i / (per - 1); out.push([...va.map((v, k) => v + (vb[k] - v) * f), w0]); }
  }
  return out;
}
function linkQ4(per) {
  const out = [];
  for (let e = 0; e < 8; e++) {
    const s = [1 - 2 * (e & 1), 1 - 2 * ((e >> 1) & 1), 1 - 2 * ((e >> 2) & 1)];
    for (let i = 0; i < per; i++) out.push([s[0], s[1], s[2], -1 + 2 * i / (per - 1)]);
  }
  return out;
}
function faceQ4(R) {
  const out = [];
  for (let f = 0; f < 4; f++) {
    const sy = 1 - 2 * (f % 2), sz = 1 - 2 * Math.floor(f / 2);
    for (let i = 0; i < R; i++) for (let j = 0; j < R; j++) {
      const u = 2 * (i + 0.5) / R - 1, v = (j + 0.5) / R;
      out.push([u, sy, sz, (1 / (H_IN + v * Number(fmt6(H_OUT - H_IN))) - 1) / K]);
    }
  }
  return out;
}
// 4D 旋转 + 透视投影（解析解）。q4 = [x,y,z,w]，绕「第 axis 根轴 – w」平面转 theta（默认 x–w）。
function proj(q4, theta, axis = 0) {
  const c = Math.cos(theta), s = Math.sin(theta);
  const u = q4[axis] * c - q4[3] * s;
  const w = q4[axis] * s + q4[3] * c;
  const q = 1 / (1 + K * w);
  const p = [q4[0] * q, q4[1] * q, q4[2] * q];
  p[axis] = u * q;
  return { p, w, q };
}
// 内/外立方体的 6 个面：固定轴 a = floor(f/2)，符号 sg = 1-2*(f%2)；两个自由轴按从小到大依次拿 ub、vc。
// (f, i, j) 的顺序必须和生成表达式的下标分解一致，A1 才能逐点对比。
function cubeFaceQ4(w0, R) {
  const out = [];
  for (let f = 0; f < 6; f++) {
    const a = Math.floor(f / 2), sg = 1 - 2 * (f % 2), fr = [0, 1, 2].filter(k => k !== a);
    for (let i = 0; i < R; i++) for (let j = 0; j < R; j++) {
      const v = [0, 0, 0];
      v[a] = sg; v[fr[0]] = 2 * (i + 0.5) / R - 1; v[fr[1]] = 2 * (j + 0.5) / R - 1;
      out.push([...v, w0]);
    }
  }
  return out;
}
// 与 w 一起变化的那根轴是 axis；另外两根固定为 ±1（第一个自由轴拿 1-2*(f%2)，第二个拿 1-2*floor(f/2)）。
function latFaceQ4(axis, R) {
  const out = [];
  for (let f = 0; f < 4; f++) {
    const fx = [0, 1, 2].filter(k => k !== axis);
    for (let i = 0; i < R; i++) for (let j = 0; j < R; j++) {
      const v = (j + 0.5) / R, p = [0, 0, 0];
      p[axis] = 2 * (i + 0.5) / R - 1; p[fx[0]] = 1 - 2 * (f % 2); p[fx[1]] = 1 - 2 * Math.floor(f / 2);
      out.push([...p, (1 / (H_IN + v * Number(fmt6(H_OUT - H_IN))) - 1) / K]);
    }
  }
  return out;
}
const SETS = {
  内立方体棱: { q4: cubeQ4(1, PER_EDGE), gen: EXPR.genIn, sp: EXPR.spIn },
  外立方体棱: { q4: cubeQ4(-1, PER_EDGE), gen: EXPR.genOut, sp: EXPR.spOut },
  连接棱: { q4: linkQ4(PER_EDGE), gen: EXPR.genLink, sp: EXPR.spLink },
  'X-w 面（4 个）': { q4: faceQ4(R_FACE), gen: EXPR.genFace, sp: EXPR.spFace },
  '内立方体面（6 个）': { q4: cubeFaceQ4(1, R_FACE), gen: EXPR.genFaceIn, sp: EXPR.spIn },
  '外立方体面（6 个）': { q4: cubeFaceQ4(-1, R_FACE), gen: EXPR.genFaceOut, sp: EXPR.spOut },
  'Y-w 面（4 个）': { q4: latFaceQ4(1, R_FACE), gen: EXPR.genFaceY, sp: EXPR.spFaceY, axis: 1 },
  'Z-w 面（4 个）': { q4: latFaceQ4(2, R_FACE), gen: EXPR.genFaceZ, sp: EXPR.spFaceZ, axis: 2 },
};
for (const s of Object.values(SETS)) s.birth = s.q4.map(q => proj(q, 0).p);

// ------------------------------------------------------------------ A1. 生成表达式
log('=== A1. 生成表达式（parameter 模式）对照「按同一套下标规则解析算出的点」 ===');
function genRef(name, n) {
  const out = [];
  for (let k = 0; k < n; k++) {
    const kk = Math.min(Math.floor(k + 0.5), n - 1);
    if (name === '连接棱') {
      const e = Math.min(Math.floor(kk * 8 / n), 7), a = kk * 8 / n - e;
      const r = H_IN + a * Number(fmt6(H_OUT - H_IN));
      out.push([(1 - 2 * (e & 1)) * r, (1 - 2 * ((e >> 1) & 1)) * r, (1 - 2 * ((e >> 2) & 1)) * r]);
    } else if (name.includes('面')) {
      // 面采样：与生成表达式同一套 (f, i, j) 下标分解，独立于 cubeFaceQ4 / latFaceQ4 再写一遍
      const q = R_FACE * R_FACE, lat = name[0] === 'X' ? 0 : name[0] === 'Y' ? 1 : name[0] === 'Z' ? 2 : -1;
      const f = Math.min(Math.floor(kk / q), lat < 0 ? 5 : 3), m = kk - f * q;
      const i = Math.floor(m / R_FACE), j = m - i * R_FACE;
      const u = 2 * (i + 0.5) / R_FACE - 1, v = 2 * (j + 0.5) / R_FACE - 1, p = [0, 0, 0];
      if (lat < 0) {
        const a = Math.floor(f / 2), sg = 1 - 2 * (f % 2), fr = [0, 1, 2].filter(k => k !== a);
        const h = name.startsWith('内') ? H_IN : Number(fmt6(H_OUT));
        p[a] = sg; p[fr[0]] = u; p[fr[1]] = v;
        out.push(p.map(x => x * h));
      } else {
        const fx = [0, 1, 2].filter(k => k !== lat), s = H_IN + ((j + 0.5) / R_FACE) * Number(fmt6(H_OUT - H_IN));
        p[lat] = u; p[fx[0]] = 1 - 2 * (f % 2); p[fx[1]] = 1 - 2 * Math.floor(f / 2);
        out.push(p.map(x => x * s));
      }
    } else {
      const h = Number(fmt6(name === '内立方体棱' ? H_IN : H_OUT));
      const e = Math.min(Math.floor(kk * 12 / n), 11), f = Math.min(Math.max(kk * 12 / n - e, 0), 1);
      const ax = Math.floor(e / 4), m = e - ax * 4, u = m % 2, v = Math.floor(m / 2);
      const pp = (2 * f - 1) * h, qq = (2 * u - 1) * h, rr = (2 * v - 1) * h;
      const X0 = ax < 1 ? 1 : 0, Y0 = ax > 0 && ax < 2 ? 1 : 0, Z0 = ax > 1 ? 1 : 0;
      out.push([X0 * pp + (1 - X0) * qq, Y0 * pp + (1 - Y0) * (X0 * qq + Z0 * rr), Z0 * pp + (1 - Z0) * rr]);
    }
  }
  return out;
}
for (const [name, s] of Object.entries(SETS)) {
  const n = s.q4.length;
  let got;
  try {
    const block = parseAndCompile(s.gen);
    const st = new ParticleStruct();
    got = [];
    for (let i = 0; i < n; i++) { st.t = i / (n - 1); block.invoke(st); got.push([st.x, st.y, st.z]); }
  } catch (e) { log(`${name}: 生成表达式编译/运行失败 ${e}`); problems.push(`${name}: 生成表达式编译/运行失败 ${e}`); continue; }
  const ref = genRef(name, n);
  // 真实棱段（出生尺度）：立方体组是 12 条立方体棱，连接棱组是 8 条从内立方体顶点指向外立方体顶点的线段
  let edgeList = null;
  if (name === '连接棱') {
    edgeList = [];
    for (let e = 0; e < 8; e++) {
      const sg = [1 - 2 * (e & 1), 1 - 2 * ((e >> 1) & 1), 1 - 2 * ((e >> 2) & 1)];
      edgeList.push([proj([...sg, 1], 0).p, proj([...sg, -1], 0).p]);
    }
  } else if (!name.includes('面')) {
    const w0 = name === '内立方体棱' ? 1 : -1;
    const corner = v => proj([sgn(v, 1), sgn(v, 2), sgn(v, 4), w0], 0).p;
    edgeList = CUBE_EDGES.map(e => [corner(e[0]), corner(e[1])]);
  }
  const distSeg = (p, a, b) => {
    const ab = b.map((v, k) => v - a[k]), ap = p.map((v, k) => v - a[k]);
    const tt = Math.min(1, Math.max(0, ap.reduce((t, v, k) => t + v * ab[k], 0) / ab.reduce((t, v) => t + v * v, 0)));
    return Math.hypot(...ap.map((v, k) => v - ab[k] * tt));
  };
  let d = 0, dEdge = 0, dTrue = 0;
  for (let i = 0; i < n; i++) {
    d = Math.max(d, hyp(got[i][0] - ref[i][0], got[i][1] - ref[i][1], got[i][2] - ref[i][2]));
    if (edgeList) dEdge = Math.max(dEdge, Math.min(...edgeList.map(e => distSeg(got[i], e[0], e[1]))));
    // 面采样组：再和「真实 4D 点的正向投影」逐点比一次（不经过任何下标规则）
    else dTrue = Math.max(dTrue, hyp(got[i][0] - s.birth[i][0], got[i][1] - s.birth[i][1], got[i][2] - s.birth[i][2]));
  }
  log(`${name}: ${n} 颗，生成表达式 ${s.gen.length} 字符；与下标规则解析值最大偏差 ${d.toExponential(2)}`
    + `${edgeList ? `；到最近真实棱段的最大距离 ${dEdge.toExponential(2)}（真实棱 ${edgeList.length} 条）`
      : `；与真实 4D 点正向投影的最大距离 ${dTrue.toExponential(2)}`}`);
  const off = edgeList ? dEdge : dTrue;
  if (!(d < 1e-6 && off < 1e-5)) problems.push(`${name}: 生成落点偏离真实棱/面 ${off.toExponential(2)}`);
}

// ------------------------------------------------------------------ A1b. 按真实 step 循环铺点
// 上面 A1 喂的是精确的 t = i/(N-1)；游戏里 ParticleRunner.parameter 是 for (t = begin; t <= end; t += step)，
// step 在指令里只有六位小数，所以实际颗数可能比 N 多一颗或少一颗。这里按真实循环再铺一遍，检查落点。
log('');
log('=== A1b. 按 ParticleRunner.parameter 的真实循环（t 从 0 加到 1，step 只有六位小数）铺点后的落点检查 ===');
const distSeg2 = (p, a, b) => {
  const ab = b.map((v, k) => v - a[k]), ap = p.map((v, k) => v - a[k]);
  const tt = Math.min(1, Math.max(0, ap.reduce((t, v, k) => t + v * ab[k], 0) / ab.reduce((t, v) => t + v * v, 0)));
  return Math.hypot(...ap.map((v, k) => v - ab[k] * tt));
};
const realEdges = name => {
  if (name === '连接棱') {
    const L = [];
    for (let e = 0; e < 8; e++) {
      const sg = [1 - 2 * (e & 1), 1 - 2 * ((e >> 1) & 1), 1 - 2 * ((e >> 2) & 1)];
      L.push([proj([...sg, 1], 0).p, proj([...sg, -1], 0).p]);
    }
    return L;
  }
  const w0 = name === '内立方体棱' ? 1 : -1;
  return CUBE_EDGES.map(e => [proj([sgn(e[0], 1), sgn(e[0], 2), sgn(e[0], 4), w0], 0).p,
    proj([sgn(e[1], 1), sgn(e[1], 2), sgn(e[1], 4), w0], 0).p]);
};
// 面采样组的真实面：p = (X, sy, sz)·s，X∈[-1,1]，s∈[H_IN, H_OUT']（H_OUT' 是指令里的六位小数）。
// 分解成 p ≈ a·(1,0,0) + b·(0,sy,sz)，离面 = sqrt(法向残差² + 越界量²)。
const distFace = p => {
  const H = Number(fmt6(H_OUT)), sy = p[1] >= 0 ? 1 : -1, sz = p[2] >= 0 ? 1 : -1;
  const a = p[0], b = p[1] * sy;
  return Math.hypot(p[2] * sz - b, Math.max(0, Math.abs(a) - H), Math.max(0, H_IN - b, b - H));
};
for (const [name, s] of Object.entries(SETS)) {
  const n = s.q4.length, step = fmt6(1 / (n - 1));
  const block = parseAndCompile(s.gen), st = new ParticleStruct();
  const pts = [];
  for (let t = 0, g = 0; t <= 1 && g < 5000; t += Number(step), g++) { st.t = t; block.invoke(st); pts.push([st.x, st.y, st.z]); }
  let d = NaN;
  if (name.startsWith('X-w 面')) d = Math.max(...pts.map(distFace));
  else if (!name.includes('面')) { const L = realEdges(name); d = Math.max(...pts.map(p => Math.min(...L.map(e => distSeg2(p, e[0], e[1]))))); }
  const dText = Number.isNaN(d) ? '（见 A1）' : d.toExponential(2);
  log(`${name}: step=${step} → 实际 ${pts.length} 颗（按 t=i/(N-1) 喂是 ${n} 颗）；全部落点到真实棱/面的最大距离 ${dText}`);
  // step 取整只会让实际颗数差一两颗；差得多说明表达式里的下标上限和 step 对不上
  if (Math.abs(pts.length - n) > 1) problems.push(`${name}: 实际 ${pts.length} 颗，目标 ${n} 颗`);
  if (!Number.isNaN(d) && !(d < 1e-5)) problems.push(`${name}: 真实 step 下落点偏离 ${d.toExponential(2)}`);
}

// ------------------------------------------------------------------ A2. 老通道逐 tick 仿真
log('');
log('=== A2. 老通道 speedExpression 逐 tick 仿真（ParticleMixin.customMove 语义；参照 = 真实 4D 坐标的正向投影） ===');
function simOld(name, expr, set, extra) {
  const block = parseAndCompile(expr);
  const s = new ParticleStruct();
  s.cr = s.cg = s.cb = s.alpha = 1; s.size = 1;
  const parts = set.q4.map((q, i) => ({ p: set.birth[i].slice(), q4: q, b: set.birth[i] }));
  let maxErr = 0, maxJump = 0, maxJumpAfterFirst = 0, qMin = Infinity, qMax = -Infinity;
  let sizeMin = Infinity, sizeMax = -Infinity, visMin = Infinity, visMax = -Infinity, visSum = 0, visN = 0;
  const samples = [];
  for (let tick = 0; tick < TICKS; tick++) {
    const theta = tick * OMEGA;
    let vis = 0;
    parts.forEach((pt, idx) => {
      s.x = pt.p[0]; s.y = pt.p[1]; s.z = pt.p[2];
      s.dx = pt.b[0]; s.dy = pt.b[1]; s.dz = pt.b[2];
      s.ddis = hyp(...pt.b); s.ds1 = Math.atan2(pt.b[2], pt.b[0]); s.ds2 = Math.atan2(pt.b[1], hyp(pt.b[0], pt.b[2]));
      s.t = tick;
      if ((tick * 7 + idx * 13) % 997 === 0) samples.push({ init: F.map(f => s[f]), t0: tick });
      block.invoke(s);
      const jump = hyp(s.vx, s.vy, s.vz);
      maxJump = Math.max(maxJump, jump);
      if (tick > 0) maxJumpAfterFirst = Math.max(maxJumpAfterFirst, jump);
      pt.p = [pt.p[0] + s.vx, pt.p[1] + s.vy, pt.p[2] + s.vz];
      // 参照 = 单位尺度 4D 坐标旋转后的正向投影；set.S 存在时整体放大 S 倍（A4）
      const r0 = proj(pt.q4, theta, set.axis || 0);
      const r = set.S ? { p: r0.p.map(v => v * set.S), w: r0.w, q: r0.q * set.S } : r0;
      maxErr = Math.max(maxErr, hyp(pt.p[0] - r.p[0], pt.p[1] - r.p[1], pt.p[2] - r.p[2]));
      qMin = Math.min(qMin, r.q); qMax = Math.max(qMax, r.q);
      if (!Number.isNaN(s.size)) { sizeMin = Math.min(sizeMin, s.size); sizeMax = Math.max(sizeMax, s.size); if (s.size > 0.3) vis++; }
    });
    if (tick > 0) { visMin = Math.min(visMin, vis); visMax = Math.max(visMax, vis); visSum += vis; visN++; }
  }
  const tol = 1e-6 * (set.S || 1);   // 绝对偏差阈值跟着整体尺度放大
  const bad = !(maxErr < tol);       // NaN 也算不过
  if (bad) problems.push(`${name}: 与正向投影偏差 ${maxErr.toExponential(2)}，超过 ${tol.toExponential(1)}`);
  // 首 tick 的位移不应大于之后的：大了说明反解式与出生位置对不上，第一 tick 就跳走
  if (!(maxJump <= maxJumpAfterFirst * 1.05 + 1e-9)) problems.push(`${name}: 首 tick 位移 ${maxJump.toFixed(3)} 格，大于之后的 ${maxJumpAfterFirst.toFixed(3)} 格`);
  log(`${name}: ${parts.length} 颗 × ${TICKS} tick，速度表达式 ${expr.length} 字符；与正向投影最大偏差 ${maxErr.toExponential(2)}`
    + `${bad ? '  <-- 超过 1e-6×尺度' : ''}；首 tick 最大位移 ${maxJump.toFixed(3)} 格，之后单 tick 最大位移 ${maxJumpAfterFirst.toFixed(3)} 格；投影缩放 q 范围 ${qMin.toFixed(3)}..${qMax.toFixed(3)}`);
  if (sizeMax > -Infinity) log(`    size 写入范围 ${sizeMin.toFixed(3)}..${sizeMax.toFixed(3)}`);
  if (extra === 'vis') log(`    size>0.3 的「可见」粒子数：每 tick 最少 ${visMin}，最多 ${visMax}，平均 ${(visSum / visN).toFixed(0)}（共 ${parts.length}）`);
  return samples;
}
const samples = {};
for (const [name, s] of Object.entries(SETS)) samples[name] = simOld(name, s.sp, s);
samples['内立方体棱 + w 编码'] = simOld('内立方体棱 + w 编码大小/颜色', EXPR.spInCue, SETS['内立方体棱']);
samples['连接棱 + w 编码'] = simOld('连接棱 + w 编码大小/颜色', EXPR.spLinkCue, SETS['连接棱']);
samples['连接棱 + 扫描带'] = simOld('连接棱 + 扫描带（|w - sin(0.02t)| < 0.04）', EXPR.spLinkScan, SETS['连接棱'], 'vis');
samples['内立方体棱 + 5 条等 w 带'] = simOld('内立方体棱 + 5 条等 w 带', EXPR.spInBands, SETS['内立方体棱'], 'vis');
samples['X-w 面 + 扫描带 0.04'] = simOld('X-w 面 + 扫描带（|w - sin(0.02t)| < 0.04）', EXPR.spFaceScan, SETS['X-w 面（4 个）'], 'vis');
samples['X-w 面 + 扫描带 0.10'] = simOld('X-w 面 + 扫描带（|w - sin(0.02t)| < 0.10）', EXPR.spFaceScanW, SETS['X-w 面（4 个）'], 'vis');
samples['内立方体面 + 扫描带 0.10'] = simOld('内立方体面 + 扫描带（|w - sin(0.02t)| < 0.10）', EXPR.spInFaceScanW, SETS['内立方体面（6 个）'], 'vis');
const SAMPLE_KEY = {
  spIn: '内立方体棱', spOut: '外立方体棱', spLink: '连接棱', spLinkCue: '连接棱 + w 编码', spInCue: '内立方体棱 + w 编码',
  spLinkScan: '连接棱 + 扫描带', spInBands: '内立方体棱 + 5 条等 w 带', spFace: 'X-w 面（4 个）',
  spFaceScan: 'X-w 面 + 扫描带 0.04', spFaceScanW: 'X-w 面 + 扫描带 0.10',
  spFaceY: 'Y-w 面（4 个）', spFaceZ: 'Z-w 面（4 个）', spInFaceScanW: '内立方体面 + 扫描带 0.10',
};

// ------------------------------------------------------------------ A4. 整体放大
// 单位尺度下外立方体外接半径只有 2.31 格，贴在脚边太小。放大 S 倍的写法（w 不缩放，透视关系不变）：
//   生成表达式里的长度常量（0.8 / 1.333333 / 0.533333）各乘 S；
//   速度表达式里要解出的仍是单位尺度的 4D 坐标 (X, Y, Z, w0)，只是出生位置大了 S 倍：
//     立方体：X = dx/(S·h)，即反解系数（1.25 / 0.75）除以 S；w0 是常量，不动；
//     连接棱：g = sqrt(3)/ddis 不动（px = dx·g 仍等于 X），但 s0 = ddis/(S·sqrt(3))，所以 w0 = (S·g - 1)/K；
//   目标位置 = S × 单位尺度的投影，所以 q=1/(…) 改成 q=S/(…)。
// 第一版把连接棱的系数方向弄反、又忘了给目标位置乘 S（首 tick 位移 3~7 格）；第二版 g 乘了 S（首 tick 位移 6.9e6 格）。
// 两版都被同一套独立参照抓出来。
log('');
log('=== A4. 整体放大 4 倍 ===');
{
  const S = 4, hIn = fmt6(H_IN * S), hOut = fmt6(H_OUT * S), kIn = fmt6(1 / (H_IN * S)), kOut = fmt6(1 / (H_OUT * S));
  const linkGen = genLink(N_LINK).replace(`r=0.8+a*${fmt6(H_OUT - H_IN)}`, `r=${hIn}+a*${fmt6((H_OUT - H_IN) * S)}`);
  const qs = e => e.replace('q=1/(1+', `q=${S}/(1+`);
  const scaled = {
    '内立方体棱 ×4': { base: '内立方体棱', w0: 1, gen: genCube(hIn, N_CUBE), sp: qs(EXPR.spIn.replace(/\*1\.25/g, `*${kIn}`)) },
    '外立方体棱 ×4': { base: '外立方体棱', w0: -1, gen: genCube(hOut, N_CUBE), sp: qs(EXPR.spOut.replace(/\*0\.75/g, `*${kOut}`)) },
    '连接棱 ×4': { base: '连接棱', w0: 0, gen: linkGen, sp: qs(EXPR.spLink.replace('w=(g-1)*4', `w=(${S}*g-1)*4`)) },
    // X-w 面：只有一个固定坐标，g = |dy| 就是放大后的 s0，所以 w0 = (S/g - 1)/K
    'X-w 面 ×4': { base: 'X-w 面（4 个）', w0: -2, sp: qs(EXPR.spFace.replace('w=(1/g-1)*4', `w=(${S}/g-1)*4`)),
      gen: EXPR.genFace.replace(`s=0.8+v*${fmt6(H_OUT - H_IN)}`, `s=${hIn}+v*${fmt6((H_OUT - H_IN) * S)}`) },
  };
  for (const [name, s] of Object.entries(scaled)) {
    // q4 保持单位尺度（旋转在单位坐标上做），birth 与参照投影都乘 S
    s.S = S;
    s.q4 = s.w0 === 0 ? linkQ4(PER_EDGE) : s.w0 === -2 ? faceQ4(R_FACE) : cubeQ4(s.w0, PER_EDGE);
    s.birth = s.q4.map(q => proj(q, 0).p.map(v => v * S));
    const n = s.q4.length, step = fmt6(1 / (n - 1)), block = parseAndCompile(s.gen), st = new ParticleStruct(), pts = [];
    for (let t = 0, g = 0; t <= 1 && g < 5000; t += Number(step), g++) { st.t = t; block.invoke(st); pts.push([st.x, st.y, st.z]); }
    let dEdge;
    if (s.w0 === -2) dEdge = Math.max(...pts.map((p, i) => hyp(p[0] - s.birth[i][0], p[1] - s.birth[i][1], p[2] - s.birth[i][2])));
    else { const L = realEdges(s.base).map(e => e.map(p => p.map(v => v * S))); dEdge = Math.max(...pts.map(p => Math.min(...L.map(e => distSeg2(p, e[0], e[1]))))); }
    log(`${name}: step=${step}，实际 ${pts.length} 颗；生成表达式 ${s.gen.length} 字符，落点到真实棱/面最大距离 ${dEdge.toExponential(2)}`);
    if (!(dEdge < 1e-5 * S) || Math.abs(pts.length - n) > 1) problems.push(`${name}: 生成落点偏离 ${dEdge.toExponential(2)}，或颗数 ${pts.length}/${n}`);
    simOld(name, s.sp, s);
  }
  // 放大 4 倍的完整指令原文（笔记配方从这里原样抄）
  log('');
  log('--- ×4 整条指令原文 ---');
  for (const [name, s] of Object.entries(scaled)) {
    const st = fmt6(1 / (s.q4.length - 1));
    log(`${name}（${('/particlex parameter minecraft:end_rod ~ ~ ~ 1 1 1 1 0 0 0 0 1 "' + s.gen + '" ' + st + ' -1 "' + s.sp + '" 1.0 g4d').length} 字符）：`);
    log(`/particlex parameter minecraft:end_rod ~ ~ ~ 1 1 1 1 0 0 0 0 1 "${s.gen}" ${st} -1 "${s.sp}" 1.0 g4d`);
  }
}

// ------------------------------------------------------------------ B. Java 参考实现比对
log('');
log('=== B. Java 参考实现（ref/classes）与 JS 移植版逐字段比对（25 个协议字段，相对误差 1e-9） ===');
// java 先取 JAVA_HOME（本机常常装了 JDK 但没进 PATH），否则用 PATH 上的 java；类路径分隔符跟平台走。
const JAVA = (() => {
  const home = process.env.JAVA_HOME;
  if (home) {
    const p = path.join(home, 'bin', process.platform === 'win32' ? 'java.exe' : 'java');
    if (fs.existsSync(p)) return p;
  }
  return 'java';
})();
const REF_CP = [path.join(ROOT, 'ref', 'classes'), path.join(ROOT, 'ref', 'lib', 'asm.jar')];
const refMissing = REF_CP.filter(p => !fs.existsSync(p));
const javaMissing = refMissing.length === 0 && !!spawnSync(JAVA, ['-version']).error;
function startJava() {
  const child = spawn(JAVA, ['--add-opens', 'java.base/java.lang=ALL-UNNAMED',
    '-cp', REF_CP.join(path.delimiter), 'com.isgk.exparticle.ref.RefMain'],
  { stdio: ['pipe', 'pipe', 'pipe'] });
  const pending = [];
  let buf = '';
  child.stdout.setEncoding('utf8');
  child.stdout.on('data', chunk => {
    buf += chunk;
    let nl;
    while ((nl = buf.indexOf('\n')) >= 0) {
      const line = buf.slice(0, nl).replace(/\r$/, '');
      buf = buf.slice(nl + 1);
      const w = pending.shift();
      if (w) w(line);
    }
  });
  let stderr = '';
  child.stderr.setEncoding('utf8');
  child.stderr.on('data', d => { stderr += d; });
  child.on('exit', code => { while (pending.length) pending.shift()(`ERR\tJavaExit: ${code} ${stderr.slice(0, 300)}`); });
  return {
    ask(ls) {
      return new Promise((resolve) => {
        const o = new Array(ls.length);
        let done = 0;
        ls.forEach((_, i) => pending.push(l => { o[i] = l; if (++done === ls.length) resolve(o); }));
        child.stdin.write(ls.join('\n') + '\n');
      });
    },
    close() { child.stdin.end(); child.kill(); },
  };
}
const b64 = s => Buffer.from(s, 'utf8').toString('base64');
const hex2d = h => { const b = Buffer.alloc(8); b.writeBigUInt64BE(BigInt('0x' + h)); return b.readDoubleBE(0); };
const near = (a, b) => Object.is(a, b) || (Number.isNaN(a) && Number.isNaN(b))
  || (Number.isFinite(a) && Number.isFinite(b) && Math.abs(a - b) / Math.max(Math.abs(a), Math.abs(b), 1e-300) <= 1e-9);
const zeroInit = () => { const a = new Array(F.length).fill(0); ['cr', 'cg', 'cb', 'alpha'].forEach(n => { a[F.indexOf(n)] = 1; }); return a; };

let javaSkipped = false;
if (refMissing.length > 0 || javaMissing) {
  javaSkipped = true;
  log(`跳过 B 段：${refMissing.length > 0
    ? `缺少 ${refMissing.map(p => path.relative(ROOT, p)).join('、')}（编译产物，未入库）`
    : '找不到 java（设 JAVA_HOME，或把 java 加进 PATH）'}`);
}
const java = javaSkipped ? null : startJava();
const cases = [];
for (const [name, expr] of Object.entries(EXPR)) {
  if (name.startsWith('gen')) {
    for (let i = 0; i < 120; i++) cases.push({ name, expr, steps: 1, dt: 0, t0: i / 119, init: zeroInit() });
  } else {
    const sm = samples[SAMPLE_KEY[name]] || [];
    for (let i = 0; i < sm.length; i += Math.max(1, Math.floor(sm.length / 150))) cases.push({ name, expr, steps: 1, dt: 0, t0: sm[i].t0, init: sm[i].init });
  }
}
const jl = javaSkipped ? [] : await java.ask(cases.map(c => [b64(c.expr), c.steps, c.dt, c.t0, c.init.join(' ')].join('\t')));
if (java) java.close();
const byName = {};
for (let i = 0; !javaSkipped && i < cases.length; i++) {
  const c = cases[i];
  const r = byName[c.name] || (byName[c.name] = { n: 0, bad: 0, err: 0, firstErr: '' });
  r.n++;
  const parts = jl[i].split('\t');
  const got = runCase(c.expr, c.steps, c.dt, c.t0, c.init);
  if (parts[0] === 'ERR') { r.err++; r.firstErr ||= jl[i]; continue; }
  if (!got.ok) { r.bad++; r.firstErr ||= 'JS 失败 ' + got.error; continue; }
  const ref = parts[2].trim().split(/\s+/).map(hex2d);
  for (let k = 0; k < F.length; k++) {
    if (!near(ref[k], got.fields[k])) { r.bad++; r.firstErr ||= `${F[k]}: java=${ref[k]} js=${got.fields[k]}`; break; }
  }
}
let totalN = 0, totalBad = 0, totalErr = 0;
for (const [name, r] of Object.entries(byName)) {
  totalN += r.n; totalBad += r.bad; totalErr += r.err;
  log(`${name} (${EXPR[name].length} 字符): ${r.n} 例，Java 报错 ${r.err}，与 JS 不一致 ${r.bad}${r.firstErr ? '  例：' + r.firstErr : ''}`);
}
if (javaSkipped) {
  log('合计：已跳过');
} else {
  log(`合计 ${totalN} 例：Java 报错 ${totalErr}，不一致 ${totalBad}`);
  if (totalN === 0 || totalErr + totalBad > 0) problems.push(`B 段：${totalN} 例中 Java 报错 ${totalErr}、与 JS 不一致 ${totalBad}`);
}

// ------------------------------------------------------------------ C. 新引擎语义
log('');
log('=== C. 新引擎（EngineParticle.applyExpression 语义）：cx/cy/cz = 本颗粒子出生位置，x/y/z = 相对出生位置的偏移，表达式只写速度 ===');
const C = [100, 64, 200];
function spNew(scale, sign, g) {
  return `ca=cos(t*${OMEGA});sb=sin(t*${OMEGA});bx=cx-${C[0]};by=cy-${C[1]};bz=cz-${C[2]};px=bx*${scale};py=by*${scale};pz=bz*${scale};`
    + `u=px*ca${sign > 0 ? '-sb' : '+sb'};w=px*sb${sign > 0 ? '+ca' : '-ca'};q=1/(1+${K}*w);`
    + `vx=(u*q-bx-x)*${g};vy=(py*q-by-y)*${g};vz=(pz*q-bz-z)*${g}`;
}
function simNew(name, expr, set, drag = 1) {
  const block = parseAndCompile(expr);
  const s = new ParticleStruct();
  s.cr = s.cg = s.cb = s.alpha = 1; s.size = 1;
  const parts = set.q4.map((q, i) => ({ b: set.birth[i], ox: 0, oy: 0, oz: 0, vx: 0, vy: 0, vz: 0, q4: q }));
  let maxErr = 0, warmMax = 0;
  for (let tick = 0; tick < TICKS; tick++) {
    for (const p of parts) {
      s.vx = p.vx; s.vy = p.vy; s.vz = p.vz;
      s.x = p.ox; s.y = p.oy; s.z = p.oz;
      s.cx = p.b[0] + C[0]; s.cy = p.b[1] + C[1]; s.cz = p.b[2] + C[2];
      s.t = tick;
      block.invoke(s);
      p.vx = s.vx; p.vy = s.vy; p.vz = s.vz;       // vel += (data.vx - vel)
      // stepForces（EngineParticle.java:759–761、812）：速度先乘 dragFactor，再累加成偏移；这里无力场。
      // 粒子的 dragFactor 初值是 1.0（:219），只有执行过 engine drag <keep> 的粒子才会衰减。
      p.ox += p.vx * drag; p.oy += p.vy * drag; p.oz += p.vz * drag;
      p.vx *= drag; p.vy *= drag; p.vz *= drag;
      const r = proj(p.q4, tick * OMEGA);
      const e = hyp(p.ox - (r.p[0] - p.b[0]), p.oy - (r.p[1] - p.b[1]), p.oz - (r.p[2] - p.b[2]));
      maxErr = Math.max(maxErr, e);
      if (tick >= 30) warmMax = Math.max(warmMax, e);
    }
  }
  log(`${name}: 表达式 ${expr.length} 字符；与目标位置最大偏差（全程）${maxErr.toExponential(2)}，30 tick 后 ${warmMax.toExponential(2)} 格`);
  return { maxErr, warmMax };
}
for (const g of [0.5, 1]) {
  const inner = '1.25', outer = fmt6(1 / H_OUT);
  for (const [label, scale, sign, set] of [['内立方体棱', inner, 1, SETS['内立方体棱']], ['外立方体棱', outer, -1, SETS['外立方体棱']]]) {
    const r = simNew(`${label} 增益 ${g}`, spNew(scale, sign, g), set);
    // 增益 1 = 每 tick 直接走到目标，应当精确；增益 0.5 每 tick 只走一半，稳定后滞后约半个单 tick 位移（0.087 格）
    const ok = g === 1 ? r.maxErr < 1e-6 : r.warmMax > 0.05 && r.warmMax < 0.1;
    if (!ok) problems.push(`${label} 增益 ${g}: 全程偏差 ${r.maxErr.toExponential(2)}，30 tick 后 ${r.warmMax.toExponential(2)}`);
  }
}
// 对照：同一套增益 1 的写法用在执行过 engine drag 0.96 的粒子上。速度每 tick 先打 0.96 折再位移，
// 稳定后应滞后约 (1-keep)/keep × 单 tick 位移 ≈ 0.004 格 —— 看不出来，但要远小于一格。
{
  const r = simNew('内立方体棱 增益 1 + drag 0.96', spNew(1.25, 1, 1), SETS['内立方体棱'], 0.96);
  if (!(r.warmMax < 0.01)) problems.push(`增益 1 + drag 0.96: 30 tick 后偏差 ${r.warmMax.toExponential(2)}，超过 0.01 格`);
}
{
  const block = parseAndCompile(spNew(1.25, 1, 1) + ';x=0;y=0;z=0');
  const s = new ParticleStruct();
  s.cx = 100; s.cy = 64; s.cz = 200; s.x = 0.5; s.y = 0.1; s.z = 0.2; s.t = 0;
  block.invoke(s);
  log(`对照：表达式里写 x=0;y=0;z=0 后 struct.x=${s.x}（struct 里确实被改写）；但 EngineParticle.applyExpression 只回收 vx/vy/vz=${s.vx.toFixed(4)},${s.vy.toFixed(4)},${s.vz.toFixed(4)}，位置不受 x 写入影响（读代码结论，未进游戏验证）`);
}

// ------------------------------------------------------------------ D. w 切片
log('');
log('=== D. 沿 w 切片的数值（棱-超平面求交，顶点按 1e-6 去重；半径 = 截面顶点到截面重心在截面内的最大距离） ===');
function edgesOf(V) {
  let dmin = Infinity;
  const dist = (a, b) => Math.sqrt(a.reduce((t, v, k) => t + (v - b[k]) ** 2, 0));
  for (let i = 0; i < V.length; i++) for (let j = i + 1; j < V.length; j++) { const d = dist(V[i], V[j]); if (d > 1e-9 && d < dmin) dmin = d; }
  const E = [];
  for (let i = 0; i < V.length; i++) for (let j = i + 1; j < V.length; j++) if (Math.abs(dist(V[i], V[j]) - dmin) < 1e-6) E.push([i, j]);
  return { E, dmin };
}
function section(V, E, n, c) {
  const P = [];
  const dot = p => p.reduce((t, v, k) => t + v * n[k], 0);
  for (const [a, b] of E) {
    const da = dot(V[a]) - c, db = dot(V[b]) - c;
    if (Math.abs(da) < 1e-12) P.push(V[a].slice());
    else if (Math.abs(db) < 1e-12) P.push(V[b].slice());
    else if (da * db < 0) { const f = da / (da - db); P.push(V[a].map((v, k) => v + (V[b][k] - v) * f)); }
  }
  const uniq = [];
  for (const p of P) if (!uniq.some(q => q.every((v, k) => Math.abs(v - p[k]) < 1e-6))) uniq.push(p);
  if (uniq.length === 0) return { v: 0, r: 0 };
  const cen = uniq.reduce((t, p) => t.map((x, k) => x + p[k] / uniq.length), [0, 0, 0, 0]);
  let rmax = 0;
  for (const p of uniq) rmax = Math.max(rmax, Math.hypot(...p.map((v, k) => v - cen[k])));
  return { v: uniq.length, r: rmax };
}
const normalize = V => V.map(v => { const n = Math.hypot(...v); return v.map(x => x / n); });
const V8 = []; for (let i = 0; i < 16; i++) V8.push([(i & 1) ? 1 : -1, (i & 2) ? 1 : -1, (i & 4) ? 1 : -1, (i & 8) ? 1 : -1]);
const V16 = []; for (let a = 0; a < 4; a++) for (const s1 of [1, -1]) { const v = [0, 0, 0, 0]; v[a] = s1; V16.push(v); }
const r5 = Math.sqrt(5);
const V5raw = [[1, 1, 1, -1 / r5], [1, -1, -1, -1 / r5], [-1, 1, -1, -1 / r5], [-1, -1, 1, -1 / r5], [0, 0, 0, 4 / r5]];
const V5 = normalize(V5raw);
const V24 = []; for (let a = 0; a < 4; a++) for (let b = a + 1; b < 4; b++) for (const s1 of [1, -1]) for (const s2 of [1, -1]) { const v = [0, 0, 0, 0]; v[a] = s1; v[b] = s2; V24.push(v.map(x => x / Math.SQRT2)); }
const V33 = []; for (let i = 0; i < 3; i++) for (let j = 0; j < 3; j++) V33.push([Math.cos(i * 2 * Math.PI / 3), Math.sin(i * 2 * Math.PI / 3), Math.cos(j * 2 * Math.PI / 3), Math.sin(j * 2 * Math.PI / 3)]);
const pairD = new Set(); for (let i = 0; i < 5; i++) for (let j = i + 1; j < 5; j++) pairD.add(Math.hypot(...V5raw[i].map((x, k) => x - V5raw[j][k])).toFixed(6));
log(`5-cell 坐标自检：两两距离取值 {${[...pairD].join(', ')}}（只有一个值才是正单纯形）`);
if (pairD.size !== 1) problems.push(`5-cell 坐标：两两距离有 ${pairD.size} 种取值，不是正单纯形`);
const h = 1 / Math.SQRT2;
const shapes = [
  ['8-cell 轴对齐 (0,0,0,1)', V8, [0, 0, 0, 1], [-1, -0.5, 0, 0.5, 1]],
  ['8-cell 斜切 (1,1,1,1)/2', V8, [0.5, 0.5, 0.5, 0.5], [-2, -1.5, -1, -0.5, 0, 0.5, 1, 1.5, 2]],
  ['16-cell 轴对齐', V16, [0, 0, 0, 1], [-1, -h, -0.5, 0, 0.5, h, 1]],
  ['5-cell 沿对称轴', V5, [0, 0, 0, 1], [-0.25, 0.0625, 0.375, 0.6875, 1]],
  ['24-cell 轴对齐', V24, [0, 0, 0, 1], [-1, -h, -0.5, 0, 0.5, h, 1]],
  ['3-3 duoprism 轴对齐', V33, [0, 0, 0, 1], [-1, -h, -0.5, 0, 0.5, h, 1]],
];
// 每种形体的顶点数 / 棱数是定义性数字，对不上说明坐标表写错了
const WANT_VE = {
  '8-cell 轴对齐 (0,0,0,1)': [16, 32], '8-cell 斜切 (1,1,1,1)/2': [16, 32], '16-cell 轴对齐': [8, 24],
  '5-cell 沿对称轴': [5, 10], '24-cell 轴对齐': [24, 96], '3-3 duoprism 轴对齐': [9, 18],
};
for (const [name, V, n, cs] of shapes) {
  const { E, dmin } = edgesOf(V);
  const secs = cs.map(c => section(V, E, n, c));
  const rows = secs.map((r, i) => `w=${+cs[i].toFixed(4)}: ${r.v}顶点/r=${r.r.toFixed(3)}`);
  log(`${name}（${V.length} 顶点 ${E.length} 棱，棱长 ${dmin.toFixed(4)}）: ${rows.join(' | ')}`);
  const want = WANT_VE[name];
  if (!want) problems.push(`${name}: 没有登记顶点/棱数`);
  else if (V.length !== want[0] || E.length !== want[1]) problems.push(`${name}: ${V.length} 顶点 ${E.length} 棱，应为 ${want[0]} / ${want[1]}`);
  // 超立方体沿 w 轴平移，截面恒为同一个立方体 —— 笔记里「不适合演示穿过三维空间」这条结论靠它
  if (name.startsWith('8-cell 轴对齐') && !secs.every(r => r.v === 8 && Math.abs(r.r - Math.sqrt(3)) < 1e-9)) {
    problems.push('8-cell 轴对齐切片不是恒定的 8 顶点立方体');
  }
}
log(`3-球（半径 1）: 截面半径 = sqrt(1-w^2) → w=0: 1.000, w=0.5: ${Math.sqrt(0.75).toFixed(3)}, w=${h.toFixed(3)}: 0.500`);

// ------------------------------------------------------------------ E. 长度
log('');
log('=== E. 表达式与整条指令长度 ===');
for (const [name, expr] of Object.entries(EXPR)) log(`${name}: ${expr.length} 字符`);
for (const [label, s] of Object.entries(SETS)) {
  const st = fmt6(1 / (s.q4.length - 1));
  const cmd = `/particlex parameter minecraft:end_rod ~ ~ ~ 1 1 1 1 0 0 0 0 1 "${s.gen}" ${st} -1 "${s.sp}" 1.0 g4d`;
  log(`${label}整条指令: ${cmd.length} 字符（生成 ${s.gen.length} + 速度 ${s.sp.length}；聊天栏上限 256${cmd.length > 256 ? '，超出' : ''}）`);
  if (cmd.length > 32700) problems.push(`${label}: 整条指令 ${cmd.length} 字符，超过 HTTP 通道的 32700`);
}

// ------------------------------------------------------------------ 结论
log('');
log(`=== 结论：${problems.length ? `${problems.length} 项未通过` : `全部通过${javaSkipped ? '（B 段已跳过）' : ''}`}，耗时 ${((Date.now() - startedAt) / 1000).toFixed(1)} 秒 ===`);
for (const p of problems) log(`  [未通过] ${p}`);

fs.writeFileSync(new URL('./verify_4d_report.txt', import.meta.url), forFile(lines).join('\n') + '\n', 'utf8');
if (problems.length > 0) process.exitCode = 1;
