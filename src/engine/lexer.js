// 逐行移植自 colorBlock 1.16.5 的 com.isgk.exparticle.util.Lexer。
// 反编译源码里所有行为细节（含怪异之处）都原样保留，不做"改进"——
// 这份移植要能和 Java 参考实现对拍到 raw bits，任何顺手优化都会变成偏差。
//
// 与原版的已知差异只有一处：原版用 char（UTF-16 码元），JS 的 string 索引也是
// UTF-16 码元，二者一致，所以非 ASCII 字符的行为相同。

import { RuntimeException } from './errors.js';

/** EnumToken：原版是 enum，这里用冻结对象模拟，.token 是它的源码文本（NUMBER/IDENTIFIER 为 null）。 */
export const T = Object.freeze({
  EOF: { name: 'EOF', token: null },
  SEMI: { name: 'SEMI', token: ';' },
  COMMA: { name: 'COMMA', token: ',' },
  DCOMMA: { name: 'DCOMMA', token: ',,' },
  DOT: { name: 'DOT', token: '.' },
  LPAREN: { name: 'LPAREN', token: '(' },
  RPAREN: { name: 'RPAREN', token: ')' },
  ASSIGN: { name: 'ASSIGN', token: '=' },
  MINUS: { name: 'MINUS', token: '-' },
  NEG: { name: 'NEG', token: '-' },
  SUB: { name: 'SUB', token: '-' },
  ADD: { name: 'ADD', token: '+' },
  MUL: { name: 'MUL', token: '*' },
  DIV: { name: 'DIV', token: '/' },
  MOD: { name: 'MOD', token: '%' },
  POW: { name: 'POW', token: '^' },
  NOT: { name: 'NOT', token: '!' },
  AND: { name: 'AND', token: '&' },
  OR: { name: 'OR', token: '|' },
  LT: { name: 'LT', token: '<' },
  LE: { name: 'LE', token: '<=' },
  GT: { name: 'GT', token: '>' },
  GE: { name: 'GE', token: '>=' },
  EQ: { name: 'EQ', token: '==' },
  NEQ: { name: 'NEQ', token: '!=' },
  NUMBER: { name: 'NUMBER', token: null },
  IDENTIFIER: { name: 'IDENTIFIER', token: null },
});

export class Token {
  constructor(line, enumToken, token = null) {
    this.line = line;
    this.enumToken = enumToken;
    this.token = token;
  }
}

class Snapshot {
  constructor(pointer, line, pending) {
    this.pointer = pointer;
    this.line = line;
    this.pending = pending;
  }
}

export class Lexer {
  constructor(source) {
    this.source = source;
    this.pointer = 0;
    this.line = 1;
    // 原版字段名就叫 nextToken，与同名方法共存（Java 允许）。JS 不允许字段与方法同名，
    // 所以把"已预取但尚未交出的 token"这个字段改名为 pending，方法名保持 nextToken()。
    this.pending = null;
    this.snapshots = [];
  }

  nextToken() {
    if (this.pending !== null) {
      const result = this.pending;
      this.line = this.pending.line;
      this.pending = null;
      return result;
    }
    this.skipWhiteSpaces();
    if (this.pointer === this.source.length) {
      return new Token(this.line, T.EOF);
    }
    const ch = this.peek();
    switch (ch) {
      case ';': this.skip(1); return new Token(this.line, T.SEMI);
      case ',':
        if (this.test(',,')) { this.skip(2); return new Token(this.line, T.DCOMMA); }
        this.skip(1); return new Token(this.line, T.COMMA);
      case '(': this.skip(1); return new Token(this.line, T.LPAREN);
      case ')': this.skip(1); return new Token(this.line, T.RPAREN);
      case '=':
        if (this.test('==')) { this.skip(2); return new Token(this.line, T.EQ); }
        this.skip(1); return new Token(this.line, T.ASSIGN);
      case '-': this.skip(1); return new Token(this.line, T.MINUS);
      case '+': this.skip(1); return new Token(this.line, T.ADD);
      case '*': this.skip(1); return new Token(this.line, T.MUL);
      case '/': this.skip(1); return new Token(this.line, T.DIV);
      case '%': this.skip(1); return new Token(this.line, T.MOD);
      case '^': this.skip(1); return new Token(this.line, T.POW);
      case '!':
        if (this.test('!=')) { this.skip(2); return new Token(this.line, T.NEQ); }
        this.skip(1); return new Token(this.line, T.NOT);
      case '&': this.skip(1); return new Token(this.line, T.AND);
      case '|': this.skip(1); return new Token(this.line, T.OR);
      case '<':
        if (this.test('<=')) { this.skip(2); return new Token(this.line, T.LE); }
        this.skip(1); return new Token(this.line, T.LT);
      case '>':
        if (this.test('>=')) { this.skip(2); return new Token(this.line, T.GE); }
        this.skip(1); return new Token(this.line, T.GT);
      default: break;
    }
    if (ch === '.' || isDigit(ch)) {
      return new Token(this.line, T.NUMBER, this.scanNumber());
    }
    if (ch === '_' || isLatter(ch)) {
      return new Token(this.line, T.IDENTIFIER, this.scanIdentifier());
    }
    throw new RuntimeException('unknow char: ' + ch);
  }

