// 从一条 particlex 指令反推它是哪个造型。
//
// 为什么要反推而不是存字段：场景文档（src/scene/scene.js）里一条事件只有
// `{tick, command}`，指令是唯一真值。加一个 `shapeId` 字段会立刻引入第二个真值——
// 用户改了指令里的参数、甚至整段重写，字段还指着老形状，到时候没人知道该信哪个。
// 指令本身已经带着形状的全部信息，只是藏在表达式里，所以这里把它读出来。
//
// 怎么读：形状的表达式（指令里带引号的字符串）由若干条 `;` 分隔的语句组成。
// 把每条语句里的数字抹成 `#`、去空白，就得到与参数无关的「语句形状」：
//   `x=rad*cos(a)` 这类句子的结构不随滑杆变化，只有数字变。
//
// 只用「整个形状的语句集」不够——球面和球壳共享大半语句（球壳 = 球面 + 一层
// 厚度噪声），球面的指令是球壳的子集，按整集匹配会把球壳认成球面。所以先算
// **每个形状独有的语句**（在整个库里只出现在它一个形状档案里的那些），用独有
// 语句的命中比例当分数。独有语句是判定形状身份的真正证据，共享的是背景。
//
// 「档案」要覆盖结构分支：螺旋线在 strands=1 时是一条线，strands>1 时才多出
// `st=floor(...)` 那几行；只拿默认参数建档案，用户一拖股数就认不出来了（实测
// 真实滑杆范围 5400 例里 5.6% 认不出）。所以档案 = 默认值 + 每个下拉选项 +
// 几个会换代码分支的数值参数（strands/turns/depth/rings/arms/petals/sides/mode）
// 的并集。
//
// 实测（18 形状 × 每形状 300 组真实滑杆范围内的随机参数 + 随机三轴倾斜 = 5400 例）：
// 全部认对，认错 0，认不出 0。手写的自由指令最高只到 0.36，阈值取 0.75。
//
// 曾经试过「按前缀匹配」：第一版拿生成表达式的前 40 个字符做指纹，倾斜之后前缀
// 被 `_ox=...` 顶掉，54 例错 22 例。前缀不是稳定量。

import { SHAPES, buildShapeCommand, defaultValues } from './shapes.js';

/** 抹掉数字与空白：`s2=acos(1-2*u)` → `s#=acos(#-#*u)`。 */
function normalize(stmt) {
  return stmt.replace(/-?\d+(?:\.\d+)?/g, '#').replace(/\s+/g, '');
}

/**
 * 一条指令里所有「表达式字符串」的语句集合。
 *
 * 为什么不是只取第一个引号串：场景存档里的指令是 `printCommand(parseCommand(x))`
 * 规范化过的，**每个参数都会被重新加引号**——`minecraft:end_rod` 变成
 * `"minecraft:end_rod"`，于是第一个引号串成了粒子 id，不是生成表达式。
 * 直接取第一个引号串在真实场景里 0/72 全认不出（实测）。
 *
 * 所以取全部引号串的并集，但只收含 `=` 的语句（粒子 id、`null` 这类不含等号的
 * 自然被滤掉）。带的表达式（波幅、银河的流入速度）也一并进来，不影响判定。
 */
function statementSet(command) {
  const out = new Set();
  for (const m of String(command).matchAll(/"([^"]*)"/g)) {
    for (const stmt of m[1].split(';')) {
      const s = normalize(stmt);
      if (s && s.includes('=')) out.add(s);
    }
  }
  return out;
}

/** 会换代码分支的数值参数：取 1、2、5 和默认值的 3 倍各生一份。 */
const BRANCH_KEYS = ['strands', 'turns', 'depth', 'rings', 'arms', 'petals', 'sides', 'mode'];

/**
 * 一个形状要进档案的全部参数组合。
 *
 * 下拉选项一个不落；数值分支参数在几个代表值上各来一份。取并集之后，用户无论
 * 落在哪个分支，他的语句都能在档案里找到对应的一条。
 */
function variantsOf(shape) {
  const baseValues = defaultValues(shape);
  const out = [baseValues];
  for (const spec of shape.params || []) {
    const key = spec.key;
    if (!(key in baseValues) || !Array.isArray(spec.options)) continue;
    for (const opt of spec.options) {
      // options 是 [值, 显示名] 的二元组（web/shape_ui.js:369），不是 {value,label}。
      const value = Array.isArray(opt) ? opt[0] : (opt && typeof opt === 'object' ? (opt.value ?? opt.id) : opt);
      if (value !== undefined) out.push({ ...baseValues, [key]: value });
    }
  }
  for (const key of BRANCH_KEYS) {
    const current = baseValues[key];
    if (typeof current !== 'number') continue;
    for (const value of [1, 2, 5, Math.round(current * 3)]) {
      if (value !== current && value > 0) out.push({ ...baseValues, [key]: value });
    }
  }
  return out;
}

/** { unions: shapeId → 全部语句，core: shapeId → 独有语句 }。形状库是静态的，建一次。 */
let table = null;

