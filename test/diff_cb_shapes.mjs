// 造型库 JS / Java 对拍：web/shapes.js 与 mod 里的 ParameterShapes（Java）必须拼出同一条指令。
//
// 用法：
//   node test/diff_cb_shapes.mjs                   # 每个形状：默认 1 组 + 全最小 / 全最大各 1 组 + 随机 100 组
//   node test/diff_cb_shapes.mjs --per-shape 500   # 多生成一些随机用例
//   node test/diff_cb_shapes.mjs --seed 7          # 换一批随机数（默认 20261128）
//
// 比两样东西：
//   1. 参数表——两边的形状顺序，每个形状的参数（键、范围、步长、选项、默认值），通用参数的默认值。
//      游戏里面板的滑杆范围取自 Java 这张表；它和网页不一致时，两边「默认」出来的形状就不同。
//   2. 指令——同一组参数，JS 的 buildShapeCommand 和 Java 的 ParameterShapes.build 必须逐字相同。
//
// Java 那边是子集：通用参数只搬了自转 / 流光 / 朝向三组，所以随机用例只生成这几组。
// 「混沌球」在 JS 里的默认值带混沌换轴与胀缩（没搬），对拍时两边都显式关掉 ——
// 也就是说这里比的是「进游戏后实际会得到的那条指令」。
//
// 第一次跑会用 javac 把 Java 那三个文件连同 test/java/ParameterShapesDiff.java 编到 .tmp/ 下
// （不入库），之后源码没动就跳过编译。需要 JDK：默认从 PATH 找 java / javac，设了 JAVA_HOME 就用它。

import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import fs from 'node:fs';

import { buildShapeCommand, defaultValues, SHAPES } from '../web/shapes.js';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const PKG_DIR = path.join(ROOT, 'mod', 'src', 'client', 'java', 'com', 'isgk', 'pc', 'client', 'shapes');
const HARNESS = path.join(ROOT, 'test', 'java', 'ParameterShapesDiff.java');
const SOURCES = ['ShapeText.java', 'ParameterShapes.java', 'ParameterFormulas.java']
  .map((f) => path.join(PKG_DIR, f)).concat(HARNESS);
const CLASSES = path.join(ROOT, '.tmp', 'cb_shapes_classes');

const PARTICLES = [
  'minecraft:end_rod', 'minecraft:dust_plume', 'minecraft:electric_spark',
  'minecraft:firefly', 'minecraft:snowflake',
];
const COLORS = ['#7fd0ff', '#ff7fd0', '#7fff9e', '#ffe27f', '#ff8f6b', '#c08bff', '#ff5f5f', '#ffffff',
  '#000000', '#123456', '#808080'];
const GROUPS = [null, null, null, null, 'engine.core', 'core|glow'];

const argv = process.argv.slice(2);
const arg = (name, fallback) => {
  const i = argv.indexOf(name);
  return i >= 0 ? Number(argv[i + 1]) : fallback;
};
const PER_SHAPE = arg('--per-shape', 100);
const SEED = arg('--seed', 20261128);

function javaTool(name) {
  const home = process.env.JAVA_HOME;
  if (!home) return name;
  return path.join(home, 'bin', process.platform === 'win32' ? name + '.exe' : name);
}

function compile() {
  const marker = path.join(CLASSES, 'ParameterShapesDiff.class');
  const newest = Math.max(...SOURCES.map((f) => fs.statSync(f).mtimeMs));
  if (fs.existsSync(marker) && fs.statSync(marker).mtimeMs >= newest) return;
  fs.mkdirSync(CLASSES, { recursive: true });
  const res = spawnSync(javaTool('javac'), ['-encoding', 'UTF-8', '-d', CLASSES, ...SOURCES], { encoding: 'utf8' });
  if (res.error) {
    console.error(`找不到 javac（${javaTool('javac')}）：${res.error.message}`);
    process.exit(1);
  }
  if (res.status !== 0) {
    console.error('javac 失败：\n' + (res.stdout || '') + (res.stderr || ''));
    process.exit(1);
  }
}

/** 跑 Java 入口；input 是整段 stdin。 */
function runJava(args, input) {
  const res = spawnSync(javaTool('java'), ['-cp', CLASSES, 'ParameterShapesDiff', ...args], {
    input, encoding: 'utf8', maxBuffer: 1 << 28,
  });
  if (res.error) {
    console.error(`找不到 java（${javaTool('java')}）：${res.error.message}`);
    process.exit(1);
  }
  if (res.status !== 0) {
    console.error('java 异常退出：\n' + (res.stderr || ''));
    process.exit(1);
  }
  return res.stdout.replace(/\r\n/g, '\n');
}

