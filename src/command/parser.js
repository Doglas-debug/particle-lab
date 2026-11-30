// 指令 parser：把 `/particleex ...` 文本反解成结构化的命令对象。
//
// 设计目标是「导入」而不是「校验」：
//   - 每个参数都保留 raw 原文（printer 优先用它，保证 parse → print 不变形）
//   - 同时解析出规范化值（仿真器与 UI 用）
//   - 语法错误抛 CommandSyntaxException，消息尽量贴近 Brigadier 原文
//
// 参数类型语义来源：
//   _research/decomp/full/com/isgk/exparticle/command/argument/*.java
//   brigadier-1.1.8 的 StringArgumentType / DoubleArgumentType / IntegerArgumentType

import { StringReader, CommandSyntaxException, escapeIfRequired } from './reader.js';
import { ROOT, TRIE } from './spec.js';

const SPACE = ' ';

function skipSpaces(r) {
  while (r.canRead() && r.peek() === SPACE) r.skip();
}

function expectSpace(r) {
  if (!r.canRead() || r.peek() !== SPACE) {
    throw new CommandSyntaxException('Expected whitespace to end one argument, but found trailing data', r.getCursor());
  }
  r.skip();
}

function withRaw(r, from, value) {
  return { value, raw: r.getString().slice(from, r.getCursor()), start: from, end: r.getCursor() };
}

// ---------------------------------------------------------------------------
// 各 ArgumentType 的解析
// ---------------------------------------------------------------------------

function readVec3(r) {
  const from = r.getCursor();
  const parts = [];
  for (let i = 0; i < 3; i++) {
    if (i > 0) expectSpace(r);
    const rel = r.canRead() && (r.peek() === '~' || r.peek() === '^');
    let marker = null;
    if (rel) marker = r.read();
    // 相对坐标可以只有 `~`（等价 `~0`）
    const startNum = r.getCursor();
    while (r.canRead() && StringReader.isAllowedNumber(r.peek())) r.skip();
    const text = r.getString().slice(startNum, r.getCursor());
    if (text === '') {
      if (!rel) throw new CommandSyntaxException('Expected double', r.getCursor());
      parts.push({ rel: marker, value: 0, axis: marker });
      continue;
    }
    if (!/^-?(\d+\.?\d*|\.\d+)$/.test(text)) {
      r.setCursor(from);
      throw new CommandSyntaxException(`Invalid double '${text}'`, r.getCursor());
    }
    parts.push({ rel: marker, value: Number(text) });
  }
  return withRaw(r, from, parts);
}

function readNumberList(r, n, kindName, min, max) {
  const from = r.getCursor();
  const out = [];
  for (let i = 0; i < n; i++) {
    if (i > 0) expectSpace(r);
    const start = r.getCursor();
    while (r.canRead() && StringReader.isAllowedNumber(r.peek())) r.skip();
    const text = r.getString().slice(start, r.getCursor());
    if (text === '') {
      r.setCursor(from);
      throw new CommandSyntaxException(`argument.${kindName}.incomplete`, r.getCursor());
    }
    if (!/^-?(\d+\.?\d*|\.\d+)$/.test(text)) {
      r.setCursor(from);
      throw new CommandSyntaxException(`argument.${kindName}.incomplete`, r.getCursor());
    }
    const v = Number(text);
    if ((min !== undefined && v < min) || (max !== undefined && v > max)) {
      r.setCursor(from);
      throw new CommandSyntaxException(`argument.${kindName}.incomplete`, r.getCursor());
    }
    out.push(v);
  }
  return withRaw(r, from, out);
}

function readDoubleArg(r, t) {
  const from = r.getCursor();
  while (r.canRead() && StringReader.isAllowedNumber(r.peek())) r.skip();
  const text = r.getString().slice(from, r.getCursor());
  if (text === '' || !/^-?(\d+\.?\d*|\.\d+)$/.test(text)) {
    r.setCursor(from);
    throw new CommandSyntaxException('Expected double', r.getCursor());
  }
  const v = Number(text);
  if (v < t.min) { r.setCursor(from); throw new CommandSyntaxException('Double must not be less than ' + t.min, r.getCursor()); }
  if (v > t.max) { r.setCursor(from); throw new CommandSyntaxException('Double must not be more than ' + t.max, r.getCursor()); }
  return withRaw(r, from, v);
}

