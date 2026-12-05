// Scene 文档：把「一条指令」升级成「一个场景」。
//
// 数据模型（对应 docs/编辑器架构.md §4.1，但按已经实现的东西收敛过）：
//
//   Scene  { version, layers: [ Layer ] }
//   Layer  { id, name, color, muted, events: [ Event ] }
//   Event  { tick, command, shape? }
//
// `shape` 是可选旁注（见 normalizeShape）：记录这条指令当初是从哪个造型、
// 哪组参数生成的，只用于把参数面板回填成上次的样子。它不是第二份真值——
// 指令本身仍然是真值，旁注里的 stamp 与指令对不上就整块作废。
//
// 与架构文档原稿的两处差异，都是有意收敛的：
//
// 1. **没有单独的 timeline[] 数组**。原稿把「图层」和「时间轴事件」分成两个平行
//    列表，但模组里唯一的时间维度就是「这条指令在第几 tick 执行」，而指令自己带着
//    组名。拆成两个列表就得维护「事件属于哪个图层」的外键，还会出现「图层里没有
//    事件」的空壳。所以事件直接挂在图层下，图层的先后由 tick 决定。
// 2. **Emitter 不是结构化字段，而是一条指令原文**。原稿想拆成
//    `pattern / particle / spatial / expr / speed` 五个子对象，那是给图表面板用的
//    中间表示；真值仍然是那条指令（模组只认指令）。先存原文、由 parser 按需解析，
//    比维护两份数据可靠——两份数据一旦不同步，导出的指令就不是用户看到的东西。
//
// 于是「文档 ⇄ 指令」是天然双向的：存的就是指令，导出就是拼回去。

import { parseCommand } from '../command/parser.js';
import { printCommand } from '../command/printer.js';
import { upgradeLegacyCommand } from '../command/legacy.js';

export const SCENE_VERSION = 1;

/** 图层配色：只用于 UI 里区分图层，不参与粒子颜色。 */
export const LAYER_COLORS = [
  '#4ea1ff', '#59d18b', '#e8b44a', '#ff6b6b',
  '#b07cff', '#4ecdc4', '#ff9f43', '#a0aec0',
];

let nextLayerSeq = 1;

/** 一个新的空场景。 */
export function emptyScene() {
  return { version: SCENE_VERSION, layers: [] };
}

/**
 * 加一个图层。
 * @param {object} scene
 * @param {{name?: string, color?: string, events?: Array}} [init]
 */
export function addLayer(scene, init = {}) {
  const index = scene.layers.length;
  const layer = {
    id: `L${nextLayerSeq++}`,
    name: init.name || `图层 ${index + 1}`,
    color: init.color || LAYER_COLORS[index % LAYER_COLORS.length],
    muted: init.muted === true,
    events: (init.events || []).map(normalizeEvent),
  };
  scene.layers.push(layer);
  return layer;
}

export function removeLayer(scene, layerId) {
  const i = scene.layers.findIndex((l) => l.id === layerId);
  if (i >= 0) scene.layers.splice(i, 1);
  return i >= 0;
}

/** 往图层里加一条事件，保持按 tick 升序（同 tick 保持插入顺序）。 */
export function addEvent(layer, tick, command) {
  const event = normalizeEvent({ tick, command });
  let at = layer.events.length;
  for (let i = 0; i < layer.events.length; i++) {
    if (layer.events[i].tick > event.tick) { at = i; break; }
  }
  layer.events.splice(at, 0, event);
  return event;
}

export function removeEvent(layer, index) {
  if (index < 0 || index >= layer.events.length) return false;
  layer.events.splice(index, 1);
  return true;
}

/**
 * 事件旁注：这条指令当初是从哪个造型、哪组参数生成的。
 *
 * <p>它不是第二份真值，`command` 仍然是唯一的真值——旁注只用来把参数面板
 * 回填成用户上次的样子，`stamp`（写入时那条指令的原文）与当前指令对不上就
 * 整块丢掉。于是「用户手改了指令」和「旁注过期」是同一件事，不需要另外写
 * 失效逻辑：读取方只要确认 `stamp === command` 就能放心用。
 *
 * <p>为什么不能从指令反推参数：参数经过 fmt() 六位小数、quantizedPoints 的
 * 定点迭代、seqIndex 取整，多对一严重；实测参数值只有 70% 会字面出现在指令
 * 里（rings、depth、count、phase 这类基本都不出现），反推会大面积猜错。
 */
