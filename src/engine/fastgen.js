// 把表达式整段编译成一个原生 JS 函数（`new Function`），替代闭包树。
//
// 为什么要有它：闭包树每次 invoke 要把每个节点走一遍闭包、局部变量经
// `s.__locals[i]` 读写、每一步还套一层 convertValue 包装。实测 8.09µs/invoke，
// 而同样语义的原生函数只要 0.58µs（14 倍）。大表达式（800+ 字符、70+ 局部变量）
// 是 15ms/tick 的主要成本，所以值得。
//
// 硬约束：**语义必须与 codegen.js 的闭包树逐位相同**。这里只覆盖
//   数值（int/double）、局部变量、字段读写、比较与逻辑、Math 函数调用
// 这几类；一旦遇到矩阵、解构赋值等结构就返回 null，调用方回落到闭包树。
// 也就是说快路径是可选的加速，不是替代品——回落永远是安全的。
//
// 类型推断规则与 codegen.js 完全一致（含 BinopExp.returnType 写回 AST 的副作用），
// 因为 int/double 的差别决定 `|0` / `Math.imul` / `intDiv` 用不用得上。

import {
  IntegerExp, FloatExp, UnopExp, BinopExp, NameExp, FunctionCallExp, AssignExp,
} from './expr.js';
import { T } from './lexer.js';
import { RuntimeException, ArithmeticException } from './errors.js';
import { selectOverload, mathReturnTypeCode, implOf } from './java_math.js';
import { toInt } from './matrix.js';
import { FIELDS, EXTRA_FIELDS, MATRIX_FIELDS } from './codegen.js';

const FIELD_SET = new Set([...FIELDS, ...EXTRA_FIELDS, ...MATRIX_FIELDS]);

/** 这些名字当局部变量会把生成的 JS 弄坏（`let this=0` 直接 SyntaxError）。 */
// 生成的 JS 源码里，宿主自己的变量一律加 `$` 前缀（$s/$c/$d/$m/$f/$t0…）。
// 表达式语言的标识符只能是 [A-Za-z_][A-Za-z0-9_]*（见 lexer.js 的 isLatter），
// 永远不含 `$`，所以宿主变量与用户变量不可能撞名。这一点不能省：早期版本直接用
// `s` 当参数名，用户写 `s=a/n`（球面自转的表达式里就有）时会撞成
// `SyntaxError: Identifier 's' has already been declared`，整条形状直接编译失败。
const RESERVED = new Set([
  'break', 'case', 'catch', 'class', 'const', 'continue', 'debugger', 'default',
  'delete', 'do', 'else', 'enum', 'export', 'extends', 'false', 'finally', 'for',
  'function', 'if', 'import', 'in', 'instanceof', 'let', 'new', 'null', 'return',
  'static', 'super', 'switch', 'this', 'throw', 'true', 'try', 'typeof', 'var',
  'void', 'while', 'with', 'yield', 'await', 'async', 'arguments', 'eval',
  'undefined', 'NaN', 'Infinity',
]);

function intDiv(l, r) {
  if (r === 0) throw new ArithmeticException('/ by zero');
  return (l / r) | 0;
}
function intMod(l, r) {
  if (r === 0) throw new ArithmeticException('/ by zero');
  return (l % r) | 0;
}

/** 参数类型码（Java Class -> 栈类型），与 codegen.js 的 PARAM_TYPE 同一份。 */
const PARAM_TYPE = { I: 10, D: 7, A: 12, B: 13, Q: 14 };

class Bail extends Error {}

function bail() { throw new Bail('unsupported'); }

/** upwardType，逐字节照抄 codegen.js。 */
function upwardType(l, r) {
  if (Math.max(l, r) <= 0) throw new RuntimeException('bad type');
  if (l === 10 && r === 10) return 10;
  if ((l === 10 && r === 7) || (l === 7 && r === 10) || (l === 7 && r === 7)) return 7;
  return -1;
}