function readIntArg(r, t) {
  const from = r.getCursor();
  while (r.canRead() && StringReader.isAllowedNumber(r.peek())) r.skip();
  const text = r.getString().slice(from, r.getCursor());
  if (text === '' || !/^[+-]?\d+$/.test(text)) {
    r.setCursor(from);
    throw new CommandSyntaxException('Expected integer', r.getCursor());
  }
  const v = Number(text);
  if (!Number.isInteger(v)) { r.setCursor(from); throw new CommandSyntaxException(`Invalid integer '${text}'`, r.getCursor()); }
  if (v < t.min) { r.setCursor(from); throw new CommandSyntaxException('Integer must not be less than ' + t.min, r.getCursor()); }
  if (v > t.max) { r.setCursor(from); throw new CommandSyntaxException('Integer must not be more than ' + t.max, r.getCursor()); }
  return withRaw(r, from, v | 0);
}

// ResourceLocation 的字符集比 `readUnquotedString` 宽：多了 `:` 与 `/`。
// 这也是 `minecraft:end_rod` 能裸写的原因——它走的是 `ResourceLocation.read(readers)`，
// 而不是 StringArgumentType 的 unquoted 规则。参考 Minecraft 的
// `ResourceLocation.isAllowedInResourceLocation(char)`：
//   0-9 a-z _ : / . -
function readParticle(r) {
  const from = r.getCursor();
  if (r.canRead() && StringReader.isQuotedStringStart(r.peek())) {
    const quote = r.read();
    const s = r.readStringUntil(quote);
    return withRaw(r, from, s);
  }
  while (r.canRead() && isAllowedInResourceLocation(r.peek())) r.skip();
  const s = r.getString().slice(from, r.getCursor());
  if (s === '') throw new CommandSyntaxException('Expected resource location', r.getCursor());
  if (s.split(':').length > 2) {
    r.setCursor(from);
    throw new CommandSyntaxException(`Invalid resource location '${s}'`, r.getCursor());
  }
  return withRaw(r, from, s);
}

function isAllowedInResourceLocation(c) {
  return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'z') || c === '_' || c === ':' || c === '/' || c === '.' || c === '-';
}

// StringArgumentType.word()：与 string() 的唯一差别是不吃引号，遇到空格即停。
// 它用的是 `StringReader.isAllowedInUnquotedString` 的字符集（brigadier 1.x）：
//   0-9 A-Z a-z _ - . +
function readWordArg(r) {
  const from = r.getCursor();
  while (r.canRead() && isAllowedInUnquotedString(r.peek())) r.skip();
  const s = r.getString().slice(from, r.getCursor());
  if (s === '') throw new CommandSyntaxException('Expected word', r.getCursor());
  return withRaw(r, from, s);
}

function isAllowedInUnquotedString(c) {
  return (
    (c >= '0' && c <= '9') ||
    (c >= 'A' && c <= 'Z') ||
    (c >= 'a' && c <= 'z') ||
    c === '_' || c === '-' || c === '.' || c === '+'
  );
}

// FileArgumentType.parse 直接调 `reader.readString()`，所以引号、空格都允许。
// 路径里的反斜杠要保持原样，交给下游按当前平台处理。
function readFileArg(r) {
  return readStringArg(r);
}

function readStringArg(r) {
  const from = r.getCursor();
  const s = r.readString();
  return withRaw(r, from, s);
}

function readEnumArg(r, choices, errMsg) {
  const from = r.getCursor();
  const s = r.readUnquotedString();
  if (!choices.includes(s)) {
    r.setCursor(from);
    throw new CommandSyntaxException(errMsg, r.getCursor());
  }
  return withRaw(r, from, s);
}

function readGreedyArg(r) {
  const from = r.getCursor();
  const text = r.getRemaining();
  r.setCursor(r.getCursor() + text.length);
  return withRaw(r, from, text);
}

