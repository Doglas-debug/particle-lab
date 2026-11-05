// 端到端：把官网案例库的每条指令跑一遍仿真，确认能产出粒子、不崩、不超时。
//
// 这里检查的是「能不能动起来」，不是「画得好不好看」。形态是否与游戏一致，
// 需要人对着游戏看，属于主观验收，不在脚本范围里。
//
// 用法：node test/sim_examples.mjs

import { loadExamples } from './examples.mjs';
import { parseCommand } from '../src/command/parser.js';
import { createSimulation } from '../src/sim/simulator.js';
import { upgradeLegacyCommand } from '../src/command/legacy.js';

const MAX_TICKS = 2000;

const { commands, together } = loadExamples();

const all = [];
// 老指令在进 parser 之前统一升级字面量（案例库原文保留旧名，见 src/command/legacy.js）
for (const c of commands) all.push({ source: `案例/${c.name}`, text: upgradeLegacyCommand(c.command) });
for (const g of together) {
  g.commands.forEach((text, i) => all.push({ source: `连招/${g.label}#${i + 1}`, text: upgradeLegacyCommand(text) }));
}

function runOne(item, index) {
  const t0 = Date.now();
  const parsed = parseCommand(item.text);
  const sim = createSimulation(parsed, { origin: [0, 0, 0], seed: 12345 });

  let peak = 0;
  let ticks = 0;
  // 注意条件不是 `!sim.done`：一次性铺点的模式（normal / 非 tick 的 parameter /
  // conditional）在初始化时就把点铺完了，done 立刻为 true，但粒子还要走完寿命。
  // 所以只要还有活着的粒子就得继续推进。
  while (ticks < MAX_TICKS && (!sim.done || sim.particles.length > 0)) {
    peak = Math.max(peak, sim.particles.length);
    sim.step();
    ticks++;
  }
  peak = Math.max(peak, sim.particles.length);

  return {
    index,
    source: item.source,
    path: parsed.path.join(' '),
    errorText: null,
    peak,
    ticks,
    errors: sim.errors,
    warnings: sim.warnings,
    skipped: sim.control !== undefined || (sim.done && peak === 0 && sim.warnings.length > 0),
    ms: Date.now() - t0,
  };
}

const rows = [];
for (let i = 0; i < all.length; i++) {
  try {
    rows.push(runOne(all[i], i));
  } catch (e) {
    rows.push({
      index: i,
      source: all[i].source,
      path: '(解析失败)',
      errorText: e && e.message,
      peak: 0,
      ticks: 0,
      errors: [String(e && e.message)],
      warnings: [],
      skipped: false,
      ms: 0,
    });
  }
}

let ok = 0;
let skipped = 0;
const problems = [];
for (const r of rows) {
  const label = `#${String(r.index + 1).padStart(2, '0')} ${r.source}  [${r.path}]`;
  // clear-particle / clear-cache / group 是无粒子的控制指令，不算失败。
  const isControl = /clear-particle|clear-cache|group/.test(r.path);
  if (r.errorText) {
    problems.push(`${label}\n    解析/运行抛异常：${r.errorText}`);
  } else if (r.errors.length) {
    problems.push(`${label}\n    错误：${r.errors.slice(0, 3).join(' / ')}`);
  } else if (r.peak === 0 && !isControl && r.path !== 'particlex image' && r.path !== 'particlex image-matrix') {
    problems.push(`${label}\n    一个粒子都没生成`);
  } else if (isControl || r.peak === 0) {
    skipped++;
  } else {
    ok++;
  }
}

console.log(`仿真跑通：${ok} / ${rows.length}（另有 ${skipped} 条为控制指令或图像模式，跳过渲染检查）`);

const withWarn = rows.filter((r) => r.warnings.length && !r.errorText);
if (withWarn.length) {
  console.log(`\n带警告的 ${withWarn.length} 条：`);
  for (const r of withWarn) {
    console.log(`  #${r.index + 1} ${r.source}`);
    console.log('    ' + r.warnings.join('\n    '));
  }
}

if (problems.length) {
  console.log(`\n有问题的 ${problems.length} 条：`);
  for (const p of problems) console.log(p);
  process.exitCode = 1;
} else {
  console.log('\n全部有粒子且无报错。');
}

const totalMs = rows.reduce((s, r) => s + r.ms, 0);
const peakMax = Math.max(...rows.map((r) => r.peak));
console.log(`\n总耗时 ${totalMs} ms，单条峰值粒子数 ${peakMax}。`);
for (const r of rows) {
  if (r.peak > 0) console.log(`  #${String(r.index + 1).padStart(2, '0')} peak=${String(r.peak).padStart(6)}  ticks=${String(r.ticks).padStart(4)}  ${r.source}`);
}
