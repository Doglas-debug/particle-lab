// 逐行移植自 com.isgk.exparticle.util.MatrixUtil（colorBlock 1.16.5）。
// 语义全部原样保留，包括非方阵返回 0、matPow 负数会转成巨量循环、matToMat 用截断。
//
// 类型表示：JS 里 int[][] 和 double[][] 都是嵌套普通数组；"int 矩阵"语义由调用方
// （AST 节点类型 12/13）承担，而不是由数组本身承担。所以这里的每个函数都成对写
// 整型版与浮点版，整型版必须自己做 int32 回绕（Math.imul / |0），因为 Java 的 int
// 溢出行为是语义的一部分。

import { RuntimeException } from './errors.js';

/** Java (int) 强制转换：向零截断，且把 NaN 变 0、±Infinity 变 ±2147483647。 */
export function toInt(x) {
  if (Number.isNaN(x)) return 0;
  if (x >= 2147483647) return 2147483647;
  if (x <= -2147483648) return -2147483648;
  return x < 0 ? Math.ceil(x) : Math.floor(x);
}

/** Java int 乘法（32 位回绕）。Math.imul 给的就是这个语义。 */
export function imul(a, b) { return Math.imul(a, b); }
/** Java int 加/减（32 位回绕）。 */
export function iadd(a, b) { return (a + b) | 0; }
export function isub(a, b) { return (a - b) | 0; }

// ---- matAdd ----
export function matAddIntScalar(lmat, r) {
  const out = new Array(lmat.length);
  for (let i = 0; i < lmat.length; ++i) {
    out[i] = new Array(lmat[i].length);
    for (let j = 0; j < lmat[i].length; ++j) out[i][j] = (lmat[i][j] + r) | 0;
  }
  return out;
}
export function matAddFloat(lmat, r) {
  const out = new Array(lmat.length);
  for (let i = 0; i < lmat.length; ++i) {
    out[i] = new Array(lmat[i].length);
    for (let j = 0; j < lmat[i].length; ++j) out[i][j] = lmat[i][j] + r;
  }
  return out;
}
// 矩阵⊕矩阵：原版分配用左矩阵的行数 × 左矩阵第一行的列数，不校验右矩阵形状。
export function matAddMat(lmat, rmat, isInt) {
  const out = new Array(lmat.length);
  for (let i = 0; i < lmat.length; ++i) {
    out[i] = new Array(lmat[0].length);
    for (let j = 0; j < lmat[0].length; ++j) {
      out[i][j] = isInt ? ((lmat[i][j] + rmat[i][j]) | 0) : (lmat[i][j] + rmat[i][j]);
    }
  }
  return out;
}

// ---- matSub ----
export function matSubIntScalar(lmat, r) {
  const out = new Array(lmat.length);
  for (let i = 0; i < lmat.length; ++i) {
    out[i] = new Array(lmat[i].length);
    for (let j = 0; j < lmat[i].length; ++j) out[i][j] = (lmat[i][j] - r) | 0;
  }
  return out;
}
export function matSubFloat(lmat, r) {
  const out = new Array(lmat.length);
  for (let i = 0; i < lmat.length; ++i) {
    out[i] = new Array(lmat[i].length);
    for (let j = 0; j < lmat[i].length; ++j) out[i][j] = lmat[i][j] - r;
  }
  return out;
}
export function matSubMat(lmat, rmat, isInt) {
  const out = new Array(lmat.length);
  for (let i = 0; i < lmat.length; ++i) {
    out[i] = new Array(lmat[0].length);
    for (let j = 0; j < lmat[0].length; ++j) {
      out[i][j] = isInt ? ((lmat[i][j] - rmat[i][j]) | 0) : (lmat[i][j] - rmat[i][j]);
    }
  }
  return out;
}

