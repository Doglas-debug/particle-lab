// 场景播放器：把「多条指令 × 各自的时间点」合成一条按 tick 推进的时间线。
//
// 为什么不复用单条指令的 Simulation：一条 Simulation 只认一条指令，而场景要的是
// 「tick 0 起一个球、tick 20 再起一个环、tick 40 全部清掉」。这些指令互不影响
// （每组粒子自己带 group），所以正确做法是**同时活着多个 Simulation**，每 tick
// 各推进一步，渲染时把它们的粒子并起来。
//
// 一个必须照抄的语义：`clear-particle` 在模组里清的是**所有**组。所以场景里出现
// 这条指令时，播放器要把当前所有活着的 Simulation 一起丢掉，而不是只丢自己的。

import { parseCommand } from '../command/parser.js';
import { upgradeLegacyCommand } from '../command/legacy.js';
import { createSimulation } from '../sim/simulator.js';

/** 一条场景事件的运行时状态。 */
class RunningEvent {
  constructor(layer, event, sim) {
    this.layerId = layer.id;
    this.layerName = layer.name;
    this.color = layer.color;
    this.tick = event.tick;
    this.command = event.command;
    this.sim = sim;
    this.startedAt = event.tick;
  }

  get particles() {
    return this.sim ? this.sim.particles : [];
  }

  get finished() {
    return !this.sim || (this.sim.done && this.sim.particles.length === 0);
  }
}

export class ScenePlayer {
  constructor(scene, opts = {}) {
    this.scene = scene;
    this.seed = opts.seed === undefined ? 12345 : opts.seed;
    this.origin = opts.origin || [0, 0, 0];
    this.reset();
  }

  reset() {
    this.tick = 0;
    this.running = [];
    this.fired = new Set(); // 已经触发过的 (layerId, index)
    this.errors = [];
    this.warnings = [];
    this.control = null; // 'clearParticle' 之类的最后一次控制指令
  }

  /** 场景里所有事件按 tick 排好的扁平列表（给时间轴画刻度用）。 */
  static flatten(scene) {
    const list = [];
    for (const layer of scene.layers) {
      if (layer.muted) continue;
      layer.events.forEach((e, index) => {
        list.push({ layer, event: e, index });
      });
    }
    list.sort((a, b) => a.event.tick - b.event.tick);
    return list;
  }

  /**
   * 推进一个 tick：先触发该 tick 的事件，再让所有活着的仿真各走一步。
   *
   * 顺序不能反。反过来的话「tick 0 的事件」会先被推进一 tick 才渲染，
   * 第一帧永远是空的；而模组里指令是在 tick 开始时执行的。
   */
  step() {
    this._fireDueEvents();
    for (const r of this.running) {
      if (r.sim) r.sim.step();
    }
    this.running = this.running.filter((r) => !r.finished);
    this.tick += 1;
    return this.particles;
  }

  _fireDueEvents() {
    const flat = ScenePlayer.flatten(this.scene);
    for (const { layer, event, index } of flat) {
      if (event.tick !== this.tick) continue;
      const key = `${layer.id}#${index}`;
      if (this.fired.has(key)) continue;
      this.fired.add(key);
      this._fire(layer, event);
    }
  }

  _fire(layer, event) {
    const text = upgradeLegacyCommand(event.command);
    let parsed;
    try {
      parsed = parseCommand(text);
    } catch (e) {
      this.errors.push(`${layer.name} · tick ${event.tick}：${(e && e.message) || e}`);
      return;
    }

    // clear-particle 清所有组，所以要把已经跑起来的仿真一起丢掉。
    if (parsed.path.join(' ') === 'particlex clear-particle') {
      this.running = [];
      this.control = 'clearParticle';
      return;
    }

    let sim;
    try {
      sim = createSimulation(parsed, { origin: this.origin, seed: this.seed });
    } catch (e) {
      this.errors.push(`${layer.name} · tick ${event.tick}：${(e && e.message) || e}`);
      return;
    }
    for (const w of sim.warnings) this.warnings.push(`${layer.name} · tick ${event.tick}：${w}`);
    for (const er of sim.errors) this.errors.push(`${layer.name} · tick ${event.tick}：${er}`);
    this.running.push(new RunningEvent(layer, event, sim));
  }

  /** 当前所有活着的粒子（跨图层合并）。 */
  get particles() {
    if (this.running.length === 1) return this.running[0].particles;
    const out = [];
    for (const r of this.running) {
      for (const p of r.particles) out.push(p);
    }
    return out;
  }

  /** 有没有仿真还在异步铺点（图片/文字/视频要读文件）。 */
  get pending() {
    for (const r of this.running) {
      if (r.sim && r.sim.pending) return r.sim.pending;
    }
    return null;
  }

  get finished() {
    if (this.running.length > 0) return false;
    const flat = ScenePlayer.flatten(this.scene);
    return flat.every(({ layer, index }) => this.fired.has(`${layer.id}#${index}`));
  }

  /** 场景总时长估算：最后一个事件的 tick + 该事件的粒子寿命上界。 */
  estimateTicks() {
    const flat = ScenePlayer.flatten(this.scene);
    let last = 0;
    for (const { event } of flat) if (event.tick > last) last = event.tick;
    let tail = 44;
    for (const r of this.running) {
      if (r.sim) tail = Math.max(tail, r.sim.estimateTicks());
    }
    return last + tail + 2;
  }
}

/**
 * 一次性把整个场景跑完，求包围盒。
 *
 * 与单条指令的 `computeBounds` 同一个理由：相机要按整条时间线对准，而不是按
 * 第一帧那几个点。上限与单指令一致（400 tick / 30 万粒子·tick），因为场景只是
 * 把多条指令并起来跑，单条指令的量级才是真正的约束。
 */
export async function sceneBounds(scene, opts = {}) {
  const maxTicks = opts.maxTicks === undefined ? 400 : opts.maxTicks;
  const maxWork = opts.maxWork === undefined ? 300000 : opts.maxWork;
  const player = new ScenePlayer(scene, { seed: 12345, origin: [0, 0, 0] });
  const min = [Infinity, Infinity, Infinity];
  const max = [-Infinity, -Infinity, -Infinity];
  let work = 0;

  const visit = () => {
    for (const p of player.particles) {
      if (p.x < min[0]) min[0] = p.x;
      if (p.y < min[1]) min[1] = p.y;
      if (p.z < min[2]) min[2] = p.z;
      if (p.x > max[0]) max[0] = p.x;
      if (p.y > max[1]) max[1] = p.y;
      if (p.z > max[2]) max[2] = p.z;
    }
    work += player.particles.length;
  };

  for (let t = 0; t < maxTicks && work < maxWork; t++) {
    const pend = player.pending;
    if (pend) await pend;
    visit();
    if (player.finished) break;
    player.step();
  }
  visit();

  if (!Number.isFinite(min[0])) return null;
  return { min, max };
}
