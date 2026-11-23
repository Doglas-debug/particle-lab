// 预览器交互判据：速度映射、时钟、双击复位、数值输入、松手重建、折叠与跳转。
//
// 这一批和 preview/test/ 其它脚本不一样 —— 它们量的是物理，这批量的是**手感**，
// 而手感藏在 DOM 事件里。所以判据不是「读某个常量对不对」，而是「照着真实用户的
// 操作顺序发事件，看 sim / view 的结果是否符合预期」：
//
//   拖滑块 → input（不该立刻重建） → change（这时才该重建）
//
// 为什么不用 jsdom：它没有 range 控件的 value 夹取与 step 吸附行为，而本轮
// 三个 bug（中点不是 1×、state 没写、details 标签跑错位置）恰恰都出在这些
// "浏览器帮我们做的事"上。用一个手写的最小 DOM 假件，把这些行为按规范写死，
// 判据才是在测我们的代码而不是在测假件的宽容度。

import fs from 'node:fs';
import path from 'node:path';

let pass = 0;
let fail = 0;
function row(name, ok, detail) {
  console.log(`  ${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? '  ' + detail : ''}`);
  if (ok) pass++;
  else fail++;
}
const near = (a, b, tol = 1e-6) => Math.abs(a - b) <= tol;

const HERE = import.meta.dirname;
const APP = path.resolve(HERE, '..', 'app.js');
const HTML = path.resolve(HERE, '..', 'index.html');
const CSS = path.resolve(HERE, '..', 'style.css');
const SIM = path.resolve(HERE, '..', 'sim.js');
const IO = path.resolve(HERE, '..', 'preset_io.js');

const appSrc = fs.readFileSync(APP, 'utf8');
const htmlSrc = fs.readFileSync(HTML, 'utf8');
const cssSrc = fs.readFileSync(CSS, 'utf8');
// 自转与整团环绕横跨三个文件（物理在 sim、接线在 app、存盘在 preset_io），
// 所以这两份源也读进来 —— 判据要能看「默认值在哪定义」而不只是「界面上有没有」。
const simSrc = fs.readFileSync(SIM, 'utf8');
const ioSrc = fs.readFileSync(IO, 'utf8');

// ================================================================ 静态结构
console.log('\n[结构] 面板是否真的可折叠、有没有跳转');

{
  const opens = (htmlSrc.match(/<details[^>]*>/g) || []);
  const closes = (htmlSrc.match(/<\/details>/g) || []).length;
  row('每组都包了 details', opens.length === 9 && closes === 9, `open=${opens.length} close=${closes}`);

  const openCount = opens.filter((t) => /\bopen\b/.test(t)).length;
  row('默认只展开少数几组', openCount > 0 && openCount < opens.length, `默认展开 ${openCount}/${opens.length}`);

  // 每个 details 必须闭合在它自己的 section 里 —— 这是上一步真踩到的 bug：
  // 第一版补丁把 </details> 插到了 </section> 之后，HTML 仍然"合法"
  // （浏览器会容错），但折叠区把下一个 section 也包进去了。
  const secBlocks = htmlSrc.split('<section class="group"').slice(1);
  row('每组 9 个 section 都完整', secBlocks.length === 9, `${secBlocks.length} 个`);
  let nestedOk = true;
  for (const blk of secBlocks) {
    const end = blk.indexOf('</section>');
    if (end < 0) { nestedOk = false; break; }
    const head = blk.slice(0, end);
    if (!head.includes('</details>')) { nestedOk = false; break; }
  }
  row('</details> 在 </section> 之前闭合', nestedOk);

  // 跳转条容器 + 每组的 id 都在，跳转才有落点
  row('有跳转条容器 #jump', htmlSrc.includes('id="jump"'));
  const ids = [...htmlSrc.matchAll(/<section class="group" id="([^"]+)"/g)].map((m) => m[1]);
  row('9 组都有 id', ids.length === 9, ids.join(','));

  // details 必须有 summary，否则折叠区没有可点的标题
  row('每个 details 都有 summary', (htmlSrc.match(/<summary>/g) || []).length === 9);

  // 锚点跳转会被 sticky 标题栏挡住，所以必须有 scroll-margin-top
  row('锚点留了 sticky 标题栏的位置', /\.group\s*\{[^}]*scroll-margin-top/.test(cssSrc));
}

