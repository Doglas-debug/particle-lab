// 引擎默认值作用域检查（只读源码文本，不启动游戏）。
//
// 用法：node test/check_engine_scope.mjs
//
// 查五件事：
//   1. EngineParticles 里每个「可变的静态字段」，要么被 captureDefaults() 抄走、再由 restoreDefaults()
//      原样写回，要么在下面的排除名单里并写明理由。以后谁新加一个「生成时继承」的默认值而忘了抄，
//      这里会直接报出来 —— 那种遗漏的表现是「同一条指令，在生成器方块上和面板预览里长得不一样」。
//   2. 面板（EditorScreen）里直接调引擎写接口的方法，只能是白名单里那几个 —— 它们都在默认值作用域里。
//      「两个引擎互相干扰」那一批问题的根因，就是每条滑杆各自去写世界共用的默认值。
//   3. 生成器重铺（LeaseRegistry.runIn）确实套了作用域。
//   4. 「会继承给新粒子」的力场入口，写默认值必须在「场上没有粒子就早退」之前 —— 见下面
//      INHERITED_FORCES 的注释：写晚了的症状是「面板预览里有，写进方块就没了」，而且不报错。
//   5. 每个 spawn* 形状都必须走 create() 生粒子（或转交给另一个这么做的 spawn*）。直接
//      new EngineParticle 会绕过整段继承 —— 分组、亮度增益、表达式、生命周期、力场全都不生效，
//      而且不报错，只是「先调力场再铺点」铺出来的粒子一动不动。
//
// 这是文本检查，不是行为测试：它能挡住「忘了抄」「绕过作用域」这两类回归，
// 但证明不了还原之后的数值真的对 —— 那要进游戏看。
//
// 自测：把环境变量 SCOPE_CHECK_ROOT 指向一份「故意改坏」的源码副本再跑，它必须报错。
// 改了本文件的判定规则之后，先这么验一下，别让一道永远不会红的检查混过去。

import fs from 'node:fs';
import path from 'node:path';

const ROOT = process.env.SCOPE_CHECK_ROOT
  ? path.resolve(process.env.SCOPE_CHECK_ROOT)
  : path.resolve(import.meta.dirname, '..');
const ENGINE = 'mod/src/client/java/com/isgk/pc/client/engine/EngineParticles.java';
const PANEL = 'mod/src/client/java/com/isgk/pc/client/ui/EditorScreen.java';
const LEASE = 'mod/src/client/java/com/isgk/pc/client/LeaseRegistry.java';

const read = (rel) => fs.readFileSync(path.join(ROOT, rel), 'utf8');

/** 去掉注释与字符串字面量：非换行的字符换成空格，行号不变。 */
function strip(src) {
  let out = '';
  let i = 0;
  while (i < src.length) {
    const c = src[i];
    if (c === '/' && src[i + 1] === '/') {
      while (i < src.length && src[i] !== '\n') {
        out += ' ';
        i++;
      }
    } else if (c === '/' && src[i + 1] === '*') {
      i += 2;
      while (i < src.length && !(src[i] === '*' && src[i + 1] === '/')) {
        out += src[i] === '\n' ? '\n' : ' ';
        i++;
      }
      out += '  ';
      i += 2;
    } else if (c === '"' || c === "'") {
      const quote = c;
      out += ' ';
      i++;
      while (i < src.length && src[i] !== quote && src[i] !== '\n') {
        const escaped = src[i] === '\\';
        out += ' ';
        i++;
        if (escaped && i < src.length) {
          out += ' ';
          i++;
        }
      }
      out += ' ';
      i++;
    } else {
      out += c;
      i++;
    }
  }
  return out;
}

// ---------------------------------------------------------------- 排除名单
// 不抄进作用域的可变静态字段。每一条都要写清为什么不抄 —— 写不出理由的，就该抄。
const EXCLUDED = new Map([
  ['sprite', '贴图句柄缓存。贴图是全世界的渲染设置，不是某一份效果的参数'],
  ['spriteKey', '同上（贴图名），外观页滑杆直接读写'],
  ['SPRITE_CANDIDATES', '贴图候选表，是配置不是状态'],
  ['rot4dXw', '四维转角。所有四维形体共用一组在转的角，还原会让旋转跳回去'],
  ['rot4dYw', '同上'],
  ['rot4dZw', '同上'],
  ['rot4dCache', '四维转角的缓存，每帧重算'],
  ['rot4dSpeedMul', '四维转速是全局设置（外观页滑杆直接读写），一份效果改了全都跟着变'],
  ['pulseWave', '脉冲波开关：每帧读的是这个全局量，不是生成时继承，还原了效果就没了'],
  ['viewX', '渲染用的视角位置缓存'],
  ['viewY', '同上'],
  ['viewZ', '同上'],
  ['viewValid', '同上（缓存是否有效）'],
  ['lastCreated', '运行期记录：最近生成的那一颗'],
]);