function readArg(r, arg) {
  const t = arg.type;
  switch (t.kind) {
    case 'particle': return readParticle(r);
    case 'vec3': return readVec3(r);
    case 'color4': return readNumberList(r, 4, 'color4f', 0, 1);
    case 'speed3': return readNumberList(r, 3, 'speed3d', undefined, undefined);
    case 'range3': return readNumberList(r, 3, 'range3d', 0, undefined);
    case 'integer': return readIntArg(r, t);
    case 'double': return readDoubleArg(r, t);
    case 'rotate': {
      const from = r.getCursor();
      const start = r.getCursor();
      while (r.canRead() && StringReader.isAllowedNumber(r.peek())) r.skip();
      const text = r.getString().slice(start, r.getCursor());
      if (text === '' || !/^[+-]?\d+$/.test(text)) {
        r.setCursor(from);
        throw new CommandSyntaxException('argument.rotate.invalid', r.getCursor());
      }
      const deg = Number(text);
      if (deg % 90 !== 0) {
        r.setCursor(from);
        throw new CommandSyntaxException('argument.rotate.invalid', r.getCursor());
      }
      // 原版存的是 deg/90（0/1/2/3），raw 保留原始度数
      return { value: deg / 90, degrees: deg, raw: text, start: from, end: r.getCursor() };
    }
    case 'flip': return readEnumArg(r, t.choices, 'argument.flip.invalid');
    case 'groupchange': return readEnumArg(r, t.choices, 'argument.group.change.type.invalid');
    case 'enum': return readEnumArg(r, t.choices, t.error || 'argument.enum.invalid');
    case 'string': return readStringArg(r);
    // greedyString 吃剩下的一整段，不剥引号也不加引号（engine expr 就是它）
    case 'greedy': return readGreedyArg(r);
    case 'word': return readWordArg(r);
    case 'file': return readFileArg(r);
    default: throw new Error('未实现的参数类型: ' + t.kind);
  }
}

// ---------------------------------------------------------------------------
// 顶层解析
// ---------------------------------------------------------------------------

/**
 * @param {string} text 完整指令，可带前导 `/`
 * @returns {{path: string[], args: object[], branch: object, text: string}}
 */
export function parseCommand(text) {
  let s = text.trim();
  if (s.startsWith('/')) s = s.slice(1);

  const r = new StringReader(s);

  // 根字面量来自生成文件（模组里的 `ClientCommands.literal("particlex")`）
  const rootLit = readLiteral(r, ROOT);
  if (rootLit === null) {
    throw new CommandSyntaxException(`未知命令（应为 ${ROOT}）`, 0);
  }

  let node = TRIE.children.get(ROOT);
  const path = [ROOT];

  // 子命令字面量：走 trie，尽量多匹配一层
  skipSpaces(r);
  while (node && r.canRead()) {
    const save = r.getCursor();
    const lit = r.readUnquotedString();
    const child = node.children.get(lit);
    if (!child) { r.setCursor(save); break; }
    path.push(lit);
    node = child;
    skipSpaces(r);
  }

  if (!node || !(node.branches.length || node.branch)) {
    throw new CommandSyntaxException(`未知子命令: ${path.join(' ')}`, r.getCursor());
  }

  // 同一路径可能有多条分支（字面量上的 executes 与它下面的参数是两个节点）。
  // 按参数多的先试，谁把 token 吃干净、且必填项齐了，就是它。
  const candidates = (node.branches.length ? node.branches : [node.branch])
    .slice()
    .sort((a, b) => b.maxArgs - a.maxArgs);
  const start = r.getCursor();
  let firstError = null;
  for (const branch of candidates) {
    r.setCursor(start);
    try {
      const args = [];
      for (const arg of branch.args) {
        // 到末尾就停（可选参数按顺序省略）
        skipSpaces(r);
        if (!r.canRead()) break;
        const parsed = readArg(r, arg);
        args.push({ name: arg.name, type: arg.type, ...parsed });
      }

      skipSpaces(r);
      if (r.canRead()) {
        throw new CommandSyntaxException(`多余的尾随内容: '${r.getRemaining()}'`, r.getCursor());
      }

      // Brigadier 里只有挂了 executes 的节点才是合法终点
      const missing = branch.args.slice(args.length).filter((a) => a.required);
      if (missing.length > 0) {
        throw new CommandSyntaxException('Unknown or incomplete command, see below for error', r.getCursor());
      }
      return { path, branch, args, text: s, reader: r };
    } catch (e) {
      if (!firstError) firstError = e;
    }
  }
  throw firstError;
}

function readLiteral(r, expected) {
  const save = r.getCursor();
  const s = r.readUnquotedString();
  if (s !== expected) { r.setCursor(save); return null; }
  return s;
}

/** 把解析结果还原成指令文本（供 printer 之外的地方做规范化输出用）。 */
export function formatArg(arg) {
  const t = arg.type;
  switch (t.kind) {
    case 'color4':
    case 'speed3':
    case 'range3':
      // 原版用 %s 打 double，保持最短表示
      return arg.value.map((v) => String(v)).join(' ');
    case 'vec3':
      return arg.value.map((p) => (p.rel ? p.rel + (p.value === 0 ? '' : String(p.value)) : String(p.value))).join(' ');
    case 'string':
    case 'file':
      return escapeIfRequired(arg.value);
    case 'greedy':
      return String(arg.value);
    case 'word':
      return arg.value;
    default:
      return arg.raw;
  }
}

export { escapeIfRequired };