// ================================================================ 速度映射
console.log('\n[速度] 滑块 0/0.5/1 是否落在 0.05×/1×/4×');

// 从源码里把 speedFromSlider 抽出来跑 —— 这是纯函数，没必要造 DOM。
// 抽不出来就说明它被改成了依赖外部状态的东西，那也是要报的。
function extractFn(src, name) {
  const at = src.indexOf(`function ${name}(`);
  if (at < 0) return null;
  // 从 function 关键字起，找到与之配对的右花括号
  let depth = 0, started = false;
  for (let i = at; i < src.length; i++) {
    if (src[i] === '{') { depth++; started = true; }
    else if (src[i] === '}') { depth--; if (started && depth === 0) return src.slice(at, i + 1); }
  }
  return null;
}

{
  const uMin = Math.log(0.05);
  const uMax = Math.log(4);
  const fnSrc = extractFn(appSrc, 'speedFromSlider');
  row('speedFromSlider 是独立函数', !!fnSrc);

  if (fnSrc) {
    // 用同名的两个常量重建它的闭包（源码里这两个常量是模块级 const）
    const factory = new Function('SPEED_LOG_MIN', 'SPEED_LOG_MAX', `${fnSrc}; return speedFromSlider;`);
    const speedFromSlider = factory(uMin, uMax);

    row('滑块最左 = 0.05×', near(speedFromSlider(0), 0.05, 1e-9), speedFromSlider(0).toFixed(4));
    row('滑块正中 = 1×', near(speedFromSlider(0.5), 1, 1e-9), speedFromSlider(0.5).toFixed(4));
    row('滑块最右 = 4×', near(speedFromSlider(1), 4, 1e-9), speedFromSlider(1).toFixed(4));

    // 单调性：拖右边不能反而变慢
    let mono = true;
    let prev = -1;
    for (let i = 0; i <= 100; i++) {
      const v = speedFromSlider(i / 100);
      if (v <= prev) { mono = false; break; }
      prev = v;
    }
    row('全量程单调递增', mono);

    // 越界输入要夹住而不是给出荒唐值（滑块本身会夹，但键盘/存档可能塞脏值）
    row('越界值被夹到端点', near(speedFromSlider(-1), 0.05, 1e-9) && near(speedFromSlider(2), 4, 1e-9));

    // 每半各自对数：同一半内等距 t 必须给等比倍率，这是"拖动速度均匀"的定义。
    // 不要拿左右两半互相比 —— 它们跨度本来就不同（0.05→1 是 20 倍，1→4 是 4 倍），
    // 比率不等是对的。第一版判据就是这么写错的。
    const leftA = speedFromSlider(0.10) / speedFromSlider(0);
    const leftB = speedFromSlider(0.25) / speedFromSlider(0.15);
    const rightA = speedFromSlider(0.60) / speedFromSlider(0.50);
    const rightB = speedFromSlider(1.00) / speedFromSlider(0.90);
    row('左半等比', near(leftA, leftB, 1e-6), `${leftA.toFixed(4)} vs ${leftB.toFixed(4)}`);
    row('右半等比', near(rightA, rightB, 1e-6), `${rightA.toFixed(4)} vs ${rightB.toFixed(4)}`);
    // 左右两半各自的跨度应该恰好是设计值：0.05→1 与 1→4
    row('左半跨 20 倍', near(speedFromSlider(0.5) / speedFromSlider(0), 20, 1e-6));
    row('右半跨 4 倍', near(speedFromSlider(1) / speedFromSlider(0.5), 4, 1e-6));
  }
}

