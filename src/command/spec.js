// 指令规格表：把 `spec.generated.json`（由 tools/extract_cmd_spec.py 从反编译源码机械提取）
// 升格成运行时可直接用的描述符。
//
// 这里唯一的"手工知识"是每种 ArgumentType 的解析规则——它来自
// `_research/decomp/full/com/isgk/exparticle/command/argument/*.java` 与
// brigadier-1.1.8 的 StringArgumentType / DoubleArgumentType / IntegerArgumentType。
// 除此之外（有哪些子命令、参数名、参数顺序、默认值、可执行位、补全建议）全部来自
// 生成文件，所以模组升级后只要重跑提取器、看 diff 即可，不需要改这个文件。

import GEN from './spec.generated.json' with { type: 'json' };

// ---------------------------------------------------------------------------
// 1. ArgumentType 识别
// ---------------------------------------------------------------------------

const RE_INT = /^SuggestIntegerArgumentType\.integer\(\s*(.+?)\s*,\s*(.+?)\s*,\s*(.+?)\s*\)$/;
const RE_DBL = /^SuggestDoubleArgumentType\.doubleArg\(\s*([^,]+?)\s*,\s*([^,]+?)\s*,\s*([^,]+?)\s*\)$/;
const RE_SUGGEST = /^SuggestArgumentType\.argument\(\s*StringArgumentType\.string\(\)\s*,\s*new String\[\]\{(.*)\}\s*\)$/s;

/** 把生成文件里的 Java 表达式还原成结构化描述符。 */
export function describeType(typeExpr) {
  const t = typeExpr.replace(/\s+/g, ' ').trim();

  switch (t) {
    // ArgumentTypes.resource(Registry.PARTICLE_TYPE) —— 粒子 id
    case 'class_2223.method_9417()':
      return { kind: 'particle' };
    // Vec3ArgumentType.vec3() —— 支持 ~ 与 ^ 相对坐标
    case 'class_2277.method_9737()':
      return { kind: 'vec3' };
    case 'Color4ArgumentType.color4()':
      return { kind: 'color4' };
    case 'Speed3ArgumentType.speed3()':
      return { kind: 'speed3' };
    case 'Range3ArgumentType.range3()':
      return { kind: 'range3' };
    case 'RotateArgumentType.rotate()':
      return { kind: 'rotate' };
    case 'FlipArgumentType.flip()':
      return { kind: 'flip', choices: ['not', 'horizontally', 'vertical'] };
    case 'GroupChangeTypeArgumentType.type()':
      return { kind: 'groupchange', choices: ['parameter', 'speedexpression'] };
    case 'StringArgumentType.string()':
      return { kind: 'string' };
  }

  let m = RE_INT.exec(t);
  if (m) return { kind: 'integer', min: parseJavaNumber(m[1]), max: parseJavaNumber(m[2]), def: parseJavaNumber(m[3]) };

  m = RE_DBL.exec(t);
  if (m) {
    return {
      kind: 'double',
      min: parseJavaNumber(m[1]),
      max: parseJavaNumber(m[2]),
      def: parseJavaNumber(m[3]),
    };
  }

  m = RE_SUGGEST.exec(t);
  if (m) return { kind: 'string', suggests: parseSuggestArray(m[1]) };

  throw new Error('未识别的 ArgumentType: ' + t);
}

/** `Math.ulp(0.0f)` → 1.401298464324817e-45；`Double.MAX_VALUE` → 1.7976931348623157e308。 */
function parseJavaNumber(src) {
  const s = src.trim();
  if (s === 'Double.MAX_VALUE') return Number.MAX_VALUE;
  if (s === 'Double.MIN_VALUE') return Number.MIN_VALUE;
  if (s === 'Integer.MAX_VALUE') return 2147483647;
  if (s === 'Integer.MIN_VALUE') return -2147483648;
  const m = /^Math\.ulp\(\s*([\d.]+)[fFdD]?\s*\)$/.exec(s);
  if (m) {
    // Java: Math.ulp(float) 是 float 的 ulp；`Math.ulp(0.0f)` = Float.MIN_VALUE = 1.4e-45
    return Number(m[1]) === 0 ? 1.401298464324817e-45 : Number(m[1]) * Number.EPSILON;
  }
  const n = Number(s.replace(/[dDfFlL]$/, ''));
  if (Number.isNaN(n)) throw new Error('不是数字字面量: ' + s);
  return n;
}

/** `"null", "\"vy=0.1\""` → ['null', '"vy=0.1"']。注意这里是 Java 源码里的转义，要还原两层。 */
function parseSuggestArray(src) {
  const arr = [];
  const re = /"((?:[^"\\]|\\.)*)"/g;
  let m;
  while ((m = re.exec(src)) !== null) arr.push(unescapeJava(m[1]));
  return arr;
}

