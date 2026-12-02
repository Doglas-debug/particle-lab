// 命令树上每一条路径，最短形式必须真的能跑，且凡是「后面全有默认值」的位置都必须能停。
//
// 用法：node test/spec_noarg.mjs
//
// 查什么（三条判据，全部只读 spec，不启动游戏）：
//   ①最短形式可达：对每条路径，按「必填参数喂样例、可选参数全省略」拼一条命令，必须能解析。
//   ②前缀连续可停：一条路径上，从第一个「没有默认值」的参数之后开始，剩下的参数全都有默认值
//     的话，那这个位置就必须挂 .executes() —— 否则「给了前面几个、后面全靠默认」跑不了，
//     与 DefaultedArgumentType 的注释「整条链上所有参数都是可选的」不符。
//   ③参数没给时必须能停：若一条路径的所有参数都带默认值，它必须存在一条无参分支。
//     这一条是②的特例，单独留着是因为它最容易单独出错、报错信息也最直白。
//
// 为什么值得单独一道关：
//   `/particlex engine spawn` 曾经跑不了 —— 源码里那个 `.executes()` 挂错了层，
//   最外层的括号少了一个，于是「不带参数不行、带参数能用」。而它正是
//   `docs/引擎粒子-游戏内使用指南.md` 第 27 行教人照抄的第一条命令。
//   这类 bug 的特征是：**命令存在、但最短形式不可达**，`engine help` 列得出来、
//   `spec_smoke` 也能过（它只拼带参数的样例），只有真的拿最短形式去 parse 才会露。
//
// 判据来源：spec.generated.json 与源码的一致性由 test/spec_sync.mjs 保证。
//
// 自测：把环境变量 SPEC_NOARG_ROOT 指向一份「删掉某条无参分支」的仓库副本再跑，它必须报错。

import fs from 'node:fs';
import path from 'node:path';
import { parseCommand } from '../src/command/parser.js';

const ROOT = process.env.SPEC_NOARG_ROOT
  ? path.resolve(process.env.SPEC_NOARG_ROOT)
  : path.resolve(import.meta.dirname, '..');

const spec = JSON.parse(fs.readFileSync(path.join(ROOT, 'src/command/spec.generated.json'), 'utf8'));

// 允许「字面量层不可停」的例外：这些子命令必须有坐标才能干活，
// 无参调用没有语义（不是「用默认值」，而是「什么都不指定」）。
//   - `panel at`：绑定面板到一个方块坐标上（EditorScreen.openAtFromCommand）
//   - `engine zone at`：以某个坐标为中心设力场分区，坐标是它的本体
// 两个都在 docs 里写的是必带参数，所以不算 bug。
const LITERAL_OPTIONAL_EXCEPTIONS = new Set([
  'particlex panel at',
  'particlex engine zone at',
]);

/** 给一个参数造一个合法的最小值。 */
function sampleFor(type) {
  switch (type.kind) {
    case 'integer':
    case 'double': {
      // def 有可能故意落在区间外（例如 look 的 alpha 用 0 表示「跟随粒子」，
      // 但下界当成 1 写），采样时要夹回区间，否则拼出的是非法值。
      let v = type.def ?? type.min ?? 1;
      if (typeof type.min === 'number') v = Math.max(v, type.min);
      if (typeof type.max === 'number') v = Math.min(v, type.max);
      return String(v);
    }
    case 'enum':
      if (type.choices && type.choices.length) return type.choices[0];
      return 'x';
    case 'groupchange':
      if (type.choices && type.choices.length) return type.choices[0];
      return 'parameter';
    case 'string':
      return '"s"';
    case 'greedy':
      return 'x=t';
    case 'vec3':
      return '~ ~ ~';
    case 'color4':
      return '1 1 1 1';
    case 'speed3':
    case 'range3':
      return '0 0 0';
    case 'particle':
      return 'minecraft:end_rod';
    case 'bool':
      return 'true';
    default:
      return 'x';
  }
}

/** 这个参数有没有默认值（能省）。 */
function hasDefault(a) {
  return a.type != null && a.type.def != null;
}

