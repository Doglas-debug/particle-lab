// java.lang.Math 的 JS 复刻 + CodeGen 的重载选择算法。
//
// 为什么需要这层：模组的表达式不是"调 JS 的 Math"，而是 CodeGen 在编译期用 Java 反射
// 从 java.lang.Math 里挑一个重载（按返回值类型打分），再编译成对那个具体重载的调用。
// 所以 `max(1,2.5)` 走的是 `max(double,double)`（返回 double），而不是 `max(float,float)`
// 或 `max(int,int)`。这个选择必须逐字节复刻，否则结果类型会变，进而影响 D2I 截断。
//
// 数值精度：加减乘除、sqrt、pow 等与 JS 的 Math 逐位一致；但 sin/cos/tan/log/exp/hypot/
// cbrt/sinh 等超越函数 Java 与 JS 有末位差异（实测最大相对误差 9.975e-16）。所以对拍时
// 这些函数用相对误差 1e-9 容差，其余用 raw bits 严格比对。

import { MATH_METHODS } from './math_methods.js';
import { EX_METHODS } from './ex_methods.js';
import { EX_IMPL } from './ex_functions.js';
import { RuntimeException } from './errors.js';

// CodeGen 的 METHODS 是 `Stream.concat(Math.getMethods(), ExFunctions.getMethods())`，
// 所以 ExFunctions 的方法排在 Math 之后 —— 相似度同分时先出现者胜，这个顺序会影响
// 结果类型（进而影响截断），必须保留。
const METHODS = MATH_METHODS.concat(EX_METHODS);

const I32_MAX = 2147483647;
const I32_MIN = -2147483648;

/** Java (int)：向零截断，NaN→0，超界→饱和。 */
export function toInt(x) {
  if (Number.isNaN(x)) return 0;
  if (x >= I32_MAX) return I32_MAX;
  if (x <= I32_MIN) return I32_MIN;
  return x < 0 ? Math.ceil(x) : Math.floor(x);
}

function checkIntAdd(a, b) {
  const r = (a + b) | 0;
  if (((a ^ r) & (b ^ r)) < 0) throw new RuntimeException('integer overflow');
  return r;
}
function checkIntSub(a, b) {
  const r = (a - b) | 0;
  if (((a ^ b) & (a ^ r)) < 0) throw new RuntimeException('integer overflow');
  return r;
}
function checkIntMul(a, b) {
  const r = Math.imul(a, b);
  if (a !== 0 && (r / a | 0) !== b) throw new RuntimeException('integer overflow');
  return r;
}

// Java 的 floorDiv/floorMod 向下取整（区别于 Java 的 `/` `%` 向零截断）。
function floorDivInt(x, y) {
  if (y === 0) throw new RuntimeException('/ by zero');
  let q = (x / y) | 0;
  if (Math.imul(q, y) !== x && ((x ^ y) < 0)) q -= 1;
  return q | 0;
}
function floorModInt(x, y) {
  if (y === 0) throw new RuntimeException('/ by zero');
  return (x - Math.imul(floorDivInt(x, y), y)) | 0;
}
function ceilDivInt(x, y) {
  if (y === 0) throw new RuntimeException('/ by zero');
  let q = (x / y) | 0;
  if (Math.imul(q, y) !== x && ((x ^ y) >= 0)) q += 1;
  return q | 0;
}
function ceilModInt(x, y) {
  if (y === 0) throw new RuntimeException('/ by zero');
  return (x - Math.imul(ceilDivInt(x, y), y)) | 0;
}
function floorDivLong(x, y) {
  if (y === 0) throw new RuntimeException('/ by zero');
  return Math.floor(x / y);
}
function ceilDivLong(x, y) {
  if (y === 0) throw new RuntimeException('/ by zero');
  return Math.ceil(x / y);
}
function ceilModLong(x, y) {
  if (y === 0) throw new RuntimeException('/ by zero');
  return x - Math.ceil(x / y) * y;
}

function javaRoundDouble(x) {
  // Math.round(double) = floor(x + 0.5)，返回 long；CodeGen 随后插 L2I。
  if (Number.isNaN(x)) return 0;
  return toInt(Math.floor(x + 0.5));
}
function javaRoundFloat(x) {
  if (Number.isNaN(x)) return 0;
  return toInt(Math.floor(x + 0.5));
}