/**
 * 一次构建：产出源码文本的同时维护局部变量表（顺序必须与 codegen 一致，
 * 因为"首次赋值定型"就是按这个顺序发生的）。
 */
class Emitter {
  constructor() {
    this.locals = new Map();
    this.decls = [];
    this.temps = 0;
    this.impls = [];
    this.implIndex = new Map();
  }

  declare(name, type) {
    if (FIELD_SET.has(name)) return;
    if (this.locals.has(name)) return;
    if (RESERVED.has(name)) bail();
    if (type !== 10 && type !== 7) bail();
    this.locals.set(name, { type });
    this.decls.push('let ' + name + '=' + (type === 10 ? '0' : '0.0') + ';');
  }

  /**
   * 临时量。**声明必须放在函数顶部**：它会在表达式中间被赋值（见 assign），
   * 而 `let t=...;` 这种语句不能出现在表达式内部。函数作用域下不影响语义。
   */
  temp() {
    const name = '$t' + (this.temps++);
    this.decls.push('let ' + name + '=0;');
    return name;
  }

  /** 取一个 Math 实现的编号（同一个函数只占一个槽）。 */
  implSlot(fn) {
    const key = fn.name + '#' + this.impls.indexOf(fn);
    let idx = this.implIndex.get(key);
    if (idx === undefined) {
      idx = this.impls.length;
      this.impls.push(fn);
      this.implIndex.set(key, idx);
    }
    return idx;
  }

  /** transform + convertValue 的数值部分。target 为 -1/0 时是恒等。 */
  conv(r, target) {
    if (target === -1 || target === 0 || target === r.type) return r;
    const pair = r.type + '->' + target;
    if (pair === '10->7') return { type: 7, src: r.src };
    if (pair === '7->10') return { type: 10, src: '$c(' + r.src + ')' };
    bail();
  }

  exp(exp, target) {
    const raw = this.raw(exp, target);
    return this.conv(raw, target === 0 ? -1 : target);
  }

  raw(exp, target) {
    if (exp instanceof IntegerExp) return { type: 10, src: '(' + (exp.val | 0) + ')' };
    if (exp instanceof FloatExp) {
      // Java 的 double 字面量原样打印；用 toString 保证 1.0 不会变成 1
      const v = exp.val;
      return { type: 7, src: '(' + (Number.isFinite(v) ? String(v) : '(0/0)') + ')' };
    }
    if (exp instanceof UnopExp) return this.unop(exp);
    if (exp instanceof BinopExp) return this.binop(exp);
    if (exp instanceof NameExp) return this.name(exp.name);
    if (exp instanceof FunctionCallExp) return this.call(exp);
    if (exp instanceof AssignExp) return this.assign(exp.varList, exp.expList, target !== 0);
    bail();
  }

  unop(exp) {
    const inner = this.exp(exp.exp, -1);
    if (exp.op === T.NEG) {
      if (inner.type === 10) return { type: 10, src: '(-' + inner.src + '|0)' };
      if (inner.type === 7) return { type: 7, src: '(-' + inner.src + ')' };
      bail();
    }
    if (exp.op === T.NOT) {
      if (inner.type === 10) return { type: 10, src: '(' + inner.src + '===0?1:0)' };
      if (inner.type === 7) return { type: 7, src: '(' + inner.src + '===0.0?1.0:0.0)' };
      bail();
    }
    throw new RuntimeException('bad operator: ' + (exp.op.token === null ? exp.op.name : exp.op.token));
  }