// 同一路径可能有多条分支（字面量上的 executes 与它下面的参数是两个节点）。
// 取「必填参数最少」的那条来拼最短形式 —— 那才是用户能敲的最短命令。
//
// 一条分支的必填参数 = 第一个挂了 executes 的参数之前的那些（含该参数自己：
// 能停在它之前的，是「字面量上也有 executes」的另一条无参分支，不是这条）。
const shortest = new Map();
for (const b of spec.branches) {
  const key = b.path.join(' ');
  let required = b.args.length;
  for (let i = 0; i < b.args.length; i++) {
    if (b.args[i].executes) {
      required = i + 1;
      break;
    }
  }
  const cur = shortest.get(key);
  if (!cur || required < cur.required) {
    shortest.set(key, { path: b.path, args: b.args, required });
  }
}

const byPath = new Map();
for (const b of spec.branches) {
  const key = b.path.join(' ');
  if (!byPath.has(key)) byPath.set(key, []);
  byPath.get(key).push(b);
}

// 判据②：前缀连续可停。对每个位置 stopAt（0 = 字面量层，k = 停在第 k 个参数之后），
// 只要第 stopAt 个参数及其之后的**全部**带默认值（也就是用户真的可以在这里省略），
// 那这个位置就必须挂 .executes()。只检查「最后一个没默认值之后」是不够的：
// wind 三个参数全有默认值，当年的 bug 正是「无参能跑、给一个能跑、给两个不能跑」——
// 那一段停在 y 之后，靠「全有默认值 ⇒ 有无参分支」这条永远查不出来。
const gaps = [];
for (const b of spec.branches) {
  const key = b.path.join(' ');
  const args = b.args;
  if (args.length === 0) continue;

  const canStopAt = (stopAt) => {
    if (stopAt === 0) return byPath.get(key).some((x) => x.args.length === 0);
    return byPath.get(key).some((c) => {
      if (c.args.length < stopAt) return false;
      for (let i = 0; i < stopAt - 1; i++) {
        if (c.args[i].name !== args[i].name) return false;
      }
      return c.args[stopAt - 1].executes === true;
    });
  };

  const reported = new Set();
  for (let stopAt = 0; stopAt <= args.length; stopAt++) {
    const tailAllDefaulted = args.slice(stopAt).every(hasDefault);
    if (!tailAllDefaulted) continue;
    if (canStopAt(stopAt)) continue;
    if (stopAt === 0 && LITERAL_OPTIONAL_EXCEPTIONS.has(key)) continue;
    if (reported.has(stopAt)) continue;
    reported.add(stopAt);
    gaps.push({
      key,
      missing:
        stopAt === 0
          ? '字面量层（无参）'
          : `${stopAt} 个参数（停在 ${args[stopAt - 1].name} 之后）`,
    });
  }
}

// 判据①：最短形式必须能解析。
const failures = [];
for (const [key, c] of shortest) {
  const parts = [...c.path];
  for (let i = 0; i < c.required; i++) {
    parts.push(sampleFor(c.args[i].type));
  }
  const cmd = '/' + parts.join(' ');
  try {
    parseCommand(cmd);
  } catch (e) {
    failures.push({ cmd, err: String(e.message || e).slice(0, 100) });
  }
}

console.log(`路径 ${shortest.size} 条，最短形式解析失败 ${failures.length} 条`);
for (const f of failures) {
  console.log(`  ${f.cmd}\n      ${f.err}`);
}
console.log(`参数能给前面几个、后面省略、但树里停不住的路径：${gaps.length} 条`);
for (const g of gaps) {
  console.log(`  ${g.key}  缺 ${g.missing}`);
}
if (failures.length || gaps.length) {
  console.log('✗ 有路径连最短形式都跑不起来，或能在默认值处省略却挂错了层（多半是 .executes() 挂错了层）');
  process.exit(1);
}
console.log(`✓ 全部 ${shortest.size} 条路径的最短形式都能解析、前缀都能停`);
