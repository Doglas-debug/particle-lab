// 新指令表的冒烟检查：每条分支用「必填参数 + 全默认值」拼一条命令，必须能解析且能打印回来。
import { COMMANDS } from '../src/command/spec.js';
import { parseCommand } from '../src/command/parser.js';
import { printCommand } from '../src/command/printer.js';

const SAMPLES = {
  particle: 'minecraft:end_rod',
  vec3: '~ ~1 ~',
  color4: '1 1 1 1',
  speed3: '0 0 0',
  range3: '1 1 1',
  integer: '1',
  double: '0.1',
  rotate: '0',
  flip: 'not',
  groupchange: 'parameter',
  string: '"x=t"',
  word: 'foo',
  file: 'a.png',
};

let ok = 0;
const fails = [];
for (const cmd of COMMANDS) {
  const args = [];
  let bad = false;
  for (const a of cmd.args) {
    const sample = SAMPLES[a.type.kind];
    if (!sample) { bad = true; break; }
    args.push(sample);
  }
  if (bad) continue;
  const text = [cmd.path.join(' '), ...args].join(' ');
  try {
    const parsed = parseCommand(text);
    const back = printCommand(parsed);
    if (parsed.args.length !== cmd.args.length) throw new Error(`参数数 ${parsed.args.length} != ${cmd.args.length}`);
    ok++;
    if (process.argv.includes('--verbose')) console.log(`  ${text}\n   → ${back}`);
  } catch (e) {
    fails.push(`${cmd.path.join(' ')}: ${e.message}\n       ${text}`);
  }
}

console.log(`分支冒烟：${ok} 通过 / ${fails.length} 失败（共 ${COMMANDS.length} 条分支）`);
for (const f of fails) console.log('  FAIL ' + f);
process.exitCode = fails.length ? 1 : 0;
