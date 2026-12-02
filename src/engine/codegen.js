// 逐行移植自 com.isgk.exparticle.util.CodeGen（colorBlock 1.16.5）。
//
// 原版用 ASM 在运行时生成 JVM 字节码。这里换成"编译成闭包树"，语义必须一一对应：
//   * 类型在**编译期**决定，不是运行期；同一个 AST 节点只定型一次（returnType 会写回 AST）。
//   * 局部变量的类型由**首次赋值的右值类型**决定，之后永远按那个类型强转。
//   * 块的最后一条语句按 int 返回（原版 IRETURN），前面的语句求值后丢弃。
//   * 函数调用在编译期按相似度打分挑 java.lang.Math 的重载，运行期只调那个具体重载。
//   * 局部变量在每次 invoke 时是全新的（Java 每次调用新建栈帧），字段才是跨 tick 保留的。

import {
  AssignExp, BinopExp, UnopExp, NameExp, NameMatrixExp, MatrixExp,
  FloatMatrixExp, IntegerMatrixExp, FloatExp, IntegerExp, FunctionCallExp,
} from './expr.js';
import { T } from './lexer.js';
import { RuntimeException, ArithmeticException } from './errors.js';
import {
  matNegInt, matNegFloat,
  matAddIntScalar, matAddFloat, matAddMat,
  matSubIntScalar, matSubFloat, matSubMat,
  matMulIntScalar, matMulFloat, matMulMat,
  matDivIntScalar, matDivFloat,
  matModIntScalar, matModFloat,
  matPow, toNumber, toMatInt, toMatFloat,
  matToIntMatrix, matToFloatMatrix, matrixUtilPow, toInt,
} from './matrix.js';
import { selectOverload, invokeMath, mathReturnTypeCode } from './java_math.js';

/** ParticleStruct 的字段表，顺序与原版 CodeGen.FIELDS 完全一致。 */
export const FIELDS = [
  'PI', 'E', 'x', 'y', 'z', 's1', 's2', 'dis', 't',
  'cr', 'cg', 'cb', 'alpha', 'vx', 'vy', 'vz',
  'cx', 'cy', 'cz', 'dx', 'dy', 'dz', 'ds1', 'ds2', 'ddis', 'age', 'destory',
];

/**
 * 26.3 模组新增的四个属性字段。
 *
 * 它们**不**进 `FIELDS`：那份表是 1.16.5 的 28 字段布局，`test/case_gen.mjs` 拿它当
 * "随机表达式里可用的变量名"和"对拍初始值的键"，改动它会把十万条对拍用例一起改掉。
 * 而这四个字段原版 1.16.5 根本没有，对拍里出现它们本身就是错误用例。
 *
 * 编译器认它们（`FIELD_SET`），运行时容器给初值（`eval.js` 的 `ParticleStruct`），
 * 但既不参与 `snapshot()`，也不进对拍协议。
 */
export const EXTRA_FIELDS = ['size', 'light', 'gravity', 'friction'];

/**
 * 逐颗朝向矩阵 m00..m22（3x3 行主序，默认单位阵）。
 *
 * 与 size/light 那四个同属"26.3 有、1.16.5 没有"的字段，所以走 EXTRA_FIELDS 这条路，
 * 不能塞进 FIELDS —— FIELDS 是对拍协议的 25 字段布局的变量名来源，动它会把
 * test/case_gen.mjs 生成的十万条用例一起改掉。
 *
 * 不补这九个名字的后果不是报错而是**静默失效**：CodeGen.declare 会把它们当局部变量
 * 塞进 __locals，写进去立刻丢，下一 tick 读到的还是 undefined。
 */
export const MATRIX_FIELDS = [
  'm00', 'm01', 'm02',
  'm10', 'm11', 'm12',
  'm20', 'm21', 'm22',
];

const FIELD_SET = new Set([...FIELDS, ...EXTRA_FIELDS, ...MATRIX_FIELDS]);