// 面板里允许直接调引擎写接口的方法。它们都先 EngineDefaults.scope(...) 或只碰自己那一组。
// clearPreviewGroups：关面板时只清预览组，不写任何引擎参数 —— 它跑在作用域外也不会漏状态。
// （作用域的用途是「面板参数别漏进引擎默认值」，清组与参数无关。）
const PANEL_ALLOWED = new Set(['runInOwnGroup', 'touchEngine', 'respawn', 'clearOwnGroup',
    'clearPreviewGroups']);

// 面板里有意写「全世界渲染设置」的调用：不属于某一份效果，不进作用域，也不进参数行。
// 外观页那几个滑杆走的是 EngineParticleRenderState / EngineSprite，不在这条的检查范围内。
const WORLD_WRITES = new Map([
  ['EngineParticles.setRot4dSpeedMul(', '四维转速：所有四维形体共用一组在转的角，一份效果单独设一个值做不到'],
]);

const problems = [];

// ---------------------------------------------------------------- 1. 字段
const engine = strip(read(ENGINE));

// 字段声明：static [final] 类型 名字 = 或 ;。方法头在名字后面跟的是 "("，不会被这条匹配到。
const FIELD_RE = /static\s+(final\s+)?([\w.$]+(?:\s*<[^;{}=()]*>)?(?:\s*\[\s*\])*)\s+(\w+)\s*(=|;)/g;
const mutable = [];
const constants = [];
for (const m of engine.matchAll(FIELD_RE)) {
  (m[1] ? constants : mutable).push(m[3]);
}