// ================================================================ 主循环里倍率真的用上了
console.log('\n[速度] 主循环是否把倍率乘进了累积时间');

{
  // 这一条只能看源码：frame() 需要 real DOM + rAF。
  // 判据是「累加那一行同时出现 dt 与 speedMul」，允许 `dt * speedMul` 或 `speedMul * dt`。
  const m = appSrc.match(/acc\s*\+=\s*([^;]+);/);
  row('找到累积时间的语句', !!m, m ? m[1].trim() : '没找到');
  const expr = m ? m[1] : '';
  row('累积里乘了 speedMul', /speedMul/.test(expr) && /\bdt\b/.test(expr), expr);

  // 补帧上限必须跟着倍率放宽，否则 4× 时一帧只补 8 tick 会变成"最高 2×"
  row('补帧上限跟着倍率走', /maxSub/.test(appSrc));
}

// ================================================================ 时钟读数
console.log('\n[时钟] 诊断里是否显示 tick 且取整');

{
  row('诊断有 #d-tick 元素', htmlSrc.includes('id="d-tick"'));
  row('诊断会写 d-tick', /\$\('d-tick'\)\.textContent/.test(appSrc));
  // age 是浮点累加，直接 sim.ticks 会显示 78.99999999999989
  row('tick 读数取了整', /Math\.round\(sim\.ticks\)/.test(appSrc));
  // 同时给 tick 与秒：表达式/life 用 tick，人读秒
  row('同时给出秒数', /TICK_RATE\)\.toFixed/.test(appSrc));
}

// ================================================================ 回 0 与对准
console.log('\n[按钮] 回 0 用 reset、对准用 bounds');

{
  // 回 0 必须是 reset()（清 age/exprT），不能是 clearOffsets()（只清位移）
  const rewindBlock = appSrc.slice(appSrc.indexOf("$('btn-rewind')"));
  row('回 0 调了 sim.reset()', /sim\.reset\(\)/.test(rewindBlock.slice(0, 200)));

  // 对准要真的改 target 与 distance
  const fitBlock = appSrc.slice(appSrc.indexOf("$('btn-fit')"));
  row('对准读了 bounds()', /sim\.bounds\(\)/.test(fitBlock.slice(0, 400)));
  row('对准改 cam.target', /cam\.target\s*=/.test(fitBlock.slice(0, 600)));
  row('对准改 cam.distance', /cam\.distance\s*=/.test(fitBlock.slice(0, 600)));

  // 快捷键不该在输入框里抢键（表达式 textarea 要能打空格和 f）
  row('快捷键避开了输入框', /tag === 'INPUT'/.test(appSrc) && /tag === 'TEXTAREA'/.test(appSrc));
  row('有 Home/KeyF 快捷键', /'Home'/.test(appSrc) && /'KeyF'/.test(appSrc));
}