function unescapeJava(s) {
  let out = '';
  for (let i = 0; i < s.length; i++) {
    const c = s[i];
    if (c !== '\\') { out += c; continue; }
    const n = s[++i];
    if (n === 'n') out += '\n';
    else if (n === 't') out += '\t';
    else if (n === 'r') out += '\r';
    else if (n === '"') out += '"';
    else if (n === "'") out += "'";
    else if (n === '\\') out += '\\';
    else out += n;
  }
  return out;
}

// ---------------------------------------------------------------------------
// 2. 把「扁平参数链」拆成分支树
// ---------------------------------------------------------------------------
//
// 生成文件里 group 的两条分支被拼在一条链里：
//   [<remove>*, group, expression, pos, <change>*, type*, group*, expression, conditionalExpression, pos]
// 嵌套字面量（有 `literal` 字段、没有 `name`）就是分支点，从它开始后续参数属于新分支。

function buildBranches(basePath, args, baseExecutes) {
  const branches = [{ path: basePath.slice(), args: [], executes: baseExecutes }];
  let cur = branches[0];

  for (const a of args) {
    if (a.name === undefined) {
      // 嵌套字面量（group 的 remove / change）＝ 新分支的开始。
      cur = { path: basePath.concat(a.literal), args: [], executes: a.executes };
      branches.push(cur);
      continue;
    }
    const type = describeType(a.typeExpr);
    // `SuggestArgumentType.argument(..., suggests)` 里的形参必须已经被代入实参；
    // 若还是空建议，说明提取器漏了 fill_type_exprs，宁可炸也不要静默给个空建议表。
    if (a.typeExpr.includes('SuggestArgumentType') && type.suggests === undefined) {
      throw new Error(`参数 ${basePath.join(' ')}.${a.name} 的补全建议未解析出来: ${a.typeExpr}`);
    }
    cur.args.push({
      name: a.name,
      typeExpr: a.typeExpr,
      type,
      executes: a.executes,
    });
  }

  for (const b of branches) {
    // required：第一个 executes === true 之前的参数都必填（Brigadier 的链式 then
    // 里，只有挂了 executes 的节点才是可停止点，之前的全是必填）。
    let seenExecutable = false;
    for (const a of b.args) {
      a.required = !seenExecutable;
      if (a.executes) seenExecutable = true;
    }
    b.minArgs = b.args.filter((a) => a.required).length;
    b.maxArgs = b.args.length;
  }

  return branches;
}

function buildCommands() {
  const commands = [];
  for (const [key, spec] of Object.entries(GEN)) {
    if (key === 'root') continue; // 根只有 `particleex` 一个字面量，不承载参数
    for (const e of spec.entries || []) {
      const base = ['particleex', e.literal];
      for (const b of buildBranches(base, e.args || [], e.executes)) {
        // 纯字面量（group）本身不承载参数，只有它的子分支算命令；
        // 其余分支（normal/image/...）自己就是完整命令。
        if (b.args.length === 0 && b.path.length > 2) b.pureLiteral = true;
        commands.push(b);
      }
    }
  }
  return commands;
}

export const COMMANDS = buildCommands();

/** 列出所有子命令路径（调试 / 文档用）。 */
export function allPaths() {
  return COMMANDS.map((c) => c.path.join(' '));
}

/** 按字面量前缀找分支；`['particleex','image']` 会命中 image 的唯一一条。 */
export function candidatesAfterPrefix(prefix) {
  return COMMANDS.filter((c) => {
    if (c.path.length !== prefix.length) return false;
    for (let i = 0; i < prefix.length; i++) if (c.path[i] !== prefix[i]) return false;
    return true;
  });
}

export function branchByPath(path) {
  const list = candidatesAfterPrefix(path);
  if (list.length !== 1) {
    throw new Error(`路径 ${path.join(' ')} 命中 ${list.length} 个分支`);
  }
  return list[0];
}

// ---------------------------------------------------------------------------
// 3. 字面量 trie（parser 用它做最长字面量匹配）
// ---------------------------------------------------------------------------
//
// `particleex group` 本身就是一条分支（不能执行），它下面还挂着 remove / change
// 两条子分支。光用「路径等长比较」分不出该停在哪一层，所以按字面量建树边走边匹配。

export function buildTrie() {
  const root = { children: new Map(), branch: null };
  for (const c of COMMANDS) {
    let n = root;
    for (const lit of c.path) {
      let child = n.children.get(lit);
      if (!child) {
        child = { children: new Map(), branch: null };
        n.children.set(lit, child);
      }
      n = child;
    }
    n.branch = c;
  }
  return root;
}

export const TRIE = buildTrie();