  binop(exp) {
    if (exp.op === T.AND) {
      const l = this.exp(exp.lexp, 10);
      const r = this.exp(exp.rexp, 10);
      return { type: 10, src: '(' + l.src + '!==0&&' + r.src + '!==0?1:0)' };
    }
    if (exp.op === T.OR) {
      const l = this.exp(exp.lexp, 10);
      const r = this.exp(exp.rexp, 10);
      return { type: 10, src: '(' + l.src + '!==0||' + r.src + '!==0?1:0)' };
    }
    if (exp.returnType === -1) {
      const lt = this.exp(exp.lexp, -1).type;
      const rt = this.exp(exp.rexp, -1).type;
      exp.returnType = upwardType(lt, rt);
    }
    const rt = exp.returnType;
    if (rt === 10) {
      const l = this.exp(exp.lexp, 10);
      const r = this.exp(exp.rexp, 10);
      const a = l.src;
      const b = r.src;
      switch (exp.op) {
        case T.ADD: return { type: 10, src: '((' + a + '+' + b + ')|0)' };
        case T.SUB: return { type: 10, src: '((' + a + '-' + b + ')|0)' };
        case T.MUL: return { type: 10, src: '(Math.imul(' + a + ',' + b + '))' };
        case T.DIV: return { type: 10, src: '$d(' + a + ',' + b + ')' };
        case T.MOD: return { type: 10, src: '$m(' + a + ',' + b + ')' };
        // int 的 ^ 走 MatrixUtil.pow(II)D，结果类型是 double（原版如此）。
        case T.POW: return { type: 7, src: '(Math.pow(' + a + ',' + b + '))' };
        case T.LT: return { type: 10, src: '(' + a + '<' + b + '?1:0)' };
        case T.LE: return { type: 10, src: '(' + a + '<=' + b + '?1:0)' };
        case T.GT: return { type: 10, src: '(' + a + '>' + b + '?1:0)' };
        case T.GE: return { type: 10, src: '(' + a + '>=' + b + '?1:0)' };
        case T.EQ: return { type: 10, src: '(' + a + '===' + b + '?1:0)' };
        case T.NEQ: return { type: 10, src: '(' + a + '!==' + b + '?1:0)' };
      }
      throw new RuntimeException('bad operator: ' + (exp.op.token === null ? exp.op.name : exp.op.token));
    }
    if (rt === 7) {
      const l = this.exp(exp.lexp, 7);
      const r = this.exp(exp.rexp, 7);
      const a = l.src;
      const b = r.src;
      switch (exp.op) {
        case T.ADD: return { type: 7, src: '(' + a + '+' + b + ')' };
        case T.SUB: return { type: 7, src: '(' + a + '-' + b + ')' };
        case T.MUL: return { type: 7, src: '(' + a + '*' + b + ')' };
        case T.DIV: return { type: 7, src: '(' + a + '/' + b + ')' };
        case T.MOD: return { type: 7, src: '(' + a + '%' + b + ')' };
        case T.POW: return { type: 7, src: '(Math.pow(' + a + ',' + b + '))' };
        case T.LT: return { type: 10, src: '(' + a + '<' + b + '?1:0)' };
        case T.LE: return { type: 10, src: '(' + a + '<=' + b + '?1:0)' };
        case T.GT: return { type: 10, src: '(' + a + '>' + b + '?1:0)' };
        case T.GE: return { type: 10, src: '(' + a + '>=' + b + '?1:0)' };
        case T.EQ: return { type: 10, src: '(' + a + '===' + b + '?1:0)' };
        case T.NEQ: return { type: 10, src: '(' + a + '!==' + b + '?1:0)' };
      }
      throw new RuntimeException('bad operator: ' + (exp.op.token === null ? exp.op.name : exp.op.token));
    }
    // 矩阵：交给闭包树
    bail();
  }

  name(nm) {
    if (FIELD_SET.has(nm)) return { type: 7, src: '$s.' + nm };
    const info = this.locals.get(nm);
    if (info) {
      if (info.type !== 10 && info.type !== 7) throw new RuntimeException('bad type: ' + info.type);
      return { type: info.type, src: nm };
    }
    throw new RuntimeException('undefine var: ' + nm);
  }

