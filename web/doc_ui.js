// 指令解剖面板：把命令框里那串东西一段一段翻译成人话。
//
// 触发时机有两个：切到「说明」这个折叠区时、以及命令框内容变化后（防抖）。
// 不做实时高亮——高亮要把字符位置映射回参数，而 parseCommand 的 raw 只覆盖
// 参数本身、不含字面量，做出来的高亮会在子命令名字上错位。

import { describeCommand, CAP_NOTE } from './arg_docs.js';
import { parseCommand } from '../src/command/parser.js';
import { upgradeLegacyCommand } from '../src/command/legacy.js';

const el = (tag, cls, text) => {
  const n = document.createElement(tag);
  if (cls) n.className = cls;
  if (text !== undefined) n.textContent = text;
  return n;
};

export class DocUI {
  /**
   * @param {{root: HTMLElement, getCommand: () => string}} opts
   */
  constructor({ root, getCommand }) {
    this.root = root;
    this.getCommand = getCommand;
    this.timer = 0;
    this._render(this.getCommand());
  }

  /** 命令框变化时调用（防抖 300ms）。 */
  refresh() {
    clearTimeout(this.timer);
    this.timer = setTimeout(() => this._render(this.getCommand()), 300);
  }

  _render(rawText) {
    this.root.innerHTML = '';
    const text = (rawText || '').trim();
    if (!text) {
      this.root.appendChild(el('div', 'doc-empty', '命令框是空的。点左边的形状，或者直接在下面的框里写一条指令。'));
      return;
    }

    let parsed;
    try {
      parsed = parseCommand(upgradeLegacyCommand(text));
    } catch (e) {
      // 半截指令是常态（用户正在敲），这里不报错，只说"还读不懂"。
      this.root.appendChild(el('div', 'doc-empty', `这条指令还没写完：${e.message}`));
      this.root.appendChild(this._capBlock());
      return;
    }

    const list = el('div', 'doc-list');
    for (const item of describeCommand(parsed)) {
      const row = el('div', 'doc-row');
      row.appendChild(el('span', 'doc-label', item.label));
      row.appendChild(el('span', 'doc-text', item.text));
      list.appendChild(row);
    }
    this.root.appendChild(list);

    // 每个参数的实际取值，单独一块——说明讲的是"这是什么"，
    // 取值讲的是"这一条指令里它是多少"，混在一起会让人找不到重点。
    const vals = el('div', 'doc-values');
    for (const arg of parsed.args) {
      const v = arg.raw !== undefined ? arg.raw : String(arg.value);
      vals.appendChild(el('span', 'doc-kv', `${arg.name}=${v}`));
    }
    if (vals.childNodes.length) this.root.appendChild(vals);

    this.root.appendChild(this._capBlock());
  }

  _capBlock() {
    const box = el('div', 'doc-cap');
    box.appendChild(el('div', 'doc-cap-title', '粒子数上限'));
    for (const line of CAP_NOTE.split('\n')) box.appendChild(el('div', 'doc-cap-line', line));
    return box;
  }
}
