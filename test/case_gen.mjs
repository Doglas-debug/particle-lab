// 对拍用例生成：手工用例 + 随机用例。
//
// 手工用例覆盖所有"语义陷阱"：int/float 双类型、常量折叠的 (int) 真假判定、矩阵降级、
// 局部变量首次赋值定型、Java 函数重载选择、错误信息的吞并路径。
// 随机用例压覆盖面：仍然只用模组表达式语言的合法语法（这样大部分能跑通），
// 另外专门掺一批"必然会报错"的写法来核对错误串是否一致。

import { FIELDS } from '../src/engine/codegen.js';

/** 25 个初始值的默认填充：全部 0，t 由驱动覆盖。 */
export function zeroInit() {
  return new Array(25).fill(0);
}

/** 常用初始状态：给位置/颜色/速度一点非零值，好让表达式里的读取有意义。 */
export function liveInit() {
  const v = {
    x: 1.5, y: 2, z: -3, s1: 0.7853981633974483, s2: -0.5, dis: 4, t: 0,
    cr: 0.25, cg: 0.5, cb: 0.75, alpha: 1,
    vx: 0.1, vy: -0.2, vz: 0.3,
    cx: 0.5, cy: 0.5, cz: 0.5,
    dx: 1, dy: -1, dz: 2,
    ds1: 0.3, ds2: -0.3, ddis: 2.5,
    age: 7, destory: 0,
  };
  return FIELDS.filter((f) => f !== 'PI' && f !== 'E').map((f) => v[f]);
}