/** Math.rint：四舍六入五取偶（银行家舍入）。 */
function rintD(a) {
  if (!Number.isFinite(a)) return a;
  const f = Math.floor(a);
  const diff = a - f;
  if (diff < 0.5) return f;
  if (diff > 0.5) return f + 1;
  return (f % 2 === 0) ? f : f + 1;
}

/** IEEEremainder(f1,f2) = f1 - rint(f1/f2)*f2。 */
function ieeeRemainder(f1, f2) {
  if (Number.isNaN(f1) || Number.isNaN(f2) || !Number.isFinite(f1) || f2 === 0) return NaN;
  if (!Number.isFinite(f2)) return f1;
  return f1 - rintD(f1 / f2) * f2;
}

function signumD(d) {
  if (Number.isNaN(d)) return NaN;
  if (d > 0) return 1.0;
  if (d < 0) return -1.0;
  return d; // ±0.0 原样返回（保留符号）
}
function signumF(d) { return signumD(d); }

// ---- 浮点位操作：用 DataView 直接动 IEEE754 位 ----
const scratch = new DataView(new ArrayBuffer(8));
function bitsOf(d) { scratch.setFloat64(0, d); return [scratch.getUint32(0), scratch.getUint32(4)]; }
function fromBits(hi, lo) { scratch.setUint32(0, hi); scratch.setUint32(4, lo); return scratch.getFloat64(0); }

function nextUpDouble(d) {
  if (Number.isNaN(d) || d === Infinity) return d;
  if (d === 0) return Number.MIN_VALUE;
  let [hi, lo] = bitsOf(d);
  if (d > 0) {
    lo = (lo + 1) >>> 0;
    if (lo === 0) hi = (hi + 1) >>> 0;
  } else if (lo === 0) {
    hi = (hi - 1) >>> 0; lo = 0xffffffff;
  } else {
    lo = (lo - 1) >>> 0;
  }
  return fromBits(hi, lo);
}
function nextDownDouble(d) {
  if (Number.isNaN(d) || d === -Infinity) return d;
  return -nextUpDouble(-d);
}
function nextAfterDouble(start, direction) {
  if (Number.isNaN(start) || Number.isNaN(direction)) return NaN;
  if (start === direction) return direction;
  return start < direction ? nextUpDouble(start) : nextDownDouble(start);
}

// float 版的 nextUp/nextDown/nextAfter 用 float32 位运算。
const f32 = new DataView(new ArrayBuffer(4));
function nextUpFloat(f) {
  f = Math.fround(f);
  if (Number.isNaN(f) || f === Infinity) return f;
  if (f === 0) return Math.fround(1.4e-45);
  f32.setFloat32(0, f);
  let b = f32.getUint32(0);
  b = (f > 0) ? (b + 1) >>> 0 : (b - 1) >>> 0;
  f32.setUint32(0, b);
  return f32.getFloat32(0);
}
function nextDownFloat(f) {
  f = Math.fround(f);
  if (Number.isNaN(f) || f === -Infinity) return f;
  return -nextUpFloat(-f);
}
function nextAfterFloat(start, direction) {
  start = Math.fround(start); direction = Math.fround(direction);
  if (Number.isNaN(start) || Number.isNaN(direction)) return NaN;
  if (start === direction) return direction;
  return start < direction ? nextUpFloat(start) : nextDownFloat(start);
}

function getExponentDouble(d) {
  if (Number.isNaN(d) || d === Infinity || d === -Infinity) return 1024;
  if (d === 0) return -1023;
  const [hi] = bitsOf(Math.abs(d));
  return ((hi >>> 20) & 0x7ff) - 1023;
}
function getExponentFloat(f) {
  f = Math.fround(f);
  if (Number.isNaN(f) || f === Infinity || f === -Infinity) return 128;
  if (f === 0) return -127;
  f32.setFloat32(0, Math.abs(f));
  return ((f32.getUint32(0) >>> 23) & 0xff) - 127;
}

function ulpDouble(d) {
  if (Number.isNaN(d)) return NaN;
  const a = Math.abs(d);
  if (a === Infinity) return Infinity;
  if (a < Number.MIN_VALUE) return Number.MIN_VALUE;
  return nextUpDouble(a) - a;
}
// float 的 ulp：Math.ulp(float) 返回 float
function ulpFloat(f) {
  f = Math.fround(f);
  if (Number.isNaN(f)) return NaN;
  const a = Math.abs(f);
  if (a === Infinity) return Infinity;
  if (a < Math.fround(1.4e-45)) return Math.fround(1.4e-45);
  return Math.fround(nextUpFloat(a) - a);
}