function profiles() {
  if (table) return table;
  const unions = new Map();
  const variants = new Map();
  for (const shape of SHAPES) {
    const union = new Set();
    const perVariant = [];
    for (const values of variantsOf(shape)) {
      // 某个边界组合生成失败就跳过它——档案是并集，少一组不影响其它分支。
      try {
        const set = statementSet(buildShapeCommand(shape.id, values).command);
        for (const stmt of set) union.add(stmt);
        perVariant.push(set);
      } catch { /* 见上 */ }
    }
    unions.set(shape.id, union);
    variants.set(shape.id, perVariant);
  }
  // 每条语句在几个形状的档案里出现。只出现一次的就是这个形状的独有证据。
  const df = new Map();
  for (const set of unions.values()) for (const stmt of set) df.set(stmt, (df.get(stmt) || 0) + 1);
  const core = new Map();
  for (const [id, set] of unions) core.set(id, new Set([...set].filter((stmt) => df.get(stmt) === 1)));
  table = { unions, core, variants };
  return table;
}

/** 候选集合里命中了基准集合的多大比例。 */
function coverage(baseSet, candidate) {
  if (baseSet.size === 0) return 0;
  let hit = 0;
  for (const stmt of baseSet) if (candidate.has(stmt)) hit++;
  return hit / baseSet.size;
}

const MIN_SCORE = 0.75;
/** 认过的指令。值为 null 的（认不出来）也要缓存，否则手写指令每次都要重算。 */
const HITS = new Map();
const HIT_CACHE_MAX = 2000;
/** 没有独有语句的形状（球面：它的每句话球壳都有）退回整集匹配，打折避免压过有证据的。 */
const FALLBACK = 0.9;

/**
 * 一个形状的分数：取「该形状某个变体档里的独有语句」命中最多的那一档。
 *
 * 为什么按变体分档而不是把独有语句全堆在一起算：螺旋线 strands>1 时会多出
 * 六句 `st=floor(...)` 之类的东西，那些语句在别的形状里确实没有（所以算独有），
 * 但 strands=1 的螺旋线根本不含它们。把 9 条独有语句堆在一起、拿 strands=1 的
 * 指令去匹配，覆盖率只有 3/9=0.67，反而认不出——默认的螺旋线就丢了（实测）。
 * 按变体分档后，strands=1 的候选只跟 strands=1 那一档比，覆盖率 1.0。
 *
 * 变体档里没有独有语句的形状（球面：它的每句话球壳都有）退回整集覆盖率，
 * 打折免得压过有独有证据的候选。
 */
function scoreOf(id, candidate) {
  const { unions, core, variants } = profiles();
  const coreSet = core.get(id);
  let best = 0;
  if (coreSet.size > 0) {
    for (const set of variants.get(id) || []) {
      const local = new Set([...set].filter((stmt) => coreSet.has(stmt)));
      if (local.size === 0) continue;
      const score = coverage(local, candidate);
      if (score > best) best = score;
    }
  }
  if (best > 0) return best;
  // 没有独有语句可依（球面这类整库共享的），退回「跟最接近的那个变体档比」。
  // 不拿全部变体的并集比：球面有若干分布/填充分支互斥，并集里永远有候选碰不到的
  // 语句，拿并集比会把每一条球面都算成 0.5 上下（实测 145/5400 认不出，全是球面）。
  for (const set of variants.get(id) || []) {
    const score = coverage(set, candidate) * FALLBACK;
    if (score > best) best = score;
  }
  return best;
}

/**
 * 认指令属于哪个形状。
 *
 * @param {string} command particlex 指令原文
 * @returns {{id: string, name: string, family: string, score: number}|null}
 *   认不出来（手写指令、空串、形状库之外的东西）返回 null。
 */
export function identifyShape(command) {
  if (!command) return null;
  // 事件列表每次重绘都要认一遍全部事件，同一个命令会被反复问。认一次约 0.04ms，
  // 两百条事件一屏就是 8ms，点一下选中就重绘一次——缓存按命令原文记，够了。
  // 形状库是静态的，缓存不会过期；满了整体清掉，不做精细淘汰。
  const cached = HITS.get(command);
  if (cached !== undefined) return cached;
  const result = identify(command);
  if (HITS.size >= HIT_CACHE_MAX) HITS.clear();
  HITS.set(command, result);
  return result;
}

function identify(command) {
  const candidate = statementSet(command);
  if (candidate.size === 0) return null;
  let bestId = null;
  let bestScore = 0;
  for (const shape of SHAPES) {
    const score = scoreOf(shape.id, candidate);
    if (score > bestScore) { bestScore = score; bestId = shape.id; }
  }
  if (!bestId || bestScore < MIN_SCORE) return null;
  const shape = SHAPES.find((s) => s.id === bestId);
  if (!shape) return null;
  return { id: shape.id, name: shape.name, family: shape.family || 'basic', score: bestScore };
}