function normalizeShape(side) {
  if (!side || typeof side !== 'object') return null;
  const id = typeof side.id === 'string' ? side.id.trim() : '';
  if (!id) return null;
  const values = {};
  if (side.values && typeof side.values === 'object' && !Array.isArray(side.values)) {
    for (const [k, v] of Object.entries(side.values)) {
      if (typeof v === 'number' ? Number.isFinite(v) : (typeof v === 'string' || typeof v === 'boolean')) {
        values[k] = v;
      }
    }
  }
  return { id, values, stamp: typeof side.stamp === 'string' ? side.stamp : '' };
}

/**
 * 给事件挂上/清掉造型旁注。
 * @param {object} event
 * @param {{id: string, values?: object}|null} shape 传 null 清掉
 */
export function setEventShape(event, shape) {
  if (!event) return false;
  if (!shape) {
    delete event.shape;
    return false;
  }
  const side = normalizeShape({ ...shape, stamp: canonicalCommand(event.command) });
  if (!side) {
    delete event.shape;
    return false;
  }
  event.shape = side;
  return true;
}

function normalizeEvent(e) {
  const out = {
    tick: Math.max(0, Math.trunc(Number(e.tick) || 0)),
    command: String(e.command || '').trim(),
  };
  const shape = normalizeShape(e.shape);
  if (shape) out.shape = shape;
  return out;
}

/**
 * 旁注里的 `stamp` 与指令放在同一个口径上比：场景保存时指令会被 printer
 * 重新打印（每个参数加引号、`1` 变 `1.0`），拿原始文本比永远对不上。
 * 规范化是幂等的（实测 18/18 造型指令二次规范化逐字相同），所以写入时存
 * 规范化文本、读取时再规范化一次比，两边一致。
 */
function canonicalCommand(text) {
  const upgraded = upgradeLegacyCommand(text);
  try {
    return printCommand(parseCommand(upgraded));
  } catch {
    // 解析不了就保留原文——场景不该因为一条坏指令就整个打不开。
    return upgraded;
  }
}

/**
 * 旁注是否仍然对得上这条指令。
 *
 * <p>用户手改过指令、或者指令来自导入的 JSON 而旁注是旧的，都算失效：
 * 失效就返回 null，面板按「只认得出形状、参数回落默认」处理，绝不把
 * 一组对不上的参数显示成「这就是你这条事件的参数」。
 */
export function eventShape(event) {
  if (!event || !event.shape) return null;
  const side = normalizeShape(event.shape);
  if (!side) return null;
  if (side.stamp !== canonicalCommand(event.command)) return null;
  return side;
}

/**
 * 把整个场景的指令规范化：升级老指令的字面量，再用 printer 打一遍。
 *
 * 为什么规范化而不是原样存：图层面板里改一个参数、时间轴上挪一格，都会重新打印；
 * 如果只在「改过的那条」上规范化，同一个场景里就会出现 `0.` 与 `0.0` 两种写法。
 */
export function normalizeScene(scene) {
  const out = { version: SCENE_VERSION, layers: [] };
  for (const layer of scene.layers) {
    const events = [];
    for (const e of layer.events) {
      const command = canonicalCommand(e.command);
      const next = { tick: e.tick, command };
      const shape = normalizeShape(e.shape);
      if (shape) next.shape = shape;
      events.push(next);
    }
    events.sort((a, b) => a.tick - b.tick);
    out.layers.push({
      id: layer.id,
      name: layer.name,
      color: layer.color,
      muted: layer.muted === true,
      events,
    });
  }
  return out;
}

/**
 * 逐条校验场景里的指令。
 * @returns {{ok: number, errors: Array<{layerId: string, layerName: string, index: number, tick: number, message: string, cursor: number, command: string}>}}
 */
