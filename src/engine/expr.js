// 表达式 AST，逐行移植自 com.isgk.exparticle.util.Expression（colorBlock 1.16.5）。
//
// 类型码（原版用 int 常量，含义是"求值后栈上是什么"）：
//   -1 = 未知（函数调用的返回类型要到 CodeGen 选完重载才知道）
//    0 = void（NameMatrixExp 用，语义上表示"这是赋值目标，不是值"）
//    7 = double
//   10 = int
//   12 = int[][]
//   13 = double[][]

export const T_UNKNOW = -1;
export const T_VOID = 0;
export const T_DOUBLE = 7;
export const T_INT = 10;
export const T_INT_MATRIX = 12;
export const T_DOUBLE_MATRIX = 13;

import { T } from './lexer.js';

export class Expression {
  constructor(line, returnType) {
    this.line = line;
    this.returnType = returnType;
  }
}

export class AssignExp extends Expression {
  constructor(line, varList, expList) {
    // 原版：returnType 取自最后一个右值
    super(line, expList[expList.length - 1].returnType);
    this.varList = varList;
    this.expList = expList;
  }
  toString() {
    const vars = this.varList.map((v) => v.toString()).join(',');
    const exps = this.expList.map((e) => e.toString()).join(',');
    return vars + '=' + exps;
  }
}

export class FunctionCallExp extends Expression {
  constructor(line, lastLine, name, args) {
    super(line, T_UNKNOW);
    this.lastLine = lastLine;
    this.name = name;
    this.args = args;
  }
  toString() {
    // 原版对 0 参函数有 bug（deleteCharAt 删掉了左括号），这里照抄——它只影响打印。
    if (this.args.length === 0) return this.name;
    return this.name + '(' + this.args.map((a) => a.toString()).join(',') + ')';
  }
}

export class BinopExp extends Expression {
  constructor(line, op, lexp, rexp) {
    super(line, T_UNKNOW);
    // MINUS 和 NEG 都归一成 SUB
    if (op === T.MINUS || op === T.NEG) op = T.SUB;
    this.op = op;
    this.lexp = lexp;
    this.rexp = rexp;
    if (op === T.AND || op === T.OR) {
      this.returnType = T_INT;
    }
    if (lexp.returnType !== T_UNKNOW && rexp.returnType !== T_UNKNOW) {
      const l = lexp.returnType;
      const r = rexp.returnType;
      if (l === T_INT && r === T_INT) {
        this.returnType = (op === T.POW) ? T_DOUBLE : T_INT;
      } else if ((l === T_INT && r === T_DOUBLE) || (l === T_DOUBLE && r === T_INT) || (l === T_DOUBLE && r === T_DOUBLE)) {
        this.returnType = T_DOUBLE;
      } else if (l === T_INT_MATRIX && (r === T_INT || r === T_INT_MATRIX)) {
        this.returnType = T_INT_MATRIX;
      } else {
        this.returnType = T_DOUBLE_MATRIX;
      }
    }
  }
  toString() {
    // 原版不补空格不补括号
    return this.lexp.toString() + (this.op.token || '') + this.rexp.toString();
  }
}

export class UnopExp extends Expression {
  constructor(line, op, exp) {
    super(line, exp.returnType);
    if (op === T.MINUS || op === T.SUB) op = T.NEG;
    this.op = op;
    this.exp = exp;
  }
  toString() { return (this.op.token || '') + this.exp.toString(); }
}

export class NameExp extends Expression {
  constructor(line, name) {
    super(line, T_UNKNOW);
    this.name = name;
  }
  toString() { return this.name; }
}

export class NameMatrixExp extends Expression {
  constructor(line, lastLine, names) {
    super(line, T_VOID);
    this.lastLine = lastLine;
    this.names = names;
  }
  toString() {
    return '(' + this.names.map((row) => row.map((n) => n.name).join(',')).join(',,') + ')';
  }
}