function copySignDouble(magnitude, sign) {
  const neg = sign < 0 || (sign === 0 && 1 / sign === -Infinity);
  return neg ? -Math.abs(magnitude) : Math.abs(magnitude);
}
function copySignFloat(magnitude, sign) {
  return Math.fround(copySignDouble(magnitude, sign));
}

function scalbDouble(d, scaleFactor) {
  if (Number.isNaN(d)) return NaN;
  return d * Math.pow(2, scaleFactor);
}
function scalbFloat(d, scaleFactor) { return Math.fround(scalbDouble(d, scaleFactor)); }

/** fma(a,b,c) = a*b+c，用 double 模拟而非 FMA（JS 无 fused multiply-add 原语）。 */
function fmaDouble(a, b, c) { return a * b + c; }
function fmaFloat(a, b, c) { return Math.fround(Math.fround(a) * Math.fround(b) + Math.fround(c)); }

/** multiplyHigh(JJ)：两个 64 位有符号整数乘积的高 64 位。JS 用 BigInt 精确算。 */
function multiplyHigh(a, b) {
  const r = (BigInt(Math.trunc(a)) * BigInt(Math.trunc(b))) >> 64n;
  return Number(BigInt.asIntN(64, r));
}
function unsignedMultiplyHigh(a, b) {
  const ua = BigInt.asUintN(64, BigInt(Math.trunc(a)));
  const ub = BigInt.asUintN(64, BigInt(Math.trunc(b)));
  return Number(BigInt.asUintN(64, (ua * ub) >> 64n));
}
function multiplyFull(a, b) {
  return Number(BigInt(Math.trunc(a)) * BigInt(Math.trunc(b)));
}
function toIntExact(v) {
  const t = Math.trunc(v);
  if (t > I32_MAX || t < I32_MIN) throw new RuntimeException('integer overflow');
  return t | 0;
}
function absExactInt(a) {
  if (a === I32_MIN) throw new RuntimeException('integer overflow');
  return a < 0 ? -a : a;
}