export function validateScene(scene) {
  const errors = [];
  let ok = 0;
  for (const layer of scene.layers) {
    layer.events.forEach((e, index) => {
      const text = upgradeLegacyCommand(e.command);
      try {
        parseCommand(text);
        ok++;
      } catch (err) {
        errors.push({
          layerId: layer.id,
          layerName: layer.name,
          index,
          tick: e.tick,
          message: (err && err.message) || String(err),
          cursor: err && typeof err.cursor === 'number' ? err.cursor : -1,
          command: e.command,
        });
      }
    });
  }
  return { ok, errors };
}

/** 场景里最大 tick（只算事件本身，不含粒子寿命）。 */
export function sceneDuration(scene) {
  let max = 0;
  for (const layer of scene.layers) {
    for (const e of layer.events) if (e.tick > max) max = e.tick;
  }
  return max;
}

/** 统计用：多少个图层、多少条事件。 */
export function sceneStats(scene) {
  let events = 0;
  for (const layer of scene.layers) events += layer.events.length;
  return { layers: scene.layers.length, events };
}

/**
 * 导出成 mcfunction。
 *
 * 一个图层一个文件，按 tick 分组，组间插注释。为什么一个图层一个文件：mcfunction
 * 里没有「图层」这个概念，只能靠文件边界表达；而同一个 tick 的多条指令必须按
 * 图层顺序排列，否则后执行的会覆盖先执行的组操作。
 *
 * 注意这不是「一定能直接跑」的函数包：`~ ~ ~` 相对坐标在函数里是相对执行者，
 * 场景里存的通常是绝对坐标，导出前会原样保留用户写的形态。
 */
export function toMcfunctions(scene) {
  const files = [];
  for (const layer of scene.layers) {
    const lines = [
      `# ${layer.name}`,
      `# 由粒子编辑器导出 · 共 ${layer.events.length} 条指令`,
      '',
    ];
    let lastTick = -1;
    for (const e of layer.events) {
      if (e.tick !== lastTick) {
        lines.push(`# tick ${e.tick}`);
        lastTick = e.tick;
      }
      // 行首不能有斜杠：mcfunction 里写 `/particlex ...` 会整行报
      // `Unknown or invalid command (did you mean 'particlex'? Do not use a
      // preceding forwards slash.)`，那个文件随后被判为加载失败、整条函数不存在，
      // 调用时报「未知的函数」。旧版这里加了 `/`，导出的包一个函数都跑不起来。
      lines.push(e.command.replace(/^\/+/, '').trim());
    }
    files.push({ name: safeFileName(layer.name, layer.id), body: lines.join('\n') + '\n' });
  }
  return files;
}

/**
 * 导出「每 tick 自动调度」的回放函数。
 *
 * <p>为什么单独一个文件：{@link toMcfunctions} 出来的每个图层文件只是按顺序排的指令，
 * 挂进数据包后所有指令同一 tick 触发 —— 时间轴等于没起作用。真正能回放的是这一份：
 * 整段场景压进一个函数，用记分板帧计数选帧，挂进 `tick.json` 每 tick 调一次即可。
 *
 * <p>为什么帧计数放在记分板上而不是用 `schedule`：`schedule` 只能按固定间隔重复，
 * 想「第 0 帧、第 20 帧各做一件事」得生成一堆互相调用的函数文件；记分板方案只需要
 * 一个文件，且能一眼看出每帧做了什么。
 *
 * <p><b>相对坐标要注意</b>：`~ ~ ~` 在函数里是相对「执行位置」的。tick.json 调用时
 * 没有实体，执行位置是世界出生点；想让效果出现在玩家身上，用
 * `execute as @a at @s run function <命名空间>:playback` 去调，而不是直接挂 tick.json。
 *
 * @param {object} scene
 * @param {{loop?: boolean, objective?: string, holder?: string}} [options]
 *   `loop` 默认 true（放完回到第 0 帧）；`objective`/`holder` 是记分板名字，同一世界里
 *   放两段场景就换一个 objective，免得互相打断。
 * @returns {{name: string, body: string}}
 */
