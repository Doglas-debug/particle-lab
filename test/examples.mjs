// 官网案例库的抽取：`_research/examples_data.js` 是站点的原始数据文件（`var authors = [...]`,
// `var commands = [...]`，末尾还挂着 `export { commands, authors }`），不是能直接 import 的模块。
// 这里用 `node:vm` 在空沙箱里跑一遍把它取出来，避免手抄——手抄会随站点更新而悄悄过期。

import fs from 'node:fs';
import path from 'node:path';
import vm from 'node:vm';

const ROOT = path.resolve(import.meta.dirname, '..');
export const EXAMPLES_FILE = path.join(ROOT, '_research', 'examples_data.js');

export function loadExamples() {
  const src = fs.readFileSync(EXAMPLES_FILE, 'utf8');
  // 尾部有 `export { commands, authors }`，vm 的 Script 不认 ESM 语法，先剥掉
  const code = src.replace(/^\s*export\s*\{[^}]*\}\s*;?\s*$/gm, '');
  const sandbox = {};
  vm.createContext(sandbox);
  vm.runInContext(code, sandbox, { filename: EXAMPLES_FILE });

  const authors = (sandbox.authors || []).map(([name, url]) => ({ name, url }));
  const commands = (sandbox.commands || []).map(([author, name, command, url]) => ({
    author, name, command, url,
  }));

  // 连招：`togetherComplete_commands` 是若干「一段多行」的组，
  // 每组的第 0 项是组名（如 `开场命令*4`），第 1 项是提示语，第 2..n 项才是指令。
  // 每组第 0 项是组名，后面全是可执行指令（第一段常常就是 `particleex clearparticle`）。
  const together = (sandbox.togetherComplete_commands || [])
    .filter((group) => group.length > 1) // 首项是只有标题的 `地狱之眼` 分组行
    .map((group) => ({
      label: group[0],
      commands: group.slice(1),
    }));

  return { authors, commands, together };
}

// 只在作为入口脚本直接运行时打印（被 import 时保持安静）
if (import.meta.main) {
  const { authors, commands, together } = loadExamples();
  console.log('authors:', authors.map((a) => a.name).join(', '));
  console.log('commands:', commands.length);
  for (const c of commands) console.log(' -', c.author, '|', c.name, '|', c.command.slice(0, 70));
  console.log('together groups:', together.length);
  for (const g of together) console.log(' -', g.label, '| cmds:', g.commands.length);
}
