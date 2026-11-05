// 一次跑完全部检查。`npm test` 指向这里。
//
// 五道关，从便宜到贵：
//   0. 分支冒烟——38 条命令分支各拼一条样例命令，必须都能 parse → print 回来
//   1. 案例解析——30 条官方指令 parse → print → re-parse 是否结构等价
//   2. 仿真跑通——每条指令能不能真的推进出粒子，且不抛错
//   3. 表达式差分——JS 引擎 vs Java 参考实现逐位对拍
//   4. 十万条随机表达式——差分对拍的放大版，验收标准之一
//
// 第 3、4 关要 spawn JVM，慢；日常改代码只跑 0、1、2（`node test/run_all.mjs --quick`）。

import { spawnSync } from 'node:child_process';
import path from 'node:path';

const ROOT = path.resolve(import.meta.dirname, '..');
const quick = process.argv.includes('--quick');

const steps = [
  { name: '分支冒烟', file: 'test/spec_smoke.mjs', args: [] },
  { name: '案例解析', file: 'test/parse_examples.mjs', args: [] },
  { name: '仿真跑通', file: 'test/sim_examples.mjs', args: [] },
];
if (!quick) {
  steps.push({ name: '表达式差分（含手工用例）', file: 'test/diff_engine.mjs', args: ['--random', '300'] });
  steps.push({ name: '十万条随机表达式', file: 'test/diff_engine.mjs', args: ['--random', '100000'] });
}

let failed = 0;
for (const step of steps) {
  process.stdout.write(`\n=== ${step.name} ===\n`);
  const t0 = Date.now();
  const res = spawnSync(process.execPath, [step.file, ...step.args], {
    cwd: ROOT,
    stdio: 'inherit',
    env: process.env,
  });
  const secs = ((Date.now() - t0) / 1000).toFixed(1);
  if (res.status !== 0) {
    failed++;
    console.log(`✗ ${step.name} 失败（${secs}s，退出码 ${res.status}）`);
  } else {
    console.log(`✓ ${step.name} 通过（${secs}s）`);
  }
}

console.log('');
if (failed) {
  console.log(`合计 ${steps.length} 项，失败 ${failed} 项`);
  process.exit(1);
}
console.log(`合计 ${steps.length} 项全部通过`);