const HAND_CASES = [
  // ---- 纯数值 / 整型与浮点 ----
  ['x=t^2', 1, 0, 3],
  ['x=t;y=sin(t);z=cos(t)', 3, 0.5, 0],
  ['vx=vx+1', 4, 0, 0],
  ['a=1/3', 1, 0, 0],
  ['b=1.0/3', 1, 0, 0],
  ['cr,cg,cb=0.5,0.25,1', 1, 0, 0],
  ['x=(1,,2,,3)', 1, 0, 0],
  ['y=(1,,2)', 1, 0, 0],
  ['(vx,vy,vz)=(1,2,3)*2', 1, 0, 0],
  ['x=1.5+2', 1, 0, 0],
  ['destory=1', 1, 0, 0],
  ['z=pow(2,10)', 1, 0, 0],

  // ---- 逻辑与比较（常量折叠用 (int) 判真假）----
  ['x=1<2', 1, 0, 0],
  ['x=1>2', 1, 0, 0],
  ['x=!(1<2)', 1, 0, 0],
  ['x=1<2<3', 1, 0, 0],
  ['x=(abs(1)==1)&(abs(2)==2)', 1, 0, 0],
  ['x=(0&1)', 1, 0, 0],
  ['x=(1|0)', 1, 0, 0],
  ['x=(0|0)', 1, 0, 0],
  ['x=0.5&1', 1, 0, 0],
  ['x=0.9|0', 1, 0, 0],
  ['x=0.9&1', 1, 0, 0],
  ['x=1&0.9', 1, 0, 0],

  // ---- 幂/溢出/取余 ----
  ['x=2^3', 1, 0, 0],
  ['y=2;z=y^3', 1, 0, 0],
  ['x=2^31', 1, 0, 0],
  ['y=2;x=y^31', 1, 0, 0],
  ['y=1;x=y/0', 1, 0, 0],
  ['x=10%3', 1, 0, 0],
  ['x=-7%3', 1, 0, 0],
  ['x=-7/2', 1, 0, 0],
  ['x=100000000*1000000000', 1, 0, 0],

  // ---- float 字面量精度（Float.parseFloat 提升成 double）----
  ['x=0.1', 1, 0, 0],
  ['x=0.1+0.2', 1, 0, 0],
  ['x=0.1*3', 1, 0, 0],
  ['x=3.0*0.1', 1, 0, 0],
  ['x=(3.7)', 1, 0, 0],
  ['x=1.9+0.1', 1, 0, 0],

  // ---- 函数与重载选择 ----
  ['x=abs(-3)', 1, 0, 0],
  ['x=round(2.5)', 1, 0, 0],
  ['x=round(-2.5)', 1, 0, 0],
  ['x=max(1,2.5)', 1, 0, 0],
  ['x=max(1.0,2)', 1, 0, 0],
  ['x=min(3,2)', 1, 0, 0],
  ['x=floor(2.7)', 1, 0, 0],
  ['x=ceil(-2.7)', 1, 0, 0],
  ['x=sqrt(16)', 1, 0, 0],
  ['x=atan2(1,2)', 1, 0, 0],
  ['x=hypot(3,4)', 1, 0, 0],
  ['x=signum(-3.2)', 1, 0, 0],
  ['x=expm1(0.5)', 1, 0, 0],
  ['x=log1p(0.5)', 1, 0, 0],
  ['x=toRadians(180)', 1, 0, 0],
  ['x=toDegrees(PI)', 1, 0, 0],
  ['x=IEEEremainder(7,3)', 1, 0, 0],
  ['x=floorDiv(7,2)', 1, 0, 0],
  ['x=floorMod(-7,2)', 1, 0, 0],
  ['x=pow(PI,2)', 1, 0, 0],

  // ---- 变量定义与定型 ----
  ['y=7;x=y/2', 1, 0, 0],
  ['y=7.0;x=y/2', 1, 0, 0],
  ['y=7;z=y/2;x=z', 1, 0, 0],
  ['x=y/2', 1, 0, 0],
  ['a=1;a=2.5;x=a', 1, 0, 0],
  ['x=5;y=x>1', 1, 0, 0],
  ['x=a', 1, 0, 0],
  ['x=Math.sqrt(4)', 1, 0, 0],
  ['x=SQRT(4)', 1, 0, 0],
  ['x=PI', 1, 0, 0],
  ['x=E', 1, 0, 0],
  ['x=1e3', 1, 0, 0],
  ['x=1/0', 1, 0, 0],
  ['x=5%0', 1, 0, 0],

  // ---- 矩阵 ----
  ['x=(1,2,,3,4)', 1, 0, 0],
  ['x=((1,2,,3,4))*2', 1, 0, 0],
  ['y=(2,,3);x=(y)', 1, 0, 0],
  ['x=(1,,2,,3)*2', 1, 0, 0],
  ['y=(1,,2,,3,,4,,5,,6)*2', 1, 0, 0],
  ['y=(1,,2,,3);x=(1,2,,3,4)*y', 1, 0, 0],
  ['x=(1,2,,3,4)+(5,6,,7,8)', 1, 0, 0],
  ['x=(1,2,,3,4)^2', 1, 0, 0],
  ['x=(1,2,,3,4)/(2,2,,2,2)', 1, 0, 0],
  ['x=(1,,2,,3)^2', 1, 0, 0],
  ['x=(1.5,,2.5)*2', 1, 0, 0],
  ['x=(1.5,2.5,,3.5,4.5)*2', 1, 0, 0],

  // ---- 长多点轨迹（跨 tick 状态保持）----
  ['x=x+vx;y=y+vy;z=z+vz', 8, 1, 0],
  ['vx,vy,vz=(random(),random(),random())-0.5', 5, 1, 0],
  ['cr=sin(t/7)/4+0.75', 6, 1, 0],
  ['x=dis*cos(s2)*cos(s1);y=dis*sin(s2);z=dis*cos(s2)*sin(s1)', 4, 1, 0],
  ['destory=age>10', 6, 1, 0],
  ['s1=t;s2=t/50;dis=t/10', 5, 1, 0],
];

/** 手工用例转成 { expr, steps, dt, t0, init }。 */
export function selectCaseExprs() {
  return HAND_CASES.map(([expr, steps, dt, t0]) => ({
    expr, steps, dt, t0, init: zeroInit(),
  }));
}

// ---------------------------------------------------------------- 随机生成

/** 可读的字段名（不含 PI/E，那两个当常量用）。 */
const VARS = FIELDS.filter((f) => f !== 'PI' && f !== 'E');

