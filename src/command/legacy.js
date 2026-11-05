// 老版字面量 → 26.3 模组的字面量。
//
// `_research/examples_data.js` 是 colorBlock 官网抓下来的原文，写的是 1.16.5 时代的
// 命令名（`polarparameter`、`clearparticle`、`imagematrix`…）。26.3 模组里这些名字
// 改成了带连字符的形式（`polar-parameter`、`clear-particle`、`image-matrix`）。
//
// 处理原则是「保留原文，读的时候升级」：案例库是历史存档，改字面量等于篡改来源；
// 但只要它要进 parser，就得先过这张表。参数名与参数顺序两版完全一致，所以只需要
// 重写根字面量后面那一个 token。
//
// 这张表是**唯一**允许出现老名字的地方。业务代码（simulator / app.js / 测试）一律只认
// `src/command/spec.generated.json` 里的新名字。

// 根字面量也变了：colorBlock 1.16.5 是 `particleex`，26.3 模组是 `particlex`。
export const LEGACY_ROOT = 'particleex';

export const LEGACY_LITERALS = new Map([
  ['functionlist', 'functions'],
  ['clearparticle', 'clear-particle'],
  ['clearcache', 'clear-cache'],
  ['polarparameter', 'polar-parameter'],
  ['tickparameter', 'tick-parameter'],
  ['tickpolarparameter', 'tick-polar-parameter'],
  ['rgbaparameter', 'rgba-parameter'],
  ['rgbapolarparameter', 'rgba-polar-parameter'],
  ['rgbatickparameter', 'rgba-tick-parameter'],
  ['rgbatickpolarparameter', 'rgba-tick-polar-parameter'],
  ['imagematrix', 'image-matrix'],
]);

/**
 * 把一条老指令的根字面量换成新名字；认不出来就原样返回。
 * 只动 `particleex` 后面紧邻的那个 token，参数里的字符串（表达式、group 名）不受影响。
 *
 * @param {string} text 可能带前导 `/`
 * @returns {string}
 */
import { ROOT } from './spec.js';

export function upgradeLegacyCommand(text) {
  const lead = text.startsWith('/') ? '/' : '';
  const body = lead ? text.slice(1) : text;
  // 根字面量 + 第二个 token + 其余部分；用非贪婪切三份，保持尾部原文不动。
  const m = /^(\S+)(\s+)(\S+)([\s\S]*)$/.exec(body);
  if (!m) return text;
  const [, root, gap, second, rest] = m;
  const newRoot = root === LEGACY_ROOT ? ROOT : root;
  const upgraded = LEGACY_LITERALS.get(second) || second;
  if (newRoot === root && upgraded === second) return text;
  return lead + newRoot + gap + upgraded + rest;
}

/** 这条指令是不是老写法（调试 / 报告用）。 */
export function isLegacyCommand(text) {
  const body = text.startsWith('/') ? text.slice(1) : text;
  const m = /^\S+\s+(\S+)/.exec(body);
  return m ? LEGACY_LITERALS.has(m[1]) : false;
}
