// 指令 printer：把结构化命令对象还原成 `/particleex ...` 文本。
//
// 两个模式：
//   printCommand(cmd)          —— 从规范化值重新生成（默认）。用于「UI 改了参数 → 出指令」，
//                                 以及 parse→print 的自洽性检查。
//   printCommandRaw(cmd)       —— 尽量沿用解析时记下的 raw 原文。用于「原样回显」，
//                                 避免把用户写的 `0.` 改写成 `0` 这种无意义的 diff。
//
// 引号策略与 Brigadier 一致：StringArgumentType 用 `escapeIfRequired`（只在含
// 非 unquoted 字符时加双引号），而官网案例库大量使用单引号包裹表达式——两者都能解析，
// 但重新生成时统一用双引号，这是有意的规范化（单双引号在 Minecraft 里等价）。

import { escapeIfRequired } from './reader.js';

// Java 的 `%s`（Double.toString）与 JS 的 String() 在最常见区间一致，
// 但整数型 double 必须补 `.0`——否则 `1.0` 会被打成 `1`，虽然能重新解析，
// 却会与模组的默认值展示、与官网案例原文产生无谓 diff。
export function formatDouble(v) {
  if (!Number.isFinite(v)) {
    if (Number.isNaN(v)) return 'NaN';
    return v > 0 ? 'Infinity' : '-Infinity';
  }
  if (Number.isInteger(v) && Math.abs(v) < 1e7) return v.toFixed(1);
  return String(v);
}

function formatVec3(parts) {
  return parts.map((p) => {
    if (!p.rel) return formatDouble(p.value);
    // `~` 单独出现表示相对 0，Brigadier 的 vec3 允许省略数值
    return p.value === 0 ? p.rel : p.rel + formatDouble(p.value);
  }).join(' ');
}

function formatArgValue(arg) {
  const t = arg.type;
  switch (t.kind) {
    case 'particle':
      return escapeIfRequired(String(arg.value));
    case 'vec3':
      return formatVec3(arg.value);
    case 'color4':
    case 'speed3':
    case 'range3':
      return arg.value.map(formatDouble).join(' ');
    case 'integer':
      return String(arg.value);
    case 'double':
      return formatDouble(arg.value);
    case 'rotate':
      return String(arg.degrees !== undefined ? arg.degrees : arg.value * 90);
    case 'flip':
    case 'groupchange':
    case 'enum':
      return String(arg.value);
    case 'string':
    case 'file':
      return escapeIfRequired(String(arg.value));
    // greedyString 原样输出：给表达式加引号就变成另一个东西了
    case 'greedy':
      return String(arg.value);
    // word() 不含空格与引号，直接原样输出即可（escapeIfRequired 也不会给它加引号，
    // 但 file 与 string 共用一条分支后必须显式分开，避免以后误改）
    case 'word':
      return String(arg.value);
    default:
      throw new Error('未实现的参数类型: ' + t.kind);
  }
}

/** 从规范化值生成指令文本（不带前导 `/`，与 parseCommand 的输入形态一致）。 */
export function printCommand(cmd) {
  const head = cmd.path.join(' ');
  const args = cmd.args.map(formatArgValue);
  return args.length ? head + ' ' + args.join(' ') : head;
}

/** 尽量沿用原文 token 生成指令文本；只有在没有 raw 时才回落到规范化输出。 */
export function printCommandRaw(cmd) {
  const head = cmd.path.join(' ');
  const args = cmd.args.map((a) => (a.raw !== undefined ? a.raw : formatArgValue(a)));
  return args.length ? head + ' ' + args.join(' ') : head;
}

/**
 * 只重打印某一截（UI 里改了个别参数时用）：保留原文其余 token 不动。
 * @param {object} cmd parseCommand 的返回值
 * @param {Record<string, any>} overrides 参数名 → 新值（类型沿用原参数描述符）
 */
export function printWithOverrides(cmd, overrides) {
  const head = cmd.path.join(' ');
  const args = cmd.args.map((a) => {
    if (!(a.name in overrides)) return a.raw !== undefined ? a.raw : formatArgValue(a);
    return formatArgValue({ ...a, value: overrides[a.name] });
  });
  return args.length ? head + ' ' + args.join(' ') : head;
}
