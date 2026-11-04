// Brigadier `StringReader` 的 JS 复刻（只搬指令解析需要的那部分）。
//
// 为什么必须照抄而不是用 split(' ')：Brigadier 的每个 ArgumentType 自己消费字符，
// 引号串可以包含空格、`~` 和 `^` 只在坐标类参数里有效、数字只允许 `[0-9.-]`。
// 用 split 会在第一处带空格的表达式上就分叉。
//
// 依据：_research/tools/brig/com/mojang/brigadier/StringReader.java（CFR 反编译，brigadier-1.1.8）。

export class CommandSyntaxException extends Error {
  constructor(message, cursor) {
    super(message);
    this.name = 'CommandSyntaxException';
    this.cursor = cursor;
  }
}

const SYNTAX_ESCAPE = '\\';
const SYNTAX_DOUBLE_QUOTE = '"';
const SYNTAX_SINGLE_QUOTE = "'";

export class StringReader {
  constructor(string) {
    this.string = string;
    this.cursor = 0;
  }

  // ---- 基础游标操作 ----

  getString() { return this.string; }
  getCursor() { return this.cursor; }
  setCursor(cursor) { this.cursor = cursor; }
  getRemainingLength() { return this.string.length - this.cursor; }
  getTotalLength() { return this.string.length; }
  getRead() { return this.string.slice(0, this.cursor); }
  getRemaining() { return this.string.slice(this.cursor); }
  canRead(length = 1) { return this.cursor + length <= this.string.length; }
  peek(offset = 0) { return this.string.charAt(this.cursor + offset); }
  read() { return this.string.charAt(this.cursor++); }
  skip() { ++this.cursor; }

  skipWhitespace() {
    while (this.canRead() && isWhitespace(this.peek())) this.skip();
  }

  // ---- 字符类别判定（原文是 static，这里导出为模块函数）----

  // Brigadier: `c >= '0' && c <= '9' || c == '.' || c == '-'`
  // 注意没有 `+`、没有 `e`——所以数字参数永远不可能写成科学计数法。
  static isAllowedNumber(c) {
    return (c >= '0' && c <= '9') || c === '.' || c === '-';
  }

  static isQuotedStringStart(c) {
    return c === SYNTAX_DOUBLE_QUOTE || c === SYNTAX_SINGLE_QUOTE;
  }

  // Brigadier 的「可以裸写」字符集：数字、字母、`_ - . +`。
  // 没有 `:` 没有 `/` 没有 `~`——这就是 `minecraft:end_rod` 能裸写而
  // `x=t;y=t^2` 必须加引号的原因（后者是 StringArgumentType，受这条规则管）。
  static isAllowedInUnquotedString(c) {
    return (c >= '0' && c <= '9') || (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
      || c === '_' || c === '-' || c === '.' || c === '+';
  }

  // ---- 数字 ----

  readInt() {
    const start = this.cursor;
    while (this.canRead() && StringReader.isAllowedNumber(this.peek())) this.skip();
    const number = this.string.slice(start, this.cursor);
    if (number === '') throw new CommandSyntaxException('Expected integer', this.cursor);
    if (!/^[+-]?\d+$/.test(number)) {
      this.cursor = start;
      throw new CommandSyntaxException(`Invalid integer '${number}'`, this.cursor);
    }
    const v = Number(number);
    if (v < -2147483648 || v > 2147483647) {
      this.cursor = start;
      throw new CommandSyntaxException(`Invalid integer '${number}'`, this.cursor);
    }
    return v | 0;
  }

  readDouble() {
    const start = this.cursor;
    while (this.canRead() && StringReader.isAllowedNumber(this.peek())) this.skip();
    const number = this.string.slice(start, this.cursor);
    if (number === '') throw new CommandSyntaxException('Expected double', this.cursor);
    if (!/^-?(\d+\.?\d*|\.\d+)$/.test(number)) {
      this.cursor = start;
      throw new CommandSyntaxException(`Invalid double '${number}'`, this.cursor);
    }
    return Number(number);
  }

  // ---- 字符串 ----

  readString() {
    if (!this.canRead()) return '';
    const next = this.peek();
    if (StringReader.isQuotedStringStart(next)) {
      this.skip();
      return this.readStringUntil(next);
    }
    return this.readUnquotedString();
  }

  readUnquotedString() {
    const start = this.cursor;
    while (this.canRead() && StringReader.isAllowedInUnquotedString(this.peek())) this.skip();
    return this.string.slice(start, this.cursor);
  }

  readQuotedString() {
    if (!this.canRead()) return '';
    const next = this.peek();
    if (!StringReader.isQuotedStringStart(next)) {
      throw new CommandSyntaxException('Expected start of quote', this.cursor);
    }
    this.skip();
    return this.readStringUntil(next);
  }

  readStringUntil(terminator) {
    let result = '';
    let escaped = false;
    while (this.canRead()) {
      const c = this.read();
      if (escaped) {
        // 只允许转义终止符和反斜杠本身，其余报错——与 Brigadier 一致。
        if (c === terminator || c === SYNTAX_ESCAPE) {
          result += c;
          escaped = false;
          continue;
        }
        this.setCursor(this.getCursor() - 1);
        throw new CommandSyntaxException(`Invalid escape sequence '\\${c}'`, this.cursor);
      }
      if (c === SYNTAX_ESCAPE) { escaped = true; continue; }
      if (c === terminator) return result;
      result += c;
    }
    throw new CommandSyntaxException('Expected end of quote', this.cursor);
  }
}

function isWhitespace(c) {
  return c === ' ' || c === '\t' || c === '\n' || c === '\r' || c === '\f';
}

/**
 * 把字符串按 Brigadier 规则打印回指令文本形态：需要时加双引号并转义。
 * 对应 `StringArgumentType.escapeIfRequired`。
 */
export function escapeIfRequired(text) {
  for (const c of text) {
    if (!StringReader.isAllowedInUnquotedString(c)) {
      return '"' + text.replace(/\\/g, '\\\\').replace(/"/g, '\\"') + '"';
    }
  }
  return text;
}