/** Java 的 int 除法/取余：除数为 0 抛 ArithmeticException（JS 的 / 会得 Infinity，必须拦）。 */
function intDiv(l, r) {
  if (r === 0) throw new ArithmeticException('/ by zero');
  return (l / r) | 0;
}
function intMod(l, r) {
  if (r === 0) throw new ArithmeticException('/ by zero');
  return (l % r) | 0;
}

function opText(op) {
  return op.token === null ? op.name : op.token;
}

/**
 * 类型转换，对应 codeGenTypeTransform。返回 { type, fn }。
 * target === -1 表示恒等（不转换）。
 */
function transform(fn, sourceType, targetType) {
  if (targetType === -1) return { type: sourceType, fn };
  if (sourceType === targetType) return { type: targetType, fn };
  if (targetType === 0) return { type: 0, fn }; // 原版 POP/POP2，只为平衡栈
  const converted = convertValue(fn, sourceType, targetType);
  return { type: targetType, fn: converted };
}

/** convertValue 的闭包版：把 fn 的返回值从 sourceType 转成 targetType。 */
function convertValue(fn, sourceType, targetType) {
  switch (sourceType + '->' + targetType) {
    case '10->7': return (s) => fn(s);
    case '10->12': return (s) => toMatInt(fn(s));
    case '10->13': return (s) => toMatFloat(fn(s));
    case '7->10': return (s) => toInt(fn(s));
    case '7->12': return (s) => toMatInt(toInt(fn(s)));
    case '7->13': return (s) => toMatFloat(fn(s));
    case '12->10': return (s) => toNumber(fn(s), true);
    case '12->7': return (s) => toNumber(fn(s), true);
    case '12->13': return (s) => matToFloatMatrix(fn(s));
    case '13->10': return (s) => toInt(toNumber(fn(s), false));
    case '13->7': return (s) => toNumber(fn(s), false);
    case '13->12': return (s) => matToIntMatrix(fn(s));
    default: throw new RuntimeException('bad type: ' + targetType);
  }
}

/** upwardType：原版只处理纯数值，矩阵一律返回 -1 交给后续矩阵分支。 */
function upwardType(l, r) {
  if (Math.max(l, r) <= 0) throw new RuntimeException('bad type');
  if (l === 10 && r === 10) return 10;
  if ((l === 10 && r === 7) || (l === 7 && r === 10) || (l === 7 && r === 7)) return 7;
  return -1;
}

/** 已编译的一个表达式块，等价于原版动态生成的 CodeGen$XXX 类。 */
export class CompiledBlock {
  constructor(fns, lastType, localCount) {
    this.fns = fns;
    this.lastType = lastType;
    this.localCount = localCount;
    /** 原生 JS 快路径；undefined 表示没编译出来（走闭包树）。 */
    this.fast = undefined;
  }
  /** 对应 invoke(ParticleStruct) 的整块执行，返回最后一条语句的 int 结果。 */
  invoke(s) {
    // 快路径：eval.js 把这一块编译成了原生 JS 函数（见 fastgen.js）。
    // 语义与下面的闭包树逐位相同，只是不再走闭包与 __locals 数组。
    if (this.fast !== undefined) return this.fast(s);
    if (this.localCount > 0) {
      // Java 每次调用都是新栈帧：局部变量从 0 开始。合法表达式必然先赋值后读取，
      // 所以这个重置在语义上等价于"槽位未定义"，只是保证不会跨 tick 泄漏。
      s.__locals = new Array(this.localCount).fill(0);
    }
    let ret = 0;
    for (let i = 0; i < this.fns.length; ++i) ret = this.fns[i](s);
    return this.lastType === 10 || this.lastType === 7 ? (this.lastType === 10 ? (ret | 0) : toInt(ret)) : toInt(ret);
  }
}

