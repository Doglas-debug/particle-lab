// 一次跑完全部检查。`npm test` 指向这里。
//
// 二十三道关，从便宜到贵（另有一道 `--live` 的实机对拍，要客户端开着才跑）：
//   0. 分支冒烟——168 条命令分支各拼一条样例命令，必须都能 parse → print 回来
//   0a 最短形式可达——每条路径按「必填喂样例、可选全省略」拼一条最短命令，必须能解析
//      （`/particlex engine spawn` 曾经跑不了：.executes() 挂错层，而它是指南第 27 行的第一条命令）
//   0b 命令表同步——重跑一次提取器，与仓库里的 spec.generated.json 逐字节比（模组改了命令忘了重跑会红）
//   1. 案例解析——30 条官方指令 parse → print → re-parse 是否结构等价
//   2. 仿真跑通——每条指令能不能真的推进出粒子，且不抛错
//   3. custom 模式——custom-* 五种铺点各自的属性字段（size/light/gravity/friction）
//   3a 逐颗矩阵字段——表达式容器里的 m00..m22 与 Java 一致，写的是字段不是局部变量
//   4. 造型库——18 个形状生成的指令能解析、能出粒子、不含科学计数法/NaN
//   4a 形状认名——场景事件行显示的「形状名」是从指令反解出来的：造型库自己的指令
//      原始/存档两种写法都要认对，滑杆拖到真实范围内任意值也要认对，手写指令要返回 null
//   5. 场景时间轴——图层/事件/按 tick 触发/clear-particle/静音/JSON 往返/mcfunction
//   6. 场景存档——localStorage 存读往返、空场景删键、损坏/配额满/无存储时的行为
//   7. ExFunctions 差分——rotate/translate/scale/lerp 等 17 个方法 vs Java 逐位对拍
//   8. WebGL 投影矩阵——与 CPU 侧同一条公式对拍（这道关存在的原因见测试文件头）
//   9. 页面骨架——index.html/style.css 的结构事实：JS 用的 id 都在、三栏布局没被改回、参数与指令在右栏、CSS 注释没混进 //（见该文件头）
//  10. 面板作用域——引擎默认值的抄还清单、面板里直接写引擎的方法白名单、生成器重铺套了作用域（只读源码，不启动游戏）
//  0c engine 用法表——ParticleLabCommand.java 里手写的 ENGINE_USAGE 必须与命令树一一对应
//  0d 手册参数表——docs/引擎粒子指令手册.md 第十一节必须列出每个带参数的 engine 子命令
//  10b ColorBlock 形状对拍——web/shapes.js 与 Java 的 ParameterShapes 参数表与指令逐字一致
//      （含 21 项运动参数；它曾经只在非 quick 里跑，于是红了很久没人看见）
//  11. 表达式差分——JS 引擎 vs Java 参考实现逐位对拍
//  12. 十万条随机表达式——差分对拍的放大版，验收标准之一
//  10c 表达式层移植回归——JS 引擎 vs 搬进 26.3 工程的 Java 表达式层，2674 条逐位对拍
//  10d 四维配方回归——四维旋转 / w 分带那批配方铺出来的点是否落在真实棱面上
//  10e 时变运动与视野回归——半径随时间变化的配方、粒子视野的几何关系
//  13. 实机对拍（`--live` 才跑）——连正在跑的客户端，断言面板九页不压盖、环带共面、
//      生成中心偏移生效、引擎颗数口径一致。没开游戏时那道关自己跳过、不算失败。
//
// 11~12 要 spawn JVM，慢；日常改代码跑 `node test/run_all.mjs --quick`（0~10b，
// 形状对拍连编译 2.8 秒、1854 条用例，留在 quick 里）。
// 实机那一关要客户端开着并进了世界，所以默认不跑，用 `node test/run_all.mjs --live`。

import { spawnSync } from 'node:child_process';
import path from 'node:path';

const ROOT = path.resolve(import.meta.dirname, '..');
const quick = process.argv.includes('--quick');
const live = process.argv.includes('--live');

