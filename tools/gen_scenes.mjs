// 生成三个建筑装饰场景配方的指令，直接写出 web/scenes.json
import fs from 'node:fs';
import { buildShapeCommand } from '../web/shapes.js';

const scenes = [
  {
    id: 'fusion_core',
    name: '聚变核心',
    note: '实心密核 + 空心光晕 + 周期性外爆。核心一直看得见，爆发只往外推一圈就收回来。',
    layers: [
      {
        name: '核心',
        color: '#e8b44a',
        values: {
          radius: 1.5, count: 1200, dist: 'fibonacci', fill: 'dense',
          tint: 'rainbow', tintSpread: 2, tintAnim: 0.12,
          glow: 0.5, glowSpeed: 0.1, spin: 0.008,
          age: -1, group: 'fusion_core',
        },
      },
      {
        name: '光晕',
        color: '#4ecdc4',
        values: {
          radius: 3.0, thick: 0.55, count: 1200,
          tint: 'gradient', color: '#7fd0ff', color2: '#ff8ad6',
          tintAnim: 0.08, breath: 0.08, stiff: 0.12,
          age: -1, group: 'fusion_halo',
        },
      },
      {
        name: '外爆',
        color: '#ff6b6b',
        values: {
          radius: 2.0, count: 800, dist: 'fibonacci',
          // 爆发幅度 2.8 是量出来的：光晕呼吸到最远 3.5，核心最远 1.5。
          // burst=1.8 时峰只有 3.65，正好糊在光晕里，看不出「撕开一层」；
          // 2.8 让峰到 4.8，比光晕外沿多出一格，层次才立得住。
          burst: 2.8, burstFreq: 0.05, burstFade: 0.7,
          tint: 'gradient', color: '#ffd479', color2: '#ff5f6d',
          age: -1, group: 'fusion_burst',
        },
      },
    ],
  },
  {
    id: 'planet_engine',
    name: '行星发动机',
    note: '三道套叠的圆环沿 y 排开，各自反方向转。适合竖井、喷口、引擎外壳。',
    layers: [
      { name: '下环', color: '#4ea1ff', values: { radius: 4, count: 900, fill: 'surface', tint: 'rainbow', tintSpread: 1, spin: 0.01, spinAxis: 'y', age: -1, group: 'engine_ring_a' } },
      { name: '中环', color: '#59d18b', values: { radius: 5, count: 1000, fill: 'surface', tint: 'gradient', color: '#59d18b', color2: '#a6ff9b', spin: -0.008, spinAxis: 'y', age: -1, group: 'engine_ring_b' } },
      { name: '上喷', color: '#ff9f43', values: { radius: 2.4, count: 900, dist: 'fibonacci', waveAmp: 0.6, waveLen: 4, waveSpeed: 0.16, rise: 0.06, tint: 'gradient', color: '#ffd479', color2: '#ff5f6d', tintAnim: 0.15, age: -1, group: 'engine_jet' } },
    ],
  },
  {
    id: 'wave_field',
    name: '波纹幕',
    note: '一块正弦波与一条流动正弦线并排。最朴素的两件东西，拿来验证「波」是不是真的在跑。',
    layers: [
      { name: '面', color: '#4ecdc4', values: { radius: 9, count: 24, waveAmp: 1.4, waveLen: 5, waveSpeed: 0.14, tint: 'gradient', color: '#4ecdc4', color2: '#7fd0ff', age: -1, group: 'wave_sheet' } },
      { name: '线', color: '#e8b44a', values: { radius: 8, thick: 0.5, count: 800, waveAmp: 0.8, waveLen: 6, waveSpeed: 0.12, tint: 'rainbow', tintSpread: 1, age: -1, group: 'wave_line' } },
    ],
  },
];

// 每个图层单独生成，并用 sine 的 flow 演示
const out = {
  note: '手写的场景配方：一个配方 = 一组同时存在的图层，每层一条指令。由 tools/gen_scenes.mjs 生成，改参数请改那个脚本。',
  generatedFrom: 'tools/gen_scenes.mjs',
  scenes: [],
};

for (const sc of scenes) {
  const layers = [];
  for (const ly of sc.layers) {
    const shapeId = ly.values.shape || guess(sc, ly);
    const { command } = buildShapeCommand(shapeId, ly.values);
    layers.push({ name: ly.name, color: ly.color, tick: 0, command });
  }
  out.scenes.push({ id: sc.id, name: sc.name, note: sc.note, layers });
}

function guess(sc, ly) {
  // 光晕用 shell，其余默认 sphere；波纹幕两条用 wave / torus 之外的曲线
  if (sc.id === 'fusion_core' && ly.name === '光晕') return 'shell';
  if (sc.id === 'wave_field') return ly.name === '线' ? 'helix' : 'wave';
  return 'sphere';
}

fs.writeFileSync(new URL('../web/scenes.json', import.meta.url), JSON.stringify(out, null, 2), 'utf8');
console.log('已写 web/scenes.json');
for (const s of out.scenes) console.log(`  ${s.id}: ${s.layers.length} 层`);