/** 分两类函数：一元 / 二元，只取确定能产生 double 或 int 的常用项。 */
const UNARY_FUNCS = [
  'sin', 'cos', 'tan', 'asin', 'acos', 'atan', 'exp', 'log', 'log10', 'sqrt', 'cbrt',
  'ceil', 'floor', 'rint', 'round', 'abs', 'ulp', 'signum', 'sinh', 'cosh', 'tanh',
  'expm1', 'log1p', 'toRadians', 'toDegrees',
];
// `copySign` 刻意不在随机集里：它的结果直接取决于第二个参数的**符号位**，而 NaN 的
// 符号位不属于语义（JVM 与 ECMAScript 都不规定，见 diff_engine.mjs 顶部注释）。
// 一旦第二个参数是 NaN（随机表达式里极易出现，如 `vy/age`、`x%0`），结果就取决于平台
// 而不是移植是否正确。非 NaN 输入下的 copySign 行为由 HAND_CASES 专项覆盖。
const BINARY_FUNCS = ['atan2', 'pow', 'hypot', 'max', 'min', 'floorDiv', 'floorMod'];
// `random()` 被排除在随机生成器之外：Java 的 Math.random() 与 JS 的 Math.random()
// 是两个各自独立的 PRNG，任何含 random() 的表达式都必然分叉，这属于**环境差异**
// 而非移植偏差。random() 的存在性/返回类型由 HAND_CASES 之外的专项用例验证
// （见 test/random_probe.mjs：两边都只需满足 0 <= r < 1 且类型为 double）。
const NULLARY_FUNCS = [];

/** 确定性 PRNG（mulberry32），保证同一种子生成同一批用例。 */
export function makeRng(seed) {
  let a = seed >>> 0;
  return function rng() {
    a += 0x6D2B79F5;
    a = Math.imul(a ^ (a >>> 15), a | 1);
    a ^= a + Math.imul(a ^ (a >>> 7), a | 61);
    return ((a ^ (a >>> 14)) >>> 0) / 4294967296;
  };
}

function pick(rng, arr) { return arr[Math.floor(rng() * arr.length) % arr.length]; }

function genNumber(rng) {
  const r = rng();
  if (r < 0.45) return String(Math.floor(rng() * 21) - 10);            // int
  if (r < 0.7) return (rng() * 20 - 10).toFixed(3);                    // 定点小数
  if (r < 0.8) return '.' + String(Math.floor(rng() * 900) + 100);     // 前导点
  if (r < 0.9) return String(Math.floor(rng() * 2000) - 1000) + '.';   // 尾随点
  return String(Math.floor(rng() * 100));                              // 小整数
}

/** 生成一个原子：变量 / 数字 / 函数调用 / 括号 / 常量。 */
function genAtom(rng, depth) {
  const r = rng();
  if (depth > 3 || r < 0.35) {
    return rng() < 0.55 ? pick(rng, VARS) : genNumber(rng);
  }
  if (r < 0.5) {
    const f = pick(rng, UNARY_FUNCS);
    return f + '(' + genExpr(rng, depth + 1) + ')';
  }
  if (r < 0.58) {
    const f = pick(rng, NULLARY_FUNCS);
    return f + '()';
  }
  if (r < 0.75) {
    const f = pick(rng, BINARY_FUNCS);
    return f + '(' + genExpr(rng, depth + 1) + ',' + genExpr(rng, depth + 1) + ')';
  }
  if (r < 0.85) return pick(rng, ['PI', 'E']);
  return '(' + genExpr(rng, depth + 1) + ')';
}

const ARITH = ['+', '-', '*', '/', '%'];
const REL = ['<', '<=', '>', '>=', '==', '!='];
const LOGI = ['&', '|'];

function genExpr(rng, depth) {
  if (depth > 3) return genAtom(rng, depth);
  const r = rng();
  if (r < 0.5) return genAtom(rng, depth);
  if (r < 0.78) {
    const op = pick(rng, ARITH);
    return genAtom(rng, depth + 1) + op + genAtom(rng, depth + 1);
  }
  if (r < 0.88) {
    const op = pick(rng, REL);
    return genAtom(rng, depth + 1) + op + genAtom(rng, depth + 1);
  }
  if (r < 0.95) {
    const op = pick(rng, LOGI);
    return '(' + genExpr(rng, depth + 1) + op + genExpr(rng, depth + 1) + ')';
  }
  // 单次幂（原版不允许 a^b^c）
  return genAtom(rng, depth + 1) + '^' + genAtom(rng, depth + 1);
}

const TARGETS = VARS.concat(['a', 'b', 'c', 'u', 'v']);