export class MatrixExp extends Expression {
  constructor(line, lastLine, exps) {
    super(line, T_DOUBLE_MATRIX);
    this.lastLine = lastLine;
    this.exps = exps;
  }
  toString() {
    return '(' + this.exps.map((row) => row.map((e) => e.toString()).join(',')).join(',,') + ')';
  }
}

export class FloatMatrixExp extends Expression {
  constructor(line, lastLine, val) {
    super(line, T_DOUBLE_MATRIX);
    this.lastLine = lastLine;
    this.val = val;
  }
  toString() {
    return '(' + this.val.map((row) => row.map((v) => javaDoubleToString(v)).join(',')).join(',,') + ')';
  }
}

export class IntegerMatrixExp extends Expression {
  constructor(line, lastLine, val) {
    super(line, T_INT_MATRIX);
    this.lastLine = lastLine;
    this.val = val;
  }
  toString() {
    return '(' + this.val.map((row) => row.join(',')).join(',,') + ')';
  }
}

export class FloatExp extends Expression {
  constructor(line, val) {
    super(line, T_DOUBLE);
    this.val = val;
  }
  toString() { return javaDoubleToString(this.val); }
}

export class IntegerExp extends Expression {
  constructor(line, val) {
    super(line, T_INT);
    this.val = val | 0;
  }
  toString() { return String(this.val); }
}

/**
 * Java Double.toString 的等价实现。
 * Java 规则：最短可回读的十进制表示，当 1e-3 <= |v| < 1e7 时用普通小数（至少一位小数），
 * 否则用 `d.dddE±n` 形式。JS 的 Number#toString 同样给出最短可回读，只需重排格式。
 */
export function javaDoubleToString(v) {
  if (Number.isNaN(v)) return 'NaN';
  if (v === Infinity) return 'Infinity';
  if (v === -Infinity) return '-Infinity';
  if (v === 0) return (1 / v === -Infinity) ? '-0.0' : '0.0';
  const sign = v < 0 ? '-' : '';
  const abs = Math.abs(v);
  // JS 的最短表示：可能是 "0.1"、"1e-7"、"123456789012345680000"
  let s = String(abs);
  let mantissa;
  let exp10;
  if (s.includes('e') || s.includes('E')) {
    const [m, e] = s.split(/[eE]/);
    mantissa = m;
    exp10 = parseInt(e, 10);
  } else {
    mantissa = s;
    exp10 = 0;
  }
  // 把 mantissa 规整成 "d.ddd" 形式，并算出真实的十进制指数
  let digits;
  let pointPos;
  if (mantissa.includes('.')) {
    const [ip, fp] = mantissa.split('.');
    digits = (ip + fp).replace(/^0+/, '');
    pointPos = ip.replace(/^0+/, '').length;
    if (digits === '') { digits = '0'; pointPos = 0; }
  } else {
    digits = mantissa.replace(/^0+/, '');
    if (digits === '') digits = '0';
    pointPos = digits.length;
  }
  // 去掉小数部分尾随的 0 但至少保留一位有效
  digits = digits.replace(/0+$/, '');
  if (digits === '') digits = '0';
  const valueExp = exp10 + pointPos - 1; // 第一位有效数字所处的十进制指数
  if (valueExp >= -3 && valueExp < 7) {
    // 十进制定点
    let intPart;
    let fracPart;
    if (valueExp >= 0) {
      intPart = digits.slice(0, valueExp + 1);
      fracPart = digits.slice(valueExp + 1);
      if (intPart.length <= valueExp) intPart = intPart + '0'.repeat(valueExp + 1 - intPart.length);
    } else {
      intPart = '0';
      fracPart = '0'.repeat(-valueExp - 1) + digits;
    }
    if (fracPart === '') fracPart = '0';
    return sign + intPart + '.' + fracPart;
  }
  const m = digits.length > 1 ? digits[0] + '.' + digits.slice(1) : digits + '.0';
  return sign + m + 'E' + valueExp;
}
