// ExFunctions 的差分对拍：读 _tools/exref/expected*.txt（由 Java 侧 ExRef/ExRef2/ExRef3 dump），
// 逐条比 JS 实现的结果。
//
// 判定标准（与项目既有约定一致）：
//   - 纯算术（lerp/lerpInt/translate/scale/identity/transpose/invert）：raw bits 严格相等。
//   - 涉及 sin/cos 的（rotate/rotateDeg/e2q/e2qd/slerp/normalize/quadraticLerp/cubicLerp）：
//     相对误差 1e-12。理由：joml 用 cosFromSin(sin, angle) 而不是 Math.cos，
//     这里已经照抄了同样的算法（见 ex_functions.js 的 cosFromSin），但 Math.sin 本身
//     在 JVM 与 V8 之间仍有末位差异。
//
// 三条踩过的坑（写在这里避免重犯）：
//   1. Java 的 `Long.toHexString` 不补前导零，0 打印成 "0"，所以要比 BigInt 数值而不是字符串。
//   2. 返回 int 的方法（lerpInt）在 dump 里是十进制整数，不是 double 的 bits，要单独分支。
//   3. transpose 可以是非方阵（3x2 → 2x3），compareMatrix 不能假设 4x4。
//
// 用法：node test/diff_exfunctions.mjs

import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { dirname, join } from 'node:path';
import * as ex from '../src/engine/ex_functions.js';

const HERE = dirname(fileURLToPath(import.meta.url));
const ROOT = join(HERE, '..');

function fromBits(hex) {
  const buf = new DataView(new ArrayBuffer(8));
  buf.setBigUint64(0, BigInt('0x' + hex), false);
  return buf.getFloat64(0, false);
}
function toBits(v) {
  const buf = new DataView(new ArrayBuffer(8));
  buf.setFloat64(0, v, false);
  return buf.getBigUint64(0, false).toString(16).padStart(16, '0');
}

const EXACT = new Set(['lerp', 'lerpInt', 'translate', 'scale', 'identity', 'transpose', 'invert']);
const EPS = 1e-12;

let total = 0;
let failed = 0;
const failures = [];

function compareValue(label, expectedBits, actual, allowTolerance) {
  total++;
  if (!/^[0-9a-fA-F]+$/.test(expectedBits)) {
    failed++;
    failures.push(`${label}: 期望值不是十六进制：${JSON.stringify(expectedBits)}`);
    return;
  }
  const expected = fromBits(expectedBits);
  if (Number.isNaN(expected) && Number.isNaN(actual)) return;
  if (!allowTolerance) {
    if (BigInt('0x' + toBits(actual)) !== BigInt('0x' + expectedBits)) {
      failed++;
      failures.push(`${label}: 期望 ${expectedBits} (${expected}) 实际 ${toBits(actual)} (${actual})`);
    }
    return;
  }
  const diff = Math.abs(actual - expected);
  const scale = Math.max(1, Math.abs(expected));
  if (diff / scale > EPS) {
    failed++;
    failures.push(`${label}: 期望 ${expected} 实际 ${actual}（相对误差 ${diff / scale}）`);
  }
}

/** shape 是 dump 里的 "3x2" 这种描述，非方阵也要能比。 */
function compareMatrix(label, shape, expectedBits, actual, allowTolerance) {
  const m = /^(\d+)x(\d+)$/.exec(shape);
  if (!m) {
    total++;
    failed++;
    failures.push(`${label}: 形状描述无法解析：${shape}`);
    return;
  }
  const rows = Number(m[1]);
  const cols = Number(m[2]);
  // 奇异矩阵求逆返回 new double[0][0]，dump 里形状是 "0x0" 且后面没有 bits。
  if (rows === 0 || cols === 0) {
    total++;
    if (actual.length !== 0) {
      failed++;
      failures.push(`${label}: 期望空矩阵，实际 ${actual.length} 行`);
    }
    return;
  }
  if (actual.length !== rows || actual.some((r) => r.length !== cols)) {
    total++;
    failed++;
    failures.push(`${label}: 形状不是 ${shape}（实际 ${actual.length}x${actual[0] ? actual[0].length : 0}）`);
    return;
  }
  let i = 0;
  for (let r = 0; r < rows; ++r) {
    for (let c = 0; c < cols; ++c) {
      compareValue(`${label}[${r}][${c}]`, expectedBits[i++], actual[r][c], allowTolerance);
    }
  }
}