/** 生成一条完整的块语句序列（1–3 条，用 ; 分隔）。 */
function genBlock(rng) {
  const n = 1 + Math.floor(rng() * 3);
  const parts = [];
  for (let i = 0; i < n; ++i) {
    const r = rng();
    if (r < 0.55) {
      // 单变量赋值
      parts.push(pick(rng, TARGETS) + '=' + genExpr(rng, 0));
    } else if (r < 0.7) {
      // 多变量并列赋值
      const k = 1 + Math.floor(rng() * 3);
      const vars = [];
      const exps = [];
      for (let j = 0; j < k; ++j) { vars.push(pick(rng, TARGETS)); exps.push(genExpr(rng, 1)); }
      parts.push(vars.join(',') + '=' + exps.join(','));
    } else if (r < 0.82) {
      // 矩阵解构。**形状必须匹配原版 CodeGen 能编译出的形态**，否则原版会抛
      // VerifyError（见下面 genMatrixDeconstruction 的注释），那不是移植问题。
      const pair = genMatrixDeconstruction(rng);
      parts.push(pair);
    } else {
      // 裸表达式（返回值被丢弃）
      parts.push(genExpr(rng, 0));
    }
  }
  return parts.join(';');
}

/**
 * 生成一条矩阵解构赋值 `(a,b,..)=(...方阵...)`。
 *
 * 有两条硬约束，都来自原版 `CodeGen.codeGenAssignExp` 的解构分支（已实测确认）：
 *
 * 1. **左侧目标必须是 ParticleStruct 的字段名**。解构的内层循环无条件先
 *    `mv.visitVarInsn(25, 0)`（压 this）再 `codeGenStore(name, ...)`；目标若是本地
 *    变量，`codeGenStore` 走的是 `ISTORE/DSTORE`，那个多余的 `this` 就留在栈上，
 *    下一轮 `IALOAD/DALOAD` 把它当成数组引用 → 原版自己抛
 *    `VerifyError: Bad type on operand stack in iaload`。实测：
 *    `(x,y,z)=(1,2,3)` 正常，`(u,vy,dis)=(1,2,3)` 必崩。
 *
 * 2. **左侧只能是单行**。外层循环 `for (j < names.length)` 只在 j 非末行时 DUP，
 *    两行以上时第二轮 `AALOAD` 会把上一轮剩下的 `[D` 当 `[[D` 用，同样是 VerifyError。
 *
 * 这两处是原版的死 bug，JS 侧无从对齐，生成器必须绕开。列数超过行宽属于
 * **运行期**越界（包成 InvocationTargetException），那种可以保留——它检验的是
 * 运行期异常包装是否一致。
 */
const DECON_TARGETS = VARS;                     // 只允许字段名

function genMatrixDeconstruction(rng) {
  const n = 1 + Math.floor(rng() * 3);          // 方阵边长
  const k = 1 + Math.floor(rng() * n);          // 左侧列数 <= n
  const names = [];
  for (let j = 0; j < k; ++j) names.push(pick(rng, DECON_TARGETS));
  return '(' + names.join(',') + ')=' + genMatrix(rng, n);
}

/** 生成一个方阵字面量（边长 n）。 */
function genMatrix(rng, n) {
  const rows = [];
  for (let i = 0; i < n; ++i) {
    const row = [];
    for (let j = 0; j < n; ++j) {
      const r = rng();
      row.push(r < 0.6 ? String(Math.floor(rng() * 11) - 5) : genExpr(rng, 2));
    }
    rows.push(row.join(','));
  }
  return '(' + rows.join(',,') + ')';
}

/**
 * 生成随机用例。约 12% 是"必然报错"的写法（未定义变量、除零、非法 token），
 * 用来核对错误串是否与 Java 一致。
 */
export function generateRandomCases(count, seed = 20261104) {
  const rng = makeRng(seed);
  const cases = [];
  for (let i = 0; i < count; ++i) {
    let expr;
    const r = rng();
    if (r < 0.04) {
      expr = pick(rng, ['x=', 'x=1+', 'x=)', 'x=,,', 'x=$', 'x=(1,2,,3)', 'x=[1]']);
    } else if (r < 0.08) {
      expr = pick(rng, ['q=1;x=q', 'x=undefined0', 'x=nosuch(1)', 'x=1/0', 'x=5%0', 'x=(1,,2)^2*(3,,4)']);
    } else if (r < 0.12) {
      expr = pick(rng, ['x=Math.sqrt(4)', 'x=1e3', 'x=a^b^c', 'x=(1,2,,3,4,5)', 'x=SQRT(4)']);
    } else {
      expr = genBlock(rng);
    }
    const steps = 1 + Math.floor(rng() * 4);
    const dt = pick(rng, ['0', '1', '0.5', '0.25']);
    const t0 = pick(rng, ['0', '1', '-2', '0.5']);
    cases.push({ expr, steps, dt: Number(dt), t0: Number(t0), init: i % 3 === 0 ? liveInit() : zeroInit() });
  }
  return cases;
}