/** 编译一整块（原版 codeGenBlock）。局部变量表由整块共享——这正是"首次赋值定型"的来源。 */
export function compileBlock(exps) {
  const cg = new CodeGen();
  const fns = [];
  if (exps.length === 0) return new CompiledBlock(fns, 0, 0);
  // 前 n-1 条按 targetType=0 生成（丢弃返回值），最后一条按 int 返回。
  for (let i = 0; i < exps.length - 1; ++i) fns.push(cg.codeGenExp(exps[i], 0).fn);
  const last = cg.codeGenExp(exps[exps.length - 1], 10);
  fns.push(last.fn);
  return new CompiledBlock(fns, last.type, cg.nextLocal);
}

class CodeGen {
  constructor() {
    /** name -> { type, index }，对应原版 localVars。下标在 JS 里只用来定位槽位。 */
    this.localVars = new Map();
    this.nextLocal = 0;
  }

  addLocalVar(name, type) {
    const index = this.nextLocal++;
    if (type === 7) this.nextLocal += 2; // 原版 double 占两个槽
    this.localVars.set(name, { type, index });
  }

  /** 对应 codeGenStore 里"首次赋值定型"那一半，在编译期调用。 */
  declare(name, type) {
    if (FIELD_SET.has(name)) return;
    if (!this.localVars.has(name)) this.addLocalVar(name, type);
  }

  /** 对应 startSimulation/stopSimulation：不产出字节码，但编译期状态改动照样发生。 */
  simulate(fn) {
    return fn();
  }

  /** 对应 codeGenExp，返回 { type, fn }；type 是压栈类型（即转换之后的类型）。 */
  codeGenExp(exp, targetType) {
    if (exp instanceof IntegerExp) {
      const v = exp.val | 0;
      return transform(() => v, 10, targetType);
    }
    if (exp instanceof FloatExp) {
      const v = exp.val;
      return transform(() => v, 7, targetType);
    }
    if (exp instanceof IntegerMatrixExp) {
      const v = exp.val;
      return transform(() => v, 12, targetType);
    }
    if (exp instanceof FloatMatrixExp) {
      const v = exp.val;
      return transform(() => v, 13, targetType);
    }
    if (exp instanceof MatrixExp) {
      return transform(this.codeGenMatrix(exp.exps), 13, targetType);
    }
    if (exp instanceof UnopExp) {
      const r = this.codeGenUnopExp(exp.op, exp.exp);
      return transform(r.fn, r.type, targetType);
    }
    if (exp instanceof BinopExp) {
      const r = this.codeGenBinopExp(exp);
      return transform(r.fn, r.type, targetType);
    }
    if (exp instanceof NameExp) {
      const r = this.codeGenNameExp(exp.name);
      return transform(r.fn, r.type, targetType);
    }
    if (exp instanceof FunctionCallExp) {
      const r = this.codeGenFunctionCallExp(exp);
      return transform(r.fn, r.type, targetType);
    }
    if (exp instanceof AssignExp) {
      const r = this.codeGenAssignExp(exp.varList, exp.expList, targetType !== 0);
      return transform(r.fn, r.type, targetType);
    }
    // 原版末尾 return 0（未知表达式，正常到不了）。
    return { type: 0, fn: () => 0 };
  }

  /** 表达式矩阵（MatrixExp）：逐元素按 double 求值，整体类型恒 13。 */
  codeGenMatrix(exps) {
    const rows = [];
    for (let i = 0; i < exps.length; ++i) {
      const row = [];
      for (let j = 0; j < exps[i].length; ++j) row.push(this.codeGenExp(exps[i][j], 7).fn);
      rows.push(row);
    }
    return (s) => {
      const out = new Array(rows.length);
      for (let i = 0; i < rows.length; ++i) {
        out[i] = new Array(rows[i].length);
        for (let j = 0; j < rows[i].length; ++j) out[i][j] = rows[i][j](s);
      }
      return out;
    };
  }