// ---------------------------------------------------------------- 参数表
const near = (a, b) => a === b || Math.abs(a - b) <= 1e-12 * Math.max(1, Math.abs(a), Math.abs(b));
const shapes = Array.isArray(SHAPES) ? SHAPES : Object.values(SHAPES);
const choiceOf = (o) => (Array.isArray(o) ? o[0] : o.value);

function compareTables(out) {
  const problems = [];
  const rows = out.split('\n').filter(Boolean).map((l) => l.split('\t'));
  const jsIds = shapes.map((s) => s.id);
  const javaIds = rows.filter((r) => r[0] === 'S').map((r) => r[1]);
  if (javaIds.join(' ') !== jsIds.join(' ')) {
    problems.push(`形状名单或顺序不同：JS [${jsIds}]，Java [${javaIds}]`);
    return problems;
  }
  for (const shape of shapes) {
    const mine = rows.filter((r) => r[0] === 'P' && r[1] === shape.id);
    const jsParams = shape.params || [];
    const jsKeys = jsParams.map((f) => f.key).join(' ');
    const javaKeys = mine.map((r) => r[2]).join(' ');
    if (jsKeys !== javaKeys) {
      problems.push(`${shape.id}：参数不同  JS [${jsKeys}]  Java [${javaKeys}]`);
      continue;
    }
    for (const f of jsParams) {
      const row = mine.find((r) => r[2] === f.key);
      if (Array.isArray(f.options)) {
        const jsVals = f.options.map(choiceOf);
        const javaVals = row[4].split(',');
        if (jsVals.join(' ') !== javaVals.join(' ')) {
          problems.push(`${shape.id}.${f.key}：选项不同  JS [${jsVals}]  Java [${javaVals}]`);
        } else if (f.value !== row[5]) {
          problems.push(`${shape.id}.${f.key}：默认选项不同  JS ${f.value}  Java ${row[5]}`);
        }
      } else {
        for (const [k, i] of [['min', 4], ['max', 5], ['step', 6], ['value', 7]]) {
          if (!near(f[k], Number(row[i]))) {
            problems.push(`${shape.id}.${f.key}：${k} 不同  JS ${f[k]}  Java ${row[i]}`);
          }
        }
      }
    }
  }
  for (const r of rows) {
    if (r[0] !== 'C') continue;
    const shape = shapes.find((s) => s.id === r[1]);
    const js = defaultValues(shape)[jsKey(r[2])];
    if (!near(js, Number(r[3]))) problems.push(`${r[1]}.${r[2]}：通用默认值不同  JS ${js}  Java ${r[3]}`);
  }
  return problems;
}