// ---- Math 函数表 ----
// key = Java 方法名 + 参数类型串 + 返回类型串，与 MATH_METHODS 里的 [name, params, ret] 一一对应。
const IMPL = {
  // 三角/指数/对数
  sinDD: Math.sin,
  cosDD: Math.cos,
  tanDD: Math.tan,
  asinDD: Math.asin,
  acosDD: Math.acos,
  atanDD: Math.atan,
  atan2DDD: Math.atan2,
  toRadiansDD: (a) => a * (Math.PI / 180),
  toDegreesDD: (a) => a * (180 / Math.PI),
  expDD: Math.exp,
  logDD: Math.log,
  log10DD: Math.log10,
  sqrtDD: Math.sqrt,
  cbrtDD: Math.cbrt,
  IEEEremainderDDD: ieeeRemainder,
  powDDD: Math.pow,
  sinhDD: Math.sinh,
  coshDD: Math.cosh,
  tanhDD: Math.tanh,
  hypotDDD: Math.hypot,
  expm1DD: Math.expm1,
  log1pDD: Math.log1p,
  // 取整
  ceilDD: Math.ceil,
  floorDD: Math.floor,
  rintDD: rintD,
  roundDJ: javaRoundDouble,
  roundFI: javaRoundFloat,
  randomD: Math.random,
  // 绝对值 / 最大最小
  absII: (a) => (a < 0 ? (-a) | 0 : a),
  absJJ: (a) => (a < 0 ? -a : a),
  absFF: (a) => Math.abs(a),
  absDD: (a) => Math.abs(a),
  maxIII: (a, b) => (a >= b ? a : b),
  maxJJJ: (a, b) => (a >= b ? a : b),
  maxFFF: (a, b) => (Number.isNaN(a) ? a : (Number.isNaN(b) ? b : Math.max(a, b))),
  maxDDD: (a, b) => (Number.isNaN(a) ? a : (Number.isNaN(b) ? b : Math.max(a, b))),
  minIII: (a, b) => (a <= b ? a : b),
  minJJJ: (a, b) => (a <= b ? a : b),
  minFFF: (a, b) => (Number.isNaN(a) ? a : (Number.isNaN(b) ? b : Math.min(a, b))),
  minDDD: (a, b) => (Number.isNaN(a) ? a : (Number.isNaN(b) ? b : Math.min(a, b))),
  // 位级
  ulpDD: ulpDouble,
  ulpFF: ulpFloat,
  signumDD: signumD,
  signumFF: signumF,
  copySignDDD: copySignDouble,
  copySignFFF: copySignFloat,
  getExponentDI: getExponentDouble,
  getExponentFI: getExponentFloat,
  nextAfterDDD: nextAfterDouble,
  nextAfterFDF: nextAfterFloat,
  nextUpDD: nextUpDouble,
  nextUpFF: nextUpFloat,
  nextDownDD: nextDownDouble,
  nextDownFF: nextDownFloat,
  scalbDID: scalbDouble,
  scalbFIF: scalbFloat,
  fmaDDDD: fmaDouble,
  fmaFFFF: fmaFloat,
  // Exact / 溢出检查
  addExactIII: checkIntAdd,
  addExactJJJ: (a, b) => a + b,
  subtractExactIII: checkIntSub,
  subtractExactJJJ: (a, b) => a - b,
  multiplyExactIII: checkIntMul,
  multiplyExactJJJ: (a, b) => a * b,
  multiplyExactJIJ: (a, b) => a * b,
  incrementExactII: (a) => checkIntAdd(a, 1),
  incrementExactJJ: (a) => a + 1,
  decrementExactII: (a) => checkIntSub(a, 1),
  decrementExactJJ: (a) => a - 1,
  negateExactII: (a) => {
    if (a === I32_MIN) throw new RuntimeException('integer overflow');
    return (-a) | 0;
  },
  negateExactJJ: (a) => -a,
  absExactII: absExactInt,
  absExactJJ: (a) => (a < 0 ? -a : a),
  toIntExactJI: toIntExact,
  multiplyHighJJJ: multiplyHigh,
  unsignedMultiplyHighJJJ: unsignedMultiplyHigh,
  multiplyFullIIJ: multiplyFull,
  // 除法/取模族
  floorDivIII: floorDivInt,
  floorDivJJJ: floorDivLong,
  floorDivJIJ: floorDivLong,
  floorModIII: floorModInt,
  floorModJJJ: (a, b) => a - Math.floor(a / b) * b,
  floorModJIJ: (a, b) => a - Math.floor(a / b) * b,
  // floorMod(long,int)：返回 int，值仍按 long 算再截断
  floorModJII: (a, b) => toInt(a - Math.floor(a / b) * b),
  // ceilMod(long,int)：返回 int
  ceilModJII: (a, b) => toInt(a - Math.ceil(a / b) * b),
  ceilDivIII: ceilDivInt,
  ceilDivJJJ: ceilDivLong,
  ceilDivJIJ: ceilDivLong,
  ceilModIII: ceilModInt,
  ceilModJJJ: ceilModLong,
  ceilModJIJ: ceilModLong,
  divideExactIII: (a, b) => {
    if (b === 0) throw new RuntimeException('/ by zero');
    if (a === I32_MIN && b === -1) throw new RuntimeException('integer overflow');
    return (a / b) | 0;
  },
  divideExactJJJ: (a, b) => {
    if (b === 0) throw new RuntimeException('/ by zero');
    return a / b;
  },
  floorDivExactIII: floorDivInt,
  floorDivExactJJJ: floorDivLong,
  ceilDivExactIII: ceilDivInt,
  ceilDivExactJJJ: ceilDivLong,
  // clamp
  clampJJJJ: (v, lo, hi) => (v < lo ? lo : (v > hi ? hi : v)),
  clampFFFF: (v, lo, hi) => Math.fround(v < lo ? lo : (v > hi ? hi : v)),
  clampDDDD: (v, lo, hi) => (v < lo ? lo : (v > hi ? hi : v)),
  clampJIII: (v, lo, hi) => (v < lo ? lo : (v > hi ? hi : v)),
};

/** 参数类型串（如 "DD"）拼上返回类型串，得到 IMPL 的 key。 */
function implKey(name, paramTypes, returnType) {
  return name + paramTypes + returnType;
}

