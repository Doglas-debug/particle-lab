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

/**
 * 从一条已解析的指令里取出组名。
 *
 * <p>为什么不用 `sim.spec.group`：Simulator 只在 parameter 家族上存了 spec，
 * `conditional` 与 `normal` 走的是别的分支，取不到就会变成空串、于是永远清不掉。
 * 直接读解析结果的 `group` 参数最可靠——它是命令语法里那个字段，三条家族都有。
 */
function groupNameOf(cmd) {
  const a = (cmd.args || []).find((x) => x.name === 'group');
  return a ? String(a.value) : '';
}

/** 一条场景事件的运行时状态。 */
class RunningEvent {  constructor(layer, event, sim) {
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

    // group remove 是**按组名**清，只丢掉那个组名里包含的仿真。
    //
    // 这条以前没处理，直接落到下面 createSimulation，于是被 Simulator 的
    // 「group 子命令没有可作用对象」分支吞掉、当成一条空指令放进 running。
    // 后果不是报错而是**预览与游戏对不上**：建筑装饰的编排里「先清掉旧的一层再
    // 换新参数」是最常见的写法（同一个组名重新生成一次），预览里旧粒子还在，
    // 两层叠在一起，颗数与画面都比游戏里多。
    //
    // 语义按模组的来（`ParticleRunner.addToGroup` 用 `split("\\|")`，一个粒子可以
    // 同时挂在多个组名上）：只要这条指令的某个组名出现在那个仿真的组名里，就清掉。
    // 所以 `group remove engine_all` 会连 `engine_core|engine_all` 一起清——这正是
    // 「部件挂独立组名 + 公共组名，一键清整栋楼」那个用法成立的原因。
    if (parsed.path.join(' ') === 'particlex group remove') {
      const nameArg = (parsed.args || []).find((a) => a.name === 'group');
      const target = nameArg ? String(nameArg.value) : '';
      if (target) {
        this.running = this.running.filter((r) => {
          const g = r.sim && r.sim.cmd ? groupNameOf(r.sim.cmd) : '';
          if (!g) return true;
          return !g.split('|').includes(target);
        });
      }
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

  /**
   * 取出当前进度快照。
   *
   * 快照只记「还会被后续 tick 读到的量」，不记 scene 本身——scene 是外部改的，
   * 存进快照就等于存了第二份真值，改完事件后旧快照还能用，错得很隐蔽。调用方
   * 自己负责在场景变了之后丢掉快照。
   *
   * 有仿真还在异步铺点（图片/文字/视频）时返回 null：那一刻的状态还没定。
   */
  snapshot() {
    const sims = [];
    for (const r of this.running) {
      if (r.sim) {
        const s = r.sim.snapshot();
        if (!s) return null;
        sims.push({ layerId: r.layerId, index: sims.length, sim: s });
      } else {
        sims.push({ layerId: r.layerId, index: sims.length, sim: null });
      }
    }
    return {
      tick: this.tick,
      fired: Array.from(this.fired),
      control: this.control,
      errors: this.errors.slice(),
      warnings: this.warnings.slice(),
      // running 的顺序就是渲染顺序，必须原样保留
      running: this.running.map((r, i) => ({
        layerId: r.layerId,
        layerName: r.layerName,
        color: r.color,
        tick: r.tick,
        command: r.command,
        startedAt: r.startedAt,
        sim: sims[i].sim,
      })),
    };
  }

  /**
   * 把快照写回来。
   *
   * 仿真的不可变部分（cmd / spec / exe）从「按同一条指令新建出来的仿真」上继承，
   * 所以还原要先把指令重新解析一遍。解析失败就跳过那一条，不让一条坏指令毁掉
   * 整次还原——它本来在正向播放里也只是进 errors 然后不跑。
   */
  restore(snap) {
    if (!snap) return this;
    this.tick = snap.tick;
    this.fired = new Set(snap.fired);
    this.control = snap.control;
    this.errors = snap.errors.slice();
    this.warnings = snap.warnings.slice();
    this.running = [];
    for (const r of snap.running) {
      let sim = null;
      if (r.sim) {
        let parsed;
        try {
          parsed = parseCommand(upgradeLegacyCommand(r.command));
        } catch (e) {
          this.errors.push(`${r.layerName} · tick ${r.tick}：快照还原时指令解析失败`);
          continue;
        }
        try {
          sim = createSimulation(parsed, { origin: this.origin, seed: this.seed });
          sim.restore(r.sim);
        } catch (e) {
          this.errors.push(`${r.layerName} · tick ${r.tick}：快照还原失败（${(e && e.message) || e}）`);
          continue;
        }
      }
      // 还原出来的 RunningEvent 只要 layer 的 id/name/color，不需要真图层对象
      const ev = new RunningEvent(
        { id: r.layerId, name: r.layerName, color: r.color },
        { tick: r.tick, command: r.command },
        sim,
      );
      ev.startedAt = r.startedAt;
      this.running.push(ev);
    }
    return this;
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