const steps = [
  { name: '分支冒烟', file: 'test/spec_smoke.mjs', args: [] },
  { name: '最短形式可达', file: 'test/spec_noarg.mjs', args: [] },
  { name: '命令表同步', file: 'test/spec_sync.mjs', args: [] },
  { name: 'engine 用法表', file: 'test/check_engine_help.mjs', args: [] },
  { name: '手册参数表', file: 'test/check_manual_params.mjs', args: [] },
  { name: '案例解析', file: 'test/parse_examples.mjs', args: [] },
  { name: '仿真跑通', file: 'test/sim_examples.mjs', args: [] },
  { name: 'custom 模式', file: 'test/custom_modes.mjs', args: [] },
  // 表达式容器与 Java 的字段表对不对得上。漏一个字段不报错、不警告，
  // 只是写进去的值下一个 tick 就没了 —— m00..m22 就这么漏过一次。
  { name: '逐颗矩阵字段', file: 'test/matrix_fields.mjs', args: [] },
  { name: '造型库', file: 'test/shapes_test.mjs', args: [] },
  { name: '场景时间轴', file: 'test/scene_test.mjs', args: [] },
  { name: '形状认名', file: 'test/shape_id_test.mjs', args: [] },
  { name: '事件寿命', file: 'test/lifespan_test.mjs', args: [] },
  { name: '快照还原', file: 'test/snapshot_test.mjs', args: [] },
  { name: '场景存档', file: 'test/scene_store_test.mjs', args: [] },
  { name: 'ExFunctions 差分', file: 'test/diff_exfunctions.mjs', args: [] },
  { name: 'WebGL 投影矩阵', file: 'test/webgl_mvp_test.mjs', args: [] },
  { name: '页面骨架', file: 'test/layout_test.mjs', args: [] },
  { name: '面板作用域', file: 'test/check_engine_scope.mjs', args: [] },
  // 这道关以前只在非 quick 里，所以 --quick 永远看不见它红着 —— 而它红了整整一段时间
  // （21 项运动参数搬进 Java 之后一条都没被对拍过）。实测连编译 0.55 秒，没有理由不常跑。
  { name: 'ColorBlock 形状对拍', file: 'test/diff_cb_shapes.mjs', args: [] },
  // 下面三关一直存在、也一直是绿的，但从来没接进来过 —— 不接进来就等于没有：
  // 谁也不会记得单独跑它们。实测三条加起来 1.7 秒。
  { name: '表达式层移植回归', file: 'test/diff_port.mjs', args: [] },
  { name: '四维配方回归', file: 'test/verify_4d.mjs', args: [] },
  { name: '时变运动与视野回归', file: 'test/verify_time_range.mjs', args: [] },
];
if (!quick) {
  steps.push({ name: '表达式差分（含手工用例）', file: 'test/diff_engine.mjs', args: ['--random', '300'] });
  steps.push({ name: '十万条随机表达式', file: 'test/diff_engine.mjs', args: ['--random', '100000'] });
}
if (live) {
  steps.push({ name: '实机对拍（面板/环带/偏移/统计口径）', file: 'test/live_panel.mjs', args: [] });
}

let failed = 0;
for (const step of steps) {
  process.stdout.write(`\n=== ${step.name} ===\n`);
  const t0 = Date.now();
  const res = spawnSync(process.execPath, [step.file, ...step.args], {
    cwd: ROOT,
    stdio: 'inherit',
    env: process.env,
  });
  const secs = ((Date.now() - t0) / 1000).toFixed(1);
  if (res.status !== 0) {
    failed++;
    console.log(`✗ ${step.name} 失败（${secs}s，退出码 ${res.status}）`);
  } else {
    console.log(`✓ ${step.name} 通过（${secs}s）`);
  }
}

console.log('');
if (failed) {
  console.log(`合计 ${steps.length} 项，失败 ${failed} 项`);
  process.exit(1);
}
console.log(`合计 ${steps.length} 项全部通过`);