// ---- matMul ----
export function matMulIntScalar(lmat, r) {
  const out = new Array(lmat.length);
  for (let i = 0; i < lmat.length; ++i) {
    out[i] = new Array(lmat[i].length);
    for (let j = 0; j < lmat[i].length; ++j) out[i][j] = Math.imul(lmat[i][j], r);
  }
  return out;
}
export function matMulFloat(lmat, r) {
  const out = new Array(lmat.length);
  for (let i = 0; i < lmat.length; ++i) {
    out[i] = new Array(lmat[i].length);
    for (let j = 0; j < lmat[i].length; ++j) out[i][j] = lmat[i][j] * r;
  }
  return out;
}
// 真正的矩阵乘法：结果是 lmat.length × rmat[0].length，内层 k 上界是 lmat[0].length。
// int 版累加也必须按 int 回绕（原版每次 += 都是 int 加法）。
export function matMulMat(lmat, rmat, isInt) {
  const out = new Array(lmat.length);
  for (let i = 0; i < lmat.length; ++i) {
    out[i] = new Array(rmat[0].length).fill(isInt ? 0 : 0);
    for (let j = 0; j < rmat[0].length; ++j) {
      let acc = 0;
      for (let k = 0; k < lmat[0].length; ++k) {
        acc = isInt ? (acc + Math.imul(lmat[i][k], rmat[k][j])) | 0 : acc + lmat[i][k] * rmat[k][j];
      }
      out[i][j] = acc;
    }
  }
  return out;
}

// ---- matDiv / matMod ----
// int 版除以 0 在 Java 里抛 ArithmeticException；这里照抛，由调用方转成 ERR。
export function matDivIntScalar(lmat, r) {
  const out = new Array(lmat.length);
  for (let i = 0; i < lmat.length; ++i) {
    out[i] = new Array(lmat[i].length);
    for (let j = 0; j < lmat[i].length; ++j) {
      if (r === 0) throw new RuntimeException('Division by zero');
      out[i][j] = (lmat[i][j] / r) | 0;
    }
  }
  return out;
}
export function matDivFloat(lmat, r) {
  const out = new Array(lmat.length);
  for (let i = 0; i < lmat.length; ++i) {
    out[i] = new Array(lmat[i].length);
    for (let j = 0; j < lmat[i].length; ++j) out[i][j] = lmat[i][j] / r;
  }
  return out;
}
export function matModIntScalar(lmat, r) {
  const out = new Array(lmat.length);
  for (let i = 0; i < lmat.length; ++i) {
    out[i] = new Array(lmat[i].length);
    for (let j = 0; j < lmat[i].length; ++j) {
      if (r === 0) throw new RuntimeException('Division by zero');
      out[i][j] = lmat[i][j] % r;
    }
  }
  return out;
}
export function matModFloat(lmat, r) {
  const out = new Array(lmat.length);
  for (let i = 0; i < lmat.length; ++i) {
    out[i] = new Array(lmat[i].length);
    for (let j = 0; j < lmat[i].length; ++j) out[i][j] = lmat[i][j] % r;
  }
  return out;
}

// ---- matNeg ----
export function matNegInt(lmat) {
  const out = new Array(lmat.length);
  for (let i = 0; i < lmat.length; ++i) {
    out[i] = new Array(lmat[i].length);
    for (let j = 0; j < lmat[i].length; ++j) out[i][j] = (-lmat[i][j]) | 0;
  }
  return out;
}
export function matNegFloat(lmat) {
  const out = new Array(lmat.length);
  for (let i = 0; i < lmat.length; ++i) {
    out[i] = new Array(lmat[i].length);
    for (let j = 0; j < lmat[i].length; ++j) out[i][j] = -lmat[i][j];
  }
  return out;
}

// ---- matPow ----
// 二进制快速幂；k 用无符号右移，负 k 会变成 2^31 级别的循环数（原版不设防，这里照抄，
// 但加一个迭代上限防止浏览器卡死——超限就抛，行为上等价于"跑不完"）。
const MAT_POW_ITER_LIMIT = 64;
export function matPow(lmat, k, isInt) {
  const n = lmat.length;
  let result = new Array(n);
  for (let i = 0; i < n; ++i) {
    result[i] = new Array(n).fill(isInt ? 0 : 0);
    result[i][i] = isInt ? 1 : 1.0;
  }
  let base = isInt ? matToIntMatrix(lmat) : matToFloatMatrix(lmat);
  let kk = k >>> 0; // Java 的 k >>>= 1 是无符号语义，等价于先当无符号数看
  let guard = 0;
  while (kk !== 0) {
    if (++guard > MAT_POW_ITER_LIMIT && kk > 0xffff) {
      throw new RuntimeException('matPow: exponent too large');
    }
    if ((kk & 1) === 1) result = matMulMat(result, base, isInt);
    base = matMulMat(base, base, isInt);
    kk >>>= 1;
  }
  return result;
}

