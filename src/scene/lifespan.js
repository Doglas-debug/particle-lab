// 一条场景事件「活多久」：给时间轴画生命线用。
//
// 为什么需要它：时间轴现在只画一个点，用户看不出这条指令是「闪一下就没」还是
// 「一直挂在那儿」。而寿命其实**已经写在指令里了**——`age` 参数就是它：
//
//   age > 0   覆盖寿命，粒子活这么多 tick
//   age == -1 无限（模组里是 Integer.MAX_VALUE）
//   age == 0  不吃命令值，由粒子类型自己的构造器决定（end_rod 是 60..71 tick）
//
// 所以不需要给 Scene 加「持续时间」字段：加了就有两份真值，改一条忘另一条。
// 这里只做「读」——把指令里的年龄读出来给 UI 画。要改还是改指令本身。
//
// 边界（都实测过）：
//   - 不是所有指令都有 age。`normal` 家族有，`clear-particle` / `engine *` 没有。
//     没有 age 的参数族（如 `engine ring`）由引擎自己管寿命，这里返回 null，
//     时间轴就只画点、不画条——不知道的事不假装知道。
//   - `tick-parameter` 家族是逐刻生成，事件本身持续到 `end` 为止（表达式参数），
//     然后每个粒子再活 age。这类指令的「条」要把两段加起来，但 end 是表达式
//     里的数、不一定能静态算出来，所以这里对 tick 家族只算 age 那一段，
//     并在返回值里标 `streaming: true` 让 UI 画虚线。

import { parseCommand } from '../command/parser.js';
import { printWithOverrides } from '../command/printer.js';
import { upgradeLegacyCommand } from '../command/legacy.js';
import { lookupParticleType } from '../sim/particle_types.js';

/** age 缺省（0）时，粒子类型自己的寿命是个区间；画条用上界，别让条画短了。 */
function defaultLifetime(particleName) {
  const t = lookupParticleType(particleName || '');
  if (Array.isArray(t.lifetime)) return t.lifetime[1];
  if (t.lifetime && typeof t.lifetime === 'object' && typeof t.lifetime.max === 'number') {
    return t.lifetime.max;
  }
  return 0;
}

/**
 * 读一条指令的寿命信息。
 *
 * @param {string} command 指令原文（可以带老字面量、可以带斜杠）
 * @returns {null | {ticks: number, age: number, streaming: boolean, infinite: boolean, source: string}}
 *   `ticks` 是画条的长度（不含 streaming 的生成期）；`source` 说明这个数从哪来，
 *   给 title 用，让用户知道「60 是猜的还是读出来的」。
 *   解析失败或这条指令没有 age 参数时返回 null。
 */
export function eventLifespan(command) {
  // 时间轴每次重绘都要对每条事件调一次（拖播放头时一秒重绘十几次，200 条事件
  // 就是几千次解析，实测单次 1.3ms、整轮 1.7 秒）。结果只取决于指令原文，
  // 直接按原文缓存最省事——指令一改文本就变了，缓存天然失效，不需要版本号。
  const key = String(command || '');
  if (lifespanCache.has(key)) return lifespanCache.get(key);
  const value = computeLifespan(key);
  // 上限只是防「用户一路拖条尾，每帧生成一条新指令」把内存堆起来。
  // 到上限就整体清空：这些值重算一次也就几毫秒，比维护 LRU 划算。
  if (lifespanCache.size >= LIFESPAN_CACHE_MAX) lifespanCache.clear();
  lifespanCache.set(key, value);
  return value;
}

/** 缓存上限。1000 条指令原文 × 每个对象几十字节，几 MB 量级。 */
const LIFESPAN_CACHE_MAX = 1000;
const lifespanCache = new Map();

function computeLifespan(command) {
  let cmd;
  try {
    cmd = parseCommand(upgradeLegacyCommand(String(command || '')));
  } catch {
    return null;
  }
  const ageArg = (cmd.args || []).find((a) => a.name === 'age');
  if (!ageArg) return null;

  const age = Number(ageArg.value);
  if (!Number.isFinite(age)) return null;
  if (age === -1) {
    return { ticks: Infinity, age, streaming: false, infinite: true, source: 'age = -1（无限）' };
  }
  if (age > 0) {
    return { ticks: age, age, streaming: isStreaming(cmd), infinite: false, source: `age = ${age}` };
  }
  // age == 0：命令没指定，看粒子类型。查不到就给 0（只画点）。
  const nameArg = (cmd.args || []).find((a) => a.name === 'name');
  const fallback = defaultLifetime(nameArg ? nameArg.value : '');
  if (!fallback) return null;
  return {
    ticks: fallback,
    age: 0,
    streaming: isStreaming(cmd),
    infinite: false,
    source: `age = 0，按粒子类型 ${nameArg ? nameArg.value : '?'} 的上界 ${fallback}`,
  };
}

/** `tick-*` 家族是逐刻生成，事件本身会持续一段时间（到 end 为止）。 */
function isStreaming(cmd) {
  const head = (cmd.path || []).join(' ');
  return /tick-/.test(head);
}

/**
 * 把一条指令的 age 改掉，返回新指令文本。
 *
 * <p>改的是指令本身，不是另存一个字段——场景的真值永远是那条指令。
 * 没有 age 参数（`clear-particle`、`engine *`）或解析失败时返回 null，
 * 调用方据此决定「这条不能拉长」。
 *
 * @param {string} command
 * @param {number} age 新的 age；-1 = 无限
 * @returns {null | string}
 */
export function withLifespan(command, age) {
  let cmd;
  try {
    cmd = parseCommand(upgradeLegacyCommand(String(command || '')));
  } catch {
    return null;
  }
  if (!(cmd.args || []).some((a) => a.name === 'age')) return null;
  const n = Math.trunc(Number(age));
  if (!Number.isFinite(n)) return null;
  // 下限 -1：模组只认 -1 表示无限，-2 之类会被当成 0（走粒子类型默认），
  // 那和用户想的「更久」正好相反。
  return printWithOverrides(cmd, { age: Math.max(-1, n) });
}

/**
 * 场景里最长的一条事件延伸到哪一 tick。
 *
 * <p>时间轴的轴长要按这个算，不能只按最后一个事件点算：一条 tick 0、age 200 的
 * 指令，如果轴只画到 0，用户看不到它还在跑。
 */
export function sceneReach(scene) {
  let max = 0;
  for (const layer of scene.layers) {
    if (layer.muted) continue;
    for (const e of layer.events) {
      const span = eventLifespan(e.command);
      if (!span) continue;
      // 无限寿命不参与轴长：它会把轴撑到无穷。UI 那边单独画箭头。
      if (span.infinite) continue;
      const reach = e.tick + span.ticks;
      if (reach > max) max = reach;
    }
  }
  return max;
}
