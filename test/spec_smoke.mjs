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
  // greedyString（engine expr 那种）吃剩下一整段，不带引号
  greedy: 'x=t',
};

/**
 * 按参数类型挑一个合法样例。
 *
 * <p>`SAMPLES` 只能给「跟量程无关」的固定值；`integer` / `double` 有 min/max/def，
 * 用默认值最稳（`engine look` 的 size 下限就是 10，写死 '1' 会报
 * `Integer must not be less than 10`）。`enum` 取第一个选项，避免样例值不在枚举里。
 */
function sampleFor(arg) {
  const t = arg.type;
  if (t.kind === 'enum') return t.choices[0];
  if (t.kind === 'integer' || t.kind === 'double') {
    let v = t.def !== undefined && t.def !== null ? t.def : (t.min !== undefined ? t.min : 1);
    if (t.min !== undefined && t.min !== null) v = Math.max(v, t.min);
    if (t.max !== undefined && t.max !== null) v = Math.min(v, t.max);
    return String(v);
  }
  if (t.kind === 'bool') return 'true';
  return SAMPLES[t.kind];
}

let ok = 0;
const fails = [];
for (const cmd of COMMANDS) {
  const args = [];
  let bad = false;
  for (const a of cmd.args) {
    const sample = sampleFor(a);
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