export function toPlaybackFunction(scene, options = {}) {
  const loop = options.loop !== false;
  const objective = options.objective || 'pl_scene';
  const holder = options.holder || '#frame';
  const target = options.target || '@a';

  /** tick → 指令（按图层顺序、同层内按事件顺序，就是「同一帧的执行顺序」）。 */
  const frames = new Map();
  for (const layer of scene.layers) {
    // 静音层在预览里不出现（ScenePlayer 同样 continue），导出必须跟着静音，
    // 否则「预览少一层、进游戏多一层」这种不一致最难查。
    if (layer.muted) continue;
    for (const e of layer.events) {
      const tick = Math.max(0, Math.trunc(Number(e.tick) || 0));
      const command = String(e.command || '').replace(/^\/+/, '').trim();
      if (!command) continue;
      if (!frames.has(tick)) frames.set(tick, []);
      frames.get(tick).push(command);
    }
  }
  const ticks = [...frames.keys()].sort((a, b) => a - b);
  const last = ticks.length ? ticks[ticks.length - 1] : 0;

  const lines = [
    '# 场景回放：整段场景压进一个函数，每 tick 调一次，由记分板帧计数决定跑哪几帧',
    loop ? '# 循环：放完最后一帧回到第 0 帧' : '# 只播一次：放完就停在最后一帧',
    '# 静音的图层不导出（与预览一致）',
    `# 帧计数在记分板 ${objective} 的 ${holder} 上；换一段场景就换一个 objective 名`,
    `# 每条都过 particlexs 桥（目标 ${target}）：particlex 是客户端指令，`,
    '# 数据包函数跑在服务端，直接写 particlex 会「未知指令」；桥转到每个客户端后，',
    '# `~ ~ ~` 按各自的玩家位置算，所以谁看都在自己身边。',
    '',
    `scoreboard objectives add ${objective} dummy`,
    `scoreboard players add ${holder} ${objective} 0`,
  ];

  for (const tick of ticks) {
    lines.push('', `# tick ${tick}`);
    for (const command of frames.get(tick)) {
      lines.push(`execute if score ${holder} ${objective} matches ${tick} run particlexs run ${target} ${command}`);
    }
  }

  lines.push('', '# 推进一帧');
  if (loop) {
    lines.push(`scoreboard players add ${holder} ${objective} 1`);
    lines.push(`# 放完回到第 0 帧；不想循环就删掉这一行`);
    lines.push(`execute if score ${holder} ${objective} matches ${last + 1}.. run`
      + ` scoreboard players set ${holder} ${objective} 0`);
  } else {
    // 走到最后一帧后计数变成 last+1，之后没有任何 `matches <tick>` 命中它，
    // 于是「停下来」是自然结果 —— 不需要另设一个开关变量。
    lines.push(`# 走到第 ${last} 帧之后计数停住（变成 ${last + 1}，不再命中任何一帧）`);
    lines.push(`execute if score ${holder} ${objective} matches ..${last} run`
      + ` scoreboard players add ${holder} ${objective} 1`);
  }

  return { name: 'playback.mcfunction', body: lines.join('\n') + '\n' };
}

function safeFileName(name, fallback) {
  const base = String(name).replace(/[\\/:*?"<>|\s]+/g, '_').replace(/^_+|_+$/g, '');
  return `${base || fallback}.mcfunction`;
}

/** 从 JSON 读入（宽容：缺字段就补默认值，坏数据不抛）。 */
export function sceneFromJSON(raw) {
  const scene = emptyScene();
  const layers = raw && Array.isArray(raw.layers) ? raw.layers : [];
  layers.forEach((l, i) => {
    const layer = addLayer(scene, {
      name: l && l.name,
      color: l && l.color,
      muted: !!(l && l.muted),
    });
    layer.id = (l && l.id) || layer.id;
    const events = l && Array.isArray(l.events) ? l.events : [];
    for (const e of events) {
      if (!e || typeof e.command !== 'string') continue;
      layer.events.push(normalizeEvent(e));
    }
    layer.events.sort((a, b) => a.tick - b.tick);
    if (i >= 0) nextLayerSeq = Math.max(nextLayerSeq, i + 1);
  });
  return scene;
}

/** 存成 JSON（稳定字段顺序，方便 diff）。 */
export function sceneToJSON(scene) {
  return JSON.stringify(normalizeScene(scene), null, 2);
}
