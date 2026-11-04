// 逐行移植自 com.isgk.exparticle.util.Optimize（colorBlock 1.16.5）。
//
// 这一层最容易出错的地方在于：常量折叠发生在**解析期**，所以它决定了后续 CodeGen 看到的
// AST 形状。原版把若干语义用 `(int)val` 表达（例如 `0.9` 判假），必须原样保留，
// 否则对拍会出现"解析都成功但结果不同"的诡异偏差。

import {
  Expression, BinopExp, UnopExp,
  IntegerExp, FloatExp, IntegerMatrixExp, FloatMatrixExp,
} from './expr.js';
import { ArithmeticException } from './errors.js';
import { T } from './lexer.js';
import {
  matAddIntScalar, matAddFloat, matAddMat,
  matSubIntScalar, matSubFloat, matSubMat,
  matMulIntScalar, matMulFloat, matMulMat,
  matDivIntScalar, matDivFloat,
  matModIntScalar, matModFloat,
  matNegInt, matNegFloat,
  matPow,
} from './matrix.js';

export function optimizeLogicalOr(exp) {
  if (trueOnly(exp.lexp)) return exp.lexp;
  if (falseOnly(exp.lexp)) return exp.rexp;
  return exp;
}

export function optimizeLogicalAnd(exp) {
  if (falseOnly(exp.lexp)) return exp.lexp;
  if (trueOnly(exp.lexp)) return exp.rexp;
  return exp;
}

export function optimizeArithBinaryOp(exp) {
  const op = exp.op;
  // case 1: int ⊕ int
  if (exp.lexp instanceof IntegerExp && exp.rexp instanceof IntegerExp) {
    const l = exp.lexp.val;
    const r = exp.rexp.val;
    switch (op) {
      case T.ADD: return new IntegerExp(exp.line, (l + r) | 0);
      case T.SUB: return new IntegerExp(exp.line, (l - r) | 0);
      case T.MUL: return new IntegerExp(exp.line, Math.imul(l, r));
      case T.DIV:
        // Java 的整数除零抛 ArithmeticException
        if (r === 0) throw new ArithmeticException('Division by zero');
        return new IntegerExp(exp.line, javaIntDiv(l, r));
      case T.MOD:
        if (r === 0) throw new ArithmeticException('Division by zero');
        return new IntegerExp(exp.line, l % r);
      case T.POW:
        if (r >= 0) return new IntegerExp(exp.line, loopPow(l, r));
        return new FloatExp(exp.line, Math.pow(l, r));
      default: return exp;
    }
  }

  // case 2: 至少一个 float 常量
  const lIsNum = exp.lexp instanceof FloatExp || exp.lexp instanceof IntegerExp;
  const rIsNum = exp.rexp instanceof FloatExp || exp.rexp instanceof IntegerExp;
  if (lIsNum && rIsNum) {
    const l = exp.lexp instanceof IntegerExp ? exp.lexp.val : exp.lexp.val;
    const r = exp.rexp instanceof IntegerExp ? exp.rexp.val : exp.rexp.val;
    switch (op) {
      case T.ADD: return new FloatExp(exp.line, l + r);
      case T.SUB: return new FloatExp(exp.line, l - r);
      case T.MUL: return new FloatExp(exp.line, l * r);
      case T.DIV: return new FloatExp(exp.line, l / r);
      case T.MOD: return new FloatExp(exp.line, l % r);
      case T.POW: return new FloatExp(exp.line, Math.pow(l, r));
      default: return exp;
    }
  }

  // case 3: 左操作数是 int 矩阵
  if (exp.lexp instanceof IntegerMatrixExp) {
    const lmat = exp.lexp.val;
    const lLine = exp.lexp.line;
    if (exp.rexp instanceof IntegerExp) {
      const r = exp.rexp.val;
      const rLine = exp.rexp.line;
      switch (op) {
        case T.ADD: return new IntegerMatrixExp(lLine, rLine, matAddIntScalar(lmat, r));
        case T.SUB: return new IntegerMatrixExp(lLine, rLine, matSubIntScalar(lmat, r));
        case T.MUL: return new IntegerMatrixExp(lLine, rLine, matMulIntScalar(lmat, r));
        case T.DIV:
          if (r === 0) throw new ArithmeticException('Division by zero');
          return new IntegerMatrixExp(lLine, rLine, matDivIntScalar(lmat, r));
        case T.MOD:
          if (r === 0) throw new ArithmeticException('Division by zero');
          return new IntegerMatrixExp(lLine, rLine, matModIntScalar(lmat, r));
        case T.POW: return new IntegerMatrixExp(lLine, rLine, matPow(lmat, r, true));
        default: break;
      }
    } else if (exp.rexp instanceof FloatExp) {
      const r = exp.rexp.val;
      const rLine = exp.rexp.line;
      switch (op) {
        case T.ADD: return new FloatMatrixExp(lLine, rLine, matAddFloat(lmat, r));
        case T.SUB: return new FloatMatrixExp(lLine, rLine, matSubFloat(lmat, r));
        case T.MUL: return new FloatMatrixExp(lLine, rLine, matMulFloat(lmat, r));
        case T.DIV: return new FloatMatrixExp(lLine, rLine, matDivFloat(lmat, r));
        case T.MOD: return new FloatMatrixExp(lLine, rLine, matModFloat(lmat, r));
        default: break; // 原版没有 int矩阵 ⊕ float 的 POW
      }
    } else if (exp.rexp instanceof IntegerMatrixExp) {
      const rmat = exp.rexp.val;
      const rLast = exp.rexp.lastLine;
      switch (op) {
        case T.ADD: return new IntegerMatrixExp(lLine, rLast, matAddMat(lmat, rmat, true));
        case T.SUB: return new IntegerMatrixExp(lLine, rLast, matSubMat(lmat, rmat, true));
        case T.MUL: return new IntegerMatrixExp(lLine, rLast, matMulMat(lmat, rmat, true));
        default: break;
      }
    } else if (exp.rexp instanceof FloatMatrixExp) {
      const rmat = exp.rexp.val;
      const rLast = exp.rexp.lastLine;
      switch (op) {
        case T.ADD: return new FloatMatrixExp(lLine, rLast, matAddMat(lmat, rmat, false));
        case T.SUB: return new FloatMatrixExp(lLine, rLast, matSubMat(lmat, rmat, false));
        case T.MUL: return new FloatMatrixExp(lLine, rLast, matMulMat(lmat, rmat, false));
        default: break;
      }
    }
    return exp;
  }

  // case 4: 左操作数是 float 矩阵
  if (exp.lexp instanceof FloatMatrixExp) {
    const lmat = exp.lexp.val;
    const lLine = exp.lexp.line;
    if (op === T.POW && exp.rexp instanceof IntegerExp) {
      return new FloatMatrixExp(lLine, exp.rexp.line, matPow(lmat, exp.rexp.val, false));
    }
    if (exp.rexp instanceof IntegerExp || exp.rexp instanceof FloatExp) {
      const r = exp.rexp.val;
      const rLine = exp.rexp.line;
      switch (op) {
        case T.ADD: return new FloatMatrixExp(lLine, rLine, matAddFloat(lmat, r));
        case T.SUB: return new FloatMatrixExp(lLine, rLine, matSubFloat(lmat, r));
        case T.MUL: return new FloatMatrixExp(lLine, rLine, matMulFloat(lmat, r));
        case T.DIV: return new FloatMatrixExp(lLine, rLine, matDivFloat(lmat, r));
        case T.MOD: return new FloatMatrixExp(lLine, rLine, matModFloat(lmat, r));
        default: break;
      }
    } else if (exp.rexp instanceof IntegerMatrixExp) {
      const rmat = exp.rexp.val;
      const rLast = exp.rexp.lastLine;
      switch (op) {
        case T.ADD: return new FloatMatrixExp(lLine, rLast, matAddMat(lmat, rmat, false));
        case T.SUB: return new FloatMatrixExp(lLine, rLast, matSubMat(lmat, rmat, false));
        case T.MUL: return new FloatMatrixExp(lLine, rLast, matMulMat(lmat, rmat, false));
        default: break;
      }
    } else if (exp.rexp instanceof FloatMatrixExp) {
      const rmat = exp.rexp.val;
      const rLast = exp.rexp.lastLine;
      switch (op) {
        case T.ADD: return new FloatMatrixExp(lLine, rLast, matAddMat(lmat, rmat, false));
        case T.SUB: return new FloatMatrixExp(lLine, rLast, matSubMat(lmat, rmat, false));
        case T.MUL: return new FloatMatrixExp(lLine, rLast, matMulMat(lmat, rmat, false));
        default: break;
      }
    }
  }
  return exp;
}

