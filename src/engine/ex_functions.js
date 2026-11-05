// com.isgk.pc.expr.ExFunctions 的逐行移植。
//
// 为什么单独一个文件：这批函数不在 java.lang.Math 里，是模组自己加的（joml 依赖）。
// 表达式层 `CodeGen` 的 METHODS 是 `Stream.concat(Math.getMethods(), ExFunctions.getMethods())`，
// 所以重载选择时 Math 的方法排在前面（同分先出现者胜）。方法表在 ex_methods.js，
// 由反射 dump 生成，顺序与 Java 一致。
//
// 数值精度：这批函数里 rotate/e2q 走 joml 的 Quaterniond + Matrix4d，涉及 sin/cos，
// 与 Java 有末位差异。对拍用相对误差 1e-12，不做 raw bits 严格比对（与项目既有约定一致：
// 超越函数按容差比）。纯算术（lerp/lerpInt/translate/scale/identity/transpose/invert）
// 仍按 raw bits 严格比。
//
// 类型：Java 侧 Quaterniond 在类型系统里是 14。JS 侧用 Quaternion 类，只作为中间值存在
// （ParticleStruct 没有 Q 字段，局部变量也不允许 14 型 —— 与 Java 的 `bad type: 14` 一致）。

import { RuntimeException } from './errors.js';

/** org.joml.Quaterniond 的最小复刻。 */
export class Quaternion {
  constructor(x = 0.0, y = 0.0, z = 0.0, w = 1.0) {
    this.x = x;
    this.y = y;
    this.z = z;
    this.w = w;
  }
}

const TWO_PI = 6.283185307179586;
const PI = 3.141592653589793;
const HALF_PI = 1.5707963267948966;

/** Java (int) 强转：向零截断，NaN→0，超界饱和。 */
function javaInt(x) {
  if (Number.isNaN(x)) return 0;
  if (x >= 2147483647) return 2147483647;
  if (x <= -2147483648) return -2147483648;
  return x < 0 ? Math.ceil(x) : Math.floor(x);
}

/** net.minecraft.util.Mth.floor(double)：截断后向下修正负值。 */
function mthFloor(value) {
  const i = javaInt(value);
  return value < i ? i - 1 : i;
}

/** org.joml.Math.cosFromSin(sin, angle)：用 sin 反推 cos，并按象限修正符号。 */
export function cosFromSin(sin, angle) {
  const cos = Math.sqrt(1.0 - sin * sin);
  const angle2 = angle + HALF_PI;
  let x = angle2 - javaInt(angle2 / TWO_PI) * TWO_PI;
  if (x < 0.0) x += TWO_PI;
  if (x >= PI) return -cos;
  return cos;
}

// ---------------------------------------------------------------------------
// 插值
// ---------------------------------------------------------------------------

export function lerpInt(delta, start, end) {
  return start + mthFloor(delta * (end - start));
}

export function lerp(delta, start, end) {
  return start + delta * (end - start);
}

function clamp01(v) {
  if (Number.isNaN(v)) return 0.0;
  return v < 0.0 ? 0.0 : (v > 1.0 ? 1.0 : v);
}

export function quadraticLerp(delta, start, end, x1, y1) {
  if (delta <= 0.0) return start;
  if (delta >= 1.0) return end;
  x1 = clamp01(x1);
  let tMin = 0.0;
  let tMax = 1.0;
  let t = 0.5;
  let xT = 0.0;
  // 二分求 t 使 x(t) == delta；原版条件写在一个 do-while 风格里，这里保持同样的提前退出。
  while (tMax - tMin > 1.0e-10) {
    xT = 2.0 * (1.0 - t) * t * x1 + t * t;
    if (Math.abs(xT - delta) < 1.0e-10) break;
    if (xT < delta) tMin = t;
    else tMax = t;
    t = (tMin + tMax) * 0.5;
  }
  return start + (2.0 * (1.0 - t) * t * y1 + t * t) * (end - start);
}

