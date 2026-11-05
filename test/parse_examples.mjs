// 验收之一：官网案例库里每一条指令都必须能被 parser 吃下，并且 parse → print 回到等价文本。
//
// 用法：node test/parse_examples.mjs [--verbose]

import { loadExamples } from './examples.mjs';
import { parseCommand } from '../src/command/parser.js';
import { printCommand } from '../src/command/printer.js';
import { upgradeLegacyCommand } from '../src/command/legacy.js';

const verbose = process.argv.includes('--verbose');

const { commands, together } = loadExamples();

const all = [];
// 案例库是 1.16.5 时代抓下来的原文，根字面量还是 `polarparameter` 那批旧名。
// 这里不篡改原文，只在解析前过一遍升级表（见 src/command/legacy.js）。
for (const c of commands) all.push({ source: `案例/${c.name}`, text: upgradeLegacyCommand(c.command) });
for (const g of together) {
  g.commands.forEach((text, i) => all.push({ source: `连招/${g.label}#${i + 1}`, text: upgradeLegacyCommand(text) }));
}

let pass = 0;
const failures = [];

for (const item of all) {
  try {
    const cmd = parseCommand(item.text);
    const printed = printCommand(cmd);
    const reparsed = parseCommand(printed);
    // 结构化相等：路径一致、参数名与规范化值一致
    const samePath = cmd.path.join(' ') === reparsed.path.join(' ');
    const sameArgs = cmd.args.length === reparsed.args.length
      && cmd.args.every((a, i) => a.name === reparsed.args[i].name
        && JSON.stringify(a.value) === JSON.stringify(reparsed.args[i].value));
    if (!samePath || !sameArgs) {
      throw new Error(`round-trip 不一致\n  原文: ${item.text}\n  打印: ${printed}`);
    }
    pass++;
    if (verbose) console.log(`OK   ${item.source}  →  ${cmd.path.join(' ')} (${cmd.args.length} args)`);
  } catch (e) {
    failures.push({ ...item, error: e });
  }
}

console.log(`\n案例解析：${pass} 通过 / ${failures.length} 失败（共 ${all.length} 条）`);

for (const f of failures) {
  console.log(`\nFAIL ${f.source}`);
  console.log('  指令: ' + f.text);
  console.log('  错误: ' + f.error.message + (f.error.cursor !== undefined ? ` (cursor=${f.error.cursor})` : ''));
  if (f.error.cursor !== undefined) {
    console.log('        ' + f.text.slice(0, f.error.cursor) + '<<HERE>>' + f.text.slice(f.error.cursor));
  }
}

process.exit(failures.length === 0 ? 0 : 1);