  codeGenUnopExp(op, exp) {
    const inner = this.codeGenExp(exp, -1);
    switch (op) {
      case T.NEG:
        switch (inner.type) {
          case 10: return { type: 10, fn: (s) => (-inner.fn(s)) | 0 };
          case 7: return { type: 7, fn: (s) => -inner.fn(s) };
          case 12: return { type: 12, fn: (s) => matNegInt(inner.fn(s)) };
          case 13: return { type: 13, fn: (s) => matNegFloat(inner.fn(s)) };
        }
        throw new RuntimeException('bad type');
      case T.NOT:
        switch (inner.type) {
          case 10: return { type: 10, fn: (s) => (inner.fn(s) === 0 ? 1 : 0) };
          case 7: return { type: 7, fn: (s) => (inner.fn(s) === 0.0 ? 1.0 : 0.0) };
        }
        throw new RuntimeException('bad type');
      default:
        throw new RuntimeException('bad operator: ' + opText(op));
    }
  }

  codeGenBinopExp(exp) {
    // AND / OR 是短路求值，两侧都按 int 处理，结果恒为 int。
    if (exp.op === T.AND) {
      const l = this.codeGenExp(exp.lexp, 10);
      const r = this.codeGenExp(exp.rexp, 10);
      return { type: 10, fn: (s) => (l.fn(s) !== 0 && r.fn(s) !== 0 ? 1 : 0) };
    }
    if (exp.op === T.OR) {
      const l = this.codeGenExp(exp.lexp, 10);
      const r = this.codeGenExp(exp.rexp, 10);
      return { type: 10, fn: (s) => (l.fn(s) !== 0 || r.fn(s) !== 0 ? 1 : 0) };
    }

    // 类型未知时先"模拟"一遍推出向上类型，并写回 AST（原版会持久化这个字段）。
    if (exp.returnType === -1) {
      const lt = this.simulate(() => this.codeGenExp(exp.lexp, -1).type);
      const rt = this.simulate(() => this.codeGenExp(exp.rexp, -1).type);
      exp.returnType = upwardType(lt, rt);
    }

    switch (exp.returnType) {
      case 10: {
        const l = this.codeGenExp(exp.lexp, 10);
        const r = this.codeGenExp(exp.rexp, 10);
        switch (exp.op) {
          case T.ADD: return { type: 10, fn: (s) => (l.fn(s) + r.fn(s)) | 0 };
          case T.SUB: return { type: 10, fn: (s) => (l.fn(s) - r.fn(s)) | 0 };
          case T.MUL: return { type: 10, fn: (s) => Math.imul(l.fn(s), r.fn(s)) };
          case T.DIV: return { type: 10, fn: (s) => intDiv(l.fn(s), r.fn(s)) };
          case T.MOD: return { type: 10, fn: (s) => intMod(l.fn(s), r.fn(s)) };
          // int 的 ^ 走 MatrixUtil.pow(II)D，结果类型是 double（原版如此）。
          case T.POW: return { type: 7, fn: (s) => matrixUtilPow(l.fn(s), r.fn(s)) };
          case T.LT: return { type: 10, fn: (s) => (l.fn(s) < r.fn(s) ? 1 : 0) };
          case T.LE: return { type: 10, fn: (s) => (l.fn(s) <= r.fn(s) ? 1 : 0) };
          case T.GT: return { type: 10, fn: (s) => (l.fn(s) > r.fn(s) ? 1 : 0) };
          case T.GE: return { type: 10, fn: (s) => (l.fn(s) >= r.fn(s) ? 1 : 0) };
          case T.EQ: return { type: 10, fn: (s) => (l.fn(s) === r.fn(s) ? 1 : 0) };
          case T.NEQ: return { type: 10, fn: (s) => (l.fn(s) !== r.fn(s) ? 1 : 0) };
        }
        throw new RuntimeException('bad operator: ' + opText(exp.op));
      }
      case 7: {
        const l = this.codeGenExp(exp.lexp, 7);
        const r = this.codeGenExp(exp.rexp, 7);
        switch (exp.op) {
          case T.ADD: return { type: 7, fn: (s) => l.fn(s) + r.fn(s) };
          case T.SUB: return { type: 7, fn: (s) => l.fn(s) - r.fn(s) };
          case T.MUL: return { type: 7, fn: (s) => l.fn(s) * r.fn(s) };
          case T.DIV: return { type: 7, fn: (s) => l.fn(s) / r.fn(s) };
          case T.MOD: return { type: 7, fn: (s) => l.fn(s) % r.fn(s) };
          case T.POW: return { type: 7, fn: (s) => Math.pow(l.fn(s), r.fn(s)) };
          // DCMPG/DCMPL 的 NaN 语义与 JS 比较运算符一致（NaN 参与时只有 != 为真）。
          case T.LT: return { type: 10, fn: (s) => (l.fn(s) < r.fn(s) ? 1 : 0) };
          case T.LE: return { type: 10, fn: (s) => (l.fn(s) <= r.fn(s) ? 1 : 0) };
          case T.GT: return { type: 10, fn: (s) => (l.fn(s) > r.fn(s) ? 1 : 0) };
          case T.GE: return { type: 10, fn: (s) => (l.fn(s) >= r.fn(s) ? 1 : 0) };
          case T.EQ: return { type: 10, fn: (s) => (l.fn(s) === r.fn(s) ? 1 : 0) };
          case T.NEQ: return { type: 10, fn: (s) => (l.fn(s) !== r.fn(s) ? 1 : 0) };
        }
        throw new RuntimeException('bad operator: ' + opText(exp.op));
      }
    }

    return this.codeGenMatrixBinop(exp);
  }