export function cubicLerp(delta, start, end, x1, y1, x2, y2) {
  if (delta <= 0.0) return start;
  if (delta >= 1.0) return end;
  x1 = clamp01(x1);
  x2 = clamp01(x2);
  let tMin = 0.0;
  let tMax = 1.0;
  let t = 0.5;
  let xT = 0.0;
  while (tMax - tMin > 1.0e-10) {
    const oMT = 1.0 - t;
    xT = 3.0 * oMT * oMT * t * x1 + 3.0 * oMT * t * t * x2 + t * t * t;
    if (Math.abs(xT - delta) < 1.0e-10) break;
    if (xT < delta) tMin = t;
    else tMax = t;
    t = (tMin + tMax) * 0.5;
  }
  const oMT = 1.0 - t;
  return start + (3.0 * oMT * oMT * t * y1 + 3.0 * oMT * t * t * y2 + t * t * t) * (end - start);
}

/** joml Quaterniond.slerp(other, t)：球面线性插值，负点积先翻号走短弧。 */
export function slerp(delta, start, end) {
  if (delta <= 0.0) return start;
  if (delta >= 1.0) return end;
  let cosHalfAngle = start.x * end.x + start.y * end.y + start.z * end.z + start.w * end.w;
  let ex = end.x;
  let ey = end.y;
  let ez = end.z;
  let ew = end.w;
  if (cosHalfAngle >= 1.0 || cosHalfAngle <= -1.0) {
    return new Quaternion(start.x, start.y, start.z, start.w);
  }
  if (cosHalfAngle < 0.0) {
    ex = -ex; ey = -ey; ez = -ez; ew = -ew;
    cosHalfAngle = -cosHalfAngle;
  }
  const halfAngle = Math.acos(cosHalfAngle);
  const sinHalfAngle = Math.sin(halfAngle);
  const scale = Math.sin(halfAngle * (1.0 - delta)) / sinHalfAngle;
  const scale2 = Math.sin(halfAngle * delta) / sinHalfAngle;
  return new Quaternion(
    start.x * scale + ex * scale2,
    start.y * scale + ey * scale2,
    start.z * scale + ez * scale2,
    start.w * scale + ew * scale2,
  );
}

// ---------------------------------------------------------------------------
// 矩阵构造
// ---------------------------------------------------------------------------

export function transposeFloat(matrix) {
  if (matrix === null || matrix.length === 0) return [];
  const rows = matrix.length;
  const cols = matrix[0].length;
  const out = new Array(cols);
  for (let j = 0; j < cols; ++j) out[j] = new Array(rows);
  for (let i = 0; i < rows; ++i) {
    for (let j = 0; j < cols; ++j) out[j][i] = matrix[i][j];
  }
  return out;
}

export function transposeInt(matrix) {
  if (matrix === null || matrix.length === 0) return [];
  const rows = matrix.length;
  const cols = matrix[0].length;
  const out = new Array(cols);
  for (let j = 0; j < cols; ++j) out[j] = new Array(rows);
  for (let i = 0; i < rows; ++i) {
    for (let j = 0; j < cols; ++j) out[j][i] = matrix[i][j];
  }
  return out;
}

