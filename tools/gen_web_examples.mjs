// 从官网案例库生成浏览器可直接加载的 JSON。
//
// 为什么不直接在页面里读 `_research/examples_data.js`：那是个赋值语句脚本，
// 而页面需要的是结构化数据；也不手抄一份到 web/ 下——手抄会随站点更新而过期，
// 而这里每次生成都从同一个源文件来。
//
// 用法：node tools/gen_web_examples.mjs

import fs from 'node:fs';
import path from 'node:path';
import { loadExamples } from '../test/examples.mjs';

const ROOT = path.resolve(import.meta.dirname, '..');
const OUT = path.join(ROOT, 'web', 'examples.json');

const { authors, commands, together } = loadExamples();

const payload = {
  generatedFrom: '_research/examples_data.js',
  authors,
  examples: commands.map((c) => ({
    source: c.name,
    author: c.author,
    url: c.url,
    command: c.command,
  })),
  // 连招是「一组多条指令」，预览一次只能跑一条，所以逐条展开并标注组名
  sequences: together.map((g) => ({
    label: g.label,
    commands: g.commands,
  })),
};

fs.writeFileSync(OUT, JSON.stringify(payload, null, 2), 'utf8');
console.log(`wrote ${OUT}`);
console.log(`  ${payload.examples.length} 条案例，${payload.sequences.length} 组连招`);