  /**
   * 矩阵二元运算。原版按 (ltype, rtype) 选 MatrixUtil 的八个重载之一，
   * 这里穷举同样的组合，不合并（合并会改变返回的矩阵类型）。
   */
  codeGenMatrixBinop(exp) {
    const lexp = this.codeGenExp(exp.lexp, -1);
    const rexp = this.codeGenExp(exp.rexp, -1);
    const ltype = lexp.type;
    const rtype = rexp.type;

    let arg1Name = null;
    let returnName = null;
    let returnType = 0;
    switch (ltype) {
      case 12: arg1Name = '[[I'; break;
      case 13: arg1Name = '[[D'; returnName = '[[D'; returnType = 13; break;
      default: throw new RuntimeException('the number must appear on the right side of the matrix');
    }
    let arg2Name = null;
    switch (rtype) {
      case 10: arg2Name = 'I'; break;
      case 7: arg2Name = 'D'; returnName = '[[D'; returnType = 13; break;
      case 12: arg2Name = '[[I'; break;
      case 13: arg2Name = '[[D'; returnName = '[[D'; returnType = 13; break;
      default: throw new RuntimeException('bad type: ' + rtype);
    }
    if (returnName === null) { returnName = '[[I'; returnType = 12; }
    const isIntOut = returnType === 12;
    const isMat2 = arg2Name.startsWith('[[');
    const isInt2 = arg2Name === 'I';

    switch (exp.op) {
      case T.ADD:
        if (isMat2) {
          return { type: returnType, fn: (s) => matAddMat(lexp.fn(s), rexp.fn(s), isIntOut) };
        }
        if (isInt2) {
          return isIntOut
            ? { type: returnType, fn: (s) => matAddIntScalar(lexp.fn(s), rexp.fn(s)) }
            : { type: returnType, fn: (s) => matAddFloat(lexp.fn(s), rexp.fn(s)) };
        }
        return { type: returnType, fn: (s) => matAddFloat(lexp.fn(s), rexp.fn(s)) };
      case T.SUB:
        if (isMat2) {
          return { type: returnType, fn: (s) => matSubMat(lexp.fn(s), rexp.fn(s), isIntOut) };
        }
        if (isInt2) {
          return isIntOut
            ? { type: returnType, fn: (s) => matSubIntScalar(lexp.fn(s), rexp.fn(s)) }
            : { type: returnType, fn: (s) => matSubFloat(lexp.fn(s), rexp.fn(s)) };
        }
        return { type: returnType, fn: (s) => matSubFloat(lexp.fn(s), rexp.fn(s)) };
      case T.MUL:
        if (isMat2) {
          return { type: returnType, fn: (s) => matMulMat(lexp.fn(s), rexp.fn(s), isIntOut) };
        }
        if (isInt2) {
          return isIntOut
            ? { type: returnType, fn: (s) => matMulIntScalar(lexp.fn(s), rexp.fn(s)) }
            : { type: returnType, fn: (s) => matMulFloat(lexp.fn(s), rexp.fn(s)) };
        }
        return { type: returnType, fn: (s) => matMulFloat(lexp.fn(s), rexp.fn(s)) };
      case T.DIV:
        if (isMat2) throw new RuntimeException('bad operator: ' + opText(exp.op));
        return isIntOut
          ? { type: returnType, fn: (s) => matDivIntScalar(lexp.fn(s), rexp.fn(s)) }
          : { type: returnType, fn: (s) => matDivFloat(lexp.fn(s), rexp.fn(s)) };
      case T.MOD:
        if (isMat2) throw new RuntimeException('bad operator: ' + opText(exp.op));
        return isIntOut
          ? { type: returnType, fn: (s) => matModIntScalar(lexp.fn(s), rexp.fn(s)) }
          : { type: returnType, fn: (s) => matModFloat(lexp.fn(s), rexp.fn(s)) };
      case T.POW:
        if (!isInt2) throw new RuntimeException('bad operator: ' + opText(exp.op));
        return { type: returnType, fn: (s) => matPow(lexp.fn(s), rexp.fn(s), isIntOut) };
      default:
        throw new RuntimeException('bad operator: ' + opText(exp.op));
    }
  }