export function optimizeUnaryOp(exp) {
  switch (exp.op) {
    case T.NEG:
      if (exp.exp instanceof IntegerExp) return new IntegerExp(exp.line, (-exp.exp.val) | 0);
      if (exp.exp instanceof FloatExp) return new FloatExp(exp.line, -exp.exp.val);
      if (exp.exp instanceof IntegerMatrixExp) {
        return new IntegerMatrixExp(exp.exp.line, exp.exp.lastLine, matNegInt(exp.exp.val));
      }
      if (exp.exp instanceof FloatMatrixExp) {
        return new FloatMatrixExp(exp.exp.line, exp.exp.lastLine, matNegFloat(exp.exp.val));
      }
      break;
    case T.NOT:
      if (exp.exp instanceof IntegerExp) return new IntegerExp(exp.line, exp.exp.val === 0 ? 1 : 0);
      if (exp.exp instanceof FloatExp) return new FloatExp(exp.line, exp.exp.val === 0.0 ? 1.0 : 0.0);
      break;
    default: break;
  }
  return exp;
}

/**
 * 原版的判真方法 —— 关键陷阱：float 常量先被 (int) 截断再判，
 * 所以 0.9 属于"假"，`0.9&1` 会被折叠成 0.9。
 */
export function trueOnly(exp) {
  if (exp instanceof IntegerExp) return exp.val !== 0;
  if (exp instanceof FloatExp) return (toInt(exp.val)) !== 0;
  return false;
}

export function falseOnly(exp) {
  if (exp instanceof IntegerExp) return exp.val === 0;
  if (exp instanceof FloatExp) return (toInt(exp.val)) === 0;
  return false;
}

/** Optimize.pow(int,int)：循环乘，int32 溢出（与 MatrixUtil.pow 的 Math.pow 不同）。 */
export function loopPow(l, r) {
  let result = 1;
  for (let i = 0; i < r; ++i) result = Math.imul(result, l);
  return result;
}

function javaIntDiv(l, r) {
  if (r === 0) throw new ArithmeticException('Division by zero');
  if (l === -2147483648 && r === -1) return -2147483648; // Java 特例：溢出回绕
  return (l / r) | 0;
}

function toInt(x) {
  if (Number.isNaN(x)) return 0;
  if (x >= 2147483647) return 2147483647;
  if (x <= -2147483648) return -2147483648;
  return x < 0 ? Math.ceil(x) : Math.floor(x);
}