/** 高斯-约当求逆；非方阵或奇异时返回空矩阵（原版行为，不抛）。 */
export function invert(matrix) {
  const n = matrix.length;
  if (n === 0) return [];
  for (const row of matrix) {
    if (row.length !== n) return [];
  }
  const aug = new Array(n);
  for (let i = 0; i < n; ++i) {
    aug[i] = new Array(2 * n).fill(0.0);
    for (let j = 0; j < n; ++j) aug[i][j] = matrix[i][j];
    aug[i][n + i] = 1.0;
  }
  for (let i = 0; i < n; ++i) {
    let maxRow = i;
    let maxVal = Math.abs(aug[i][i]);
    for (let j = i + 1; j < n; ++j) {
      if (!(Math.abs(aug[j][i]) > maxVal)) continue;
      maxVal = Math.abs(aug[j][i]);
      maxRow = j;
    }
    if (maxVal < 1.0e-10) return [];
    if (maxRow !== i) {
      const tmp = aug[i];
      aug[i] = aug[maxRow];
      aug[maxRow] = tmp;
    }
    const pivot = aug[i][i];
    for (let j = i; j < 2 * n; ++j) aug[i][j] = aug[i][j] / pivot;
    for (let j = 0; j < n; ++j) {
      if (j === i || !(Math.abs(aug[j][i]) > 1.0e-10)) continue;
      const factor = aug[j][i];
      for (let k = i; k < 2 * n; ++k) aug[j][k] = aug[j][k] - factor * aug[i][k];
    }
  }
  const out = new Array(n);
  for (let i = 0; i < n; ++i) {
    out[i] = new Array(n);
    for (let j = 0; j < n; ++j) out[i][j] = aug[i][n + j];
  }
  return out;
}

export function translate(x, y, z) {
  return [
    [1.0, 0.0, 0.0, 0.0],
    [0.0, 1.0, 0.0, 0.0],
    [0.0, 0.0, 1.0, 0.0],
    [x, y, z, 1.0],
  ];
}

export function scale(x, y, z) {
  return [
    [x, 0.0, 0.0, 0.0],
    [0.0, y, 0.0, 0.0],
    [0.0, 0.0, z, 0.0],
    [0.0, 0.0, 0.0, 1.0],
  ];
}

export function identity(n) {
  if (n <= 0) throw new IllegalArgumentException_('n must be > 0');
  const out = new Array(n);
  for (let i = 0; i < n; ++i) {
    out[i] = new Array(n).fill(0.0);
    out[i][i] = 1.0;
  }
  return out;
}

// 原版 identity 对 3 和 4 返回共享的静态常量；JS 侧每次新建，行为无差异。

// ---------------------------------------------------------------------------
// 四元数
// ---------------------------------------------------------------------------

/** joml Quaterniond.rotationXYZ(x, y, z)：内旋 XYZ 顺序（先 X 后 Y 后 Z）。 */
export function rotationXYZ(x, y, z) {
  const hx = x * 0.5;
  const hy = y * 0.5;
  const hz = z * 0.5;
  const sinX = Math.sin(hx);
  const cosX = cosFromSin(sinX, hx);
  const sinY = Math.sin(hy);
  const cosY = cosFromSin(sinY, hy);
  const sinZ = Math.sin(hz);
  const cosZ = cosFromSin(sinZ, hz);
  const cosYXcosZ = cosY * cosZ;
  const sinYXsinZ = sinY * sinZ;
  const sinYXcosZ = sinY * cosZ;
  const cosYXsinZ = cosY * sinZ;
  return new Quaternion(
    sinX * cosYXcosZ + cosX * sinYXsinZ,
    cosX * sinYXcosZ - sinX * cosYXsinZ,
    cosX * cosYXsinZ + sinX * sinYXcosZ,
    cosX * cosYXcosZ - sinX * sinYXsinZ,
  );
}

export function e2q(pitch, yaw, roll) {
  return rotationXYZ(pitch, yaw, roll);
}

/** Java Math.toRadians 是 `angdeg / 180.0 * PI`，不是 `angdeg * PI / 180` —— 末位会不同。 */
function toRadians(deg) {
  return deg / 180.0 * PI;
}

export function e2qd(pitch, yaw, roll) {
  return e2q(toRadians(pitch), toRadians(yaw), toRadians(roll));
}

export function normalize(q) {
  const invLen = 1.0 / Math.sqrt(q.x * q.x + q.y * q.y + q.z * q.z + q.w * q.w);
  q.x *= invLen;
  q.y *= invLen;
  q.z *= invLen;
  q.w *= invLen;
  return q;
}