  codeGenNameExp(name) {
    if (FIELD_SET.has(name)) return { type: 7, fn: (s) => s[name] };
    const info = this.localVars.get(name);
    if (info) {
      if (info.type !== 10 && info.type !== 7 && info.type !== 12 && info.type !== 13) {
        throw new RuntimeException('bad type: ' + info.type);
      }
      return { type: info.type, fn: (s) => s.__locals[info.index] };
    }
    throw new RuntimeException('undefine var: ' + name);
  }

  codeGenFunctionCallExp(exp) {
    const name = exp.name;
    const args = exp.args;

    // 1. 先给所有 returnType 未知的实参推类型（结果写回 AST，之后不再重算）。
    for (let i = 0; i < args.length; ++i) {
      if (args[i].returnType !== -1) continue;
      args[i].returnType = this.simulate(() => this.codeGenExp(args[i], -1).type);
    }

    // 2. 按相似度打分挑重载（同分保留先出现的），规则逐字节照抄原版。
    const argTypes = args.map((a) => a.returnType);
    const sel = selectOverload(name, argTypes);
    const method = sel.method;
    const params = method[1];
    const resultType = mathReturnTypeCode(method);

    // 3. 实参按参数类型分别转换后再调用。参数类型码来自 Java 的 Class 对象：
    //    I→10 / D→7 / int[][]→12 / double[][]→13 / Quaterniond→14。
    const PARAM_TYPE = { I: 10, D: 7, A: 12, B: 13, Q: 14 };
    const argFns = new Array(args.length);
    for (let i = 0; i < args.length; ++i) {
      argFns[i] = this.codeGenExp(args[i], PARAM_TYPE[params[i]] ?? 7).fn;
    }
    return {
      type: resultType,
      fn: (s) => {
        const vals = new Array(argFns.length);
        for (let i = 0; i < argFns.length; ++i) vals[i] = argFns[i](s);
        return invokeMath(method, vals);
      },
    };
  }

