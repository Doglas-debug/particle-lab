// 指令手册的「参数一览」表与命令树的一致性检查（只读文件，不启动游戏）。
//
// 用法：node test/check_manual_params.mjs
//
// 查什么：
//   `docs/引擎粒子指令手册.md` 第十一节那张表，必须列出命令树上**每一个带参数的**
//   `engine <名字>` 子命令。没有参数的子命令（bbox / forces / gallery / help / info /
//   lastp / probe / reset）不要求在表里，它们在正文各自有说明。
//
// 为什么值得单独一道关：
//   这张表的标题原来写着「参数一览（从源码提取）」，实际是手写的，而且已经漂开 ——
//   2026-12-02 查出来时 `range` / `video` / `recipe` 三条带参子命令都不在表里
//   （正文有说明，表里没有）。跟 ENGINE_USAGE 那次（差 `lastp`）是同一类问题：
//   手写的那一列没人盯，漂开之后表现极轻 —— 少三行，谁也不会发现。
//
// 判据来源：spec.generated.json 与源码的一致性由 test/spec_sync.mjs 保证，
//   所以这里拿 spec 当「命令树长什么样」的权威，不另解析一遍 Java。
//
// 自测：把环境变量 MANUAL_PARAMS_ROOT 指向一份「故意删掉一行」的仓库副本再跑，它必须报错。

import fs from 'node:fs';
import path from 'node:path';

const ROOT = process.env.MANUAL_PARAMS_ROOT
  ? path.resolve(process.env.MANUAL_PARAMS_ROOT)
  : path.resolve(import.meta.dirname, '..');
const SPEC = 'src/command/spec.generated.json';
const MANUAL = 'docs/引擎粒子指令手册.md';

const read = (rel) => fs.readFileSync(path.join(ROOT, rel), 'utf8');

/** 命令树上带参数的 engine 子命令名。 */
function treeNamesWithArgs() {
  const spec = JSON.parse(read(SPEC));
  const names = new Set();
  for (const b of spec.branches) {
    const p = b.path;
    if (p.length >= 3 && p[0] === 'particlex' && p[1] === 'engine' && b.args && b.args.length) {
      names.add(p[2]);
    }
  }
  return names;
}

/** 手册第十一节那张表里第一列出现过的命令名。 */
function tableNames() {
  const md = read(MANUAL);
  const start = md.indexOf('## 十一、参数一览');
  if (start < 0) {
    throw new Error('指令手册里找不到「## 十一、参数一览」这一节');
  }
  const next = md.indexOf('\n## ', start + 1);
  const section = next < 0 ? md.slice(start) : md.slice(start, next);
  const names = new Set();
  for (const line of section.split('\n')) {
    if (!line.startsWith('| ')) {
      continue;
    }
    const first = line.split('|')[1].trim().replaceAll('*', '');
    // 表头、分隔行、以及「同上」的空单元格都不算
    if (!first || first === '命令' || first.startsWith('---')) {
      continue;
    }
    names.add(first);
  }
  return names;
}

const tree = treeNamesWithArgs();
const table = tableNames();
const missing = [...tree].filter((n) => !table.has(n)).sort();

console.log(`带参数的 engine 子命令 ${tree.size} 条，参数一览表里 ${table.size} 行`);
if (missing.length) {
  console.log(`表里缺：${missing.join(' ')}`);
  console.log('✗ 指令手册的参数一览表与命令树不一致（在 docs/引擎粒子指令手册.md 第十一节补上）');
  process.exit(1);
}
console.log(`✓ 参数一览表覆盖了全部带参数的 engine 子命令（${tree.size} 条）`);