function compareQuaternion(label, expectedBits, q, allowTolerance) {
  compareValue(`${label}.x`, expectedBits[0], q.x, allowTolerance);
  compareValue(`${label}.y`, expectedBits[1], q.y, allowTolerance);
  compareValue(`${label}.z`, expectedBits[2], q.z, allowTolerance);
  compareValue(`${label}.w`, expectedBits[3], q.w, allowTolerance);
}

/** 把 "rotate(0.0,0.0,0.5)" 这样的标签求值成 JS 的调用结果。 */
function evalLabel(label) {
  const open = label.indexOf('(');
  if (open < 0) return undefined;
  const name = label.slice(0, open);
  const argText = label.slice(open + 1, label.lastIndexOf(')'));
  // 矩阵字面量参数（transpose/invert）里带逗号与方括号，不能按逗号切分。
  if (label.includes('[')) {
    return evalMatrixLiteral(name, argText);
  }
  const args = argText === '' ? [] : argText.split(',').map((t) => Number(t));
  switch (name) {
    case 'rotate': return ex.rotate(args[0], args[1], args[2]);
    case 'rotateDeg': return ex.rotateDeg(args[0], args[1], args[2]);
    case 'translate': return ex.translate(args[0], args[1], args[2]);
    case 'scale': return ex.scale(args[0], args[1], args[2]);
    case 'identity': return ex.identity(args[0]);
    case 'lerp': return ex.lerp(args[0], args[1], args[2]);
    case 'lerpInt': return ex.lerpInt(args[0], args[1], args[2]);
    case 'quadraticLerp': return ex.quadraticLerp(...args);
    case 'cubicLerp': return ex.cubicLerp(...args);
    case 'e2q': return ex.e2q(args[0], args[1], args[2]);
    case 'e2qd': return ex.e2qd(args[0], args[1], args[2]);
    case 'rotateQ': return ex.rotateMatrix(ex.e2q(args[0], args[1], args[2]));
    case 'normalize': return ex.normalize(new ex.Quaternion(args[0], args[1], args[2], args[3]));
    default: return undefined;
  }
}

/** "[[1,2,3],[4,5,6]]" → [[1,2,3],[4,5,6]]；只支持字面量整数。 */
function parseMatrixLiteral(text) {
  const rows = [];
  for (const rowText of text.replace(/^\[\[|\]\]$/g, '').split('],[')) {
    rows.push(rowText.split(',').map((t) => Number(t)));
  }
  return rows;
}

function evalMatrixLiteral(name, argText) {
  const mat = parseMatrixLiteral(argText);
  switch (name) {
    case 'transpose': return ex.transposeFloat(mat);
    case 'invert': return ex.invert(mat);
    default: return undefined;
  }
}