// ---------------------------------------------------------------- 用例
function mulberry32(seed) {
  let a = seed >>> 0;
  return () => {
    a = (a + 0x6d2b79f5) >>> 0;
    let t = a;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

function makeRng(seed) {
  const next = mulberry32(seed);
  return {
    next,
    int: (n) => Math.floor(next() * n),
    pick: (arr) => arr[Math.floor(next() * arr.length)],
    range: (a, b) => a + next() * (b - a),
  };
}

const snap = (v, min, step) => Number((min + step * Math.round((v - min) / step)).toFixed(6));

/** 形状自己的参数。mode：default 一个都不给 / min 全最小 / max 全最大 / random。 */
function ownValues(shape, rng, mode) {
  const out = {};
  if (mode === 'default') return out;
  for (const f of shape.params || []) {
    if (Array.isArray(f.options)) {
      out[f.key] = choiceOf(mode === 'min' ? f.options[0] : mode === 'max' ? f.options.at(-1)
        : rng.pick(f.options));
      continue;
    }
    if (mode === 'min') out[f.key] = f.min;
    else if (mode === 'max') out[f.key] = f.max;
    else {
      // 一半按滑杆步长取值（面板上能拉出来的），一半在范围内随便取
      out[f.key] = rng.next() < 0.5
        ? snap(rng.range(f.min, f.max), f.min, f.step)
        : Number(rng.range(f.min, f.max).toFixed(6));
    }
  }
  return out;
}

/**
 * 随机用例的通用参数：外观 + 运动 + 粒子/颜色/透明度/寿命/组名。
 *
 * 运动那 21 项是 2026-11-29 才从网页搬进 Java 的（`ParameterShapes.MOTION`）。
 * 在那之前这段只覆盖外观，所以「搬过去了但拼出来不一样」是查不出来的 ——
 * 这里按网页 `COMMON_DEFAULTS` 的量程逐项生成，覆盖到才算对拍过。
 */
function commonValues(rng, mode) {
  if (mode !== 'random') return {};
  const v = {};
  if (rng.next() < 0.5) {
    v.spin = rng.next() < 0.5 ? snap(rng.range(-0.3, 0.3), 0, 0.005) : Number(rng.range(-0.3, 0.3).toFixed(4));
  }
  v.spinAxis = rng.pick(['shape', 'shape', 'x', 'y', 'z']);
  if (rng.next() < 0.4) v.edgeLock = snap(rng.range(0.05, 1), 0, 0.05);
  for (const key of ['tiltX', 'tiltY', 'tiltZ']) {
    if (rng.next() < 0.3) v[key] = 5 * rng.int(73) - 180;
  }
  if (rng.next() < 0.2) {
    v.stand = 5 * rng.int(37);
    v.facing = 5 * rng.int(73) - 180;
  }
  if (rng.next() < 0.5) v.glow = snap(rng.range(0.05, 1), 0, 0.05);
  // 流光的四种方式必须都覆盖到：flow 走形状自己的相位函数，另外三种不依赖它，
  // 走的是完全不同的表达式分支，只测 flow 等于三种新写法一次都没对拍过。
  v.glowMode = rng.pick(['flow', 'flow', 'sweep', 'ripple', 'pulse']);
  v.glowSpeed = rng.next() < 0.5 ? snap(rng.range(-0.5, 0.5), 0, 0.01)
    : Number(rng.range(-0.5, 0.5).toFixed(3));
  v.particle = rng.pick(PARTICLES);
  v.color = rng.pick(COLORS);
  v.alpha = snap(rng.range(0, 1), 0, 0.05);
  v.age = rng.next() < 0.3 ? -1 : (rng.next() < 0.2 ? Number(rng.range(0, 600).toFixed(1)) : rng.int(601));

  // 运动参数：一半按滑杆步长取（面板上真能拉出来的），一半在量程里随便取。
  // 量程照网页 `shape_ui.js` 那排滑杆，不是照 Java —— 两边不一致时这里会先炸出来。
  const motion = [
    ['chaosWobble', 0, 1.5, 0.05], ['chaosSpeed', 0.004, 0.08, 0.002],
    ['breath', 0, 0.5, 0.02], ['stiff', 0.02, 0.4, 0.01],
    ['bobAmp', 0, 3, 0.05], ['bobFreq', 0.01, 0.3, 0.01],
    ['rise', -0.2, 0.2, 0.005], ['drift', -0.2, 0.2, 0.005], ['driftZ', -0.2, 0.2, 0.005],
    ['spread', 0, 0.2, 0.005], ['spreadRange', 0, 4, 0.1], ['spreadFreq', 0.01, 0.2, 0.01],
    ['burst', 0, 30, 1], ['burstFreq', 0.02, 0.2, 0.01], ['burstFade', 0, 1, 0.1],
    ['waveAmp', 0, 6, 0.25], ['waveLen', 1, 30, 0.5], ['waveSpeed', 0, 0.4, 0.01],
  ];
  for (const [key, lo, hi, step] of motion) {
    // 三分之一的概率留默认 0 —— 运动参数全开时表达式很长，留一批「只动一两项」的用例
    if (rng.next() < 0.34) continue;
    v[key] = rng.next() < 0.5 ? snap(rng.range(lo, hi), lo, step) : Number(rng.range(lo, hi).toFixed(4));
  }
  if (rng.next() < 0.5) v.waveAxis = rng.pick(['x', 'y', 'z']);
  if (rng.next() < 0.5) v.waveDir = rng.pick(['x', 'y', 'z']);
  // 生长速度：非 0 会把 parameter 换成 tick-parameter，是唯一改「指令家族」的运动参数，
  // 必须单独覆盖（网页侧键名是 growRate，Java 侧是 grow）。
  if (rng.next() < 0.4) v.grow = snap(rng.range(0, 1200), 0, 20);
  return v;
}

function makeCases() {
  const rng = makeRng(SEED);
  const cases = [];
  for (const shape of shapes) {
    for (const mode of ['default', 'min', 'max', ...Array(PER_SHAPE).fill('random')]) {
      const values = { ...commonValues(rng, mode), ...ownValues(shape, rng, mode) };
      // JS 里混沌球的默认值带混沌换轴与胀缩，Java 没搬；两边都关掉才是「进游戏后的那条」
      if (shape.id === 'chaos') Object.assign(values, { chaosWobble: 0, breath: 0 });
      const group = mode === 'random' ? rng.pick(GROUPS) : null;
      if (group) values.group = group;
      cases.push({ shape, mode, values, group: group || null });
    }
  }
  return cases;
}

// 网页与面板对同一件事的键名不完全一样。这里显式列出差异，别去改任何一边 ——
// `growRate` 是网页从第一版就用的名字，`grow` 是面板的短名，两边都有人读。
// 对拍要的是「同一个物理量」，不是「同一个字符串」。
const KEY_ALIAS = { grow: 'growRate' };
const jsKey = (javaKey) => KEY_ALIAS[javaKey] || javaKey;

/**
 * 交给网页侧算指令之前，把键名换过去。
 *
 * 只改键名不改值 —— `grow` 在两边都是「每秒几颗」，语义相同。少了这一步，
 * 网页侧读不到 `growRate` 就会当成 0，于是拼 `polar-parameter` 而不是
 * `tick-polar-parameter`，两边差的是整个指令家族而不只是一个参数。
 */
function toJsValues(values) {
  const out = {};
  for (const [k, v] of Object.entries(values)) out[jsKey(k)] = v;
  return out;
}

const NUMERIC = /^-?(\d+\.?\d*|\.\d+)([eE][-+]?\d+)?$/;
const encode = (c) => [c.shape.id, ...Object.entries(c.values)
  .map(([k, v]) => `${k}=${typeof v === 'number' ? String(v) : v}`)].join('\t');

/** 第一处不一样的地方，连同前后文。 */
function firstDiff(a, b) {
  let i = 0;
  while (i < a.length && i < b.length && a[i] === b[i]) i++;
  const ctx = (s) => (i >= s.length ? '〈结束〉' : s.slice(Math.max(0, i - 50), i + 90));
  return `第 ${i} 个字符起\n    JS  : …${ctx(a)}\n    Java: …${ctx(b)}`;
}

function main() {
  compile();

  const tableProblems = compareTables(runJava(['--describe'], ''));
  const cases = makeCases();
  const out = runJava([], cases.map(encode).join('\n') + '\n').split('\n').filter(Boolean);
  if (out.length !== cases.length) {
    console.error(`Java 回了 ${out.length} 行，用例却有 ${cases.length} 条`);
    process.exit(1);
  }

  let failed = 0;
  const perShape = new Map(shapes.map((s) => [s.id, { pass: 0, fail: 0, shown: 0 }]));
  const failures = [];
  cases.forEach((c, i) => {
    const row = out[i].split('\t');
    const js = buildShapeCommand(c.shape.id, toJsValues(c.values)).command;
    const stat = perShape.get(c.shape.id);
    if (row[0] === 'OK' && row[1] === js) {
      stat.pass++;
      return;
    }
    stat.fail++;
    failed++;
    // 每个形状最多摆 3 条：一个形状错得太多时，别的形状的第一条也要看得见
    if (stat.shown < 3) {
      stat.shown++;
      failures.push(`[${c.shape.id} / ${c.mode}] ${row[0] === 'OK' ? firstDiff(js, row[1])
        : `Java 报错：${row.slice(1).join(' ')}`}\n    参数：${encode(c).slice(c.shape.id.length + 1)}`);
    }
  });

  console.log('='.repeat(72));
  console.log(`造型库 JS / Java 对拍：${shapes.length} 个形状，${cases.length} 条用例（随机种子 ${SEED}）`);
  console.log(`参数表：${tableProblems.length ? `有 ${tableProblems.length} 处不同` : '两边一致'}`);
  for (const p of tableProblems.slice(0, 30)) console.log('  · ' + p);
  let pass = 0;
  for (const [id, s] of perShape) {
    pass += s.pass;
    if (s.fail) console.log(`  ${id}：通过 ${s.pass}，失败 ${s.fail}`);
  }
  console.log(`指令：通过 ${pass}，失败 ${failed}`);
  for (const f of failures) console.log('-'.repeat(72) + '\n' + f);
  console.log('='.repeat(72));
  process.exitCode = failed === 0 && tableProblems.length === 0 ? 0 : 1;
}

main();
