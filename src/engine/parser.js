// 逐行移植自 com.isgk.exparticle.util.Parser（colorBlock 1.16.5）。
//
// 这个 parser 有几处和"教科书式递归下降"不同，照抄时必须保留：
//   1. 赋值 / 函数调用 / 括号的歧义靠**抛异常回溯**解决（不是预读两个 token），
//      所以 1/0 这类常量折叠错误会被这个 try/catch 吞掉，最终报的是通用错误信息。
//   2. `^` 只解析一次，`a^b^c` 会报错而不是右结合成 a^(b^c)。
//   3. parseExp5 的关系运算也走 optimizeArithBinaryOp（虽然它对关系 op 原样返回）。
//   4. parseVar 对既非 LPAREN 也非 IDENTIFIER 的 token 抛 "not a var"，
//      这个错误串会出现在对拍输出里，不能换成别的。

import {
  AssignExp, BinopExp, UnopExp, NameExp, NameMatrixExp, MatrixExp,
  FloatMatrixExp, IntegerMatrixExp, FloatExp, IntegerExp, FunctionCallExp,
} from './expr.js';
import { Lexer, T } from './lexer.js';
import { RuntimeException, javaParseInt, javaParseFloat } from './errors.js';
import {
  optimizeLogicalOr, optimizeLogicalAnd, optimizeArithBinaryOp, optimizeUnaryOp,
} from './optimize.js';

export function parse(expression) {
  return parseBlock(new Lexer(expression));
}

export function parseBlock(lexer) {
  const exps = [];
  while (!isEnd(lexer.peekToken())) {
    exps.push(parseExp(lexer));
    if (lexer.peekToken().enumToken !== T.SEMI) continue;
    lexer.nextToken();
  }
  return exps;
}

function isEnd(token) {
  return token.enumToken === T.EOF || token.enumToken === T.RPAREN;
}

// 原版只有这一处 catch 了 RuntimeException 来做回溯，所以这里必须精确照抄：
// 只有 RuntimeException 会被吞（ArithmeticException 是它的子类，同样会被吞）。
function parseAssignOrFunctionCallExp(lexer) {
  try {
    lexer.snapshot();
    const exp = parseAssignExp(lexer);
    lexer.popSnapshot();
    return exp;
  } catch (e) {
    if (!(e instanceof RuntimeException)) throw e;
    lexer.recovery();
    if (lexer.peekToken().enumToken === T.LPAREN) return parseParenExp(lexer);
    lexer.snapshot();
    lexer.nextIdentifier();
    const token = lexer.peekToken();
    lexer.recovery();
    if (token.enumToken === T.LPAREN) return parseFunctionCallExp(lexer);
    return parseIdentifier(lexer);
  }
}

function parseAssignExp(lexer) {
  const vars = parseVars(lexer);
  lexer.nextTokenOf(T.ASSIGN);
  const exps = parseExps(lexer);
  if (vars.length !== exps.length) {
    throw new RuntimeException("assign expression's vars and exps length not equals");
  }
  return new AssignExp(lexer.line, vars, exps);
}

function parseVars(lexer) {
  const vars = [parseVar(lexer)];
  while (lexer.peekToken().enumToken === T.COMMA) {
    lexer.nextToken();
    vars.push(parseVar(lexer));
  }
  return vars;
}

function parseVar(lexer) {
  const et = lexer.peekToken().enumToken;
  if (et === T.LPAREN) return parseVarMatrix(lexer);
  if (et === T.IDENTIFIER) return parseIdentifier(lexer);
  throw new RuntimeException('not a var');
}

function parseVarMatrix(lexer) {
  const exp = parseParenExp(lexer);
  if (!(exp instanceof NameMatrixExp)) throw new RuntimeException('not a var matrix');
  return exp;
}

function parseExps(lexer) {
  const exps = [parseExp(lexer)];
  while (lexer.peekToken().enumToken === T.COMMA) {
    lexer.nextToken();
    exps.push(parseExp(lexer));
  }
  return exps;
}

function parseExp(lexer) {
  return parseExp7(lexer);
}

function parseIdentifier(lexer) {
  const token = lexer.nextIdentifier();
  return new NameExp(token.line, token.token);
}

function parseFunctionCallExp(lexer) {
  const name = lexer.nextIdentifier();
  const line = lexer.nextTokenOf(T.LPAREN).line;
  const exps = lexer.peekToken().enumToken !== T.RPAREN ? parseExps(lexer) : [];
  const lastLine = lexer.nextTokenOf(T.RPAREN).line;
  return new FunctionCallExp(line, lastLine, name.token, exps);
}