function runFile(file) {
  const text = readFileSync(join(ROOT, file), 'utf8');
  // Windows 上 Java 的 println 会带 CR，不剥掉会让最后一段 hex 解析失败。
  const NEWLINE = String.fromCharCode(10);
  const TAB = String.fromCharCode(9);
  const CR = String.fromCharCode(13);
  const lines = text.split(NEWLINE).map((l) => (l.endsWith(CR) ? l.slice(0, -1) : l));
  for (const line of lines) {
    const cols = line.split(TAB);
    const label = cols[0];
    const name = label.slice(0, label.indexOf('('));
    const exact = EXACT.has(name);

    if (cols[1] === 'Q') {
      const q = evalLabel(label);
      if (q) compareQuaternion(label, cols.slice(2), q, true);
      continue;
    }
    if (cols[1] === 'M') {
      const actual = evalLabel(label);
      if (actual) compareMatrix(label, cols[2], cols.slice(3), actual, !exact);
      continue;
    }
    // expected.txt 的矩阵行：label \t 4x4 \t bits...
    if (/^\d+x\d+$/.test(cols[1])) {
      const actual = evalLabel(label);
      if (actual) compareMatrix(label, cols[1], cols.slice(2), actual, !exact);
      continue;
    }
    // 标量：label \t hex
    const actual = evalLabel(label);
    if (actual === undefined) continue;
    if (name === 'lerpInt') {
      // 返回 int 的方法，dump 里是十进制整数而不是 bits。
      total++;
      if ((actual | 0) !== Number(cols[1])) {
        failed++;
        failures.push(`${label}: 期望 ${cols[1]} 实际 ${actual}`);
      }
      continue;
    }
    compareValue(label, cols[1], actual, !exact);
  }
}

runFile('_tools/exref/expected.txt');
runFile('_tools/exref/expected2.txt');
runFile('_tools/exref/expected3.txt');

// ---- 语义用例：与几何直观对照，防止"公式抄反了但两边一起错" ----
const semantic = [
  ['绕 X 轴 90° 把 +Y 转到 +Z', '(x,y,z)=(0,1,0,1)*rotate(PI/2,0,0)', [0, 0, 1]],
  ['绕 X 轴 90° 把 +Z 转到 -Y', '(x,y,z)=(0,0,1,1)*rotate(PI/2,0,0)', [0, -1, 0]],
  ['绕 Y 轴 90° 把 +X 转到 -Z', '(x,y,z)=(1,0,0,1)*rotate(0,PI/2,0)', [0, 0, -1]],
  ['rotateDeg 与 rotate 等价', '(x,y,z)=(1,0,0,1)*rotateDeg(0,0,90)', [0, 1, 0]],
  ['translate 平移', '(x,y,z)=(1,0,0,1)*translate(5,6,7)', [6, 6, 7]],
  ['scale 缩放', '(x,y,z)=(1,0,0,1)*scale(2,3,4)', [2, 0, 0]],
  ['identity 与向量相乘不变', '(x,y,z)=(1,2,3,1)*identity(4)', [1, 2, 3]],
  ['lerp 线性插值', 'x=lerp(0.25,10,20)', [12.5, 0, 0]],
  ['lerpInt 截断', 'x=lerpInt(0.25,10,20)', [12, 0, 0]],
  ['translate 再 invert 抵消', '(x,y,z)=((1,0,0,1)*translate(5,6,7))*invert(translate(5,6,7))', [1, 0, 0]],
];

const { parseAndCompile, ParticleStruct } = await import('../src/engine/eval.js');
let semanticOk = 0;
for (const [label, expr, want] of semantic) {
  try {
    const block = parseAndCompile(expr);
    const s = new ParticleStruct();
    block.invoke(s);
    const got = [s.x, s.y, s.z];
    const ok = got.every((v, i) => Math.abs(v - want[i]) < 1e-9);
    total++;
    if (ok) semanticOk++;
    else {
      failed++;
      failures.push(`${label}: 期望 ${want.join(',')} 实际 ${got.join(',')}`);
    }
  } catch (e) {
    total++;
    failed++;
    failures.push(`${label}: 抛异常 ${e && e.message}`);
  }
}

if (failures.length) {
  console.log('失败明细（前 20 条）：');
  for (const f of failures.slice(0, 20)) console.log('  ' + f);
  if (failures.length > 20) console.log(`  …共 ${failures.length} 条`);
}
console.log(`ExFunctions 对拍：${total - failed}/${total} 通过，语义用例 ${semanticOk}/${semantic.length}，失败 ${failed}`);
process.exit(failed === 0 ? 0 : 1);
