// 表达式的运行时容器与编译入口。
//
// 对应原版的三样东西：
//   ParticleStruct  —— 每颗粒子一份的可变状态，跨 tick 保留
//   ClassExpression —— parse + compile，带缓存
//   invoke()        —— 一次求值调用
//
// 这里刻意不做"解释执行"：编译一次得到闭包树，之后每次 invoke 只是跑闭包。
// 这与原版"运行时用 ASM 生成一个类"等价，而且能让类型在编译期就定死。

import { parse } from './parser.js';
import { compileBlock, EXTRA_FIELDS, MATRIX_FIELDS } from './codegen.js';
import { buildFastBlock } from './fastgen.js';
import { RuntimeException } from './errors.js';

/**
 * 26.3 新增属性字段的初值（照抄 mod/src/main/java/com/isgk/pc/expr/ParticleStruct.java）。
 * 它们不参与 PROTOCOL_FIELDS 对拍，只在 custom-* 模式下被表达式读写。
 */
const EXTRA_DEFAULTS = { size: 1.0, light: 1.0, gravity: 0.0, friction: 1.0 };

/**
 * m00..m22 的初值：对角三个是 1（单位阵），其余 0。
 *
 * 与模组侧 ParticleStruct 的字段初值一一对应。初值必须是单位阵而不是 0，
 * 否则"只写两三个分量"（手册承诺的用法）会得到行列式为 0 的矩阵 —— 渲染端
 * 会把这颗判成"不转"，看起来就像表达式没生效。
 */
const MATRIX_DEFAULTS = {};
for (const f of MATRIX_FIELDS) MATRIX_DEFAULTS[f] = (f === 'm00' || f === 'm11' || f === 'm22') ? 1.0 : 0.0;

/** 与 RefMain 协议一致的可变字段顺序（不含常量 PI/E）。 */
export const PROTOCOL_FIELDS = [
  'x', 'y', 'z', 's1', 's2', 'dis', 't',
  'cr', 'cg', 'cb', 'alpha',
  'vx', 'vy', 'vz',
  'cx', 'cy', 'cz',
  'dx', 'dy', 'dz',
  'ds1', 'ds2', 'ddis',
  'age', 'destory',
];

/** 对应 com.isgk.exparticle.util.ParticleStruct。 */
export class ParticleStruct {
  constructor() {
    // 常量字段（原版是 final double，CodeGen 通过 GETFIELD 读它们，所以必须是字段而非内联常量）
    this.PI = Math.PI;
    this.E = Math.E;
    for (const f of PROTOCOL_FIELDS) this[f] = 0;
    // 原版构造器里把颜色初值设成 1.0，其余为 0。
    this.cr = 1.0;
    this.cg = 1.0;
    this.cb = 1.0;
    this.alpha = 1.0;
    // 26.3 的属性字段：初值与模组侧 ParticleStruct 一致
    for (const f of EXTRA_FIELDS) this[f] = EXTRA_DEFAULTS[f];
    for (const f of MATRIX_FIELDS) this[f] = MATRIX_DEFAULTS[f];
    /** 本次 invoke 的局部变量槽，每次调用重置。 */
    this.__locals = [];
  }
  /** 按协议字段名读一列值（调试 / 对拍用）。 */
  snapshot() {
    const out = new Array(PROTOCOL_FIELDS.length);
    for (let i = 0; i < PROTOCOL_FIELDS.length; ++i) out[i] = this[PROTOCOL_FIELDS[i]];
    return out;
  }
}

/**
 * 对应 ClassExpression：解析 + 编译，并把 Compile 期间的异常原样抛出。
 * 解析失败与编译失败的错误信息必须与 Java 侧一致，因为对拍会比较错误串。
 */
export function compileExpression(expression) {
  const exps = parse(expression);
  const block = compileBlock(exps);
  // 再编译一遍成原生 JS（见 fastgen.js）。不支持的结构返回 null，就继续走闭包树。
  const fast = buildFastBlock(exps);
  if (fast) block.fast = fast;
  return block;
}

/**
 * 带缓存的入口（原版 ClassExpression 有静态 Map 缓存）。
 * 缓存 key 是表达式原文；同一个表达式只编译一次。
 */
const CACHE = new Map();
export function parseAndCompile(expression) {
  let block = CACHE.get(expression);
  if (block !== undefined) return block;
  block = compileExpression(expression);
  CACHE.set(expression, block);
  return block;
}

/** 清空编译缓存（改表达式、热重载时用）。 */
export function clearCompileCache() {
  CACHE.clear();
}

/**
 * 跑一个用例，返回与 RefMain 相同形状的结果：
 *   { ok: true, ret, fields: number[] }
 *   { ok: false, error: 'ClassName: message' }
 */
export function runCase(expression, steps, dt, t0, init) {
  let block;
  try {
    block = parseAndCompile(expression);
  } catch (e) {
    return { ok: false, error: errorText(e) };
  }
  const s = new ParticleStruct();
  for (let i = 0; i < PROTOCOL_FIELDS.length; ++i) s[PROTOCOL_FIELDS[i]] = init[i];
  let ret = 0;
  try {
    for (let i = 0; i < steps; ++i) {
      s.t = t0 + i * dt;
      ret = block.invoke(s);
    }
  } catch (e) {
    // 原版 ClassExpression.invoke() 是：
    //   try { return (Integer) method.invoke(null, struct); }
    //   catch (IllegalAccessException | IllegalArgumentException | InvocationTargetException e) {
    //       e.printStackTrace(); throw new RuntimeException(e); }
    // 所以**运行期**在编译产物里抛出的任何异常（除零、数组越界……）都会被包成
    // InvocationTargetException 再包成 RuntimeException，最终消息就是它的 toString。
    // 这与解析期抛的异常消息完全不同，对拍时必须区分这个阶段。
    return { ok: false, error: 'RuntimeException: java.lang.reflect.InvocationTargetException' };
  }
  return { ok: true, ret, fields: s.snapshot() };
}

/**
 * 错误串格式化：Java 侧是 `t.getClass().getSimpleName() + ": " + getMessage()`。
 * 例如 `RuntimeException: undefine var: a`、`ArithmeticException: / by zero`。
 */
export function errorText(e) {
  if (!(e instanceof Error)) return 'Throwable: ' + String(e);
  const name = e.name || 'Error';
  const msg = e.message;
  return msg === undefined || msg === null || msg === '' ? name : name + ': ' + msg;
}

export { RuntimeException };
