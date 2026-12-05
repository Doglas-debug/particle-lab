// 事件列表里的「形状名」是从指令反解出来的，不是存下来的字段。
//
// 这条测试守四件事：
//   1. 造型库自己生成的指令，认得出是哪个形状（默认参数 + 各种参数变体）
//   2. 场景里存的指令是 printCommand(parseCommand(x)) 的产物，每个参数都被
//      重新加了引号，第一版实现只取第一个引号串，认对率 0/72 —— 必须覆盖
//   3. 把滑杆拖到真实范围内的任意值（含下拉选项、含三轴倾斜）仍然认得出。
//      这一条抓到过两个真 bug：螺旋线 strands>1 的分支语句、球面的下拉分布，
//      只测默认参数是发现不了的
//   4. 认不出时返回 null，不瞎猜（手写指令猜错比不显示更糟）
import { parseCommand } from '../src/command/parser.js';
import { printCommand } from '../src/command/printer.js';
import { SHAPES, defaultValues, buildShapeCommand, findShape } from '../web/shapes.js';
import { identifyShape } from '../web/shape_id.js';

let bad = 0;
function ok(cond, msg) {
  if (cond) console.log(`✔ ${msg}`);
  else { console.error(`✘ ${msg}`); bad++; }
}

// 场景存档的那条路：解析再打印，参数会被重新加引号、数字会被补成 1.0
function roundtrip(text) {
  try { return printCommand(parseCommand(text)); } catch { return null; }
}

// 固定种子的线性同余，跑多少遍结果都一样（测试要可复现）
function seeded(seed) {
  let s = seed >>> 0;
  return () => { s = (s * 1664525 + 1013904223) >>> 0; return s / 4294967296; };
}

const variants = [
  {},
  { radius: 11, count: 53 },
  { tiltX: 27, tiltY: -14 },
  { tiltZ: 45 },
  { count: 60 },
  { tiltX: 90 },
  { glow: 1 },
];

// —— 1. 参数变体 × 原始/存档两种写法
{
  let total = 0;
  const wrong = [];
  for (const shape of SHAPES) {
    for (const v of variants) {
      const values = { ...defaultValues(shape) };
      for (const [k, val] of Object.entries(v)) {
        // 只在该形状真有这个参数时套用，避免拿别人的键去污染
        if (k in values) values[k] = val;
      }
      const raw = buildShapeCommand(shape.id, values).command;
      for (const [label, text] of [['原始', raw], ['存档', roundtrip(raw)]]) {
        if (!text) { wrong.push(`${shape.id} ${label} 无法往返`); continue; }
        total++;
        const hit = identifyShape(text);
        if (!hit || hit.id !== shape.id) {
          wrong.push(`${shape.id} ${label} -> ${hit ? hit.id + ' ' + hit.score.toFixed(3) : 'null'}`);
        }
      }
    }
  }
  ok(wrong.length === 0, `${total} 条造型指令全部认对（原始 / 存档两种写法 × ${variants.length} 组参数）`);
  if (wrong.length) console.error(wrong.slice(0, 10).join('\n'));
}

// —— 2. 滑杆拖到真实范围内任意值
{
  let total = 0;
  let wrong = 0;
  let none = 0;
  const samples = [];
  for (const shape of SHAPES) {
    const dv = defaultValues(shape);
    const rng = seeded(shape.id.length * 7919 + 13);
    for (let i = 0; i < 120; i++) {
      const values = { ...dv };
      for (const spec of shape.params || []) {
        if (spec.key === 'group') continue;
        if (Array.isArray(spec.options)) {
          // options 是 [值, 显示名] 的二元组
          if (rng() < 0.5) values[spec.key] = spec.options[Math.floor(rng() * spec.options.length)][0];
        } else if (typeof spec.min === 'number' && typeof spec.max === 'number') {
          values[spec.key] = spec.min + (spec.max - spec.min) * rng();
        }
      }
      if ('tiltX' in values) {
        values.tiltX = -90 + 180 * rng();
        values.tiltY = -90 + 180 * rng();
        values.tiltZ = -90 + 180 * rng();
      }
      let cmd;
      try { cmd = buildShapeCommand(shape.id, values).command; } catch { continue; }
      total++;
      const hit = identifyShape(cmd);
      if (!hit) {
        none++;
        if (samples.length < 6) samples.push(`${shape.id} -> null`);
      } else if (hit.id !== shape.id) {
        wrong++;
        if (samples.length < 6) samples.push(`${shape.id} -> ${hit.id} ${hit.score.toFixed(3)}`);
      }
    }
  }
  ok(wrong === 0 && none === 0, `${total} 条真实滑杆范围内的指令全部认对（随机参数 + 随机三轴倾斜）`);
  if (samples.length) console.error(samples.join('\n'));
}

// —— 3. 认不出就别猜
{
  const hand = [
    'particlex normal minecraft:end_rod ~ ~ ~ 1 1 1 0 0 0 0 1',
    'particlex parameter minecraft:end_rod ~ ~ ~ 1 1 1 1 0 0 0 0 1 "a=t*6.28;x=cos(a)*3;y=0;z=sin(a)*3"',
    'hello',
    '',
  ];
  const guessed = hand.filter((t) => identifyShape(t) !== null);
  ok(guessed.length === 0, `手写的 ${hand.length} 条指令都返回 null，不瞎猜`);
}

// —— 4. 改一个参数不该让身份漂到别的形状
{
  const dv = defaultValues(findShape('rose'));
  const a = buildShapeCommand('rose', dv).command;
  const b = buildShapeCommand('rose', { ...dv, radius: 9, count: 300, tiltX: 15 }).command;
  const ha = identifyShape(a);
  const hb = identifyShape(b);
  ok(ha && hb && ha.id === 'rose' && hb.id === 'rose', '参数大改之后仍然认作同一个形状');
}

// —— 5. 缓存不能把不同指令混成一条
{
  const dv = defaultValues(findShape('helix'));
  const one = buildShapeCommand('helix', dv).command;
  const many = buildShapeCommand('helix', { ...dv, strands: 6 }).command;
  const a = identifyShape(one);
  const b = identifyShape(many);
  const again = identifyShape(one);
  ok(a && b && a.id === 'helix' && b.id === 'helix' && again && again.id === 'helix',
    '两条不同的螺旋线指令交替识别都正确（缓存按原文分键）');
}

process.exitCode = bad === 0 ? 0 : 1;