/** joml Matrix4d().rotate(q) 的四行四列结果。joml 是行向量约定，所以是标准旋转阵的转置。 */
export function rotateMatrix(q) {
  const x = q.x;
  const y = q.y;
  const z = q.z;
  const w = q.w;
  const xx = x * x;
  const yy = y * y;
  const zz = z * z;
  const xy = x * y;
  const xz = x * z;
  const yz = y * z;
  const wx = w * x;
  const wy = w * y;
  const wz = w * z;
  return [
    [1.0 - 2.0 * (yy + zz), 2.0 * (xy + wz), 2.0 * (xz - wy), 0.0],
    [2.0 * (xy - wz), 1.0 - 2.0 * (xx + zz), 2.0 * (yz + wx), 0.0],
    [2.0 * (xz + wy), 2.0 * (yz - wx), 1.0 - 2.0 * (xx + yy), 0.0],
    [0.0, 0.0, 0.0, 1.0],
  ];
}

export function rotateQ(q) {
  return rotateMatrix(q);
}

export function rotate(pitch, yaw, roll) {
  return rotateMatrix(e2q(pitch, yaw, roll));
}

export function rotateDeg(pitch, yaw, roll) {
  return rotateMatrix(e2qd(pitch, yaw, roll));
}

// ---------------------------------------------------------------------------
// 方法表分发
// ---------------------------------------------------------------------------

/** 与 java_math.js 的 implKey 同构：名字 + 参数类型串 + 返回类型串。 */
function key(name, params, ret) {
  return name + params + ret;
}

/**
 * 实现表。键是 `名字+参数串+返回串`，与 ex_methods.js 的每一行一一对应。
 * 参数串里 D=double I=int A=int[][] B=double[][] Q=Quaternion。
 */
export const EX_IMPL = {
  [key('lerpInt', 'DII', 'I')]: (d, s, e) => lerpInt(d, s, e),
  [key('lerp', 'DDD', 'D')]: (d, s, e) => lerp(d, s, e),
  [key('quadraticLerp', 'DDDDD', 'D')]: (d, s, e, x1, y1) => quadraticLerp(d, s, e, x1, y1),
  [key('cubicLerp', 'DDDDDDD', 'D')]: (d, s, e, x1, y1, x2, y2) => cubicLerp(d, s, e, x1, y1, x2, y2),
  [key('slerp', 'DQQ', 'Q')]: (d, s, e) => slerp(d, s, e),
  [key('transpose', 'B', 'B')]: (m) => transposeFloat(m),
  [key('transpose', 'A', 'A')]: (m) => transposeInt(m),
  [key('invert', 'B', 'B')]: (m) => invert(m),
  [key('translate', 'DDD', 'B')]: (x, y, z) => translate(x, y, z),
  [key('scale', 'DDD', 'B')]: (x, y, z) => scale(x, y, z),
  [key('identity', 'I', 'B')]: (n) => identity(n),
  [key('e2q', 'DDD', 'Q')]: (p, y, r) => e2q(p, y, r),
  [key('e2qd', 'DDD', 'Q')]: (p, y, r) => e2qd(p, y, r),
  [key('normalize', 'Q', 'Q')]: (q) => normalize(q),
  [key('rotate', 'DDD', 'B')]: (p, y, r) => rotate(p, y, r),
  [key('rotate', 'Q', 'B')]: (q) => rotateMatrix(q),
  [key('rotateDeg', 'DDD', 'B')]: (p, y, r) => rotateDeg(p, y, r),
};

/** 与 errors.js 的 RuntimeException 分开：Java 这里是 IllegalArgumentException。 */
class IllegalArgumentException_ extends RuntimeException {
  constructor(message) {
    super(message);
    this.name = 'IllegalArgumentException';
  }
}

export function missingExImpls() {
  const missing = [];
  for (const m of Object.keys(EX_IMPL)) {
    if (typeof EX_IMPL[m] !== 'function') missing.push(m);
  }
  return missing;
}