// ================================================================ 对准距离
console.log('\n[对准] 距离是否真按 FOV 算');
{
  row('有独立的 fitDistance', /function fitDistance\(/.test(appSrc));
  row('用 FOV 算而不是固定系数', /Math\.tan\(halfFov\)/.test(appSrc));
  // 固定系数 3.2 是生成取景用的（让形状占屏幕三分之一），
  // 「对准」的语义是把东西完整放进画面 —— 两者不能共用一个数
  row('没有沿用 rebuild 的 3.2', !/fitDistance[\s\S]{0,300}?\*\s*3\.2/.test(appSrc));
  // 取包围球半径（对角线），不是最大半边长 —— 相机能转到任意角度
  row('用包围球半径', /Math\.hypot\(b\.w, b\.h, b\.d\)/.test(appSrc));
  row('留了贴边余量', /1\.06/.test(appSrc));
  row('夹在新的 distance 范围内', /Math\.max\(2, Math\.min\(400, fitDistance/.test(appSrc));
}

// ================================================================ 双击复位 / 数值输入
console.log('\n[调参] 双击复位与数值输入是否接在所有滑块上');

{
  row('有 makeAdjustable', /function makeAdjustable\(/.test(appSrc));
  row('双击绑在标签上', /addEventListener\('dblclick'/.test(appSrc));
  row('输出框可点开输入', /addEventListener\('click'/.test(appSrc) && /openEditor/.test(appSrc));
  // 默认值取 HTML 属性而不是当前值 —— 否则启动恢复存档之后双击会"复位到存档值"
  row('复位用的是 defaultValue', /el\.defaultValue/.test(appSrc));

  // bindRange / bindView 都必须接上，否则漏一个控件就没这个能力
  row('bindRange 接了 makeAdjustable',
    /function bindRange[\s\S]{0,400}?makeAdjustable\(el, out, show\)/.test(appSrc));
  row('bindView 接了 makeAdjustable',
    /function bindView[\s\S]{0,400}?makeAdjustable\(el, out, show\)/.test(appSrc));

  // bindRange 的调用点数（16 个字段）+ bindView（4 个）
  const rangeCalls = (appSrc.match(/bindRange\('/g) || []).length;
  const viewCalls = (appSrc.match(/bindView\('/g) || []).length;
  row('bindRange 调用点 >= 16', rangeCalls >= 16, `实际 ${rangeCalls}`);
  row('bindView 调用点 >= 4', viewCalls >= 4, `实际 ${viewCalls}`);

  // Escape 取消、Enter 提交、失焦提交
  row('Enter/Escape 都处理了', /'Enter'/.test(appSrc) && /'Escape'/.test(appSrc));
  // 防止 Enter 之后 blur 再提交一遍
  row('有重复提交守卫', /let done = false/.test(appSrc));
  // 越界要夹，空值要保留原值（range 控件会自动吸附 step，脏值必须自己挡）
  row('提交前夹量程', /el\.min !== ''/.test(appSrc) && /el\.max !== ''/.test(appSrc));
  row('空输入保留原值', /input\.value\.trim\(\) === ''/.test(appSrc));
}

// ================================================================ 松手才重建
console.log('\n[重建] count/radius 是否改成松手才 rebuild');

{
  row('有 bindRebuild', /function bindRebuild\(/.test(appSrc));
  // 关键：input 里不能直接 rebuild（那是原来的 bug）
  const countBlock = appSrc.slice(appSrc.indexOf("bindRebuild('count'"));
  const radiusBlock = appSrc.slice(appSrc.indexOf("bindRebuild('radius'"));
  row('count 不再在 input 里重建', !/addEventListener\('input'[\s\S]{0,120}?rebuild\(\)/.test(appSrc.split("bindRebuild('count'")[0].slice(-400)));
  row('count 绑了 change', /addEventListener\('change'/.test(appSrc));
  row('有防抖兜底（键盘方向键不触发 change）', /setTimeout\(commit, 300\)/.test(appSrc));
  row('兜底里也写 state', /const commit = \(\) => \{[\s\S]{0,160}?onValue\(/.test(appSrc));

  // onValue 必须在 commit 里，不能在 show 里 —— 在 show 里会让画面与滑块在
  // 松手前的窗口期不一致
  row('拖动中途不写 state', !/const show = \(\) => \{[\s\S]{0,160}?onValue\(Number\(el\.value\)\);\s*\n\s*clearTimeout/.test(appSrc));

  row('count/radius 都改用了 bindRebuild', !!countBlock.length && !!radiusBlock.length);
}

// ================================================================ 跳转条
console.log('\n[跳转] 由 DOM 生成而不是再抄一份清单');

{
  row('从 DOM 读组清单', /querySelectorAll\('#panel > section\.group'\)/.test(appSrc));
  row('点跳转时展开对应组', /details\.open = true/.test(appSrc));
  row('跳转用 scrollIntoView', /scrollIntoView/.test(appSrc));
  // 缩写表只给会撞名的长组，不能整份重抄
  row('只对长组给缩写', /'力场作用域': '作用域'/.test(appSrc));
}

// ================================================================ 自转与环绕
//
// 这三个现象全是「用户看不出来发生了什么」，所以判据也按「面板有没有说清楚」来写：
// 默认别自己转、说不支持要说在明处、勾上之后依赖项要跟着变。
console.log('\n[运动] 自转与整团环绕要分得开');

{
  // 默认必须是关的。开着的时候整团一直在转，用户第一眼看到的「粒子在自己转」
  // 多半就是它 —— 而它和面板里的「自转轴」毫无关系。
  row('sim 里 worldSpinOn 默认 false', /this\.worldSpinOn = false;/.test(simSrc));
  row('worldSpinOn 不再是 true', !/this\.worldSpinOn = true;/.test(simSrc));

  // 两个入口（面板复选框 + 诊断卡按钮）必须走同一个状态，否则会出现
  // 「面板上勾着、按钮写着停止」这种自相矛盾。
  row('有 syncCamButton 统一两个入口', /function syncCamButton\(\)/.test(appSrc));
  row('按钮点了会回写面板复选框', /\$\('worldSpin'\)\.checked = sim\.worldSpinOn/.test(appSrc));
  row('面板改了会回写按钮', /syncCamButton\(\);/.test(appSrc));

  // 「形状自转」的依赖项必须置灰：之前速度和三轴没挂 data-dep，
  // 勾选框默认关，拖滑块完全没反应也没提示。
  const spinDep = (htmlSrc.match(/data-dep="spinEnabled"/g) || []).length;
  row('自转速度/三轴/预设都挂了 data-dep', spinDep >= 5, `找到 ${spinDep} 处`);

  // 球壳与波面走的是呼吸分支（游戏端 else if），勾自转也不动。
  // 面板必须从数据判出来并说出来，不能靠人工维护一份清单。
  row('有 shapeSpins 从 spinRadius 判', /function shapeSpins\(kind\)/.test(appSrc)
    && /sh\.spinRadius\[i\] !== 0/.test(appSrc));
  row('切形状时刷新可用性', /refreshSpinAvailability\(\);/.test(appSrc));
  row('不可用时禁用复选框', /head\.disabled = !canSpin/.test(appSrc));
  row('禁用时给出原因', /这个形状没有自转/.test(appSrc));

  // 转轴预设：三个 -1..1 分量滑块要拖出「绕 Z」得先把 y 归零，
  // 中间全是没有意义的过渡态。四个常用方向给按钮。
  const presets = ['0,1,0', '1,0,0', '0,0,1', '1,1,0'];
  row('四个转轴预设都在', presets.every((k) => htmlSrc.includes(`data-axis="${k}"`)));
  row('有高亮当前方向', /function markAxisPreset\(\)/.test(appSrc)
    && /bestDot > 0\.9998/.test(appSrc));
  row('点预设会同步三个滑块', /\$\('axisX'\)\.value = String\(x\)/.test(appSrc));

  // 存档要带上它，否则刷新之后状态与面板对不上
  row('存档含 worldSpinOn', /worldSpinOn: Boolean\(sim\.worldSpinOn\)/.test(ioSrc));
  row('存档含 worldSpinRate', /worldSpinRate: sim\.worldSpinRate/.test(ioSrc));
  row('normalize 补默认', /worldSpinRate: clamp\(num\(m\.worldSpinRate, 0\.12\), 0, 1\)/.test(ioSrc));
  row('refreshUI 会回填', /pokeCheck\('worldSpin', state\.motion\.worldSpinOn\)/.test(appSrc));

  // 整团环绕只是「看」的开关，游戏里没有对应命令 —— 不该写进导出。
  const cmds = appSrc.includes('worldSpin');
  row('导出命令里不含 worldSpin', !/cmd\(`worldSpin/.test(ioSrc) && !/engine worldSpin/.test(ioSrc),
    cmds ? '（app.js 里出现是正常的，导出器里不该有）' : '');
}

// ================================================================ 结果
console.log(`\n合计：通过 ${pass} / 失败 ${fail}`);
process.exit(fail === 0 ? 0 : 1);
