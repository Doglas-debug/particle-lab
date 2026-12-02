// engine 用法表与命令树的一致性检查（只读源码与生成表，不启动游戏）。
//
// 用法：node test/check_engine_help.mjs
//
// 查什么：
//   `engine help` 打印的那份 `ENGINE_USAGE`（ParticleLabCommand.java 里手写的 String[][]）
//   必须恰好覆盖命令树上的每一个 `engine <名字>` 子命令，一条不多、一条不少、没有重名。
//
// 为什么值得单独一道关：
//   名字那一侧是自动的 —— ENGINE_SUBCOMMANDS 从 Brigadier 树上读，spec.generated.json 也是
//   提取器跑 build() 导出来的。只有「用法那一列」还是人手写的，而它没有任何东西盯着。
//   漂开之后的表现很轻：`engine help` 少一行、多一行，或者某条只在游戏里 warn 一句
//   「这几条还没写用法」—— 没人会看到。2026-12-02 查出来时就正差着一条（`lastp`）。
//
// 判据来源：spec.generated.json 与源码的一致性由 test/spec_sync.mjs 保证，
//   所以这里拿 spec 当「命令树长什么样」的权威，不另解析一遍 Java。
//
// 自测：把环境变量 ENGINE_HELP_ROOT 指向一份「故意删掉一行」的源码副本再跑，它必须报错。

import fs from 'node:fs';
import path from 'node:path';

const ROOT = process.env.ENGINE_HELP_ROOT
  ? path.resolve(process.env.ENGINE_HELP_ROOT)
  : path.resolve(import.meta.dirname, '..');
const SPEC = 'src/command/spec.generated.json';
const CMD = 'mod/src/client/java/com/isgk/pc/client/command/ParticleLabCommand.java';

const read = (rel) => fs.readFileSync(path.join(ROOT, rel), 'utf8');

/** 命令树上的 engine 子命令名（spec 里 path 形如 ["particlex","engine","ring",…]）。 */
function treeNames() {
  const spec = JSON.parse(read(SPEC));
  const names = new Set();
  for (const b of spec.branches) {
    const p = b.path;
    if (p.length >= 3 && p[0] === 'particlex' && p[1] === 'engine') {
      names.add(p[2]);
    }
  }
  return names;
}

/** ENGINE_USAGE 里手写的名字列。 */
function usageNames() {
  const src = read(CMD);
  const start = src.indexOf('ENGINE_USAGE = {');
  if (start < 0) {
    throw new Error('ParticleLabCommand.java 里找不到 ENGINE_USAGE');
  }
  // 表以 `};` 收尾；表内没有嵌套花括号，所以第一个 `};` 就是结尾。
  const end = src.indexOf('};', start);
  if (end < 0) {
    throw new Error('ENGINE_USAGE 找不到结尾的 };');
  }
  const body = src.slice(start, end);
  const names = [];
  const re = /\{\s*"([A-Za-z0-9_]+)"\s*,/g;
  let m;
  while ((m = re.exec(body)) !== null) {
    names.push(m[1]);
  }
  return names;
}

const tree = treeNames();
const rows = usageNames();
const seen = new Set();
const dupes = [];
for (const n of rows) {
  if (seen.has(n)) {
    dupes.push(n);
  }
  seen.add(n);
}

const missing = [...tree].filter((n) => !seen.has(n)).sort();
const extra = [...seen].filter((n) => !tree.has(n)).sort();

console.log(`engine 子命令 ${tree.size} 条，ENGINE_USAGE ${rows.length} 行`);
if (missing.length) {
  console.log(`缺用法：${missing.join(' ')}`);
}
if (extra.length) {
  console.log(`表里有、树上没有：${extra.join(' ')}`);
}
if (dupes.length) {
  console.log(`重复行：${dupes.join(' ')}`);
}

if (missing.length || extra.length || dupes.length) {
  console.log('✗ engine 用法表与命令树不一致（在 ParticleLabCommand.java 的 ENGINE_USAGE 里改）');
  process.exit(1);
}
console.log(`✓ engine 用法表与命令树一致（${tree.size} 条）`);