  call(exp) {
    const args = exp.args;
    for (let i = 0; i < args.length; ++i) {
      if (args[i].returnType !== -1) continue;
      args[i].returnType = this.exp(args[i], -1).type;
    }
    const argTypes = args.map((a) => a.returnType);
    const sel = selectOverload(exp.name, argTypes);
    const method = sel.method;
    const params = method[1];
    const resultType = mathReturnTypeCode(method);
    const impl = implOf(method);
    if (!impl) bail();
    const slot = this.implSlot(impl);
    const argSrc = new Array(args.length);
    for (let i = 0; i < args.length; ++i) {
      const want = PARAM_TYPE[params[i]];
      if (want === undefined) bail();
      argSrc[i] = this.exp(args[i], want).src;
    }
    const ret = method[2];
    let callSrc = '$f[' + slot + '](' + argSrc.join(',') + ')';
    // invokeMath 的返回处理：J -> toInt、I -> |0、其余原样。
    if (ret === 'J') callSrc = '$c(' + callSrc + ')';
    else if (ret === 'I') callSrc = '(' + callSrc + '|0)';
    else if (ret === 'A' || ret === 'B' || ret === 'Q') bail();
    return { type: resultType, src: callSrc };
  }

  assign(varList, expList, needReturn) {
    // 全部右值先求值（带副作用），再按 varList 逆序落盘 —— 与 codegen 一致。
    const raws = new Array(expList.length);
    const types = new Array(expList.length);
    for (let i = 0; i < expList.length; ++i) {
      const r = this.exp(expList[i], -1);
      raws[i] = r.src;
      types[i] = r.type;
    }
    const lastType = types[types.length - 1];
    const stores = [];
    for (let i = varList.length - 1; i >= 0; --i) {
      const tg = varList[i];
      if (!(tg instanceof NameExp)) bail(); // 解构赋值走闭包树
      this.declare(tg.name, types[i]);
      stores.push({ name: tg.name, type: types[i], idx: i });
    }
    // 右值一律先落临时量：同一个右值既可能被存进多个目标，也可能还要作为
    // 整个赋值表达式的值返回，直接复用源码会让副作用执行两遍。
    const lines = [];
    const tmps = new Array(expList.length);
    for (let i = 0; i < expList.length; ++i) {
      const t = this.temp();
      lines.push(t + '=' + this.conv({ type: types[i], src: raws[i] }, types[i]).src);
      tmps[i] = t;
    }
    for (let i = 0; i < stores.length; ++i) {
      const st = stores[i];
      let v = tmps[st.idx];
      const targetType = FIELD_SET.has(st.name) ? 7 : this.locals.get(st.name).type;
      const srcType = types[st.idx];
      if (targetType !== srcType) {
        if (srcType === 10 && targetType === 7) { /* 恒等 */ }
        else if (srcType === 7 && targetType === 10) v = '$c(' + v + ')';
        else bail();
      }
      lines.push((FIELD_SET.has(st.name) ? '$s.' + st.name : st.name) + '=' + v);
    }
    // 逗号表达式：左到右求值，返回最后一个值。语句位置补一个 `0` 占位。
    const src = '(' + lines.join(',') + (needReturn ? ',' + tmps[tmps.length - 1] : '') + ')';
    return { type: needReturn ? lastType : 0, src };
  }
}

/** 把一段语句列表编译成 `new Function`。任何不支持的结构返回 null。 */
export function buildFastBlock(exps) {
  if (!exps || exps.length === 0) return null;
  const em = new Emitter();
  try {
    const stmts = [];
    for (let i = 0; i < exps.length - 1; ++i) {
      const r = em.exp(exps[i], 0);
      stmts.push(r.src + ';');
    }
    const lastExp = exps[exps.length - 1];
    const last = em.exp(lastExp, 10);
    const body = em.decls.join('') + stmts.join('') + 'return (' + last.src + ')|0;';
    // eslint-disable-next-line no-new-func
    const fn = new Function('$s', '$c', '$d', '$m', '$f', body);
    const impls = em.impls;
    return function fastInvoke(s) {
      return fn(s, toInt, intDiv, intMod, impls);
    };
  } catch (e) {
    if (e instanceof Bail) return null;
    // 编译期错误（undefine var / bad type / function not found）不是"不支持"，
    // 而是这条表达式本来就该报错 —— 抛回给调用方，与闭包树同样的错误串。
    throw e;
  }
}