/**
 * 按 CodeGen 的相似度打分挑重载。
 * argTypes 是各实参的 AST 类型码数组（10/int、7/double、12/int[][]、13/double[][]）。
 * 返回 { method: [name, paramTypes, returnType], index }。
 */
export function selectOverload(name, argTypes) {
  const candidates = [];
  for (let i = 0; i < METHODS.length; ++i) {
    const m = METHODS[i];
    if (m[0] !== name || m[1].length !== argTypes.length) continue;
    candidates.push({ m, i });
  }
  if (candidates.length === 0) throw new RuntimeException('function not found: ' + name);
  if (argTypes.length === 0) {
    return { method: candidates[0].m, index: candidates[0].i };
  }
  let maxSimilarity = 0;
  let best = -1;
  for (const c of candidates) {
    const params = c.m[1];
    let similarity = 0;
    let skip = false;
    for (let j = 0; j < argTypes.length; ++j) {
      const t = argTypes[j];
      const p = params[j];
      const pIsInt = p === 'I';
      const pIsDouble = p === 'D';
      if (t === 10) {
        if (pIsInt) { similarity += 6; continue; }
        if (!pIsDouble) { skip = true; break; }
        similarity += 5; continue;
      }
      if (t === 7) {
        if (pIsInt) { similarity += 4; continue; }
        if (!pIsDouble) { skip = true; break; }
        similarity += 6; continue;
      }
      if (t === 12) {
        if (p === 'A') { similarity += 6; continue; }
        if (pIsInt) { similarity += 3; continue; }
        if (!pIsDouble) { skip = true; break; }
        similarity += 2; continue;
      }
      if (t === 13) {
        if (p === 'B') { similarity += 6; continue; }
        if (pIsInt) { similarity += 1; continue; }
        if (!pIsDouble) { skip = true; break; }
        similarity += 3; continue;
      }
      // 四元数（类型码 14）：只有参数正好是 Quaterniond 才不跳过，权重 999 —— 原版
      // 用这个巨大的权重保证「有一个 Q 参数」的方案压倒一切数值方案。
      if (t === 14) {
        if (p !== 'Q') { skip = true; break; }
        similarity += 999; continue;
      }
      throw new RuntimeException('bad type: ' + t);
    }
    if (skip) continue;
    // 严格大于才替换：同分先出现者胜出（原版是 `if (similarity <= maxSimilarity) continue;`）
    if (similarity <= maxSimilarity) continue;
    maxSimilarity = similarity;
    best = c.i;
  }
  if (best === -1) throw new RuntimeException('function not found: ' + name);
  return { method: METHODS[best], index: best };
}

/**
 * 调用一个具体的 Math 重载。参数已按 paramTypes 转成 int/double 两种执行形态。
 * 返回值的类型码遵循 CodeGen：返回 long 时插 L2I → 10，返回 int → 10，其余（double/float）→ 7。
 */
/**
 * 取一个 Math 重载的实现函数（不调用）。给 fastgen 用：它要把实现直接编进
 * 生成的 JS 源码里，而不是每次调用都走 invokeMath 的查表 + 展开参数。
 * 没有实现时返回 null（调用方回落）。
 */
export function implOf(method) {
  const [name, params, ret] = method;
  return IMPL[implKey(name, params, ret)] || EX_IMPL[implKey(name, params, ret)] || null;
}

export function invokeMath(method, args) {
  const [name, params, ret] = method;
  const k = implKey(name, params, ret);
  const fn = IMPL[k] || EX_IMPL[k];
  if (!fn) throw new RuntimeException('function not found: ' + name + '(' + params + ')' + ret);
  const result = fn(...args);
  if (ret === 'J') return toInt(result);
  if (ret === 'I') return result | 0;
  return result;
}

/** 某个 Math 重载的结果类型码：10 或 7。 */
export function mathReturnTypeCode(method) {
  const ret = method[2];
  if (ret === 'I' || ret === 'J') return 10;
  if (ret === 'A') return 12;
  if (ret === 'B') return 13;
  if (ret === 'Q') return 14;
  return 7;
}

/** 自检用：返回没有实现的表项（正常应为空数组）。 */
export function missingImpls() {
  const missing = [];
  for (const m of MATH_METHODS) {
    const [name, params, ret] = m;
    if (!IMPL[implKey(name, params, ret)]) missing.push(name + '(' + params + ')' + ret);
  }
  return missing;
}

export const JAVA_MATH = IMPL;