  codeGenAssignExp(varList, expList, needReturn) {
    const types = new Array(expList.length);
    const rhsFns = new Array(expList.length);
    // 原版先为每个字段目标压 this（无副作用），再从左到右求右值；这里只保留求值顺序。
    for (let i = 0; i < expList.length; ++i) {
      const src = this.codeGenExp(expList[i], -1);
      rhsFns[i] = src.fn;
      types[i] = src.type;
    }
    const lastType = types[types.length - 1];

    // 局部变量的定型发生在右值编译之后、按 varList 逆序遍历——顺序必须一致，
    // 否则 `a=a+1` 这种"右值先引用后定义"的报错时机会不同。
    const stores = [];
    for (let i = varList.length - 1; i >= 0; --i) {
      const target = varList[i];
      if (target instanceof NameExp) {
        this.declare(target.name, types[i]);
        stores.push({ kind: 'name', name: target.name, type: types[i] });
        continue;
      }
      if (!(target instanceof NameMatrixExp)) continue;
      if (types[i] !== 12 && types[i] !== 13) {
        throw new RuntimeException("can't deconstruction number: " + types[i]);
      }
      const elType = types[i] === 12 ? 10 : 7;
      const names = target.names;
      const cells = [];
      for (let j = 0; j < names.length; ++j) {
        for (let k = 0; k < names[j].length; ++k) {
          this.declare(names[j][k].name, elType);
          cells.push({ row: j, col: k, name: names[j][k].name });
        }
      }
      stores.push({ kind: 'matrix', cells, srcType: types[i], elType });
    }

    return {
      type: needReturn ? lastType : 0,
      fn: (s) => {
        const vals = new Array(rhsFns.length);
        for (let i = 0; i < rhsFns.length; ++i) vals[i] = rhsFns[i](s);
        const ret = needReturn ? vals[vals.length - 1] : 0;
        for (let i = 0; i < stores.length; ++i) {
          const st = stores[i];
          const idx = varList.length - 1 - i;
          if (st.kind === 'name') {
            this.writeVar(st.name, st.type, s, vals[idx]);
            continue;
          }
          const mat = vals[idx];
          for (let c = 0; c < st.cells.length; ++c) {
            const cell = st.cells[c];
            this.writeVar(cell.name, st.elType, s, mat[cell.row][cell.col]);
          }
        }
        return needReturn ? ret : 0;
      },
    };
  }

  /**
   * 对应 codeGenStore 的运行期部分：值按已定型的类型转换后写入。
   * 目标类型 7（字段）与 info.type（局部变量）都要先走 codeGenTypeTransform 的
   * "相等即恒等"短路——否则 srcType 与目标相同时会走到 convertValue 的 default 分支报
   * `bad type`。原版是先比 source == target 再分派，这个顺序不能省。
   */
  writeVar(name, srcType, s, value) {
    if (FIELD_SET.has(name)) {
      s[name] = srcType === 7 ? value : convertValue(() => value, srcType, 7)(s);
      return;
    }
    const info = this.localVars.get(name);
    if (!info) throw new RuntimeException('undefine var: ' + name);
    s.__locals[info.index] = srcType === info.type
      ? value
      : convertValue(() => value, srcType, info.type)(s);
  }
}

// 已知差异（两者都只能由原版会崩的程序触发，没有对拍价值）：
//   1. 原版用隐藏局部变量 __RETURN 往返返回值。若同一块内先后出现类型不同的嵌套赋值
//      （如 `a=(b=1.5); c=(d=2)`），__RETURN 按第一次的 double 定型，第二次却按 int 读，
//      真实 JVM 抛 VerifyError，整条指令失败。这里直接返回捕获的值。
//   2. 函数实参落在 long 形参上时，原版按 int/double 压栈去调 `(...J...)`，同样 VerifyError。
//      重载打分会跳过所有含 J 形参的重载，所以正常写法走不到。