const recordBody = /record Defaults\(([\s\S]*?)\)\s*\{/.exec(engine);
const captureBody = /Defaults captureDefaults\(\)\s*\{[\s\S]*?new Defaults\(([\s\S]*?)\);/.exec(engine);
const restoreBody = /void restoreDefaults\(Defaults d\)\s*\{([\s\S]*?)\n {4}\}/.exec(engine);
if (!recordBody || !captureBody || !restoreBody) {
  console.log('✗ 在 EngineParticles.java 里没找齐 Defaults / captureDefaults / restoreDefaults');
  process.exit(1);
}

const split = (text) => text.split(',').map((s) => s.trim()).filter(Boolean);
const components = split(recordBody[1]).map((s) => s.split(/\s+/).pop());
const captured = split(captureBody[1]);
const restored = new Map();
for (const line of restoreBody[1].split('\n')) {
  const m = /^\s*(\w+)\s*=\s*d\.(\w+)\(\);/.exec(line);
  if (m) {
    restored.set(m[1], m[2]);
  }
}

const capturedSet = new Set(captured);
const fieldSet = new Set([...mutable, ...constants]);
for (const name of captured) {
  if (!fieldSet.has(name)) {
    problems.push(`captureDefaults() 抄了 ${name}，但引擎里没有这个字段（名字写错？）`);
  }
}
for (const name of mutable) {
  if (capturedSet.has(name)) {
    continue;
  }
  if (EXCLUDED.has(name)) {
    continue;
  }
  problems.push(`可变的静态字段 ${name} 既没被 captureDefaults() 抄走，也不在排除名单里`);
}
for (const name of EXCLUDED.keys()) {
  if (!mutable.includes(name)) {
    problems.push(`排除名单里的 ${name} 已经不是可变静态字段了，把这一条删掉`);
  }
}
for (const name of components) {
  if (!restored.has(name)) {
    problems.push(`Defaults 里有 ${name}，restoreDefaults() 没把它写回`);
  }
}
for (const [field, component] of restored) {
  if (field !== component) {
    problems.push(`restoreDefaults() 把 ${component} 还给了 ${field}（复制粘贴串行了）`);
  }
}
const missingComponents = mutable.filter((n) => capturedSet.has(n) && !components.includes(n));
for (const name of missingComponents) {
  problems.push(`${name} 出现在 captureDefaults() 的参数里，却不是 Defaults 的成员`);
}

console.log(`可变静态字段 ${mutable.length} 个：抄进作用域 ${mutable.filter((n) => capturedSet.has(n)).length} 个，`
  + `排除 ${mutable.filter((n) => !capturedSet.has(n)).length} 个；常量 ${constants.length} 个不查`);

// ---------------------------------------------------------------- 2. 面板
// 整个文件先去一遍注释：说明文字里也会出现「EngineParticles.clearGroup(null)」这种写法，按行去不掉跨行注释。
const panelLines = strip(read(PANEL)).split('\n');
const panelRaw = read(PANEL).split('\n');
// 方法头：正好缩进 4 格（多一格都不算 —— 方法体里「调用了白名单方法」的那种行不能被当成方法头，
// 否则后面的调用会全被记到白名单方法名下），类型里不能有空格，名字后面是 "("。
// 带初始值的字段（有 "="）另有 panelRaw 那一道挡着。
const METHOD_RE = /^ {4}(?! )(?:(?:public|private|protected|static|synchronized|final) )*(?:[\w.$]+(?:<[^=]*?>)?(?:\[\])*)\s+(\w+)\(/;
const WRITE_RE = /EngineParticles\.(?:apply|set|clear|spawn|reset)\w*\(|EngineDefaults\.push\(/g;
const outside = new Map();
const allowedHits = new Map();
const worldHits = new Map();
panelLines.forEach((line, index) => {
  let rest = line;
  for (const call of WORLD_WRITES.keys()) {
    if (rest.includes(call)) {
      worldHits.set(call, (worldHits.get(call) || 0) + 1);
      rest = rest.split(call).join('');
    }
  }
  WRITE_RE.lastIndex = 0;
  if (!WRITE_RE.test(rest)) {
    return;
  }
  let method = null;
  for (let k = index; k >= 0; k--) {
    const m = METHOD_RE.exec(panelLines[k]);
    if (m && !panelRaw[k].includes('=')) {
      method = m[1];
      break;
    }
  }
  const bucket = PANEL_ALLOWED.has(method) ? allowedHits : outside;
  const key = method == null ? `（第 ${index + 1} 行，没找到所在方法）` : `${method}()`;
  bucket.set(key, (bucket.get(key) || 0) + 1);
});
if (outside.size) {
  for (const [method, count] of outside) {
    problems.push(`EditorScreen.${method} 直接写了引擎（${count} 处），但不在作用域白名单里`);
  }
}
for (const call of WORLD_WRITES.keys()) {
  if (!worldHits.has(call)) {
    problems.push(`「有意写全局」名单里的 ${call} 在面板里已经不存在了，把这一条删掉`);
  }
}
console.log(`面板里直接写引擎的方法：${[...allowedHits.keys()].join('、')}（白名单内）`
  + `；有意写全局：${[...worldHits.keys()].join('、').replace(/EngineParticles\./g, '')}`
  + `；白名单外 ${outside.size} 个`);

// ---------------------------------------------------------------- 3. 租约
const lease = strip(read(LEASE));
const runInAt = lease.indexOf('static void runIn(');
const scopeAt = lease.indexOf('EngineDefaults.scope(', runInAt);
const executeAt = lease.indexOf('CommandBridgeClient.execute(', runInAt);
if (runInAt < 0 || scopeAt < 0 || executeAt < 0 || scopeAt > executeAt) {
  problems.push('LeaseRegistry.runIn 里没有把指令执行包在 EngineDefaults.scope(...) 里');
} else {
  console.log('生成器重铺（LeaseRegistry.runIn）：指令执行在作用域内');
}

// ---------------------------------------------------------------- 4. 力场默认值的写入时机
//
// 力场命令是「先记默认值、再打场上粒子」：新粒子在 create() 里继承默认值，所以面板导出的
// batch 把力场排在铺点之前。那条链上有个很隐蔽的坑 —— 入口先问「场上有没有粒子」，
// 没有就直接 return 0，默认值一个字都没写。此时不报错、不警告（batch 里是静默状态），
// 表现是「面板预览里有涡流，写进方块后没有」，而预览走的是另一条入口（applyVortex），
// 它一直在写默认值 —— 于是两边看起来完全不一致，但没有任何一处报错。
//
// 2026-12-02 就是这么漏的：applyVortexAround 整个方法一次都没写 defVortex*。
const INHERITED_FORCES = new Map([
  ['applyGravity', '重力：create() 里靠 defGravity 继承'],
  ['applyDrag', '阻力：靠 defDrag'],
  ['applyWave', '正弦波：靠 defWaveAccel / defWaveSpeed'],
  ['applyVortex', '涡流（预览路径，轴过每颗自己）：靠 defVortex*'],
  ['applyVortexAround', '涡流（指令路径，轴过 pivot）：靠 defVortex*，就是漏过的那个'],
  ['applyAttractToCenter', '引力点：靠 defAttractStrength（中心不继承，强度要继承）'],
]);

/** 从剥好的源码里切出每个方法的方法体，返回 {name, body, line}。 */
function methodBodies(src) {
  const re = /^ {4}(?:(?:public|private|protected|static|final|synchronized)\s+)+([\w.$<>\[\]]+)\s+(\w+)\s*\(/gm;
  const out = [];
  let m;
  while ((m = re.exec(src))) {
    const open = src.indexOf('{', m.index);
    if (open < 0) {
      continue;
    }
    let depth = 0;
    let i = open;
    for (; i < src.length; i++) {
      if (src[i] === '{') {
        depth++;
      } else if (src[i] === '}') {
        depth--;
        if (depth === 0) {
          break;
        }
      }
    }
    out.push({ name: m[2], body: src.slice(open, i + 1), line: src.slice(0, m.index).split('\n').length });
  }
  return out;
}

const methods = methodBodies(engine);
const byName = new Map();
for (const mm of methods) {
  if (!byName.has(mm.name)) {
    byName.set(mm.name, mm);
  }
}

// 4a 通用：任何方法里的 def* 赋值都必须在第一个 return 之前 —— 写在后面等于「只有开心路径才记」。
const DEF_ASG = /\bdef[A-Z]\w*\s*=/;
for (const mm of methods) {
  const at = mm.body.search(DEF_ASG);
  if (at < 0) {
    continue;
  }
  const ret = mm.body.search(/\breturn\b/);
  if (ret >= 0 && at > ret) {
    problems.push(`${mm.name}()（第 ${mm.line} 行）的默认值赋值在第一个 return 之后 —— `
      + '「场上没粒子」的早退路径就走不到它了');
  }
}

// 4b 名单：会继承的力场入口必须真的写默认值（防「整个方法一次都没写」）。
for (const [name, why] of INHERITED_FORCES) {
  const mm = byName.get(name);
  if (!mm) {
    problems.push(`力场入口 ${name}() 不存在了，把 INHERITED_FORCES 里这一条删掉（${why}）`);
    continue;
  }
  if (mm.body.search(DEF_ASG) < 0) {
    problems.push(`${name}()（第 ${mm.line} 行）没有写任何 def* 默认值 —— ${why}；`
      + '新铺的粒子就继承不到它，表现为「面板预览有、写进方块没有」');
  }
}
console.log(`力场默认值入口 ${INHERITED_FORCES.size} 个：都在早退之前写了默认值；`
  + `写默认值的方法 ${methods.filter((mm) => DEF_ASG.test(mm.body)).length} 个`);

// ---------------------------------------------------------------- 5. 生成形状必须走 create()
//
// 2026-12-02 发现：spawnShell 直接 new EngineParticle(...)，绕过 create() 里那一整段「新粒子继承
// 当前状态」。后果是面板用球壳形状时，力场/表达式/生命周期/亮度增益一条都不生效 —— 而且因为
// applyGravity 之类对「在场粒子」也写一遍，先在场上有一批粒子时又看不出毛病，极难复现。
const SPAWN_RE = /^ {4}public static int (spawn\w+)\s*\(/gm;
const spawnBodies = new Map();
let sm;
while ((sm = SPAWN_RE.exec(engine))) {
  const open = engine.indexOf('{', sm.index);
  let depth = 0;
  let i = open;
  for (; i < engine.length; i++) {
    if (engine[i] === '{') {
      depth++;
    } else if (engine[i] === '}') {
      depth--;
      if (depth === 0) {
        break;
      }
    }
  }
  spawnBodies.set(sm[1], { body: engine.slice(open, i + 1), line: engine.slice(0, sm.index).split('\n').length });
}

/** 这个方法自己会不会产出粒子（直接 create，或转交给另一个产出的 spawn*）。 */
function producesParticles(name, seen = new Set()) {
  const entry = spawnBodies.get(name);
  if (!entry || seen.has(name)) {
    return false;
  }
  seen.add(name);
  if (/\bcreate\(level/.test(entry.body)) {
    return true;
  }
  for (const other of spawnBodies.keys()) {
    if (other !== name && new RegExp(`\\b${other}\\s*\\(`).test(entry.body)) {
      if (producesParticles(other, seen)) {
        return true;
      }
    }
  }
  return false;
}

for (const [name, entry] of spawnBodies) {
  if (/new EngineParticle\s*\(/.test(entry.body)) {
    problems.push(`${name}()（第 ${entry.line} 行）直接 new EngineParticle —— 绕过了 create() 的继承`
      + '（分组、亮度增益、表达式、生命周期、力场全都不生效），改用 create(...)');
  } else if (!producesParticles(name)) {
    problems.push(`${name}()（第 ${entry.line} 行）既没调 create(...)，也没转交给别的 spawn* —— `
      + '确认它到底产不产粒子');
  }
}
console.log(`生成形状 ${spawnBodies.size} 个：都通过 create() 继承新粒子状态（或转交给这么做的）`);

if (problems.length) {
  console.log('');
  for (const p of problems) {
    console.log(`✗ ${p}`);
  }
  console.log(`\n作用域检查失败：${problems.length} 处`);
  process.exit(1);
}
console.log('✓ 作用域检查通过');