function parseParenExp(lexer) {
  const line = lexer.nextTokenOf(T.LPAREN).line;
  const exps = [];
  let expRow = parseExps(lexer);
  exps.push(expRow);
  let row = 1;
  const col = expRow.length;
  let isInt = true;
  let isFloat = true;
  let isVar = true;
  if (!checkInt(expRow)) isInt = false;
  if (!checkFloat(expRow)) isFloat = false;
  if (!checkVar(expRow)) isVar = false;
  while (lexer.peekToken().enumToken === T.DCOMMA) {
    lexer.nextToken();
    expRow = parseExps(lexer);
    if (expRow.length !== col) throw new RuntimeException('bad matrix');
    exps.push(expRow);
    ++row;
    if (isInt && !checkInt(expRow)) isInt = false;
    if (isFloat && !checkFloat(expRow)) isFloat = false;
    if (isVar && !checkVar(expRow)) isVar = false;
  }
  const lastLine = lexer.nextTokenOf(T.RPAREN).line;
  // 单行单列退化成一个普通表达式，而不是 1×1 矩阵
  if (row === 1 && col === 1) return exps[0][0];
  if (isInt) {
    const val = exps.map((r) => r.map((e) => e.val));
    return new IntegerMatrixExp(line, lastLine, val);
  }
  if (isFloat) {
    // 原版：FloatExp 取值，IntegerExp 转 double
    const val = exps.map((r) => r.map((e) => (e instanceof FloatExp ? e.val : e.val)));
    return new FloatMatrixExp(line, lastLine, val);
  }
  if (isVar) {
    return new NameMatrixExp(line, lastLine, exps);
  }
  return new MatrixExp(line, lastLine, exps);
}

function checkInt(exps) {
  for (const exp of exps) if (!(exp instanceof IntegerExp)) return false;
  return true;
}

function checkFloat(exps) {
  for (const exp of exps) {
    if (exp instanceof FloatExp || exp instanceof IntegerExp) continue;
    return false;
  }
  return true;
}

function checkVar(exps) {
  for (const exp of exps) if (!(exp instanceof NameExp)) return false;
  return true;
}

function parseExp7(lexer) {
  let exp = parseExp6(lexer);
  while (lexer.peekToken().enumToken === T.OR) {
    const token = lexer.nextToken();
    exp = optimizeLogicalOr(new BinopExp(token.line, token.enumToken, exp, parseExp6(lexer)));
  }
  return exp;
}

function parseExp6(lexer) {
  let exp = parseExp5(lexer);
  while (lexer.peekToken().enumToken === T.AND) {
    const token = lexer.nextToken();
    exp = optimizeLogicalAnd(new BinopExp(token.line, token.enumToken, exp, parseExp5(lexer)));
  }
  return exp;
}

function parseExp5(lexer) {
  let exp = parseExp4(lexer);
  while (isExp5(lexer.peekToken())) {
    const token = lexer.nextToken();
    exp = optimizeArithBinaryOp(new BinopExp(token.line, token.enumToken, exp, parseExp4(lexer)));
  }
  return exp;
}

function parseExp4(lexer) {
  let exp = parseExp3(lexer);
  while (isExp4(lexer.peekToken())) {
    const token = lexer.nextToken();
    exp = optimizeArithBinaryOp(new BinopExp(token.line, token.enumToken, exp, parseExp3(lexer)));
  }
  return exp;
}

function parseExp3(lexer) {
  let exp = parseExp2(lexer);
  while (isExp3(lexer.peekToken())) {
    const token = lexer.nextToken();
    exp = optimizeArithBinaryOp(new BinopExp(token.line, token.enumToken, exp, parseExp2(lexer)));
  }
  return exp;
}

function parseExp2(lexer) {
  if (isExp2(lexer.peekToken())) {
    const token = lexer.nextToken();
    return optimizeUnaryOp(new UnopExp(token.line, token.enumToken, parseExp2(lexer)));
  }
  return parseExp1(lexer);
}

function parseExp1(lexer) {
  let exp = parseExp0(lexer);
  if (lexer.peekToken().enumToken === T.POW) {
    const token = lexer.nextToken();
    exp = optimizeArithBinaryOp(new BinopExp(token.line, token.enumToken, exp, parseExp2(lexer)));
  }
  return exp;
}

function parseExp0(lexer) {
  const et = lexer.peekToken().enumToken;
  if (et === T.LPAREN || et === T.IDENTIFIER) return parseAssignOrFunctionCallExp(lexer);
  if (et === T.NUMBER) return parseNumberExp(lexer);
  throw new RuntimeException('need matrix, function call, assign expression, var, number');
}

function parseNumberExp(lexer) {
  const token = lexer.nextTokenOf(T.NUMBER);
  // 原版用 Float.parseFloat / Integer.parseInt：前者先化成 float32 再提升成 double，
  // 所以 0.1 会变成 0.10000000149011612；后者对非法串与超界都会抛 NumberFormatException。
  // 两者抛出的 NumberFormatException 都是 RuntimeException 子类，会被上面的回溯吞掉，
  // 最终报通用错误 —— 这层"错误被吞"的链路也必须照抄，因此这里不能自己 try/catch。
  if (token.token.includes('.')) return new FloatExp(token.line, javaParseFloat(token.token));
  return new IntegerExp(token.line, javaParseInt(token.token));
}

function isExp5(token) {
  const et = token.enumToken;
  return et === T.LT || et === T.LE || et === T.GT || et === T.GE || et === T.EQ || et === T.NEQ;
}

function isExp4(token) {
  const et = token.enumToken;
  return et === T.ADD || et === T.MINUS || et === T.SUB;
}

function isExp3(token) {
  const et = token.enumToken;
  return et === T.MUL || et === T.DIV || et === T.MOD;
}

function isExp2(token) {
  const et = token.enumToken;
  return et === T.MINUS || et === T.NEG || et === T.NOT;
}