  nextTokenOf(enumToken) {
    const token = this.nextToken();
    if (token.enumToken !== enumToken) {
      throw new RuntimeException('unmatch token: ' + token.enumToken.token);
    }
    return token;
  }

  nextIdentifier() {
    return this.nextTokenOf(T.IDENTIFIER);
  }

  // 原版：peek 内部会真的跑一次 nextToken，然后把 line 还原——所以 peek 不推进行号。
  peekToken() {
    if (this.pending === null) {
      const currentLine = this.line;
      this.pending = this.nextToken();
      this.line = currentLine;
    }
    return this.pending;
  }

  snapshot() {
    this.snapshots.push(new Snapshot(this.pointer, this.line, this.pending));
  }

  recovery() {
    const snapshot = this.snapshots.pop();
    this.pointer = snapshot.pointer;
    this.line = snapshot.line;
    this.pending = snapshot.pending;
  }

  popSnapshot() {
    this.snapshots.pop();
  }

  // 遇到第二个 '.' 就停；不接受指数、不接受前导符号。
  scanNumber() {
    let sb = '';
    let hasDot = false;
    for (let i = this.pointer; i < this.source.length; ++i) {
      if (this.source[i] === '.') {
        if (hasDot) break;
        hasDot = true;
        sb += this.source[i];
        continue;
      }
      if (!isDigit(this.source[i])) break;
      sb += this.source[i];
    }
    if (sb.length === 0) throw new RuntimeException('not a number');
    this.skip(sb.length);
    return sb;
  }

  scanIdentifier() {
    let sb = '';
    for (let i = this.pointer;
      i < this.source.length && (this.source[i] === '_' || isLatter(this.source[i]) || isDigit(this.source[i]));
      ++i) {
      sb += this.source[i];
    }
    if (sb.length === 0) throw new RuntimeException('not a identifier');
    this.skip(sb.length);
    return sb;
  }

  peek() { return this.source[this.pointer]; }

  skipWhiteSpaces() {
    while (this.pointer < this.source.length) {
      if (this.test('\r\n') || this.test('\n\r')) {
        this.skip(2); this.line += 1; continue;
      }
      if (isNewLine(this.peek())) {
        this.skip(1); this.line += 1; continue;
      }
      if (!isWhiteSpace(this.peek())) break;
      this.skip(1);
    }
  }

  test(str) {
    if (this.pointer + str.length > this.source.length) return false;
    for (let i = 0; i < str.length; ++i) {
      if (this.source[this.pointer + i] === str[i]) continue;
      return false;
    }
    return true;
  }

  skip(n) { this.pointer += n; }
}

export function isNewLine(ch) { return ch === '\n' || ch === '\r'; }
export function isWhiteSpace(ch) {
  return ch === '\t' || ch === '\n' || ch === '\f' || ch === '\r' || ch === ' ';
}
export function isDigit(ch) { return ch >= '0' && ch <= '9'; }
export function isLatter(ch) { return (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z'); }

// RuntimeException 统一定义在 errors.js：原版 Parser 用 catch (RuntimeException) 做回溯，
// 而 ArithmeticException 是它的子类，所以除零异常也会被吞掉。这里若另建一份类，
// instanceof 会跨模块失效，对拍立刻分叉。