// ---- getConfactor ----
// row/col 是 1-based。
export function getConfactor(mat, row, col, isInt) {
  const rows = mat.length - 1;
  const cols = mat[0].length - 1;
  const out = new Array(rows);
  for (let i = 0; i < rows; ++i) {
    out[i] = new Array(cols);
    for (let j = 0; j < cols; ++j) {
      out[i][j] = i < row - 1
        ? (j < col - 1 ? mat[i][j] : mat[i][j + 1])
        : (j < col - 1 ? mat[i + 1][j] : mat[i + 1][j + 1]);
    }
  }
  return out;
}

// ---- toNumber ----
// 非方阵返回 0；1×1 取唯一元素；2×2 用 ad-bc；更大用第一行 Laplacian 展开（偶加奇减）。
export function toNumber(mat, isInt) {
  if (mat.length !== mat[0].length) return isInt ? 0 : 0.0;
  if (mat.length === 1) return mat[0][0];
  if (mat.length === 2) {
    return isInt
      ? (Math.imul(mat[0][0], mat[1][1]) - Math.imul(mat[0][1], mat[1][0])) | 0
      : mat[0][0] * mat[1][1] - mat[0][1] * mat[1][0];
  }
  let result = isInt ? 0 : 0.0;
  for (let i = 0; i < mat.length; ++i) {
    const minor = toNumber(getConfactor(mat, 1, i + 1, isInt), isInt);
    if (i % 2 === 0) {
      result = isInt ? (result + Math.imul(mat[0][i], minor)) | 0 : result + mat[0][i] * minor;
    } else {
      result = isInt ? (result - Math.imul(mat[0][i], minor)) | 0 : result - mat[0][i] * minor;
    }
  }
  return result;
}

// ---- toMat ----
export function toMatInt(n) { return [[n | 0]]; }
export function toMatFloat(n) { return [[n]]; }

// 字符串形式：null/空/"E3" → 3×3 单位阵；"E<n>" → n×n 单位阵；
// 否则剥掉外层所有括号，按 ",," 分行、"," 分列，每列 Double.parseDouble。
export function toMatString(str) {
  if (str === null || str === undefined || str.length === 0 || str === 'E3') {
    return [[1.0, 0.0, 0.0], [0.0, 1.0, 0.0], [0.0, 0.0, 1.0]];
  }
  if (str.startsWith('E')) {
    const size = parseIntJava(str.substring(1));
    const out = new Array(size);
    for (let i = 0; i < size; ++i) {
      out[i] = new Array(size).fill(0.0);
      out[i][i] = 1.0;
    }
    return out;
  }
  let s = str;
  while (s.startsWith('(')) s = s.substring(1, s.length - 1);
  const rowstr = s.split(',,');
  const out = new Array(rowstr.length);
  let cols = -1;
  for (let i = 0; i < rowstr.length; ++i) {
    const colstr = rowstr[i].split(',');
    if (cols === -1) cols = colstr.length;
    else if (cols !== colstr.length) throw new RuntimeException('matrix create error: ' + s);
    out[i] = new Array(cols);
    for (let j = 0; j < cols; ++j) out[i][j] = parseDoubleJava(colstr[j]);
  }
  return out;
}

// ---- matToMat ----
export function matToFloatMatrix(mat) {
  const out = new Array(mat.length);
  for (let i = 0; i < mat.length; ++i) {
    out[i] = new Array(mat[i].length);
    for (let j = 0; j < mat[i].length; ++j) out[i][j] = mat[i][j];
  }
  return out;
}
// (int) 截断，不是四舍五入。
export function matToIntMatrix(mat) {
  const out = new Array(mat.length);
  for (let i = 0; i < mat.length; ++i) {
    out[i] = new Array(mat[i].length);
    for (let j = 0; j < mat[i].length; ++j) out[i][j] = toInt(mat[i][j]);
  }
  return out;
}

/**
 * MatrixUtil.pow(int,int) —— 注意它是 Math.pow，跟 Optimize 里那个循环乘不是一回事。
 * 实测 Java Math.pow(double,double) 与 JS Math.pow 逐位一致，直接复用。
 */
export function matrixUtilPow(l, r) { return Math.pow(l, r); }

// 下面两个只在 toMatString 用到，避免循环 import 就地实现。
function parseIntJava(s) {
  const v = Number(s);
  if (!Number.isFinite(v) || !/^[+-]?\d+$/.test(s.trim())) {
    throw new RuntimeException("For input string: \"" + s + "\"");
  }
  return toInt(v);
}
function parseDoubleJava(s) {
  const t = s.trim();
  if (t === '') throw new RuntimeException('empty String');
  const v = Number(t);
  if (Number.isNaN(v)) throw new RuntimeException("For input string: \"" + s + "\"");
  return v;
}

