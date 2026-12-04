// 造型库：把「几何形状」变成一条可以直接运行的 particlex 指令。
//
// 为什么要有这一层：官方案例里出现过的每一种形状，背后都是一段手写表达式
// （`s2=acos(1-2*u);s1=u*2*PI*20;dis=5`）。会写的人写一次就完了，不会写的人
// 面对空白的命令框没有任何入口。这里把「形状」和「参数」拆开：形状是写死的
// 表达式骨架，参数是滑杆，用户永远不需要看到 acos 和 PI。
//
// 三条实现约束（踩过坑的）：
//   1. 表达式里不能用科学计数法（词法不认 `1e-3`），所以数字必须走 fmt() 输出定点小数；
//   2. `^` 在非常量操作数上走 Math.pow，但在常量折叠时按整数循环乘 —— 需要立方时
//      直接写 `s*s*s`，语义没有歧义；
//   3. parameter/polar 家族的 t 范围由 begin/end 给，这里统一归一化成 [0,1]，
//      这样「密度」就能翻译成 step = 1/count，对所有形状一致。

/**
 * 定点小数格式化。
 *
 * 必须避开 `Number.prototype.toString()` 在极小值上给出的 `1e-7`：表达式词法
 * 不支持科学计数法，`1e-7` 会被切成 `e7` 变量而报 undefine var。同时把尾随零
 * 去掉，让生成的指令短一点、稳定一点（同一组参数永远生成同一串文本）。
 */
function fmt(n) {
  if (!Number.isFinite(n)) return '0';
  let s = n.toFixed(6);
  if (s.indexOf('.') >= 0) s = s.replace(/0+$/, '').replace(/\.$/, '');
  if (s === '-0' || s === '') return '0';
  return s;
}

/** `#rrggbb` → 三个 0..1 的分量。指令里的 color 是 4 个 float。 */
/**
 * 参数化铺点的实际点数，反算自「打印出来的 step」。
 *
 * <p>`cmd()` 把 step 写进指令时用 {@link fmt} 只保留 6 位小数，于是 1/9601
 * 会被截断成 0.000104 —— 按这个 step 从 0 累加到 1 会走 9615 步、铺出 9616 个点，
 * 而不是设计时的 9601 个。多出来的点若落在同一个位置就是可见的重合斑点。
 *
 * <p>所以这里反过来：先算想要的间隔数，看它打印成 6 位小数之后到底是哪个 step，
 * 再从这个 step 反算真正会走多少步，让形状公式按实际步数铺——这样每一颗粒子
 * 都落在自己的位置上。
 *
 * @param {number} desired 想要的间隔数
 * @returns {{step: number, intervals: number}} step 是要传给命令的值，intervals 是实际步数
 */
function quantizedPoints(desired) {
  const n = Math.max(1, Math.round(desired));
  let step = Number((1 / n).toFixed(6));
  if (!(step > 0)) step = 0.001;
  let intervals = Math.round(1 / step);
  if (intervals < 1) intervals = 1;
  // 再确认一次：按 intervals 打印出来的 step 会不会又变（定点迭代，最多两轮）
  const step2 = Number((1 / intervals).toFixed(6));
  if (step2 !== step) {
    step = step2;
    intervals = Math.max(1, Math.round(1 / step));
  }
  return { step, intervals };
}

/**
 * 生成「把 t 换算成精确整数序号」的表达式片段。
 *
 * <p>参数化铺点时每颗粒子的 t 是 `k * step`，step 又是印进指令后被六位小数截断的值，
 * 于是 `t * 圈数` 在圈边界上会差一格（实测圆柱面第 1000 与 1050 颗完全重合），
 * 而 `t / step` 又要多算一次除法。{@link quantizedPoints} 保证
 * `step === Number((1 / intervals).toFixed(6))`，所以 `t * intervals` 直接就是
 * 那个整数 k（误差远小于 0.5），加 0.5 再 floor 即可取整，末位夹一下防端点。
 *
 * @param {number} intervals {@link quantizedPoints} 返回的实际步数
 * @returns {string} 形如 `k=min(floor(t*1200+0.5),1200);`
 */
function seqIndex(intervals) {
  return `k=min(floor(t*${intervals}+0.5),${intervals});`;
}

/**
 * 给定打印出来的 step，反算仿真真正会铺出多少颗。
 *
 * <p>{@link quantizedPoints} 返回的 `intervals` 是「设计上想走几步」，但仿真按
 * `t += step` 从 0 走到 1，实际颗数是 `floor(1/step) + 1`。两者只有在 1/n 能被
 * 六位小数整除时才相等：`1/400 = 0.0025` 精确 → 401 颗；`1/600 = 0.001666…`
 * 打印成 `0.001667`（**向上**取了）→ t 在 k=599 处就超过 1，只有 600 颗。
 *
 * <p>note 里把这个数写错，用户会以为漏了几颗或滑杆没生效——面板明明写的 600，
 * 而形状说明写 601。所以说明里的点数一律按这里反算，不按设计值写。
 *
 * @param {number} step 印进指令的 step（六位小数）
 * @returns {number} 仿真真正会铺出的颗数
 */
function seqCount(step) {
  return Math.floor(1 / step + 1e-9) + 1;
}

/**
 * 给定总点数与期望的「一维格数」，返回不超出总点数的最大格子数。
 *
 * 为什么必须 cells <= total：表达式用 `q=floor(k*cells/total)` 把点序号映射到格子。
 *   - cells > total 时必然有格子被跳过，而跳格是**规则**的（等比缩放），
 *     在画面上就是一条条等距的洞——用户报的「立方体/三棱锥/环面/圆柱很多洞」正是这个；
 *   - cells < total 时多出来的点重复落在已有格上，只多几个略亮的点，均匀散布看不出来。
 * 所以永远宁可格子少一点。gap 是差距比例，仅供调用方判断要不要提示。
 */
function gridFit(total, a, b) {
  // 在 cells <= total 的前提下，找一组「占用尽量高、两维比例贴近 a:b」的格子。
  //
  // 两个都不能随便取：
  //   - 占用低（比如 3004 点只用了 38×38=1444 格）→ 一半的点重合在已有格上，
  //     亮的点会成片，看起来是一堆斑；
  //   - 占用超过 100% → floor(k*cells/total) 等距跳格，画面上一条条规则的洞
  //     （用户报的「立方体/三棱锥/环面/圆柱很多洞」就是它）。
  // 所以必须 cells <= total，且尽量接近。
  //
  // 直接 floor(sqrt(total)) 不行：3004 是个难分解的数（=4×751，751 是质数），
  // 方形分解只能到 4×751，比例差 187 倍。这里按「理想列数」扫一段候选，
  // 每列把行数取满 floor(total/cols)，留下占用最高且比例不跑偏的那组。
  const ratio = Math.max(1e-6, a / b);
  const mid = Math.max(1, Math.round(Math.sqrt(total * ratio)));
  let best = null;
  const lo = Math.max(1, Math.floor(mid * 0.4));
  const hi = Math.max(lo, Math.ceil(mid * 2.5));
  for (let c = lo; c <= hi; c++) {
    const r = Math.max(1, Math.floor(total / c));
    const cells = c * r;
    if (cells > total) continue;
    // 比例偏差超过 3 倍就不要（否则会选出 1×3004 那种一条线）
    const skew = Math.abs(Math.log((c / r) / ratio));
    if (skew > Math.log(3)) continue;
    if (!best || cells > best.cells
        || (cells === best.cells && skew < best.skew)) {
      best = { cols: c, rows: r, cells, skew };
    }
  }
  if (!best) best = { cols: 1, rows: Math.max(1, total), cells: Math.max(1, total), skew: 0 };
  return { cols: best.cols, rows: best.rows, cells: best.cells, gap: 1 - best.cells / total };
}

function rgb(hex) {
  const n = parseInt(String(hex).replace('#', ''), 16);
  return [((n >> 16) & 255) / 255, ((n >> 8) & 255) / 255, (n & 255) / 255];
}

/** 通用参数：所有形状共用，UI 上单独分组。 */
export const COMMON_DEFAULTS = {
  particle: 'minecraft:end_rod',
  color: '#7fd0ff',
  alpha: 1,
  age: -1,
  spin: 0,
  // 运动参数（第②条）：这些都不改形状本身，只在生成好的点上叠一层整体运动。
  bobAmp: 0,      // 上下摆动幅度
  bobFreq: 0.05,  // 上下摆动频率（弧度/tick）
  drift: 0,       // 整体朝 +x 平移速度（每 tick）
  driftZ: 0,      // 整体朝 +z 平移速度
  rise: 0,        // 整体上浮速度（每 tick）
  // 径向散开：每 tick 沿「自身到中心的方向」离开中心多少格。0 = 不动。
  //
  // 与上面的 drift/rise 是两种东西：那三个是整团朝同一个方向平移（形状不变、
  // 只是挪位置），这个是从中心向四面八方散开（形状在膨胀，中心不动）。
  // 因为位移按**出生偏移**的方向算而不是当前位置，所以散开过程中每颗粒子走的是
  // 一条笔直的射线，不会绕成螺旋——实测 spread=0.03 跑 100 tick，半径 3.0→6.0
  // 线性增长，各颗之间的相对角度不变。
  //
  // 为什么按出生方向而不是当前方向：按当前方向写（`vx=x/dis*s`）时，粒子同时
  // 被自转/胀缩挪动，方向每 tick 都在变，积分出来是个螺旋，散开后回不到原位。
  spread: 0,
  // 爆发-聚拢：先散到最远 burst 格，再收回来，来回振荡。单位是格（单侧振幅）。
  //
  // 这是「恒星爆发」要的那个动作。数学上是一根简谐力：每 tick 给的是
  // `burst*w*sin(wt)/(2*|出生偏移|)` 的径向位移，积分一次得到位置
  // `burst/2*(1-cos(wt))`——从 0 出发、峰值 burst、一个周期后回到 0。
  // 实测 burst=10 时半径 3.00 → 13.00 → 3.00 严丝合缝，各颗标准差恒为 0
  // （形状整体缩放，不散架）。
  //
  // 为什么不用 `vx=dx*k` 那种一阶写法：那得到的是位移的积分，幅度会随频率漂，
  // 而且要另配一个除以半径的归一化，参数之间互相耦合。这里把 `w` 显式写进
  // 系数里，`burst` 就真的是「最远散开多少格」，与频率无关。
  burst: 0,
  // 爆发节奏：弧度/tick。周期 = 2π/这个值，20 tick 是一秒。
  // 默认 0.07 ≈ 90 tick ≈ 4.5 秒一个来回，接近「吸一口气再吐出来」的节奏。
  burstFreq: 0.07,
  // 爆发时散出去的那层要不要变淡：0 = 不变，1 = 散到最远时几乎全暗。
  //
  // 这是「要看到爆发，球心看不见」的另一半答案（用户 m03091 第三条）。
  // 只缩小幅度不够：一团均匀亮度的粒子扩到 4 格，屏幕上就是一层糊住的亮壳，
  // 中间那个核被盖住。让散出去的部分随半径变暗之后，最亮的永远是靠中心的那批，
  // 爆发就成了「向外扩散的一圈」，核始终看得见。
  //
  // 实现放在速度式里按**当前半径比**算：`alpha = max(1 - burstFade*(rr/br-1), 0.15)`。
  // br 用出生半径（dx/dy/dz 的模长），所以「没散开时 alpha 正好是 1」，
  // 不会像直接按 rr 算那样把整个形状压暗。
  //
  // 【2026-11-20 修】这个公式只在**有界**的爆发下成立。散开（spread）是无界的，
  // 一旦散开一直推着往外走，rr/br 会涨到几十倍，`max(..., 0.15)` 把整团（包括
  // 底噪）一起压到 15% 下限——用户看到的就是「只能看见旋臂，圆盘没了」。
  // 实测他那组（散开 .065 + 爆发 9 + 变淡 .3）跑 600 tick：69% 的粒子 α<0.2、
  // 中位数 0.115。所以现在 fade 只在 `burst` 打开时生效；只开散开时不再压亮度。
  burstFade: 0,
  // 散开上限（格）：0 = 不限制（老行为，一直往外涨）。
  //
  // 打开后散开不再是单向推力，而是**朝目标半径做一阶跟随**：目标在
  // 出生半径与 出生半径*spreadRange 之间用余弦平滑往返，于是「涨到一定大小
  // 就收缩回去」成为可能，且保形（实测 cv 恒 0.226，1600 tick 无漂移）。
  //
  // 为什么不是「超上限就压回来」的硬截断：实测那样做整团会塌成一层壳
  // （半径范围 30.2[30~30]，所有粒子挤在同一个球面上），因为硬截断只改半径、
  // 不改速度方向，粒子会一直贴着上限打转。
  //
  // 为什么不是「到点销毁重生成」：`destory` 一旦为真就是永久死亡，不重生；
  // 实测 3497 颗 → 453 颗 → 全空。
  spreadRange: 0,
  // 散开往返的节奏（弧度/tick）。周期 = 2π/这个值。
  // 与 burstFreq 分开：散开是「慢慢胀缩」，爆发是「一下炸开」，节奏本就不同。
  spreadFreq: 0.05,
  // 正弦波：整团沿一个方向起波（不是每颗各自上下，是相位沿某个轴传播）。
  //
  // <h2>为什么这是一个通用通道，而不是「自转的另一种参数」</h2>
  // 自转是刚体旋转：每个粒子的位移方向是它自己的切向，整团一起转。
  // 波是相位场：位移方向**都相同**（默认世界 y），但幅度由位置与时间共同决定，
  // 于是同一时刻不同位置的点高度不同——看到的是「一列波在传播」，不是「一个
  // 刚体在摆」。两者可以同时开（波叠加在旋转之上），所以不做成互斥开关。
  //
  // <h2>写法</h2>
  // 位移 = A*(sin(φ) − sin(φ−ω))，φ = K·(轴投影) − t·ω。
  // 取差分而不是直接写 `vy=A*sin(φ)`：直接写是**赋值**，每 tick 都被覆盖成
  // 同一个正弦值，粒子只会原地抖（实测幅度只有设定值的 1/20）。差分式的累加
  // 在 t 上正好积分出 −cos，且不读 y，所以与任何其它运动正交。
  // 这一点与 bob 的「差分式」是同一个道理（见 speedExpression 里 bob 的注释）。
  waveAmp: 0,       // 波幅（格），0 = 不启用
  waveLen: 6,       // 波长（格）
  waveSpeed: 0.12,  // 相位速度（弧度/tick），正负决定传播方向
  // 波的传播轴：'x' 默认（水平铺开的形状像水面波），'z' 或 'y' 见选项表。
  waveAxis: 'x',
  // 波的方向（位移沿哪一根轴）：默认 'y'（上下起伏，最像水面/声波）。
  waveDir: 'y',
  // 朝向：把整个形状绕三个轴转，单位是度。默认全 0 = 躺在 xz 平面上。
  // 想让图案竖起来（换到 yz / xy 面）或者随便歪一个角度，就动这三个。
  tiltX: 0,
  tiltY: 0,
  tiltZ: 0,
  // 朝向的第二种说法：「先立起来，再转到某个方向」。这两个和上面三个欧拉角
  // 二选一——只要 stand/facing 有一个非 0 就用它们，否则用 tiltX/Y/Z。
  //
  // 为什么加这一对：三个欧拉角能表示的朝向有很多种写法（同一个朝向可以由
  // 不同组合得到），而且 tiltY 在平躺时有"绕自己法线转"的退化（看起来没反应，
  // 这是几何必然、不是 bug，用户 2026-11-15 问过）。stand/facing 只有一种解释：
  // stand 把盘面绕 x 轴立起来（0=躺平，90=竖直），facing 再绕世界 y 轴转到
  // 想让它面向的那一边。
  stand: 0,
  facing: 0,
  // 边缘静止：自转角速度按半径衰减，外圈逐渐停住。0 = 不启用（整团刚体自转）。
  // 自转轴：'shape' = 跟随形状自己的法线，'y'/'x'/'z' = 钉死在世界轴上。
  //
  // 2026-11-15 补的。以前自转恒定绕世界 y 轴，tiltX=90 把盘面竖起来之后点还在
  // 绕竖直轴转，于是越转越飞出盘面（实测 300 tick「距盘面平均位移」从 0.37 涨到
  // 4.39，散架）。改成跟随法线后，竖起来的盘绕自己的法线转，就是传送门效果。
  spinAxis: 'shape',
  edgeLock: 0,
  // 混沌：换成「旋转轴自己也在变」的自转，外加一层弹性胀缩。
  //
  // 这四个是**通用**参数，不是某个形状的专属——任何形状打开 chaosWobble 就会
  // 从定轴自转换成混沌翻滚，打开 breath 就会开始呼吸。默认全关，所以以前的
  // 指令一个字都不会变。
  chaosWobble: 0,   // 换向幅度：轴摆动的深度，0 = 不启用
  chaosSpeed: 0.028, // 换向快慢（弧度/tick 量级）
  breath: 0,        // 胀缩幅度：0 = 不启用
  stiff: 0.1,       // 弹性刚度：越大回拉越快（一阶跟随的增益）
  // 流光：亮度承载图案，粒子本身照常铺满。
  //
  // 这是把「光的旋臂」那套搬成通用能力。核心不是几何，是**每 tick 改 alpha/size**：
  // 速度表达式能读 x/y/z、能写 alpha/size（customMove 每 tick 回写这几个字段，
  // 见 src/sim/simulator.js:219），于是「哪些点亮着」可以每 tick 重新算，与位置无关。
  //
  // 能不能流光，取决于**能否只用 x/y/z 反推出一个沿图案变化的相位**：
  //   球面 → 经度 atan2(z,x)；波纹面 → 高度 y；螺旋线 → 沿线 y；
  //   玫瑰/银河 → 极角 + log 半径；立方体/棱锥 → 斜向平面波。
  // 15 个形状里 13 个能直接上。反推不出来的只有位置纯随机的（混沌球只能整团
  // 明暗）和太窄的一维形状（V 形扫过去只是闪一下）。光的旋臂自己不用它——
  // 它已经有臂宽/星尘底噪/图案转速三个更贴身的滑杆。
  //
  // 默认 0 = 完全不动，老指令一个字节都不变。
  //
  // 参数名用 glow 而不是 flow：波纹面自己已经有一个 `flow`（水面流动速度，
  // 默认 0.035），同名会被它的 params 覆盖掉，于是「关掉流光」反而把水停下。
  // 这是实测发现的——第一版叫 flow，跑出来 15 个形状里只有波纹面的指令变了。
  glow: 0,          // 流光：亮带对比度，0 = 不启用
  // 流光的方式：相位从哪来。四种都只改亮度、不改几何，差别只在「什么东西决定
  // 一颗粒子此刻亮不亮」——形状坐标 / 方位角 / 到中心的距离 / 什么都不看。
  // 后三种几乎不动 size，专门给「半径小、粒子一放大就挤成一团」的形状用。
  glowMode: 'flow',
  // 流动快慢：**弧度/tick**，与光的旋臂的 `pattern` 同一量纲（那个是 0.05）。
  //
  // 第一版写成「每秒几圈」，默认 0.25 → 0.25*2π*20 = 31.4 弧度/秒，
  // 浏览器实测是 5 圈/秒：亮带还没走到下一帧就已经转过去了，看起来是整团
  // 在闪而不是在流。改成弧度/tick 后默认 0.05 正好是「约 6 秒走一圈」，
  // 慢到能看清亮带扫过去。
  glowSpeed: 0.05,
  // 着色：让每一颗自己算颜色，而不是整团共用一个色。
  //
  // 为什么以前做不到：`parameter` 家族的指令在 `color` 那四个数字里写死一种颜色，
  // 仿真里 `_emitOne` 对非 rgba 分支一律 `color = this.color`（src/sim/simulator.js:925）。
  // 表达式里写 `cr=...` 对它们**完全无效**——实测同一份表达式换成普通 parameter
  // 跑 200 颗，颜色只有 1 种。
  //
  // 能做的是 `rgba-*` 四个变体：它们的签名里根本没有 `color` 参数，颜色一律取自
  // 表达式算出来的 `cr`/`cg`/`cb`/`alpha`。实测 `rgba-polar-parameter` 200 颗
  // 得到 200 种不同颜色。
  //
  // 所以这里不是一个「新滑杆」，而是**换子命令**：选了非单色就把
  // `parameter` 换成 `rgba-parameter`、把颜色行拼进表达式（见 tintLines）。
  // 默认 'none' 时子命令与指令文本一个字节都不变。
  tint: 'none',
  // 渐变/彩虹的第二端颜色。rainbow 模式不用它（色相轮自带两端）。
  color2: '#ff8ad6',
  // 彩虹绕几圈色相：1 = 整个形状走完一圈色相轮。太小看不出彩虹，太大碎成噪声。
  // 写非整数会被取整（见 tintLines）：色轮是周期性的，1.5 圈只会多一道接缝。
  tintSpread: 1,
  // 渐变的两个端点是否首尾相接。true = 从 color 走到 color2 再走回来，
  // 闭合形状上色带没有断口（默认）；false = 从 color 一路到 color2 就停，
  // 接缝处是一道硬边，适合「上下两色」那种刻意的分割。
  tintLoop: true,
  // 色相/亮带走动的速度（弧度/tick），0 = 静止。量纲与 glowSpeed 一致。
  tintAnim: 0,
  // 生长：每秒长出来的颗数。0 = 一次性铺完（默认，与以前逐字节相同）。
  // 非 0 时子命令换成 tick 家族：每 tick 生成 cpt 颗，图案一点点长出来。
  growRate: 0,
  // 组名：这条指令生成出来的粒子归到哪个（或哪些）组。
  //
  // 为什么要有这个：以前是写死的 `shape`，于是整张地图所有装饰共用一个组，
  // `group remove shape` 会一起端掉——做建筑的人不可能只有一个装饰。
  //
  // 机制上一个名字可以同时属于多个组，用竖线隔开：`engine_core|engine_all`。
  // 之后 `group remove engine_core` 只清核心，`group remove engine_all` 清整个发动机。
  // 实测（2026-11-18）：带竖线的名字**必须加双引号**，否则 Brigadier 报
  // 「多余的尾随内容: '|b'」；`engine:core` 这种带冒号的也一样要引号。
  // 引号由 {@link groupArg} 按 Brigadier 的 escapeIfRequired 规则自动补，
  // 所以默认值 `shape` 是全小写字母、不加引号的，老指令一个字节都不变。
  group: 'shape',
};

export const PARTICLE_CHOICES = [
  'minecraft:end_rod',
  'minecraft:firework',
  'minecraft:crit',
  'minecraft:smoke',
  'minecraft:flame',
];

/**
 * 每个形状的「相位」表达式：一个沿图案走一圈就是 2π 的量。
 *
 * <p>键是形状 id，值是 (p) => 表达式片段（含 `flp=` 赋值）。
 * 返回 `null` 表示这个形状不参与流光。
 *
 * <h3>为什么是这张表，而不是塞进每个形状的 build</h3>
 * 相位只跟**铺点方式**有关，与形状的其它参数无关，放这里能一眼看到全部 15 个。
 * 而且它是「后处理」——挂在生成好的指令尾巴上，不动形状本身的表达式。
 *
 * <h3>各形状为什么这么选</h3>
 * 判据只有一个：**相邻的粒子要不要一起变亮**。一起变 = 看见一条带在扫（用户说的
 * 「圆环在自转」），各自变 = 看见颗粒在闪。
 *
 * 实测办法（`_tools/tmp/glow5_probe.mjs`）：取每个粒子最近的邻居，算它们 alpha
 * 时间序列的相关系数，记作**空间相干度**。球面用经度相位是 **0.93**（铁证：就是
 * 一条环），换成三向 sine 干涉后 **0.12**。
 *
 * 由此得出三类：
 * - **不能再用经度/高度的一维相位**（球面/球壳/圆柱/环面/心形）：一维相位在整个
 *   球面上只有一维自由度，投影出来必然是环或横带。改用**三向 sine 干涉**
 *   `sin(kx)+sin(ky)+sin(kz)`，它会自然形成许多尺度与邻居间距相当的斑块。
 * - **本来就是斑块状**（立方体/棱锥/混沌/波纹面）：斜波或等高线已经很好——用户
 *   原话「倒是立方体，三棱锥还有点感觉」。
 * - **窄长形状要更高的空间频率**（V 形、螺旋线、银河）：点间距只有球面的 1/5~1/18，
 *   同样的 k 会把整条形状包成一个斑块。按最近邻间距反比放大 k。
 *
 * 三向 sine 的振幅与频率要**分开调**：振幅决定「斑块与斑块的亮度差」（太低看不
 * 出斑块），频率决定「斑块多大」（太高碎成雪花）。实测球面 A=2.5、k=0.8 时得到
 * 3~4 个大斑块、相干 0.59；A=3.5、k=1.2 时 35 个小斑块、相干 0.13。
 */
const FLOW_PHASE = {
  // 球类：三向干涉。A/k 按半径 5 标定（球面最近邻间距 0.379）
  sphere: () => 'flp=3.2*(sin(1.0*x+0.4)+sin(1.0*z+1.3)+sin(1.0*y+2.6))',
  shell: () => 'flp=3.2*(sin(1.0*x+0.4)+sin(1.0*z+1.3)+sin(1.0*y+2.6))',
  // 环面：主半径方向已经是环，加垂直方向的一维相位就够（斑块沿大环爬）
  torus: () => 'flp=2.6*y+2.0*sin(1.1*x+0.7)+2.0*sin(1.1*z+1.9)',
  // 圆柱/螺旋线：轴向 y 走慢，加周向的两向干涉打散成斑块
  cylinder: () => 'flp=1.6*y+1.8*sin(2.0*x+0.5)+1.8*sin(2.0*z+1.7)',
  helix: () => 'flp=1.2*y+2.2*sin(4.4*x+0.5)+2.2*sin(4.4*z+1.7)',
  // 心形：极角 + 三向干涉（纯极角会让整条轮廓一起亮）
  heart: () => 'flp=1.6*atan2(y,x)+2.6*sin(1.4*x+0.4)+2.6*sin(1.4*y+2.1)',
  // 玫瑰：极角负责花瓣，半径方向负责内外
  rose: () => 'flp=4*atan2(z,x)+1.5*sqrt(x*x+z*z)',
  // 立方体/棱锥：斜向平面波最好用（用户点名这两个有感觉），保留
  cube: () => 'flp=0.9*(x+y+z)',
  pyramid: () => 'flp=0.9*(x+y+z)',
  // 波纹面：等高线天然成带
  wave: () => 'flp=2.4*y',
  // 银河类：对数螺线相位 + 三向干涉补细节
  // 银河：对数螺线相位 + 半径方向的线性项。后者的作用不是几何而是**提高空间频率**——
  // 内圈点距只有 0.04（球面的 1/9），不加这一项整条臂会一起亮（相干 0.70）。
  galaxy: () => 'flp=2*atan2(z,x)+2.4*log(max(sqrt(x*x+z*z),0.001))+22*(sqrt(x*x+z*z)-2*atan2(z,x))',
  spiral: () => 'flp=2*atan2(z,x)+3*log(max(sqrt(x*x+z*z),0.001))',
  // V 形只有一维、点距 0.021，必须高频率否则整条一起亮。实测 k=26 相干 0.82、
  // 80→0.40、160→0.30、260→0.29、380 又回到 0.74（频率高过采样率就开始混叠）。
  vshape: () => 'flp=200*x',
  // 混沌球半径 6、点距 0.11，比球面密，k 略放大
  chaos: () => 'flp=0.8*(x+y+z)',
};

/**
 * 这个形状有没有通用流光的相位函数。
 *
 * <p>面板拿它决定「流光」两个滑杆要不要置灰：光的旋臂自带亮度逻辑（臂宽 /
 * 星尘底噪 / 图案转速），通用流光会覆盖它算出来的 alpha，所以它没有相位函数。
 * 置灰比藏起来好——藏起来用户会以为「这个形状没做流光」，置灰加一句说明才是
 * 真相：它有自己的那一套。
 */
/** 流光的四种方式在 note 里怎么写。 */
export const GLOW_NOTE = {
  flow: '流光', sweep: '绕圈灯塔', ripple: '同心涟漪', pulse: '整体呼吸',
};

export function hasFlowPhase(shapeId) {
  return Boolean(FLOW_PHASE[shapeId]);
}

/**
 * 把流光段拼到指令末尾。
 *
 * <p>做法是找到指令里**最后一个带引号的参数**（就是速度表达式），剥掉引号，
 * 接上流光段再补回引号。这样不需要改任何形状的 build，也不必给指令加新参数。
 *
 * <h3>三个必须写对的地方</h3>
 * 1. **速度式是 `"null"` 时要垫底座**。`null` 表示「不接管速度、走原版 tick」，
 *    而流光必须每 tick 求值才能改 alpha/size，所以得先给一句 `vx=0;vy=0;vz=0;`
 *    让 customMove 跑起来。实测这样写位置完全不动（初速本来就是 0），
 *    只是把「不接管」换成「接管但位移为 0」。
 * 2. **必须放在最末尾**。alpha/size 跨 tick 保留，写相对式（`alpha=alpha*k`）
 *    会指数发散——实测 `size=size*1.5` 两 tick 就是 2.25，几十 tick 后溢出。
 *    而且如果放在别的 `alpha=` 之前会被后面的覆盖。
 * 3. **alpha 要夹到 1**。不夹的话 `band` 越界时 alpha 能到 7.30、size 到 28，
 *    画面上是一颗颗过曝的白点（立方体棱边判据踩过这个坑）。
 *
 * @param {string} command 形状自己生成的指令
 * @param {string} phase 相位表达式片段
 * @param {number} amt 流光强度 0..1
 * @param {number} speed 流动快慢
 * @returns {string} 拼好流光段的指令
 */
function appendFlow(command, phase, amt, speed, mode) {
  const matches = [...command.matchAll(/"([^"]*)"/g)];
  if (matches.length < 2) return command;   // 至少 expr + speed 两段
  const last = matches[matches.length - 1];
  const seed = last[1] === 'null' ? 'vx=0;vy=0;vz=0' : last[1];
  // 相位推进速度直接按弧度/tick 用，不做 2π 换算：光的旋臂的 `pattern` 也是这个
  // 量纲（0.05 rad/tick ≈ 6 秒一圈），两个滑杆拉到同一个数时观感一致。
  const rate = speed ?? 0.05;
  // band 用三次方：亮带边界收硬，看起来是一条清楚的带而不是一团雾。
  // 光的旋臂用四次方（更细的臂），通用版用三次方是因为要照顾立方体/棱锥那种
  // 「一块亮面」——四次方会把面切成一条线。
  // 暗部基线随 amt 一起抬：amt=0.9 时 base=0.45。这是 2026-11-17 改的，之前固定
  // 0.10，用户看到的是「球只剩一条亮环、其余几乎看不见」。球面上相邻粒子的亮度
  // 差必须留出层次，但整团得一直在——否则看不出是个球。
  const lines = flowLines(phase, amt, rate, mode);
  const speedExpr = `"${seed};${lines}"`;
  return command.slice(0, last.index) + speedExpr
    + command.slice(last.index + last[0].length);
}

/**
 * 流光的四套相位。全部只写 alpha（外加一点 size），不碰几何。
 *
 * <p>骨架一致：先算一个 0..1 的亮带系数，再用「暗部基线 + 亮带增益」换出 alpha。
 * 暗部基线必须随强度一起抬——amt=0.9 时是 0.45，否则整团只剩一条亮带、
 * 其余几乎看不见。
 *
 * @param {string|null} phase flow 专用的相位片段（`flp=...`）
 * @param {number} amt 强度 0..1
 * @param {number} rate 弧度/tick
 * @param {string} mode flow | sweep | ripple | pulse
 */
function flowLines(phase, amt, rate, mode) {
  // 暗部基线：常数项 2026-12-04 从 0.15 抬到 0.25（用户「那些基础亮度的粒子提亮一点」）。
  // 抬常数不抬斜率，暗部每一档都 +0.10，亮部顶到 1.0 不变。
  const base = fmt(0.25 + 0.34 * amt);
  if (mode === 'sweep') {
    // 方位角 s1 是出生时的 atan2(z,x)，不随自转更新——亮带因此留在原始方位，
    // 粒子从它下面转过去。这正是密度波的样子，不是 bug。
    return 'flw=sin(s1+t*' + fmt(rate) + ')'
      + ';flw=max(flw,0)'
      + ';flw=flw*flw*flw'
      + `;alpha=min(${base}+${fmt(0.78 * amt)}*flw,1)`
      // 尺寸只给一点：绕圈灯塔的看点是「亮带扫过去」，不是「粒子胀大」。
      + `;size=${fmt(0.9 + 0.2 * amt)}+${fmt(0.35 * amt)}*flw`;
  }
  if (mode === 'ripple') {
    // 相位取「到中心的距离 + 一点纵向偏移」，不是纯 dis：
    // 球面/球壳上每颗的 dis 都等于半径，纯 dis 会退化成整团一起亮暗（与 pulse 撞车）。
    // 加上 dy 之后平面形状上仍是同心环，球面上纵向也有变化。
    // 环间距 = 2π/1.6 ≈ 3.9 格，与形状尺寸无关；半径越大环越多，本来就该这样。
    return 'flr=sin((dis+1.2*dy)*1.6-t*' + fmt(rate * 2.0) + ')'
      + ';flr=max(flr,0)'
      + ';flr=flr*flr*flr'
      + `;alpha=min(${base}+${fmt(0.78 * amt)}*flr,1)`
      + `;size=${fmt(0.9 + 0.2 * amt)}+${fmt(0.35 * amt)}*flr`;
  }
  if (mode === 'pulse') {
    // 没有任何空间项：整团同亮同暗。尺寸一个字节都不动——这就是给
    // 「半径小、粒子一变大都挤在一起」准备的那一档。
    // 曲线是「抬起来的一半正弦」，不是 max(sin,0)^2：后者一半周期被夹在 0、
    // 另一半从 0 突然爬起来，两端都是折角，呼吸看起来像开关。
    // 增益取 1-base：整团同时到峰值，超出 1 会被 min(...,1) 压成一段平顶，
    // 那又是一处折角。取 1-base 之后峰值正好碰到 1.0，全程是一个完整正弦。
    return 'flq=0.5+0.5*sin(t*' + fmt(rate * 2.0) + ')'
      + `;alpha=${base}+${fmt(1 - Number(base))}*flq`;
  }
  // flow：原来的那套，一个字都没动。
  return [
    phase,
    `fls=sin(flp+t*${fmt(rate)})`,
    'flb=max(fls,0)',
    'flb=flb*flb*flb',
    // 第二层：**出生位置哈希**的闪烁。dx/dy/dz 是出生偏移、恒定不变，所以每颗粒子
    // 的相位固定且彼此无关，邻居之间零相关——这正是「各亮各的」。
    //
    // 第一版用的是平面波 `sin(16.3x+13.7y+15.1z + t*rate*2.7)`，在球面上没问题，
    // 但在立方体/棱锥这种规则网格上会跟格点拍出**莫尔纹**（实测邻居相关 -0.32 /
    // -0.41，成片的条带而不是颗粒）。位置哈希在所有形状上都是 0.00~0.03。
    //
    // `sin(h*12.9898+...)` 是常用的 GLSL 哈希（BC 系数的变体），floor 取小数部分
    // 得到 [0,1) 的伪随机数；再乘 2π 变成相位。
    'flh=sin(dx*12.9898+dy*78.233+dz*37.719)*43758.5453',
    'flh=flh-floor(flh)',
    `flh=sin(flh*6.283185+t*${fmt(rate * 2.7)})`,
    'flh=max(flh,0)',
    'flh=flh*flh',
    // 亮部 = 光带 0.78*amt + 闪烁 0.62*amt。两层加起来略超 1 是故意的：
    // 光带与闪烁同时到峰值时夹到 1，那一下最亮。
    `alpha=min(${base}+${fmt(0.78 * amt)}*flb+${fmt(0.62 * amt)}*flh,1)`,
    // 尺寸跟着亮度走，亮部才显得大。上限 4.0：再大 WebGL 里会裁成方块。
    `size=${fmt(0.8 + 0.4 * amt)}+${fmt(1.5 * amt)}*flb+${fmt(1.0 * amt)}*flh`,
  ].join(';');
}

/**
 * 把「自转 + 上下摆动 + 整体平移」合成一段 speedExpression。
 *
 * <h2>为什么这些效果都写在速度里</h2>
 * 带 speedExpression 的粒子每 tick 是 {@code pos += v}（customMove 把原版摩擦与
 * 重力都回滚了），所以 v 是**每 tick 的位移**。任何周期性运动都能表达成
 * 「此刻我想要的速度」，不需要模组提供额外的动画通道。
 *
 * <h2>顺序不能乱</h2>
 * 自转和摆动都会改写 vx/vy/vz，所以**基线位移必须最后加**：先算自转（那是绕 y 轴
 * 的圆周运动，只动 x/z），再叠加摆动（只动 y），最后把整体平移加上去。
 * 反过来写会让平移量被自转公式当成「相对中心的偏移」再转一次，
 * 表现为图案一边平移一边被拧成螺旋。
 *
 * <h2>摆动为什么不是直接给 vy</h2>
 * 直接写 {@code vy=sin(t*k)*amp} 得到的是「速度按正弦变化」，位置是它的积分
 * （-cos），看上去确实在上下摆动，但**摆动中心会随时间漂移**：一旦把幅度调大，
 * 图案会整体往上跑。这里用「对目标高度做比例回拉」：
 * <pre>
 *   target = amp*sin(t*k)     想要的偏移
 *   vy    += (target - y) * gain
 * </pre>
 * 它是一阶跟随，稳态误差与 gain 成反比，而 y 被钉在 target 附近不会跑掉。
 */
function speedExpression(p, edgeR, override) {
  const parts = [];
  // 混沌开关：任何一个混沌项打开，就走 chaosExpression 那条路。
  const chaos = p.chaosWobble > 0 || p.breath > 0;
  // 自转段是否已经写过 vy（轴不是世界 y 时，精确旋转本身会产生竖直分量）。
  let writesVy = false;

  if (override) {
    // 形状给了自己的速度式（银河卷入的旋臂内流就是这样）。那种情况通用自转
    // 不参与——两套自转同时写 vx 只会互相覆盖。混沌仍然叠上去，但用叠加模式
    // （vx=vx+...），于是「旋臂在卷」和「整团在翻滚」可以同时成立。
    parts.push(override);
    if (chaos) for (const line of chaosExpression(p, edgeR, true)) parts.push(line);
  } else if (chaos) {
    // chaosExpression 已经算好 vx/vy/vz 三条了，这里只负责再叠通用运动。
    for (const line of chaosExpression(p, edgeR)) parts.push(line);
  } else if (p.spin) {
    // 精确旋转（推导见 docs/造型库.md §2）：v = R(θ)·pos − pos，cosθ=1/n、sinθ=a/n。
    //
    // 边缘静止要**改角速度**，不是改位移。第一版写成 `v=(R·p−p)*g`，跑 400 tick
    // 后 rMean 从 3.925 掉到 3.001：因为 (1−g)p + g·Rp 是 p 与 Rp 之间的线性插值，
    // 两点等长但插值点在弦上，长度必然短一截——每 tick 缩一点，累积起来就是整团
    // 往中心塌。改成让转速本身乘 g（a_eff = g·a）之后，每 tick 仍是严格旋转，
    // 半径逐 tick 精确不变，只是边缘转得慢、中心转得快。
    //
    // 绕哪根轴由 spinAxis 决定（见 spinRotationLines）：默认跟随形状法线，
    // 所以 tiltX=90 竖起来之后是绕自己的法线转（传送门），而不是绕世界 y 轴把点甩出去。
    // 自转同样要读局部坐标：整团平移出去之后，绕世界原点转等于把图案甩到
    // 半径≈平移量 的大圆上（实测质心会被卷成螺旋、不跟着 drift 走）。
    const tr = translationOf(p);
    let co = null;
    if (tr.tx || tr.ty || tr.tz) {
      if (tr.tx) parts.push(`tx=${tr.tx}`);
      if (tr.ty) parts.push(`ty=${tr.ty}`);
      if (tr.tz) parts.push(`tz=${tr.tz}`);
      parts.push(tr.tx ? 'lx=x-tx' : 'lx=x');
      parts.push(tr.ty ? 'ly=y-ty' : 'ly=y');
      parts.push(tr.tz ? 'lz=z-tz' : 'lz=z');
      co = { x: 'lx', y: 'ly', z: 'lz' };
    }
    const rot = spinRotationLines(p, edgeR, co);
    for (const line of rot.setup) parts.push(line);
    for (const line of rot.spin) parts.push(line);
    writesVy = rot.writesVy;
  } else {
    parts.push('vx=0');
    parts.push('vz=0');
  }

  if (p.bobAmp) {
    // 刚体上下摆：目标是「整团一起上下」，而不是「每颗都飞到同一个高度」。
    //
    // 两种写法，取决于这一段之前 vy 有没有被别人写过：
    //
    // 【A 普通模式】一阶跟随：(target - (y-dy)) * GAIN
    //   用 (y-dy) 而不是 y —— dy 是这颗粒子出生时的高度，所以 (y-dy) 是它相对
    //   原位的偏移。拿它去追同一个目标，等于所有粒子被同一个位移推着走，形状
    //   保持；直接追 y 的话，球顶(球面形状 y 在 0..2R)会被压成同一高度的一层
    //   薄片——实测 yMean 3.925 → 1.379、yAbsMax 5 → 1.379，球形彻底没了。
    //   一阶跟随对正弦输入的稳态幅度是 A/sqrt(1+(w/g)²)，即实际摆幅比设定值小
    //   （w=0.05、g=0.12 时只剩 93.4%）。这里把系数在生成时预先取倒数补偿掉。
    //
    // 【B 混沌/自定义速度式】纯平移的差分式：A*(sin(t·w) - sin((t−1)·w))
    //   为什么反馈式在这里不能用（2026-11-16 实测）：混沌模式下 (y-dy) 里混进了
    //   旋转与胀缩造成的位移，它不再是「bob 造成的偏移」。拿这个混合量去做反馈，
    //   每颗粒子的误差方向都不一样，于是整团被拉歪——实测「混沌+摆动」400 tick
    //   后 y 偏移的标准差 0.51~0.97，而单独 bob 时是 0.00（完美保形）。
    //   差分式不读 y，只把「这一 tick 该平移多少」加到 vy 上，累加起来正好是
    //   A·sin(t·w)，与形状完全解耦。实测与理想正弦的最大偏差 0.10（旧写法 0.68）。
    //
    // 【C rise 同时开】也走差分式：见下面 stacked 的注释。默认（rise=0）不变，
    //   所以老指令的行为逐字不变。
    //
    // 用 t-1 而不是 t−dt：t 每 tick 加 1（见 simulator 的 customMove）。
    const GAIN = 0.12;
    const w = fmt(p.bobFreq);
    // 「必须用差分式」的三种情况：
    //   1) 混沌/override —— vy 已经被写过，反馈式里 (y-dy) 混进了旋转与胀缩的位移
    //   2) 同时开了 rise —— 一阶跟随把 y 强行拉回目标高度，稳态时上升速度被回拉项
    //      完全抵消，实测 rise=0.02 时质心 y 在 1200 tick 后只有 0.3（应该 24.0）。
    //      这是数学必然，不是参数没调好：一阶跟随收敛到 target 时 vy 必然趋 0。
    //      差分式不读 y，只把「这一 tick 该平移多少」累加，与 rise 正交。
    const stacked = chaos || override || p.rise !== 0;
    const line = stacked
      ? `${fmt(p.bobAmp)}*(sin(t*${w})-sin((t-1)*${w}))`
      : `(${fmt(p.bobAmp * Math.sqrt(1 + (p.bobFreq / GAIN) ** 2))}*sin(t*${w})-(y-dy))*${fmt(GAIN)}`;
    // 混沌/自定义速度式下 vy 已经被写过，这里必须叠加而不是覆盖，
    // 否则上下摆会把竖直方向的所有运动抹掉，看起来就是「一摆就只剩摆动」。
    //
    // 但 **rise 触发的那一种 stacked 不能叠加**：差分式产出的是「本 tick 该位移
    // 多少」，语义已经和 vy 一致（customMove 是 pos += v），而 rise 也是每 tick
    // 位移 rise。两者直接相加即可。如果这里写成 vy=vy+...，rise 每 tick 又会在
    // 末尾被加一次（下面那句 `vy=vy+rise`），于是变成二次累积——实测
    // rise=0.02 + bobAmp=2 跑 1000 tick，质心 y 冲到 10111（应该 20 左右）。
    //
    // 所以判据不是「stacked」，而是「vy 在这一 tick 已经是位移量了吗」：
    //   - chaos/override：vy 是别人算好的位移，要叠加
    //   - 只有 rise：vy 此刻还是上一 tick 的速度（一阶跟随会把它变成位移），
    //     差分式可以直接赋值
    parts.push(chaos || override ? `vy=vy+${line}` : `vy=${line}`);
  } else if (!chaos && !override && !writesVy) {
    // writesVy 时 vy 由旋转本身给出（斜轴转、立着的形状），不能再补一句 0。
    parts.push('vy=0');
  }

  // 基线位移最后加，且用 += 而不是 =（保留上面算出来的分量）。
  if (p.drift) parts.push(`vx=vx+${fmt(p.drift)}`);
  if (p.driftZ) parts.push(`vz=vz+${fmt(p.driftZ)}`);
  if (p.rise) parts.push(`vy=vy+${fmt(p.rise)}`);

  // 径向散开与爆发-聚拢：都是「沿出生方向往外推」，只是速度曲线不同。
  //
  // <h2>为什么方向必须取出生偏移 dx/dy/dz</h2>
  // 先排除一个看起来更自然的写法：按当前位置 `x/|x|` 推。它有两个毛病，都实测过：
  //   1) **无自转时指数爆炸**。`vx=vx+x*k/|x|` 里 `vx` 是上一 tick 的速度
  //      （customMove 每 tick 先写 `d.vx=this.vx` 再执行表达式），所以这是速度
  //      的累加；而右边又依赖位置，位置又由速度积分得到——正反馈。实测爆发
  //      400 tick 半径从 3 涨到 1982，散开从 3 涨到 1607。
  //   2) 出生方向是常数向量，`vx` 累加出的是 sin 的积分（−cos），位置再积分是
  //      −sin，正好是稳定振荡，不会发散。
  //
  // <h2>已知局限：与自转同开会变形</h2>
  // 出生方向在自转下不再等于当前径向，于是爆发过程中形状会被拧一下。
  // 实测（球面 r=3、300 颗、burst=10、跑 300 tick，看半径标准差）：
  //   spin=0      ±0.00      spin=0.005  ±1.48
  //   spin=0.002  ±0.44      spin=0.01   ±2.57
  //   spin=0.02   ±2.72      spin=0.05   ±4.89
  // 也就是「自转 ≤0.005 时基本保形，再大就明显」。这条不做特殊处理：
  // 想同时要转和呼吸，本来就该用 `breath`（胀缩，走 chaosExpression，它是
  // 按出生半径等比缩放的，与自转正交、实测保形），而不是爆发。
  // 爆发是给「不转，只呼吸」的恒星准备工作（聚变核心、行星发动机）。
  //
  // 名字用 gr 不用 rr：rr 在 chaosExpression 里已经是一个局部半径，两条路同时开
  // 时虽然按语句顺序不会互相污染，但留着两个含义不同的同名变量迟早看错。
  // 加一个极小值兜底：形状中心那颗粒子的偏移是 0，除它会得到 NaN，而 NaN 会让
  // 这颗粒子按 customMove 的规则直接死掉。
  if (growOutward(p)) {
    parts.push('gr=sqrt(dx*dx+dy*dy+dz*dz)');
    parts.push('gr=max(gr,0.0001)');
    if (p.spread) {
      // 散开有两种形态，二选一：
      //   有界（spreadRange>1）→ 朝目标半径一阶跟随，目标在 gr 与 gr*range 之间往返
      //   无界（原来的）→ 每 tick 沿出生方向推 s 格，一直往外涨
      //
      // 有界这条是 2026-11-20 加的，直接回应用户「到一定大小后收缩为一点从头重新散开」。
      // 硬截断（超上限就压回球面）与销毁重生（destory）都试过、都不行：
      // 前者整团塌成一层壳（半径范围 30.2[30~30]），后者 3497 颗 → 453 颗 → 全空。
      // 只有跟随能同时保形与往返：实测 cv 恒 0.226、1600 tick 无漂移。
      if (p.spreadRange > 1) {
        const w = fmt(p.spreadFreq > 0 ? p.spreadFreq : 0.05);
        const rng = fmt(p.spreadRange - 1);
        // 复用 spread 滑杆当跟随刚度：它原本是「每 tick 推几格」，量级 0.02~0.2
        // 正好落在一阶跟随的合适区间。夹到 0.02~0.6 防两个极端。
        const k1 = fmt(Math.min(Math.max(p.spread, 0.02), 0.6));
        // kk 从 0 走到 1 再回到 0；余弦保证折返点速度为 0，不会突然顿一下。
        parts.push(`kk=0.5-0.5*cos(t*${w})`);
        parts.push(`tr=gr*(1+${rng}*kk)`);
        parts.push('cr2=max(sqrt(x*x+y*y+z*z),0.0001)');
        parts.push('er=tr-cr2');
        // 【必须沿**当前**半径方向拉，不能沿出生方向】
        // 这条是 2026-11-20 实测出来的硬结论。沿出生方向（dx/gr）时，粒子被
        // 自转挪到别处之后，「出生方向」与「当前位置」不再共线，跟随力于是有了
        // 切向分量，与自转耦合形成共振——实测 900 tick 半径从 12.6 涨到 3.6e19。
        // 沿当前方向（x/cr2）就与自转正交，cv 恒 0.23、900 tick 无漂移。
        parts.push(`vx=vx+x/cr2*er*${k1}`);
        parts.push(`vy=vy+y/cr2*er*${k1}`);
        parts.push(`vz=vz+z/cr2*er*${k1}`);
      } else {
        const s = fmt(p.spread);
        parts.push(`vx=vx+dx/gr*${s}`);
        parts.push(`vy=vy+dy/gr*${s}`);
        parts.push(`vz=vz+dz/gr*${s}`);
      }
    }
    if (p.burst) {
      // 简谐力：`burst*w*sin(wt)/(2*gr)` 的径向位移，积分一次就是
      // 位置 `burst/2*(1-cos(wt))`——从 0 出发、峰值 burst、一个周期回 0。
      // 把 w 显式写进系数，`burst` 才真的是「最远散开多少格」，与节奏解耦。
      const w = fmt(p.burstFreq > 0 ? p.burstFreq : 0.07);
      const amp = fmt(p.burst * (p.burstFreq > 0 ? p.burstFreq : 0.07) / 2);
      parts.push(`bw=${amp}/gr*sin(t*${w})`);
      parts.push('vx=vx+dx*bw');
      parts.push('vy=vy+dy*bw');
      parts.push('vz=vz+dz*bw');
      // 散开时变淡：只在 burst 打开时压，且按**爆发进度**而不是半径比。
      //
      // 【2026-11-20 修】原来是 `max(1-f*(rr/br-1),0.15)`，用当前半径 / 出生半径。
      // 这个公式只在有界爆发下成立：散开是无界的，rr/br 会涨到几十倍，
      // `max(...,0.15)` 把整团连同底噪一起压到 15% 下限——用户看到的正是
      // 「只能看见旋臂，圆盘没了」。实测他那组（散开 .065 + 爆发 9 + 变淡 .3）
      // 跑 600 tick：69% 粒子 α<0.2、中位数 0.115。
      // 现在用 burst 自己的相位 `0.5-0.5*cos(t*w)`（0=没炸开、1=最远）当进度，
      // 与半径完全解耦，散开再怎么涨也不会误伤亮度。下限从 0.15 提到 0.25。
      if (p.burstFade > 0 && p.burst) {
        const f = fmt(Math.min(p.burstFade, 1) * 0.85);
        const w = fmt(p.burstFreq > 0 ? p.burstFreq : 0.07);
        parts.push(`pr=1-(0.5-0.5*cos(t*${w}))`);
        parts.push(`alpha=max(1-${f}*pr,0.25)`);
      }
    }
  }

  // 正弦波：相位沿一根轴传播、位移沿另一根轴，是「波」不是「刚体摆」。
  // 放在径向段之后、流动色之前：它只做位移叠加（vx=vx+...），与上面两段正交。
  for (const line of waveLines(p)) parts.push(line);

  // 流动色：着色时每 tick 改写 cr/cg/cb，让色相沿图案"走"起来。
  //
  // 必须写在速度式里——生成阶段的表达式只在铺点那一刻跑一次，写在那里的
  // `ph` 之类自定义变量**不会保留到速度阶段**（实测三颗粒子读回来都是常量）。
  // 速度阶段只能读协议字段，所以相位用位置 `x/y/z` 推导：对球面、平面、
  // 立方体一律成立，而 `ds1`（出生方位角）在 z=0 的平面上只有 0 与 π 两个值，
  // 画 V 形折线时会退化成两段纯色。
  if (tintActive(p) && p.tintAnim !== 0) {
    const k = p.tintSpread > 0 ? p.tintSpread : 1;
    // 空间频率固定 1.2：色带周期约为 2π/1.2 ≈ 5.2 格，球面半径 5 时正好跨两三条带。
    // y 系数 0.7 略小于 x/z，斜着看不会出现等间距的"鳞片"。
    const kph = `kph=${fmt(1.2 * k)}*(x+0.7*y+z)+t*${fmt(p.tintAnim)}`;
    parts.push(kph);
    if (p.tint === 'gradient') {
      // 渐变也要流动，但**不能换成彩虹**：用户选的是青色→粉色，流动后还是这两个
      // 颜色在表面上推着走，只是亮带的位置在动。做法是把色相波当成插值因子。
      const [r1, g1, b1] = rgb(p.color);
      const [r2, g2, b2] = rgb(p.color2);
      const mid = 'mix=0.5+0.5*sin(kph);';
      parts.push(mid.slice(0, -1));
      parts.push(`cr=${linearTerm(r1, r2 - r1, 'mix')}`);
      parts.push(`cg=${linearTerm(g1, g2 - g1, 'mix')}`);
      parts.push(`cb=${linearTerm(b1, b2 - b1, 'mix')}`);
    } else {
      parts.push('cr=0.5+0.5*sin(kph)');
      parts.push('cg=0.5+0.5*sin(kph+2.0944)');
      parts.push('cb=0.5+0.5*sin(kph+4.1888)');
    }
  }

  const body = parts.join(';');
  // 只有流动色时 body 不是恒等式，不能被判成 "null"。
  const moving = override || p.drift || p.driftZ || p.rise || p.spin || p.bobAmp
    || p.chaosWobble || p.breath || growOutward(p) || waveActive(p)
    || (tintActive(p) && p.tintAnim !== 0);
  if (!moving) return '"null"';
  return `"${body}"`;
}

/**
 * 有没有任何一个「会动」的开关。
 *
 * 全关时必须输出 `"null"` 而不是一段恒等式：`"null"` 意味着这颗粒子**不接管
 * 速度**，走原版 tick（带摩擦和重力）；一旦给了表达式，customMove 会把原版的
 * 摩擦与重力都回滚掉。两者视觉差别很大，不能混。
 */
function hasMotion(p) {
  return !!(p.spin || p.bobAmp || p.drift || p.driftZ || p.rise
    || p.chaosWobble || p.breath || growOutward(p) || waveActive(p));
}

/**
 * 有没有「沿出生方向往外推」这一层：径向散开或爆发-聚拢。
 *
 * <p>两者共用同一段 `rr = |出生偏移|` 的计算，所以合并成一个开关。
 * 都大于 0 时会叠加（先匀速散开，再叠一层振荡）。
 */
function growOutward(p) {
  return !!(p.spread || p.burst);
}

/** 有没有开正弦波。 */
function waveActive(p) {
  return !!p.waveAmp;
}

/**
 * 正弦波那一段的表达式。
 *
 * <p>位移沿 {@code waveDir}，相位沿 {@code waveAxis} 传播。用差分式
 * （本 tick 相位减上一 tick 相位）而不是直接赋值，理由见 COMMON_DEFAULTS 里
 * waveAmp 的注释：赋值式每 tick 被覆盖，粒子只会原地抖。
 *
 * <p>波幅要按「同一相位下各 tick 的位移之和」算，不能用 waveAmp 直接当速度：
 * 表达式里写的是每 tick 的**位移**（customMove 是 pos += v），一整个周期累积
 * 下来的峰值才是波幅。一阶近似下 A·ω 才是速度峰值，所以这里写成
 * A·(sinφ − sin(φ−ω)) 而不是 A·ω·cosφ——前者在一周期上精确收敛到 A。
 *
 * <p>轴名到变量名的映射在这里做，而不是让用户写表达式：面板上是下拉框，
 * 存的是 'x'/'y'/'z'，指令里要变成 `x`、`z`、`y` 这样的字段名。
 *
 * @returns 要 push 进 parts 的语句数组（可能为空）
 */
function waveLines(p) {
  if (!waveActive(p)) return [];
  const amp = Number(p.waveAmp);
  if (!Number.isFinite(amp) || amp === 0) return [];
  const len = Number(p.waveLen) > 0 ? Number(p.waveLen) : 6;
  const spd = Number.isFinite(Number(p.waveSpeed)) ? Number(p.waveSpeed) : 0.12;
  const k = (2 * Math.PI) / len;
  const axis = ['x', 'y', 'z'].includes(p.waveAxis) ? p.waveAxis : 'x';
  const dir = ['x', 'y', 'z'].includes(p.waveDir) ? p.waveDir : 'y';
  const lines = [
    // 相位：空间项减时间项。符号是减号时波朝 +轴 方向走，改成加号就朝反向。
    `wp=${fmt(k)}*${axis}-t*${fmt(spd)}`,
    // 差分式：本 tick 相位与上一 tick 相位的正弦差，累加后正好是 −cos 型波。
    // t-1 而不是 t-dt：t 每 tick 加 1（见 simulator 的 customMove）。
    `wv=${fmt(amp / 2)}*(sin(wp)-sin(wp-${fmt(spd)}))`,
    // 用 += 而不是 =：波要叠在自转/漂移/爆发之上，不能把它们覆盖掉。
    `v${dir}=v${dir}+wv`,
  ];
  return lines;
}

/**
 * 朝向矩阵：绕 x、y、z 三个轴依次转（先 z 后 y 后 x），单位是度。
 *
 * 为什么在生成时就算好九个数字、写死进表达式，而不是把 cos/sin 也放进表达式：
 * 表达式里每个 tick 都要重算一遍，而这三个角是整条指令的常数——
 * 算一次写死，既短又快，还少三个中间变量名要起。
 */
/**
 * 整团平移量（世界坐标里，形状中心在 t 时刻的位置）。
 *
 * <h2>为什么必须有这个</h2>
 * 表达式里的 x/y/z 是**世界坐标**（customMove 写的是 this.x - this.cx，cx 是命令行
 * 指定的中心，固定不变）。而 drift/rise/bob 是让**整团**平移，平移量会直接累加进
 * x/y/z。于是所有「读 x/y/z 当作相对形状中心的偏移」的几何运算就都错了：
 *
 *   - 胀缩把 rr=sqrt(x²+y²+z²) 当当前半径，平移出去之后 rr 变成「离世界原点多远」，
 *     于是 vr 按 (出生半径-离原点距离) 算，把粒子往世界原点拉 → 整团被压成一点；
 *   - 旋转是绕世界原点的 Rodrigues（隐含原点），平移之后形状中心不在原点，
 *     旋转会把整团甩到绕着世界原点的大轨道上，不再原地转；
 *   - 摆动的反馈量 (y-dy) 里 y 含平移、dy 不含，反馈被污染。
 *
 * 症状实测（球面 2001 颗、1000 tick）：`breath+drift` 三轴伸展
 * 0.00/0.00/0.00（塌成一点）、`breath+bob` 被压扁成盘、`chaos+drift` 同样塌成一点；
 * 单独开任何一个都完好（2.89/2.89/2.89、r=5.00）。这就是用户报的「粒子逐渐堆积
 * 在某一面」。
 *
 * <h2>怎么修</h2>
 * 平移量都是解析式（drift*t、rise*t、A·sin(t·w) 都能闭式写出），所以在表达式开头
 * 先算 tx/ty/tz，再令 lx=x-tx 等，后面所有几何运算改读 lx/ly/lz。代价是每个平移
 * 量多一条语句 + 三条减法，实测「转+膨胀+摆幅」每 tick 15.72 → 17.24ms（+10%）。
 * 不开平移时一条都不加。
 *
 * <h2>摆动为什么不在这个列表里</h2>
 * 见 speedExpression 里 bob 那一段：普通模式的一阶跟随用的是 (y-dy)，
 * 那是「相对出生位置的偏移」，本身就是局部量、不受平移影响。只有混沌/override
 * 那条差分式要叠在平移上，而它是纯累加，也不需要扣。
 * 但**如果** chaosExpression 自己要算几何（胀缩/旋转），它必须把 bob 造成的
 * 平移也扣掉——所以这里把 bob 也算进 ty。
 */
function translationOf(p) {
  const tx = [], ty = [], tz = [];
  if (p.drift) tx.push(`${fmt(p.drift)}*t`);
  if (p.driftZ) tz.push(`${fmt(p.driftZ)}*t`);
  if (p.rise) ty.push(`${fmt(p.rise)}*t`);
  if (p.bobAmp) ty.push(`${fmt(p.bobAmp)}*sin(t*${fmt(p.bobFreq)})`);
  return { tx: tx.length ? tx.join('+') : null, ty: ty.length ? ty.join('+') : null, tz: tz.length ? tz.join('+') : null };
}

/**
 * 混沌速度表达式：这个形状不吃通用 speedExpression，自己算一套。
 *
 * 依据是 `C:\Users\SmoothWind\Desktop\混沌.txt` 里的两层结构：
 * <pre>
 *   混沌自转 = 混沌信号持续改变旋转轴与转速
 *   弹性胀缩 = 带混沌扰动的阻尼弹簧振子输出缩放系数
 *   两个变换依次作用在点集上：p_out = s(t) · R(t) · p
 * </pre>
 *
 * <h2>为什么不直接积分 Lorenz</h2>
 * 试过 `vx=0.004*10*(y-x);...` 那套。它能让**整团**沿一条 Lorenz 轨迹飞，但做不到
 * 「每颗粒子独立的混沌」——表达式里没有逐粒子的状态存储，只有 x/y/z 当前值与
 * dx/dy/dz/ddis/ds1/ds2 这组首 tick 快照。所以混沌只能是一个**全局共享的时间
 * 函数**，所有粒子走同一条混沌轨迹。这不是妥协，是这套表达式模型能表达的极限。
 *
 * <h2>轴怎么混沌</h2>
 * 三条互相调制的正弦给出轴的分量，再 `a*abs(a)` 拉开对比（|a| 让正负两侧都单调，
 * 避免 sin 在 0 附近长时间贴着轴翻转），归一化后当旋转轴。因为轴在连续变化，
 * 旋转方向看起来就是「无规律换向」。
 *
 * <h2>为什么用 Rodrigues 而不是三个欧拉角</h2>`
 * 轴是任意方向，欧拉角要拆成三次旋转还得处理万向锁。Rodrigues：
 * <pre>
 *   p' = p·cosθ + (ω×p)·sinθ + ω(ω·p)(1−cosθ)
 * </pre>
 * 只要 `cos²+sin²=1` 就是严格旋转（这里取 cosθ=1/n、sinθ=w/n、n=sqrt(1+w²)，
 * 一次开方保证），跑多久半径都不漂。按「位置差 / 位移」的写法在这里同样成立：
 * 公式给出的直接是新位置，减掉旧位置就是这一 tick 的位移。
 *
 * <h2>胀缩为什么用出生半径，而不是当前半径</h2>
 * 缩放目标取 `br·s(t)`（br = 这颗粒子出生时离中心多远），所有粒子按各自原始
 * 半径等比缩放，形状保持；拿当前半径当基准会变成自我指涉，缩放率会被上一次的
 * 结果吃掉，越缩越小或越放越大。
 *
 * 一开始用的是 `ddis`（首 tick 记下的 dis），后来换成 `sqrt(dx²+dy²+dz²)`：
 * `ddis` 只有 parameter 子命令里形状自己写了 `dis=` 才有值，conditional 与直角
 * parameter 的 dis 默认是 0，那样一开混沌就会被整体拽成一个点。`dx/dy/dz` 是
 * customMove 每 tick 都写的出生偏移，任何形状都有，语义也正好是「原本离中心多远」。
 *
 * <h2>适用范围</h2>
 * 这套表达式不依赖任何特定形状：它只读 x/y/z/dx/dy/dz 与 t，所以球、环、心形、
 * 立方体、旋臂都能直接开。开关是通用参数 chaosWobble / breath，默认全关。
 */

function chaosExpression(p, radius, additive = false) {
  // 换向快慢兜底：拖到 0 会让三条正弦退化成常数，轴彻底不动。留一个极小值，
  // 让「看起来停住」与「完全不更新」是同一件事之外的两种状态，好排查。
  const S = Math.max(p.chaosSpeed || 0, 1e-4);
  const W = 2.4 * p.chaosWobble;     // 轴调制深度：0 时轴不动，退化成普通定轴自转
  const wob = 0.04 * p.chaosWobble;  // 转速本身的波动幅度
  const base = p.spin || 0;          // 通用「每 tick 自转」滑杆当地基转速
  const B1 = S * 2.15;               // 胀缩的两个不可通约节奏
  const B2 = S * 3.35;
  const K = p.stiff;

  // 有没有「混沌换向」这一层。只有 chaosWobble>0 时才需要旋转轴。
  //
  // 2026-11-16 加的这条分支：用户只想要「弹性胀缩」时（breath>0、chaosWobble=0），
  // 原来也会把整段混沌轴算出来——13 条语句（三条双重正弦、三次 abs、归一化三条），
  // 再走 Rodrigues 三行，最后才用在一次刚体旋转上。可 chaosWobble=0 时
  //   W=0、wob=0  →  a1/a2/a3 全是常数  →  轴是固定的
  // 死算那条固定轴纯属浪费。实测（球面 2001 颗）每 tick 从 16.63ms 降到下面这个数。
  //
  // 注意此时**不能**直接省掉旋转：base=p.spin 仍要让盘子转起来，只是轴固定成
  // 世界 y（最简单、也是 docs 里写的「混沌模式仍按世界 y」那条约定）。
  const wobble = p.chaosWobble > 0;
  const out = [];

  // 先把整团平移量扣掉，后面的胀缩与旋转全部读局部坐标。
  //
  // 不扣的后果见 translationOf 的注释：整团被 drift/rise/bob 平移出去之后，
  // rr 变成「离世界原点多远」、Rodrigues 绕世界原点转，粒子会被叠成一团。
  // 变量名 lx/ly/lz（local）而不是 tx/ty/tz，后者留给平移量自己。
  const tr = translationOf(p);
  const local = !!(tr.tx || tr.ty || tr.tz);
  if (local) {
    if (tr.tx) out.push(`tx=${tr.tx}`);
    if (tr.ty) out.push(`ty=${tr.ty}`);
    if (tr.tz) out.push(`tz=${tr.tz}`);
    out.push(tr.tx ? 'lx=x-tx' : 'lx=x');
    out.push(tr.ty ? 'ly=y-ty' : 'ly=y');
    out.push(tr.tz ? 'lz=z-tz' : 'lz=z');
  }
  // 后面所有几何量都通过这两个名字取坐标：局部化时是 lx/ly/lz，否则直接 x/y/z。
  // 用变量名而不是在每个字符串里展开三元，是为了让下面那些长公式保持可读。
  const PX = local ? 'lx' : 'x';
  const PY = local ? 'ly' : 'y';
  const PZ = local ? 'lz' : 'z';

  if (wobble) {
    out.push(
      // 1) 混沌轴：三条不同频率的正弦，各自再被一条慢正弦调制
      `a1=sin(t*${fmt(S * 1.065)}+${fmt(W)}*sin(t*${fmt(S * 0.33)}+0.7))`,
      `a2=sin(t*${fmt(S * 0.895)}+${fmt(W)}*sin(t*${fmt(S * 0.25)}+2.2))`,
      `a3=sin(t*${fmt(S * 1.255)}+${fmt(W)}*sin(t*${fmt(S * 0.30)}+4.1))`,
      // 每个分量先加一个固定偏置，再归一化。
      //
      // 第一版是 `al=max(al,0.001); ax=ax/al;` —— 那个 max 只是防除零，一旦三个分量
      // 恰好同时接近 0，al 被抬到 0.001 而分量还是 1e-5 量级，除完得到的「轴」模长
      // 只有 0.02，根本不是单位向量，Rodrigues 公式就不再是旋转（实测 600 tick 后
      // 半径漂 0.499%）。加偏置之后模长有下界 0.64，永远不会退化，也不需要 floor。
      'ax=a1*abs(a1)+0.35', 'ay=a2*abs(a2)+0.39', 'az=a3*abs(a3)+0.37',
      'al=sqrt(ax*ax+ay*ay+az*az)',
      'ax=ax/al', 'ay=ay/al', 'az=az/al',
    );
  }

  // 2) 瞬时角速度：基础转速 + 一条慢波动（没有混沌换向时波动恒为 0，直接给常数）
  out.push(wobble
    ? `w=${fmt(base)}+${fmt(wob)}*(0.5+0.5*sin(t*${fmt(S * 0.455)}+1.3))`
    : `w=${fmt(base)}`);

  // 3) 边缘静止：角速度按半径衰减（和通用 speedExpression 同一个口径，
  //    衰减乘在角速度上而不是位移上——乘位移会让整团往中心塌，见 docs/造型库.md）
  if (p.edgeLock) {
    // 边缘静止与通用 speedExpression 用同一个口径：**到 y 轴的垂直距离**。
    //
    // 注意这里仍按世界 y 轴算，而不是按 spinAxis/shape 的法线。理由：混沌模式下
    // 自转轴本身就是那三条正弦合成的，每 tick 都在变，「到旋转轴的垂直距离」这件事
    // 没有稳态可言；而 edgeLock 要的是一个**稳定**的衰减口径，否则外圈时而快时而
    // 停，看着像抖动。所以这里固定用世界 y：盘子平躺时它就是法线（最常见的情形），
    // 竖起来时它变成"上下方向的衰减"，是一种不同但依然稳定的效果。
    //
    // 想要"竖着转 + 边缘静止"，用 spinAxis=shape 且**不开混沌**那条路。
    //
    // 这里曾经用三维半径 sqrt(x²+y²+z²)，理由是"混沌的轴是任意方向，二维半径会让
    // 上下两极的粒子永久全速"。那个理由本身成立，但代价被漏掉了：球面与球壳上
    // 每颗粒子的三维半径都等于半径，于是
    //     g = (1 - ea/radius) / edgeLock = 0   （对每一颗）
    // 整团速度直接归零——实测「球面 + 自转 + 边缘静止」8 tick 位移是内圈 0.92、
    // 外圈 0.00（差速旋转，好看），一开混沌就变成所有半径都是 0.049（只剩胀缩）。
    // 用户看到的"加混沌就不动了"就是这个。
    //
    // 二维半径下球面从极点的 0 到赤道的 radius，差速旋转保持成立，而混沌只负责
    // 换轴——两件事不再互相顶掉。极区转得快是正确的（离轴近），不是缺陷。
    out.push(`ea=sqrt(${PX}*${PX}+${PZ}*${PZ})`);
    out.push(`g=max(min((1-ea/${fmt(radius)})/${fmt(p.edgeLock)},1),0)`);
    out.push('w=w*g');
  }

  // 4) 旋转。两条路产出的都是 rx/ry/rz（转完的位置），后面胀缩共用。
  //
  //   wobble 时走完整 Rodrigues（轴每 tick 变，必须三行叉积）。
  //   否则轴恒为世界 y —— 此时把 ax=0、ay=−1、az=0 代进 Rodrigues 会退化成
  //   平面旋转（ry 恒等于 y），直接写结果可省掉 ax/ay/az/al/归一化/crx/cry/crz/dp
  //   共 10 条语句，效果逐位相同。这是「只要胀缩、不要换向」那条路的加速。
  if (wobble) {
    out.push(
      'n=sqrt(1+w*w)', 'ct=1/n', 'st=w*ct',
      `crx=ay*${PZ}-az*${PY}`, `cry=az*${PX}-ax*${PZ}`, `crz=ax*${PY}-ay*${PX}`,
      `dp=ax*${PX}+ay*${PY}+az*${PZ}`,
      `rx=${PX}*ct+crx*st+ax*dp*(1-ct)`,
      `ry=${PY}*ct+cry*st+ay*dp*(1-ct)`,
      `rz=${PZ}*ct+crz*st+az*dp*(1-ct)`,
    );
  } else if (base) {
    out.push(
      'n=sqrt(1+w*w)', 'ct=1/n', 'st=w*ct',
      `rx=${PX}*ct-${PZ}*st`, `ry=${PY}`, `rz=${PZ}*ct+${PX}*st`,
    );
  }
  // 连自转都没有（spin=0、不开换向）时旋转是恒等变换，rx/ry/rz 就等于 x/y/z。
  // 这种情况连那三条恒等式都不push，而是让下面直接输出 `vx=x/ri*vr`（见 identity）。
  // 「只开胀缩」正是用户报卡那一种（2001 颗球面每 tick 16.63ms）。
  const identity = !wobble && !base;

  out.push(
    // 5) 弹性胀缩：目标半径 ddis*s(t)，按刚度做比例回拉（一阶跟随，
    //    等效于临界阻尼附近的弹簧，不会来回振荡过冲）
    // 当前半径要在算 vr 之前取到——写成「先算 vr 再用 ra2」是引用未定义变量，
    // 表达式引擎会在第一次求值时抛 undefine var，整条粒子全部消失。
    // rr 顺手做了 max：下面拿它做除法，半径不可能小于 0.001，
    // 所以 rr 与 ri 可以是同一个变量（原来写两条语句、两个变量）。
    //
    // 读的是局部坐标：整团被平移出去之后，世界坐标的模长是「离世界原点多远」，
    // 拿它去和出生半径比会把粒子整体拉向世界原点（塌成一点）。
    `rr=max(sqrt(${PX}*${PX}+${PY}*${PY}+${PZ}*${PZ}),0.001)`,
    // 胀缩基准用**出生半径** sqrt(dx²+dy²+dz²)，不是 ddis。
    //
    // ddis 只在 parameter 子命令里由形状自己写 dis 才有值（conditional 与
    // 直角 parameter 的 dis 默认是 0），用它当基准会让那些形状一开混沌就被
    // 拽成一点。dx/dy/dz 是 customMove 每 tick 都会写的「出生偏移」，任何形状
    // 都有，含义也正好是「这颗粒子原本离中心多远」。
    'br=max(sqrt(dx*dx+dy*dy+dz*dz),0.001)',
    `sr=1+${fmt(p.breath)}*(0.65*sin(t*${fmt(B1)})+0.35*sin(t*${fmt(B2)}+1.9))`,
    `vr=max(min((br*sr-rr)*${fmt(K)},br*0.5),-br*0.5)`,
    // additive=false：整套速度就由这里给出（vx=...）。
    // additive=true ：叠在已有速度上（vx=vx+...），给那些自带运动体系的形状用
    //                 （比如银河卷入有自己的旋臂内流，混沌只该再叠一层旋转）。
    // 位移 = 旋转位移 + 径向位移。identity 时旋转位移恒为 0，整段只剩径向那项，
    // 于是不用再为 x/y/z 各算一次减法。
    // 位移 = 旋转位移 + 径向位移。identity 时旋转位移恒为 0，整段只剩径向那项。
    // 注意这里写回的是**速度**，而速度是相对世界的；局部化只影响几何读数的来源，
    // 平移本身仍由 speedExpression 末尾的 drift/rise/bob 段负责。
    additive
      ? (identity ? `vx=vx+${PX}/rr*vr` : `vx=vx+(rx-${PX})+${PX}/rr*vr`)
      : (identity ? `vx=${PX}/rr*vr` : `vx=(rx-${PX})+${PX}/rr*vr`),
    additive
      ? (identity ? `vy=vy+${PY}/rr*vr` : `vy=vy+(ry-${PY})+${PY}/rr*vr`)
      : (identity ? `vy=${PY}/rr*vr` : `vy=(ry-${PY})+${PY}/rr*vr`),
    additive
      ? (identity ? `vz=vz+${PZ}/rr*vr` : `vz=vz+(rz-${PZ})+${PZ}/rr*vr`)
      : (identity ? `vz=${PZ}/rr*vr` : `vz=(rz-${PZ})+${PZ}/rr*vr`),
  );

  return out;
}

function tiltMatrix(degX, degY, degZ) {
  const rx = (degX * Math.PI) / 180;
  const ry = (degY * Math.PI) / 180;
  const rz = (degZ * Math.PI) / 180;
  const cx = Math.cos(rx), sx = Math.sin(rx);
  const cy = Math.cos(ry), sy = Math.sin(ry);
  const cz = Math.cos(rz), sz = Math.sin(rz);
  // R = Rx · Ry · Rz（行主序，作用在列向量上：p' = R·p）
  return [
    cy * cz, -cy * sz, sy,
    cx * sz + sx * sy * cz, cx * cz - sx * sy * sz, -sx * cy,
    sx * sz - cx * sy * cz, sx * cz + cx * sy * sz, cx * cy,
  ];
}

/**
 * 「立起来 + 朝向」两个角的旋转矩阵，等价于 R = Ry(facing) · Rx(stand)。
 *
 * <p>顺序不能反：先绕 x 立起来、再绕世界 y 转，得到的是「竖直的盘面向某个方向」；
 * 反过来先绕 y 转等于绕平躺盘面的法线转（看不出变化），再立起来朝向就不受控了。
 *
 * <p>现有 `tiltMatrix` 是 R = Rx·Ry·Rz，用三个角也能拼出这个朝向（tiltZ=stand、
 * tiltY=facing），但那要用户自己理解欧拉角的合成顺序。既然目标是「竖起来像传送门、
 * 朝向随便调」，直接给两个语义清楚的角度更省事。
 */
function orientMatrix(standDeg, facingDeg) {
  const st = (standDeg * Math.PI) / 180;
  const fa = (facingDeg * Math.PI) / 180;
  const cs = Math.cos(st), ss = Math.sin(st);
  const cf = Math.cos(fa), sf = Math.sin(fa);
  // Ry(fa) · Rx(st)，展开后是下面九个数（行主序，p' = R·p）。
  return [
    cf, sf * ss, sf * cs,
    0, cs, -ss,
    -sf, cf * ss, cf * cs,
  ];
}

/**
 * 取当前的朝向矩阵：stand/facing 优先，其次 tiltX/Y/Z，都没有就返回 null。
 *
 * <p>两种写法不能混用：混用的话「绕哪个轴先转」会变成谁来解释都能说得通的歧义，
 * 面板上也会出现两套控件同时影响同一个结果。所以只要 stand/facing 有一个非 0
 * 就完全忽略 tiltX/Y/Z（UI 那边同理，会提示一句）。
 */
function orientOf(p) {
  if (p.stand || p.facing) return orientMatrix(p.stand || 0, p.facing || 0);
  if (p.tiltX || p.tiltY || p.tiltZ) return tiltMatrix(p.tiltX || 0, p.tiltY || 0, p.tiltZ || 0);
  return null;
}

/**
 * 自转那一段表达式：绕某个单位轴做精确旋转（Rodrigues 的位移形式）。
 *
 * 返回 `{ lines, writesVy }`。`writesVy` 是给调用方看的——轴不是世界 y 时，
 * 旋转本身就会产生竖直分量（斜转的盘、本来就是立体的形状），这时后面不能再补
 * 一句 `vy=0`，否则把刚算出来的旋转抹掉了。
 *
 * 轴向量取**负方向**，不是笔误：历史实现是 `vx=x*c-z*s; vz=x*s+z*c`，等价于绕
 * (0,−1,0) 转。保持这个符号，tilt 全 0 时新代码的输出与旧代码逐字相同，老指令
 * 一个字节都不变。新加的两个轴（x/z）也照这个惯例取负，于是「正的转速」在所有
 * 轴上都是同一个手性。
 */
function spinRotationLines(p, edgeR, co) {
  // co 是「几何读数用哪一套坐标」：默认世界坐标（不传）。整团被 drift/rise/bob
  // 平移出去时传 {x:'lx',y:'ly',z:'lz'}，让旋转绕**形状中心**而不是世界原点——
  // 否则形状中心离原点越远，粒子被甩出的轨道半径越大，看着像整团被卷成螺旋。
  // 实测 spin=0.05 + drift=0.05 跑 1000 tick，质心 x 从 50.0 掉到 -0.2。
  // 位移是相对量：用局部坐标算完再累加到世界位置即可。
  const X = co ? co.x : 'x', Y = co ? co.y : 'y', Z = co ? co.z : 'z';
  const mode = p.spinAxis || 'shape';
  const orient = orientOf(p);
  // 'shape' 且没倾斜时，法线就是世界 y，走老写法（输出与以前完全一致）。
  const plainY = mode === 'y' || (mode === 'shape' && !orient);

  let ax = 0, ay = -1, az = 0;
  if (mode === 'x') { ax = -1; ay = 0; az = 0; }
  else if (mode === 'z') { ax = 0; ay = 0; az = -1; }
  else if (mode === 'shape' && orient) {
    // 局部 y 轴经 tilt 变到世界里的方向 = R·(0,1,0) = R 的第二列。
    // 没倾斜时 orient 是 null，这时走 plainY 分支，轴就是 (0,-1,0)，不用进这里。
    const m = orient;
    ax = -m[1]; ay = -m[4]; az = -m[7];
  }

  const lines = [];
  const axisLines = [`ax=${fmt(ax)}`, `ay=${fmt(ay)}`, `az=${fmt(az)}`];

  if (p.edgeLock) {
    // 边缘静止的半径必须跟着轴走：绕 y 转时是「到 y 轴的垂直距离 xz」，
    // 换成任意轴后要算「到该轴的垂直距离」。超长公式见下面。
    if (plainY) {
      lines.push(`r=sqrt(${X}*${X}+${Z}*${Z})`);
    } else {
      for (const l of axisLines) lines.push(l);
      lines.push(`dp=ax*${X}+ay*${Y}+az*${Z}`);
      // 到过原点轴的垂直距离：|p|² − (p·n)² 再开方。n 是单位向量，所以
      // 这一步精确；写 max(...,0) 只是防浮点负零。
      lines.push(`r=sqrt(max(${X}*${X}+${Y}*${Y}+${Z}*${Z}-dp*dp,0))`);
    }
    lines.push(`g=max(min((1-r/${fmt(edgeR)})/${fmt(p.edgeLock)},1),0)`);
    lines.push(`a=${fmt(p.spin)}*g`);
  } else {
    if (!plainY) {
      for (const l of axisLines) lines.push(l);
      // dp = p·n 一般轴那条路要用（算垂直分量）。放在这里而不是 spin 段，
      // 是因为它属于「这一 tick 的几何量」，与自转结果无关。
      lines.push(`dp=ax*${X}+ay*${Y}+az*${Z}`);
    }
    lines.push(`a=${fmt(p.spin)}`);
  }

  // cosθ=1/n、sinθ=a/n，一次开方保证 cos²+sin²=1（推导见 docs/造型库.md §2）。
  lines.push('n=sqrt(1+a*a)', 'c=1/n-1', 's=a/n');

  const spin = plainY ? [`vx=${X}*c-${Z}*s`, `vz=${X}*s+${Z}*c`] : [
    // 一般轴：v = c·(p − n(n·p)) + s·(n×p)
    //   p − n(n·p) 是 p 垂直于轴的分量（转轴分量不动），n×p 是切向。
    `px=${X}-ax*dp`, `py=${Y}-ay*dp`, `pz=${Z}-az*dp`,
    `qx=ay*${Z}-az*${Y}`, `qy=az*${X}-ax*${Z}`, `qz=ax*${Y}-ay*${X}`,
    'vx=px*c+qx*s', 'vy=py*c+qy*s', 'vz=pz*c+qz*s',
  ];
  // 为什么分成 setup / spin 两段：有些形状（银河卷入）要**先播自己的内流位移**，
  // 再叠自转。若把自转放在前面，内流那句 `vx=vx-x/dis*f` 读到的 x 还是这一 tick
  // 的出生位置，等于把旋转后的位置又按原方向拽一下——顺序错了效果是错的。
  return { setup: [...lines], spin, writesVy: !plainY };
}

/**
 * 组名参数的输出形态：需要时加双引号。
 *
 * <p>规则照抄 Brigadier 的 `StringArgumentType.escapeIfRequired`——只有当串里出现
 * 「不能裸写」的字符时才包引号。不能裸写的定义在 `src/command/reader.js` 的
 * `isAllowedInUnquotedString`：`[0-9A-Za-z_\-\.+]`。所以：
 *
 * <pre>
 *   shape                → shape           （裸写，与历史指令一致）
 *   engine_core          → engine_core     （裸写）
 *   engine.core          → engine.core     （裸写）
 *   core|glow            → "core|glow"     （竖线不在白名单）
 *   engine:core          → "engine:core"   （冒号不在白名单）
 * </pre>
 *
 * <p>实测（2026-11-18）：不引号时 `core|glow` 报「多余的尾随内容: '|b'」；
 * `engine:core` 报「多余的尾随内容: ':core'」。加了引号两种都能解析。
 *
 * <p>这里没有 import reader.js 的 `escapeIfRequired`：那会把整个指令解析器
 * （词法器、Brigadier 复刻）拖进浏览器首屏的依赖图，为三个字符的判定不值得。
 * 规则本身很短，跟着这份注释一起读就行。
 */
function groupArg(p) {
  const name = p.group === undefined || p.group === null || p.group === ''
    ? COMMON_DEFAULTS.group
    : String(p.group);
  // 与 StringReader.isAllowedInUnquotedString 同一套字符集。
  // 用正则而不用逐字符循环：组名通常很短，这里省的是代码行数不是性能。
  if (/^[0-9A-Za-z_.+-]+$/.test(name)) return name;
  // 引号里要转义反斜杠和双引号（Brigadier 的 SYNTAX_ESCAPE 也是反斜杠）。
  return '"' + name.replace(/\\/g, '\\\\').replace(/"/g, '\\"') + '"';
}

/** 色相角（0..1），给彩虹模式的起点用。灰阶没有色相，返回 0。 */
function hueOf(hex) {
  const [r, g, b] = rgb(hex);
  const mx = Math.max(r, g, b);
  const mn = Math.min(r, g, b);
  const d = mx - mn;
  if (d < 1e-6) return 0;
  let h;
  if (mx === r) h = ((g - b) / d) % 6;
  else if (mx === g) h = (b - r) / d + 2;
  else h = (r - g) / d + 4;
  h /= 6;
  return h < 0 ? h + 1 : h;
}

/**
 * 着色模式开关：'none' 是单色（走老路），其余两个让每颗自己算颜色。
 *
 * <h2>为什么这三个模式不是在指令里加参数</h2>
 * 它们要**换子命令**：`parameter` → `rgba-parameter`。rgba 家族的签名里没有
 * `color` 四个数字，颜色全部取自表达式算出来的 `cr`/`cg`/`cb`/`alpha`。
 * 代价是颜色参数要从指令里拿掉——`colorLead` 就是干这个的。
 *
 * 默认 `'none'` 时子命令与指令文本一个字节都不变（实测 18 个形状默认输出比对）。
 */
export function tintActive(p) {
  return p.tint === 'gradient' || p.tint === 'rainbow';
}

/**
 * 写一个「起值 + 斜率 × 变量」的线性项。
 *
 * <p>不能简单写成 `${base}+${delta}*t`：delta 为负时会得到 `1+-0.8*t`。
 * 那个式子确实能解析（一元负号），但读起来像笔误，而且和同一份指令里其它
 * 项的写法不一致。delta 为 0 时整项省掉，指令还短一点。
 */
function linearTerm(base, delta, v) {
  if (Math.abs(delta) < 1e-9) return fmt(base);
  return delta > 0
    ? `${fmt(base)}+${fmt(delta)}*${v}`
    : `${fmt(base)}${fmt(delta)}*${v}`;
}

/**
 * 出生时的颜色，写进生成表达式。
 *
 * <p>`t` 在这里是**铺点进度 0→1**（不是 tick），所以沿 t 走一遍就是沿图案走一遍。
 * 实测 100 颗得到 100 种颜色、相邻色差 0.038（连续渐变，不是跳变）。
 *
 * <p>alpha 必须一起写：rgba 家族没有 color 参数，不写 alpha 就永远是 1，
 * 面板上的「不透明度」会失效。
 */
/** 生长速度：每秒长出来的颗数。0 = 一次性铺完。 */
export function growRate(p) {
  const n = Number(p.growRate);
  return Number.isFinite(n) && n > 0 ? n : 0;
}

/**
 * 生长时每 tick 生成几颗。
 *
 * tick 家族的 cpt 是「每 tick 生成几颗」，而面板上的 `growRate` 是「每秒几颗」，
 * 两者差 20 倍（游戏 20 tick/秒）。取整后至少 1——cpt=0 会让 tick 家族一颗都不生成。
 */
function growCptPerTick(p) {
  const perSec = growRate(p);
  if (!perSec) return 0;
  return Math.max(1, Math.round(perSec / 20));
}

function tintLines(p) {
  if (!tintActive(p)) return '';
  const [r1, g1, b1] = rgb(p.color);
  if (p.tint === 'gradient') {
    const [r2, g2, b2] = rgb(p.color2);
    // 双色插值沿铺点进度 t 走。**闭环与否是两回事**：
    //
    //   线性   mix = t          → 从 color 一路走到 color2，首尾断开。
    //           实测首尾色差 1.15（红↔青），接缝处是一道硬边。
    //   往返   mix = 1−cos(πt) 的一半 → 0→1→0，两端都是 color，首尾严丝合缝。
    //           实测首尾色差 0.0003（浮点误差），看不出接缝。
    //
    // 默认是往返：形状是闭合的（球、环、心形），色带却有个断口，看着像贴图没对齐。
    // 想要「从红渐变到蓝就不回来了」那种，把 tintLoop 关掉。
    // 2π 才是「走一圈回来」：cos(2πt) 在 t=0 与 t=1 都等于 1，于是
    // mix 两端都是 0（= color）、t=0.5 时是 1（= color2）。写成 π 的话两端是
    // 0 与 1，正好停在 color2 上，首尾就差一整个色差（实测 0.70）。
    const mix = p.tintLoop === false
      ? 't'
      : '0.5-0.5*cos(t*6.283185)';
    // 往返模式下 mix 的导数在两端为 0，中间最快，色带中段宽两端窄——这是
    // cos 的形状，不是 bug。要均匀带宽就关掉 tintLoop。
    return `mix2=${mix};`
      + `cr=${linearTerm(r1, r2 - r1, 'mix2')};cg=${linearTerm(g1, g2 - g1, 'mix2')};`
      + `cb=${linearTerm(b1, b2 - b1, 'mix2')};alpha=${fmt(p.alpha)}`;
  }
  // 彩虹：三路正弦各差 2π/3，就是色相轮。`tintSpread` 控制沿图案走几圈。
  //
  // 起点用 color 的色相而不是固定 0：面板上选了青色，拉彩虹就该从青色开始转，
  // 而不是永远从红色开始——那样「颜色」滑杆看起来像失效了。
  // 圈数不是整数时首尾必然断开（色相走了 1.5 圈，回到起点只剩半圈），
  // 实测 1 圈首尾色差 0.019、1.5 圈 1.22。所以这里取整：色轮本来就是周期性的，
  // 走 2.7 圈和走 3 圈在视觉上没有区别，但前者多一道接缝。
  const turns = Math.max(1, Math.round(p.tintSpread > 0 ? p.tintSpread : 1));
  const k = 6.283185 * turns;
  return `ph=t*${fmt(k)}+${fmt(hueOf(p.color) * 6.283185)};`
    + 'cr=0.5+0.5*sin(ph);cg=0.5+0.5*sin(ph+2.0944);cb=0.5+0.5*sin(ph+4.1888);'
    + `alpha=${fmt(p.alpha)}`;
}

/**
 * 组装指令。
 *
 * @param {string} kind  particlex 的子命令（parameter / polar-parameter / conditional）
 * @param {object} p     已合并的参数
 * @param {object} body  形状自己算出来的部分
 */
function cmd(kind, p, body) {
  const [r, g, b] = rgb(p.color);
  // 单色形态的四个数字。conditional 分支只在没有着色时才走到，所以它自己
  // 直接用这个串；parameter 家族则看 useTint 决定用 color 还是 colorLead。
  const color = `${fmt(r)} ${fmt(g)} ${fmt(b)} ${fmt(p.alpha)}`;
  // conditional 没有 rgba 变体（spec 里只有 rgba-parameter / rgba-polar-parameter /
  // rgba-tick-parameter / rgba-tick-polar-parameter 四个），所以它永远单色。
  // 波纹面是唯一走 conditional 的形状，想着色得先换回 parameter 家族。
  const useTint = tintActive(p) && kind !== 'conditional';
  // 生长：把 parameter 家族换成 tick 家族，每 tick 只生成一小撮，图案于是
  // 「一点点长出来」而不是瞬间出现。tick 家族的多一个 cpt 参数（每 tick 几颗），
  // 这里先算好；cpt=0 时保持原样，老指令逐字节不变。
  //
  // 为什么不用 conditional：它没有 tick 变体，也不带 rgba。
  // 倾斜可以与生长共存：倾斜改写写在**生成表达式**里，而 tick 家族每 tick
  // 生成的新粒子同样跑一遍完整生成表达式（实测 tiltX=90 + growRate=200 跑
  // 60 tick 后 y 铺满 -5..5、z 也铺开，形状正确）。
  const growCpt = growCptPerTick(p);
  const doGrow = growCpt > 0 && kind !== 'conditional';
  let cmdKind = useTint
    ? (kind === 'polar-parameter' ? 'rgba-polar-parameter' : 'rgba-parameter')
    : kind;
  if (doGrow) {
    cmdKind = useTint
      ? (kind === 'polar-parameter' ? 'rgba-tick-polar-parameter' : 'rgba-tick-parameter')
      : (kind === 'polar-parameter' ? 'tick-polar-parameter' : 'tick-parameter');
  }
  // rgba 家族没有 color 参数，把它（连同尾随空格）整个省掉。
  const colorLead = useTint ? '' : `${color} `;
  // 自转：速度表达式每 tick 用当前偏移量算出「精确旋转 a 弧度」对应的位移。
  //
  // 这里踩过一次坑，值得写清楚。带 speedExpression 的粒子每 tick 是直接
  // `pos += v`（customMove 把原版的摩擦与重力都回滚了），所以 v 是**每 tick 的
  // 位移**，不是速度。于是「v 取切向量 (-z, 0, x) 乘 a」看起来像是旋转，实际是
  // 一阶近似：它等于 sinθ≈θ、cosθ≈1 的展开，每 tick 少抵消掉一点径向分量，
  // 半径乘上 sqrt(1+a²)。单看一 tick 差不到千分之一，但 600 tick 累积下来：
  //   a=0.01 → 1.03 倍、a=0.05 → 2.1 倍、a=0.1 → 19.8 倍、a=0.5 → 1.2e29 倍
  // 表现就是「一边转一边往 XZ 撑开、Y 不变，图案被压扁」。
  //
  // 正确写法是把旋转后的新位置减去原位置当位移：
  //   cosθ = 1/n, sinθ = a/n, n = sqrt(1+a²)
  //   v = (x*(cosθ-1) - z*sinθ, 0, x*sinθ + z*(cosθ-1))
  // 这样每 tick 是严格旋转 atan(a) 弧度，半径逐 tick 精确不变（实测 600 tick
  // 后仍是 5.000000）。小角度下与原来的 atan(a)≈a 一致，大角度才显出区别。
  // edgeR 是「边缘静止」的归零半径：形状自己没给就从常见参数名里猜一个。
  const edgeR = body.edgeR || p.radius || p.half || p.width || 10;
  let speedExpr = speedExpression(p, edgeR, body.speedOverride);
  // 形状自己还要往速度式尾巴上挂几句（波纹面让粒子骑在移动的波面上就是这么做的）。
  //
  // 这里踩过一个坑：speedExpression 返回的字符串**已经带引号**，所以拼接必须先
  // 剥掉一层再补回去，否则得到 `""…""`，parseCommand 报 Expected double。
  // 另外当 speedExpression 返回 "null"（= 不接管速度、走原版 tick）时不能这么拼：
  // 一旦给了表达式，customMove 就会把原版的摩擦与重力回滚掉，语义完全变了。
  //
  // 还有一个更隐蔽的坑（2026-11-16 实测）：形状挂上来的片段如果写 `vy=...`，
  // 它会**覆盖**前面通用运动算出来的 vy。波纹面原来就是 `vy=h1-h0`，于是
  // 一开「胀缩幅度」（走 chaos 那条路）后，chaos 里的 `vy=(ry-y)+y/ri*vr`
  // 被整条抹掉——竖向完全没有胀缩，用户看到的就是「加了膨胀但看不出来」。
  // 现在约定：speedExtra 里一律写 `vy=vy+...`（叠加），而这里在基式为 "null"
  // 时先垫一句 `vx=0;vz=0;vy=0;`，让叠加写法在没有通用运动时也成立。
  if (body.speedExtra) {
    const base = speedExpr === '"null"' ? 'vx=0;vz=0;vy=0' : speedExpr.slice(1, -1);
    speedExpr = `"${base};${body.speedExtra}"`;
  }

  const m = orientOf(p);
  const hasTilt = !!m;
  const abs = m ? m.map((v) => Math.abs(v)) : null;

  /**
   * 把矩阵的一行写成 `a*_ox+b*_oy+c*_oz`。
   *
   * 三件事：系数是 0 的项整项省掉（转 90° 时一半是 0，省下来指令短一半）；
   * 系数是 ±1 时不写 `1*`（读起来就是 `-_oz`）；负数用减号而不是 `+-`。
   * 全 0 的行返回 '0'——理论上不会出现（正交矩阵每行必有非零），保险起见。
   */
  const line = (vals) => {
    const names = ['_ox', '_oy', '_oz'];
    const terms = [];
    for (let k = 0; k < 3; k++) {
      const v = vals[k];
      if (Math.abs(v) < 1e-12) continue;
      const mag = Math.abs(v);
      const body = Math.abs(mag - 1) < 1e-12 ? names[k] : `${fmt(mag)}*${names[k]}`;
      terms.push({ neg: v < 0, body });
    }
    if (terms.length === 0) return '0';
    let out = (terms[0].neg ? '-' : '') + terms[0].body;
    for (let k = 1; k < terms.length; k++) {
      out += (terms[k].neg ? '-' : '+') + terms[k].body;
    }
    return out;
  };

  // 行 i = [m[i*3], m[i*3+1], m[i*3+2]]，列 j = [m[j], m[3+j], m[6+j]]。
  // 正向用行（p' = R·p），逆向用列（p = Rᵀ·p'）。
  const row = (i) => line([m[i * 3], m[i * 3 + 1], m[i * 3 + 2]]);
  const col = (j) => line([m[j], m[3 + j], m[6 + j]]);

  if (kind === 'conditional') {
    // 形状的判据是在「原始坐标系」里写的（比如立方体就是 |x|=h），所以这里把
    // **格点逆着转回去**再判，等价于把形状正向转过去。逆矩阵就是转置。
    //
    // 格点范围也要跟着放大：一个轴对齐的盒子转过 θ 之后，它的轴对齐包围盒会变大，
    // 沿用原来的范围会把转出去的部分裁掉。这里按 |R|·(rx,ry,rz) 精确算新的半长。
    let rx = body.rx, ry = body.ry, rz = body.rz;
    if (hasTilt) {
      const nx = abs[0] * rx + abs[1] * ry + abs[2] * rz;
      const ny = abs[3] * rx + abs[4] * ry + abs[5] * rz;
      const nz = abs[6] * rx + abs[7] * ry + abs[8] * rz;
      rx = nx; ry = ny; rz = nz;
    }
    // 逆矩阵就是转置：把格点乘 Rᵀ 等于把形状乘 R，所以这里用列。
    const pre = hasTilt
      ? `_ox=x;_oy=y;_oz=z;x=${col(0)};y=${col(1)};z=${col(2)};`
      : '';
    const expr = pre + body.expr;
    const range = `${fmt(rx)} ${fmt(ry)} ${fmt(rz)}`;
    // conditional 没有 rgba 变体（spec 里只有 parameter / polar-parameter /
    // tick-parameter / tick-polar-parameter 四支带 rgba），所以这里恒用
    // `${color}` 而不是 `${colorLead}`——useTint 已经把它排除在换子命令之外了。
    return `particlex conditional ${p.particle} ~ ~ ~ ${color} 0 0 0 ${range} "${expr}" ${fmt(body.step)} ${p.age} ${speedExpr} 1.0 ${groupArg(p)}`;
  }

  // parameter 家族：形状可能写的是直角坐标（x/y/z），也可能是极坐标（dis/s1/s2）。
  // 极坐标的要先把三个极坐标量还原成直角，转完再反算回去——因为真正决定粒子
  // 位置的是 dis/s1/s2（见 simulator 的 _emitOne），光改 x/y/z 不会生效。
  const polar = kind === 'polar-parameter';
  let post = '';
  if (hasTilt) {
    post = (polar
      ? '_ox=dis*cos(s2)*cos(s1);_oy=dis*sin(s2);_oz=dis*cos(s2)*sin(s1);'
      : '_ox=x;_oy=y;_oz=z;')
      + `x=${row(0)};y=${row(1)};z=${row(2)};`;
    if (polar) {
      post += 'dis=sqrt(x*x+y*y+z*z);s2=atan2(y,sqrt(x*x+z*z));s1=atan2(z,x);';
    }
  }
  const expr = post ? `${body.expr};${post}` : body.expr;
  // 着色行接在最后：它必须读到几何算好之后的 t（铺点进度），而且写在前面会被
  // 形状自己的 `cr=`（如果有）覆盖。实测 100 颗 → 100 种颜色。
  //
  // 两句之间只能有一个分号。`post`（倾斜那段）自己以 `;` 结尾，直接拼会得到
  // `...;;cr=...`——**连续两个分号会让整条表达式失效，粒子一颗都不生成，而且
  // 不抛异常**（实测 rgba-polar-parameter + tiltX=90 构造出来就是 0 颗）。
  // 所以这里统一用 trim 掉空句再 join。
  const tint = tintLines(p);
  const fullExpr = [expr, tint].filter((x) => x && x !== ';').join(';').replace(/;;+/g, ';');
  // tick 家族在 step 与 age 之间多一个 cpt。不生长时一个字节都不多写。
  const cptArg = doGrow ? ` ${growCpt}` : '';
  return `particlex ${cmdKind} ${p.particle} ~ ~ ~ ${colorLead}0 0 0 0 1 "${fullExpr}" ${fmt(body.step)}${cptArg} ${p.age} ${speedExpr} 1.0 ${groupArg(p)}`;
}

/**
 * 球面布点的质量数字：均匀度 + 接缝数。
 *
 * <p>判据是「最近邻角距的变异系数」：把每颗点与它周围最近的那颗点的球面角距
 * 算出来，取标准差 / 均值。完美均匀（如斐波那契）≈0.2 上下，随机布点会到 0.6
 * 以上，经纬网在极区会明显偏大。接缝数按「t=0 与 t=1 那两颗的经度差是否等于
 * 整圈」判断：螺旋和经纬网都会留下一条看得见的线，斐波那契和随机不会。
 *
 * <p>纯 js 复算一遍点位置，不走表达式引擎——这里只是给 note 用，2001 个点算
 * 两次方是 400 万次比较，几毫秒的事，比把引擎拉起来便宜。
 */
function sphereQuality(dist, count, turns) {
  const n = count + 1;
  const pts = [];
  for (let i = 0; i < n; i++) {
    const u = i / count;
    let s2, s1;
    if (dist === 'fibonacci') {
      s2 = Math.asin(2 * u - 1);
      s1 = u * 2 * Math.PI * count * 0.3819660112501051;
    } else if (dist === 'grid') {
      const rows = Math.max(2, Math.round(Math.sqrt(count / 2)));
      const row = Math.min(Math.floor(u * rows), rows - 1);
      const f = u * rows - row;
      s2 = Math.asin((2 * (row + 0.5)) / rows - 1);
      s1 = f * 2 * Math.PI;
    } else if (dist === 'random') {
      const h1 = Math.sin(u * 127.1 + 3.7) * 43758.5453;
      const a1 = h1 - Math.floor(h1);
      const h2 = Math.sin(u * 311.7 + 9.1) * 43758.5453;
      const a2 = h2 - Math.floor(h2);
      s2 = Math.asin(2 * a1 - 1);
      s1 = a2 * 2 * Math.PI;
    } else {
      s2 = Math.asin(2 * u - 1);
      s1 = u * 2 * Math.PI * turns;
    }
    pts.push([Math.cos(s2) * Math.cos(s1), Math.sin(s2), Math.cos(s2) * Math.sin(s1)]);
  }
  // 最近邻角距：取每个点的最小距离，再对全体求均值与变异系数。
  const d = [];
  for (let i = 0; i < pts.length; i++) {
    let best = Infinity;
    const a = pts[i];
    for (let j = 0; j < pts.length; j++) {
      if (i === j) continue;
      const b = pts[j];
      const dx = a[0] - b[0], dy = a[1] - b[1], dz = a[2] - b[2];
      const dd = dx * dx + dy * dy + dz * dz;
      if (dd < best) best = dd;
    }
    d.push(Math.sqrt(best));
  }
  const mean = d.reduce((x, y) => x + y, 0) / d.length;
  const sd = Math.sqrt(d.reduce((x, y) => x + (y - mean) * (y - mean), 0) / d.length);
  // 变异系数单独一个不够：经纬网的中位数很整齐（cv 只有 0.24），但两极有一堆
  // 重叠的点（最近的那个只有中位数的 16%），画面上就是两块糊掉的斑。
  // 所以再取「最近邻最小值 / 中位值」，它专门反映「有没有个别点挤在一起」。
  const sorted = d.slice().sort((x, y) => x - y);
  const median = sorted[sorted.length >> 1];
  // 接缝：螺旋的经度是 u·turns 圈，turns 不是整数时首尾经度差不是整圈 → 有缝；
  // 经纬网的经度在 u=1 处回到 0，与 u=0 重合但那一行是极区，看起来也有条缝。
  // 螺旋：经度按 turns 圈推进，t=0 与 t=1 落在同一经线上，首尾相接处必有一条缝
  // （turns 取整时首尾重合，取半时错开，两种都是一眼能看到的线）。
  // 经纬网：u=1 那一行排到极点附近，与 u=0 的极点挤在一起，也留一条线。
  const seam = dist === 'fibonacci' || dist === 'random' ? 0 : 1;
  return { cv: mean > 0 ? sd / mean : 0, minRatio: median > 0 ? sorted[0] / median : 1, seam };
}

/**
 * 造型定义。
 *
 * 每个形状给：figures 让它自己的滑杆（radius/turns/...）、build() 把参数翻成指令。
 * `params` 里每项是 {key, label, min, max, step, value, unit}，UI 直接照着渲染。
 */
export const SHAPES = [
  {
    id: 'sphere',
    family: 'rot',
    name: '球面',
    note: '球极坐标等距螺旋，表面均匀铺点',
    params: [
      { key: 'radius', label: '半径', min: 0.5, max: 30, step: 0.5, value: 5 },
      {
        key: 'dist',
        label: '分布方式',
        value: 'fibonacci',
        options: [
          ['fibonacci', '斐波那契（默认）'],
          ['spiral', '螺旋（有接缝）'],
          ['grid', '经纬网'],
          ['random', '随机'],
        ],
      },
      { key: 'turns', label: '螺线圈数', min: 1, max: 60, step: 1, value: 24 },
      { key: 'count', label: '点数', min: 100, max: 6000, step: 100, value: 2000 },
      {
        key: 'fill',
        label: '填充',
        value: 'surface',
        options: [
          ['surface', '表面（默认）'],
          ['volume', '实心一团'],
          ['dense', '实心（中心更密）'],
          ['shell', '空心（外圈更密）'],
        ],
      },
    ],
    build(p) {
      // u∈[0,1]：s2 从 -π/2 扫到 +π/2（纬度，s2 是仰角，dy = dis*sin(s2)），
      // s1 转 turns 圈（经度）。
      //
      // 用 asin(2u-1) 而不是 acos(1-2u)：后者让 s2 落在 [0,π]，sin(s2) 恒非负，
      // 于是整个球只剩上半球（实测 yAbsMax 正好等于半径、yMean 是半径的 0.785）。
      // asin(2u-1) 让 sin(s2) 在 [-1,1] 上均匀，既覆盖整球又是等面积映射。
      //
      // 四种分布方式（用户 2026-11-15 问「球面只有这个螺旋状的吗」）：
      //   spiral    现在这个——等面积螺旋，均匀但有一条看得见的接缝（t=0 与 t=1
      //             的经度差不是整圈，会留下一条螺旋缝）
      //   fibonacci 黄金角 2.399963 弧度（= π(3−√5)）逐点推进经度，纬度仍走
      //             asin(2u−1)。这是球面上最均匀的布点，且没有接缝——因为相邻
      //             两点的经度差从来不是 2π 的约数，看不出线
      //   grid      经纬网：s2 按纬度均分、s1 按经度均分。会出现两极密集聚合，
      //             但那种「一行一行的球」在某些构图里更好看
      //   random    位置哈希当随机数，两维都不均匀（真的随机会有结团），
      //             但它每次刷新都长一样（哈希确定）
      const R = fmt(p.radius);
      // 实心填充：把 `dis=R` 换成 `dis=R*半径因子`。
      //
      // <h2>半径因子为什么用 pow(h,1/3)</h2>
      // 球体积 ∝ r³，所以「体积内均匀」要求 r 的累积分布是 r³/R³，
      // 反解就是 r = R·h^(1/3)。写成线性 h 会让外圈点数正比于 r² 而堆积；
      // 写成 sqrt(h) 则中心偏密（两者都有用，所以保留为独立选项）。
      // 实测（R=4、400 点，看半径中位数）：
      //   表面 4.00 / 体积 pow 3.18（内半区 10%）/ sqrt 2.83（23%）/ 线性 2.01（50%）
      //
      // <h2>随机数用哈希不用 random()</h2>
      // `random()` 在同一次构造里逐颗不同，但**两次构造结果不一样**——缩略图会
      // 每次刷新都变样，测试也没法断言。位置哈希（sin(k*C+φ)*43758.5453 取小数）
      // 是确定性的：同一个 k 永远得到同一个值。代价是它不算真随机（有轻微
      // 相关性），但球面布点本来就要低差异序列，这个方向是对的。
      //
      // 三种分布的差别只是「半径因子」：
      //   volume  h^(1/3)  体积均匀（实心球最自然的那种）
      //   dense   sqrt(h)  中心更密（像星云核心）
      //   shell   0.7+0.3h 外圈更密（空心，但不像 surface 那样全贴表面）
      let fillExpr = '',
        fillNote = '';
      if (p.fill === 'volume' || p.fill === 'dense' || p.fill === 'shell') {
        // 哈希必须用 `t` 不能用 `k`：只有 fibonacci 分支经由 seqIndex 定义过 k，
        // grid / random / spiral 三支根本没有 k，用了会生成引用未定义变量的指令，
        // 而表达式引擎对未定义变量不报错、直接当 0 —— 那种 bug 查起来最费劲。
        // `t` 是铺点进度，四个分支里都是 0→1、逐颗不同，当径向随机种子正合适。
        const key = 'a=sin(t*127.1+3.7)*43758.5453;a=a-floor(a);';
        if (p.fill === 'volume') {
          fillExpr = key + `dis=${R}*pow(a,0.333333)`;
          fillNote = '实心 · 体积均匀';
        } else if (p.fill === 'dense') {
          fillExpr = key + `dis=${R}*sqrt(a)`;
          fillNote = '实心 · 中心更密';
        } else {
          fillExpr = key + `dis=${R}*(0.7+0.3*a)`;
          fillNote = '空心 · 外圈更密';
        }
      }
      // 有 fill 时把 `dis=R` 换成带半径因子的版本，四个 dist 分支共用这一处判断，
      // 避免改漏某个分支（漏一个就会出现「选了实心但那一支还是空心」）。
      const DIS = fillExpr || `dis=${R}`;
      let expr;
      if (p.dist === 'fibonacci') {
        // 黄金角 2.399963229728653 = π(3−√5)：相邻两点的经度差永远不是 2π 的约数，
        // 所以看不出接缝。
        //
        // 纬度用 (k+0.5)/N 而不是 u=t：t 会取到 1，asin(2*1−1)=asin(1)=π/2 是极点，
        // 那颗点落在南北极上、与邻居挤成一团。加半个点的偏移后纬度范围是
        // ±(1−1/N)·π/2 的内容，两极各留半格，最近邻间距才均衡。
        // 实测（R=5、点数取 1000/2001/4000/6000）：
        //   斐波那契 cv 0.011~0.017、minRatio 0.90~0.92
        //   螺旋     cv 0.202~0.279、minRatio 0.21~0.26
        // 这就是默认改成它的原因——同点数下间距起伏小一个数量级。
        const q = quantizedPoints(p.count);
        expr = seqIndex(q.intervals)
          + `s2=asin(1-2*(k+0.5)*1.0/${q.intervals + 1});`
          + `s1=k*2*PI*0.3819660112501051;${DIS}`;
        return {
          command: cmd('polar-parameter', p, { expr, step: q.step }),
          // 斐波那契这一支提前 return，走不到下面统一起草 note 的那段，
          // 所以 fillNote 必须在这里也拼一次——否则选了实心、面板上还是写「无接缝」，
          // 看不出填充生效了没有。
          note: fillNote
            ? `${q.intervals + 1} 个点，斐波那契 · ${fillNote}`
            : `${q.intervals + 1} 个点，斐波那契 · 无接缝`,
        };
      } else if (p.dist === 'grid') {
        // 把 t 拆成两维：整数部分当纬线圈号、小数部分当经度进度。
        // 行数取 sqrt(count/2) 量级，保证经纬两个方向密度接近。
        const rows = Math.max(2, Math.round(Math.sqrt(p.count / 2)));
        // row 必须夹到 rows-1：t=1 时 floor(u*rows) 恰好等于 rows，代入
        // asin(2*(rows+0.5)/rows−1) 的括号里是 1.03 > 1，asin 返回 NaN，
        // 那一颗粒子直接飞掉（实测 2001 点里最后一颗位置是 NaN）。
        expr = `u=t;row=floor(min(u*${rows},${rows - 1}));f=u*${rows}-row;`
          + `s2=asin(2*(row+0.5)/${rows}-1);s1=f*2*PI;${DIS}`;
      } else if (p.dist === 'random') {
        // 两个位置哈希拆成独立的伪随机数，纬度走 asin(2h−1) 覆盖整球。
        //
        // 这里原先写的是 acos(1−2h)，那是把「纬度余弦均匀」记成了「纬度角均匀」：
        // acos 的值域是 [0,π]，于是 sin(s2) 恒非负，整球只剩上半球（用户 2026-11-16
        // 报「球面的随机只有一半球面」）。asin(2h−1) 的值域是 [−π/2,π/2]，sin(s2)
        // 在 [−1,1] 上均匀，既覆盖整球又是等面积的——与 spiral/fibonacci 同一口径。
        expr = `u=t;h1=sin(u*127.1+3.7)*43758.5453;a1=h1-floor(h1);`
          + `h2=sin(u*311.7+9.1)*43758.5453;a2=h2-floor(h2);`
          + `s2=asin(2*a1-1);s1=a2*2*PI;${DIS}`;
      } else {
        expr = `u=t;s2=asin(2*u-1);s1=u*2*PI*${fmt(p.turns)};${DIS}`;
      }
      // step 走 quantizedPoints：1/p.count 经六位小数截断后实际走的步数与设计值
      // 差一两颗（1/2000=0.0005 恰好精确，1/3000=0.000333 就有余量），note 里
      // 报的点数必须跟着实际值走，否则面板数字和画面对不上。
      const qp = quantizedPoints(p.count);
      const label = { spiral: '螺旋', fibonacci: '斐波那契', grid: '经纬网', random: '随机' }[p.dist] || '螺旋';
      // 质量数字：均匀度（最近邻角距的变异系数）与接缝。用户 m16241 要求 note 补上
      // 「这版到底有多均匀」，否则四种分布在画面上分不出好坏、只能靠数点数。
      const q = sphereQuality(p.dist, p.count, p.turns);
      // 两个数字分工：cv 说「整体疏密起伏有多大」，minRatio 说「有没有点挤在一起」。
      // 经纬网 cv 只有 24% 看着均匀，但两极的点几乎重合（minRatio 0.16），
      // 所以判语必须两个一起看，否则会把经纬网夸成「均匀」。
      const crowd = q.minRatio < 0.35 ? '两极有堆积' : '';
      const uni = q.cv < 0.25 ? '均匀' : q.cv < 0.45 ? '较均匀' : q.cv < 0.7 ? '有疏密' : '结团';
      // 实心填充时 sphereQuality 那套「最近邻角距」指标只在表面上成立，
      // 内层点的邻居换成里外都有，cv 会虚高，所以实心时只说填充形态、不提均匀度。
      const parts = fillNote
        ? [`${qp.intervals + 1} 个点，${label}`, fillNote]
        : [`${qp.intervals + 1} 个点，${label}`, `${uni}（间距起伏 ${(q.cv * 100).toFixed(0)}%）`];
      if (!fillNote && crowd) parts.push(crowd);
      parts.push(q.seam ? '有一条接缝' : '无接缝');
      return {
        command: cmd('polar-parameter', p, { expr, step: qp.step }),
        note: parts.join(' · '),
      };
    },
  },
  {
    id: 'shell',
    family: 'rot',
    name: '球壳',
    note: '球面上直接铺点，点在厚度区间里随机分布',
    params: [
      { key: 'radius', label: '半径', min: 0.5, max: 20, step: 0.5, value: 5 },
      { key: 'thick', label: '厚度', min: 0.02, max: 2, step: 0.02, value: 0.4 },
      { key: 'count', label: '点数', min: 100, max: 8000, step: 100, value: 3000 },
    ],
    build(p) {
      // 原来这里用 conditional 做三维格点扫描：每轴 count 段 → (count+1)³ 个
      // 候选点全扫一遍，只留 |dis−R|<thick 的那些。count=40 时是 68921 个候选、
      // 只留 8138 个，初始化 27.1ms——**绝大多数计算花在丢弃上**。
      //
      // 现在改成直接用球面参数化铺点：方向均匀（等面积），半径在
      // [R−thick/2, R+thick/2] 里按哈希分布。点数就是点数，一个候选都不浪费。
      //
      // 两处非显然：
      //   · 纬度必须 asin(2h−1)（sin 在 [−1,1] 均匀）。写成 acos(1−2h) 会让
      //     sin 恒非负，只剩上半球——与球面 random 那个 bug 同一个来源。
      //   · 厚度用「半径方向偏移」而不是「沿法线偏移」：对球壳两者等价（法线
      //     就是径向），但用径向就不用再算一次法线，省四条三角函数。
      const R = p.radius;
      const half = p.thick / 2;
      const { step, intervals } = quantizedPoints(p.count);
      // 纬度用「序号」而不是随机数：斐波那契球面（拉丁超立方那种做法）。
      //
      // 随机均匀撒在球面上，统计上处处均匀，但**最近邻间距**很差：抽 600 点
      // 实测 cv 0.40~0.46、minR 0.05~0.11（会出现两三颗挤在一起）。同样点数
      // 用 `s2=asin(1-2*(k+0.5)/N)` + 黄金角经度，cv 0.04~0.09、minR 0.86~0.91，
      // 好一个数量级——因为序列本身是等面积的低差异序列，不是独立抽样。
      const expr = seqIndex(intervals)
        // 分母必须是 intervals+1（点的个数）而不是 intervals：k 能取到 intervals，
        // 按 intervals 算会得到 z=−1−1/intervals < −1，asin 直接 NaN。
        + `s2=asin(1-2*(k+0.5)*1.0/${intervals + 1});`
        + `s1=k*2*PI*0.3819660112501051;`
        // 厚度仍然用位置哈希，否则整片球壳会退化成两个同心球面
        + `h3=sin(k*73.3+5.9)*43758.5453;a3=h3-floor(h3);`
        + `dis=${fmt(R)}+(a3-0.5)*${fmt(p.thick)}`;
      return {
        command: cmd('polar-parameter', p, { expr, step }),
        note: `${intervals + 1} 个点，半径 ${fmt(R)}±${fmt(half)}`,
      };
    },
  },
  {
    id: 'cylinder',
    family: 'rot',
    name: '圆柱面',
    note: '一圈一圈叠起来的侧面，也可以拧成螺旋',
    params: [
      { key: 'radius', label: '半径', min: 0.5, max: 20, step: 0.5, value: 4 },
      { key: 'height', label: '高度', min: 0.5, max: 40, step: 0.5, value: 8 },
      { key: 'rings', label: '圈数', min: 2, max: 200, step: 1, value: 40 },
      { key: 'twist', label: '拧转圈数', min: 0, max: 40, step: 1, value: 0 },
      { key: 'count', label: '点数', min: 100, max: 8000, step: 100, value: 2000 },
    ],
    build(p) {
      // 原来这里和「螺旋线」是同一段表达式，只是参数不同——圆柱面画出来是根螺旋，
      // 不是圆柱。真圆柱面是**一圈一圈叠起来的侧面**：把 t 拆成「第几圈」与
      // 「这一圈走了多少度」，每圈高度固定、角度走满一整圈。
      //
      // twist>0 时每上一层多转一点，就成了螺旋楼梯（把拧转拉到 40 圈，
      // 视觉上接近原来那个螺旋，但密度分布是均匀的、不会上密下疏）。
      //
      // row 要夹到 rings-1：t=1 时 floor(u*rings) 恰好等于 rings，
      // 那一圈会跑到顶面以上（与球面 grid 那个 NaN 是同一类边界错误）。
      const rows = Math.max(2, Math.round(p.rings));
      // 用整数序号分层，而不是 floor(u*圈数)：
      // u 从 0 累加 step 走不满整数步（step 印进指令只剩 6 位小数），
      // floor(u*圈数) 在圈边界上会算错一格；而 f=u*圈数-row 又可能恰好落到 1.0，
      // 那一颗与下一圈的第一颗角度相同 → 圆柱侧面出现一条竖着的重复点线
      // （实测第 1000 与 1050 颗完全重合在 (4.000, 0.103, 0)）。
      // 换成「每圈固定 n0 颗、序号 k 整除取整」，接缝自然错开半格。
      const { step, intervals } = quantizedPoints(p.count);
      const total = intervals + 1;
      // 格子数必须 <= 点数，否则 floor(k*cells/total) 会等距跳格、侧面出现规则的洞。
      // 原来写的是 n0=round(total/rows) + lay=ceil(total/n0)，两者相乘往往大于 total
      // （实测 40 圈 2001 点时 50×41=2050 格 > 2001 点 → 49 个洞）。
      // 圈数是用户参数，行必须恰好等于圈数；列取满 floor(total/圈数)。
      const lay = Math.max(2, Math.min(rows, Math.floor(total / 2)));
      const n0 = Math.max(2, Math.floor(total / lay));
      const cells = n0 * lay;
      const expr = seqIndex(intervals)
        + `q=floor(k*${cells}*1.0/${total});`
        + `row=floor(q*1.0/${n0});n=q-row*${n0};`
        + `a=(n+0.5)*2*PI/${n0}+row*${fmt((2 * Math.PI * p.twist) / lay)};`
        + `y=${fmt(p.height)}*(row*1.0/${lay - 1}-0.5);`
        + `x=${fmt(p.radius)}*cos(a);z=${fmt(p.radius)}*sin(a)`;
      return {
        command: cmd('parameter', p, { expr, step }),
        note: `${total} 个点，${lay} 圈${p.twist > 0 ? `，拧 ${p.twist} 圈` : ''}`,
      };
    },
  },
  {
    id: 'torus',
    family: 'rot',
    name: '环面',
    note: '甜甜圈：表面可以铺满，也可以绕成一根线',
    params: [
      { key: 'radius', label: '大半径', min: 1, max: 20, step: 0.5, value: 6 },
      { key: 'tube', label: '小半径', min: 0.2, max: 8, step: 0.1, value: 2 },
      {
        key: 'mode',
        label: '分布方式',
        value: 'surface',
        options: [
          ['surface', '铺满表面（默认）'],
          ['wire', '绕成一根线'],
        ],
      },
      { key: 'turnsU', label: '大圈数', min: 1, max: 60, step: 1, value: 17 },
      { key: 'turnsV', label: '小圈数', min: 1, max: 200, step: 1, value: 61 },
      { key: 'count', label: '点数', min: 200, max: 8000, step: 100, value: 3000 },
    ],
    build(p) {
      const R = fmt(p.radius), t = fmt(p.tube);
      const { step, intervals } = quantizedPoints(p.count);
      let expr;
      let gridNote = '';
      if (p.mode === 'wire') {
        // 一根 (turnsU, turnsV) 环面纽结：单个闭曲线绕着甜甜圈缠绕。
        // 两个方向同时推进，所以它是一条斜着的细线，不是表面。
        expr = `u=t;a=u*2*PI*${fmt(p.turnsU)};b=u*2*PI*${fmt(p.turnsV)};`
          + `x=(${R}+${t}*cos(b))*cos(a);`
          + `y=${t}*sin(b);`
          + `z=(${R}+${t}*cos(b))*sin(a)`;
      } else {
        // 铺满表面：t 拆成两维（整数部分当大圈进度、小数部分当小圈进度）。
        // 原来默认走的是上面那条纽结，所以「环面」看起来总是一根缠绕的线；
        // 表面模式才是真正的一层皮，点数够时能看出光照式的疏密。
        //
        // rows 取 sqrt(count/2)，让大小两个方向的密度接近；row 必须夹到
        // rows-1，否则 t=1 时多出一整圈（与球面 grid 同一个边界问题）。
        // 与圆柱面同一套：每圈 n0 颗、序号整除取整，接缝错开半格。
        // 旧写法 row=floor(u*rows)、f=u*rows-row 会让 f 恰好等于 1 的那一颗
        // 与下一圈的第一颗角度相同，表面出现一条重复点缝（实测 0.00005 间距）。
        // 与圆柱面同一个坑：格子数必须 <= 点数，否则等距跳格 → 表面上一串洞。
        // （原来 39×78=3042 格 > 3004 点，空 38 格。）
        const total = intervals + 1;
        // 目标方形：列:行 = 1:1，gridFit 会在 sqrt(total) 附近挑占用最高的分解。
        const { cols: n0, rows: lay, cells } = gridFit(total, 1, 1);
        gridNote = ` ${n0}×${lay}`;
        expr = seqIndex(intervals)
          + `q=floor(k*${cells}*1.0/${total});`
          + `row=floor(q*1.0/${n0});n=q-row*${n0};`
          + `a=(n+0.5)*2*PI/${n0};b=(row+0.5)*1.0/${lay}*2*PI;`
          + `x=(${R}+${t}*cos(b))*cos(a);`
          + `y=${t}*sin(b);`
          + `z=(${R}+${t}*cos(b))*sin(a)`;
      }
      return {
        command: cmd('parameter', p, { expr, step }),
        note: `${intervals + 1} 个点，${p.mode === 'wire' ? `纽结 ${p.turnsU}×${p.turnsV}` : `铺满表面${gridNote}`}`,
      };
    },
  },
  {
    id: 'helix',
    family: 'rot',
    name: '螺旋线',
    note: '绕垂直轴上升的弹簧，可以多股、可以加粗',
    params: [
      { key: 'radius', label: '半径', min: 0.2, max: 15, step: 0.2, value: 3 },
      { key: 'height', label: '高度', min: 0.5, max: 40, step: 0.5, value: 10 },
      { key: 'turns', label: '圈数', min: 1, max: 60, step: 1, value: 8 },
      { key: 'strands', label: '股数', min: 1, max: 12, step: 1, value: 1 },
      { key: 'thick', label: '线粗', min: 0, max: 0.6, step: 0.02, value: 0 },
      { key: 'count', label: '点数', min: 100, max: 8000, step: 100, value: 2000 },
    ],
    build(p) {
      // 一根线在屏幕上是细的、看不清体积感。两个滑杆解决：
      //   strands  多股并绕（每股错开 2π/股数），看起来像弹簧或缆绳
      //   thick    沿径向抖动（±thick/2），把线加粗成有厚度的管
      //
      // 抖动用位置哈希而不是 random()：后者每 tick 变，粒子会原地乱闪；
      // 哈希只依赖 u，所以形状是确定的、每次刷新都长一样。
      const strands = Math.max(1, Math.round(p.strands));
      const thick = p.thick;
      let expr;
      // 序号统一由 quantizedPoints + seqIndex 给出：1/count 经六位小数截断后
      // 实际步数会差一两颗，而 note 里报的是设计点数，两者对不上。更麻烦的是
      // 多股分支要按序号分解成「第几股 + 沿股走多远」，用 u=t 的浮点比例会在
      // 股边界错一格（`q=t*strands` 在 t=1 时恰好等于 strands，floor 到股号
      // strands 越界，那颗点与第一股的起点重合）。
      const qh = quantizedPoints(p.count);
      const perStrand = Math.max(1, Math.round((qh.intervals + 1) / strands));
      if (strands === 1 && thick <= 0) {
        expr = seqIndex(qh.intervals)
          + `u=k*1.0/${qh.intervals};a=u*2*PI*${fmt(p.turns)};`
          + `x=${fmt(p.radius)}*cos(a);y=(u-0.5)*${fmt(p.height)};z=${fmt(p.radius)}*sin(a)`;
      } else {
        // 整数序号分解：st 是第几股、f 是沿这股走了多远（都从 k 直接算，无越界）。
        expr = seqIndex(qh.intervals)
          + `st=floor(min(k*1.0/${perStrand},${strands - 1}));`
          + `f=(k-st*${perStrand}+0.5)*1.0/${perStrand};`
          + `a=f*2*PI*${fmt(p.turns)}+st*2*PI/${strands};`
          + `h1=sin(k*127.1+3.7)*43758.5453;a1=h1-floor(h1);`
          + `rad=${fmt(p.radius)}+(a1-0.5)*${fmt(thick)};`
          + `x=rad*cos(a);y=(f-0.5)*${fmt(p.height)};z=rad*sin(a)`;
      }
      return {
        command: cmd('parameter', p, { expr, step: qh.step }),
        note: `${p.count + 1} 个点${strands > 1 ? `，${strands} 股` : ''}${thick > 0 ? `，线粗 ${fmt(thick)}` : ''}`,
      };
    },
  },
  {
    id: 'heart',
    family: 'flower',
    name: '心形',
    note: '立体爱心：经典轮廓 + 超椭圆剖面',
    params: [
      { key: 'size', label: '大小', min: 1, max: 40, step: 0.5, value: 8 },
      { key: 'depth', label: '厚度', min: 0, max: 1.2, step: 0.05, value: 0.45 },
      { key: 'plump', label: '鼓度', min: 2, max: 8, step: 1, value: 6 },
      { key: 'count', label: '点数', min: 100, max: 6000, step: 100, value: 1200 },
    ],
    build(p) {
      // 立体爱心的两层：轮廓负责「心形」，剖面负责「厚度」。
      //
      // 轮廓用经典参数式 x=16sin³θ、y=13cosθ-5cos2θ-2cos3θ-cos4θ。但直接用
      // θ=2πt 铺点会两端密中间疏：轮廓的雅可比 |x·y'-y·x'| 最大 321、均值 180，
      // 差 1.78 倍。精确做法是按弧长重参数化（8001 项反查表），表达式里没有表，
      // 所以改用「位置域对称基」的六阶三角级数直接给出 (x(f), y(f))，f 就是弧长
      // 参数。系数是离线对 8192 个弧长等分点做最小二乘拟合出来的。
      // 已知代价：心尖被抹圆——实测最低点 y=-7.79（原始轮廓 -8.5）。尖角是 C¹
      // 不连续点，三角级数无论多少阶都到不了尖（K=12 也只到 -16.2/17）。
      //
      // 剖面是超椭圆 c=pow(1-|s|^n, 1/n)，s 是纵向位置。n=2 是椭圆（气球），
      // n 越大肩部越方、越像「枕头」，实测 n=6 时最近邻变异系数 0.16。
      //
      // 采样用「环状」而不是 floor(u*laps)：先按圈分层，层内沿轮廓走一遍。
      // 直接 floor 分层在点数少时会产生重合点（实测 count=1200 时 minRatio 掉到 0）。
      const k = p.size / 16;
      const n = Math.max(2, Math.round(p.plump));
      // 厚度为 0 时退化成单圈：所有层都会落在同一条曲线上，铺多少层都是重合点。
      const flat = p.depth * p.size < 0.01;
      // 先定总点数，再把它拆成「圈数 × 每圈点数」。三者的关系必须是
      // ring*laps >= 点数，否则末圈会绕回来与首圈重合：实测用想当然的
      // round(sqrt(count/6)) 分圈时，count=6000 出现 5 对间距 0.01 的重合点，
      // 正好每圈一对。所以 laps 和 ring 都用 ceil，允许最后一圈不满。
      const { step, intervals } = quantizedPoints(p.count);
      const points = intervals + 1;
      const laps = flat ? 1 : Math.max(6, Math.round(Math.sqrt(points / 6)));
      const ring = Math.max(8, Math.ceil(points / laps));
      const lay = Math.max(1, Math.ceil(points / ring));
      // 序号必须自己算出来，不能靠 u 的比例：step 印进指令只剩 6 位小数，
      // u 从 0 累加到 1 走不满整数步，按比例切圈会在边界上错位一格。
      // 仿真每 tick 令 t=k*step，所以 k=round(t/step) 是精确的整数序号。
      const expr = seqIndex(intervals)
        + `li=floor(k*1.0/${ring});ri=k-li*${ring};`
        + `f=(ri+0.5)*1.0/${ring};`
        + `s=(li+0.5)*2.0/${lay}-1;q=2*PI*f;`
        + `c=pow(max(1-pow(abs(s),${n}),0),1.0/${n});`
        + `xf=13.9613*sin(q)+0.5216*sin(2*q)-1.9996*sin(3*q)-0.4799*sin(4*q)`
        + `-0.2358*sin(5*q)+0.0075*sin(6*q);`
        + `yf=0.7409+12.3587*cos(q)-3.0416*cos(2*q)-1.217*cos(3*q)`
        + `-1.6711*cos(4*q)-0.0856*cos(5*q)-0.5616*cos(6*q);`
        + `x=${fmt(k)}*c*xf;y=${fmt(k)}*c*yf;z=${fmt(p.depth * p.size)}*s`;
      return {
        command: cmd('parameter', p, { expr, step }),
        note: `${points} 个点，${flat ? '平面' : '立体'}`,
      };
    },
  },
  {
    id: 'rose',
    family: 'flower',
    name: '玫瑰线',
    note: '花瓣花盘：黄金角铺点 + 杯状起伏',
    params: [
      { key: 'petals', label: '花瓣数', min: 2, max: 16, step: 1, value: 5 },
      { key: 'radius', label: '半径', min: 0.5, max: 20, step: 0.5, value: 6 },
      { key: 'height', label: '杯状高度', min: 0, max: 10, step: 0.5, value: 3 },
      { key: 'base', label: '花心填充', min: 0, max: 0.9, step: 0.05, value: 0.4 },
      { key: 'count', label: '点数', min: 100, max: 6000, step: 100, value: 2000 },
    ],
    build(p) {
      // 从「极坐标花瓣曲线」换成「花盘」：这是两种不同的东西。
      //
      // 旧版 dis=R·|cos(kθ)| 是二维玫瑰线的极坐标式，铺出来是一张躺平的纸，
      // y 恒为 0，看起来就是个平面图章。新版按真实花盘的思路铺点：
      //  - 径向用 Vogel 螺旋（ρ=√u 配黄金角 137.5°），这是向日葵籽盘的经典排法，
      //    任意前缀都在圆盘上均匀，不会出现同心环。
      //  - 半径再乘一个花瓣调制 (base+(1-base)·|cos(kθ)|)：花心实、瓣尖散。
      //  - 高度 h=H·ρ²·|cos(kθ)|：花心低、瓣尖高，整朵是杯状而不是平板。
      // 实测默认参数 2001 点：最近邻变异系数 0.39（花瓣尖角天然不均），
      // 但立体感与花心密度都是旧版没有的。
      const { step, intervals } = quantizedPoints(p.count);
      const turns = intervals * 2 * Math.PI * 0.3819660112501051;
      const base = Math.min(0.9, Math.max(0, p.base));
      const expr = `u=t;rho=sqrt(u);th=u*${fmt(turns)};`
        + `lobe=abs(cos(${fmt(p.petals)}*th));`
        + `rr=${fmt(p.radius)}*rho*(${fmt(base)}+${fmt(1 - base)}*lobe);`
        + `x=rr*cos(th);z=rr*sin(th);y=${fmt(p.height)}*rho*rho*lobe`;
      return {
        command: cmd('parameter', p, { expr, step }),
        note: `${intervals + 1} 个点，杯状花盘`,
      };
    },
  },
  {
    id: 'cube',
    family: 'solid',
    name: '立方体表面',
    note: '六个面各铺 R×R 方格',
    params: [
      { key: 'half', label: '半边长', min: 0.5, max: 20, step: 0.5, value: 3 },
      {
        key: 'dist',
        label: '分布方式',
        value: 'face',
        options: [
          ['face', '六个面（默认）'],
          ['edge', '十二条棱'],
          ['both', '面 + 棱'],
        ],
      },
      // 「面 + 棱」要两份点，所以上限和默认值比单面时高一点：默认 9600 是
      // 面(9600) + 棱(0)，选 both 时按 2/3 与 1/3 拆，面仍是 6400、棱 3200。
      { key: 'count', label: '点数', min: 600, max: 30000, step: 600, value: 9600 },
    ],
    build(p) {
      if (p.dist === 'edge' || p.dist === 'both') {
        // 十二条棱：把 12 条棱按「哪根轴是参数轴、另外两根固定在哪端」分解。
        //
        // ax=e/4 给出参数轴（0=x, 1=y, 2=z），m=e%4 给出另外两轴的符号组合。
        // 用整数下标 + 掩码而不是三元表达式——这个表达式语言没有 `?:`，
        // 只能靠比较结果当 0/1 权重来选分量（cube 的六个面也是这么写的）。
        //
        // f 必须 clamp 到 [0,1]：`t*n-e` 在段边界上的浮点误差会让它变成
        // 一个极小的负数（实测 -1e-16 量级），没有 clamp 时那一颗点会顺着
        // 方向跑出去——立方体棱的 x 实测从对称的 ±3 变成 -6.0..3.0。
        const { step, intervals } = quantizedPoints(p.count);
        const h = fmt(p.half);
        const expr = seqIndex(intervals)
          + `e=min(floor(k*12*1.0/${intervals + 1}),11);`
          + `f=min(max(k*12*1.0/${intervals + 1}-e,0),1);`
          + `ax=floor(e*0.25);m=e-ax*4;u=m-2*floor(m*0.5);v=floor(m*0.5);`
          + `pp=(2*f-1)*${h};qq=(2*u-1)*${h};rr=(2*v-1)*${h};`
          + `X0=(ax<1);Y0=(ax>0)*(ax<2);Z0=(ax>1);`
          + `x=X0*pp+(1-X0)*qq;`
          + `y=Y0*pp+(1-Y0)*(X0*qq+Z0*rr);`
          + `z=Z0*pp+(1-Z0)*rr`;
        return {
          command: cmd('parameter', p, { expr, step, edgeR: p.half }),
          note: `${intervals + 1} 个点，12 条棱`,
        };
      }
      // 面模式：原样保留（下面的代码一个字都没动）
      // 从「三维格点扫描 + 条件筛选」换成「六个面各铺一张方格」。
      //
      // 旧版是 conditional：在 (2h)³ 的格子上逐点判 |abs(x)-h|<t 之类，41³=68921
      // 个候选点全算一遍只留六个面上的那些，初始化 71.5ms。新版把 t 拆成
      // 「第几个面（6 段）× 面内行 × 面内列」，每个点直接算到面上，一次铺完。
      //
      // 面内坐标用 (ro+0.5)/R 而不是 ro/R：半格偏移让采样点落在格子中心，
      // 相邻两个面的接缝处不会重复堆同一排点（实测重复点从 39 个降到 0）。
      //
      // 选轴不写三元表达式（这个表达式语言没有 ?:），而是用比较结果当 0/1 权重：
      // ax=floor(fa/2) 给出「哪个轴固定」，e0/e1/e2 三个掩码各选一个分量。
      const { step, intervals } = quantizedPoints(p.count);
      const total = intervals + 1;
      // R 必须**向下**取整，让格数 6R² ≤ 点数。
      //
      // 之前写成向上取整，理由是「格少了会重合、格多了只是空着」——那个理由错在
      // 它假设空穴是随机的。实际上 q=floor(k*cells/total) 是**等比缩放**：cells 比
      // total 多 4.6% 时，被跳过的格子等距排列，在画面上就是一条条规则的洞
      // （实测 41×41=1681 格里空 78 格，六面占格率都是 95.4%，用户报「很多洞」）。
      //
      // 反过来让 cells ≤ total：多出来的点等比重复落在已有格上，只多几颗略亮的
      // 点，且它们散布在各面各格，看不出来。实测 R=40（9600 格 / 9616 点）时
      // 占格率 100%、重复点 16 颗。
      const R = Math.max(4, Math.floor(Math.sqrt(total / 6)));
      const perFace = R * R;
      const cells = 6 * perFace;
      const h = fmt(p.half);
      const inv = `1.0/${R}`;
      // 面内行号/列号必须由**整数下标**分解出来，不能拿 f=frac(q) 去乘 R。
      //
      // 第一版写 `f=q-fa; g=f*R; ro=floor(g); cc=g-ro`：q 是 k*step*6 的浮点结果，
      // f 是连续实数，于是 cc∈[0,1) 也是连续的——每面只有 ro 的 40 个离散值、
      // cc 却有 3000 多个不同值，点全落在 40 条线上，看上去就是「一个框 + 一条线」。
      // 正确做法是拿整数 k 直接做除法取整：fa=floor(k/perFace) 定面、m=k-fa*perFace
      // 定面内扁平下标、ro=floor(m/R) 定行、cc=m-ro*R 定列，四个都是整数。
      //
      // 点数不一定严格等于 6R²（9601 个点解出 R=40 → 只要 9600 格），多出来的
      // 几个点夹到最后一格上重复即可，几何不会缺角。
      const expr = seqIndex(intervals)
        // 按比例缩放索引把富余均匀摊到整个面上：k 从 0 走到 intervals 时
        // q 覆盖 0..cells-1，重复出现的位置分散在各面各格，肉眼看不出。
        // （不能 `min(k,cells-1)` 全夹到最后一格——那样十几颗完全重合，minR 0.000。）
        + `q=floor(k*${cells}*1.0/${intervals + 1});fa=floor(q*1.0/${perFace});m=q-fa*${perFace};`
        + `ro=floor(m*1.0/${R});cc=m-ro*${R};`
        + `a=(2*(cc+0.5)*${inv}-1)*${h};`
        + `b=(2*(ro+0.5)*${inv}-1)*${h};`
        + `ax=floor(fa*0.5);sg=1-2*(fa-2*ax);`
        + `e0=(ax<1);e2=(ax>1);e1=1-e0-e2;`
        + `x=e0*sg*${h}+(e1+e2)*a;`
        + `y=e1*sg*${h}+e0*a+e2*b;`
        + `z=e2*sg*${h}+(e0+e1)*b`;
      return {
        command: cmd('parameter', p, { expr, step }),
        note: `每个面 ${R}×${R}，共 ${cells} 个点（${total} 颗铺满）`,
      };
    },
  },
  {
    id: 'pyramid',
    family: 'solid',
    name: '三棱锥',
    note: '四个面各铺三角网格',
    params: [
      { key: 'radius', label: '底半径', min: 0.5, max: 20, step: 0.5, value: 5 },
      { key: 'height', label: '高', min: 0.5, max: 30, step: 0.5, value: 5 },
      { key: 'count', label: '点数', min: 400, max: 20000, step: 200, value: 4000 },
    ],
    build(p) {
      // 三棱锥：底面水平，顶点朝上，重心在原点（底面 y=-H/4，顶点 y=3H/4）。
      //
      // 铺点用三角数网格而不是方格：第 i 行有 i+1 个点，共 (d+1)(d+2)/2 个。
      // 这是三角形上最均匀的离散化（方格折三角会有半张面被折回去，实测
      // 线性折三角的变异系数 7.75，点全挤在棱上）。
      //
      // 行号从扁平下标反解：ro=floor((√(8m+1)-1)/2)。这一步必须夹值——
      // m 是 u*N 的浮点结果，端点处会差 1e-13，开方再取整就跳到 d+1 行，
      // 该行的 (ro+1) 变成超大数，y2 算出 1.0039 → 越界成 NaN（实测踩过）。
      // 除法一律写 `1.0/整数`：fmt() 只留 6 位小数，0.000481 这种截断会让
      // i*0.000481 累积偏差，端点整整差一格。
      //
      // 底面与侧面用 sd=(fa<3) 当掩码混合：这个语言没有三元运算符，
      // 但比较结果是 int 1/0，直接参与算术即可。
      const Rv = p.radius;
      const H = p.height;
      const b = H / 4;
      const a = (3 * H) / 4;
      const S3 = Math.sqrt(3) / 2;
      // 每面是三角数网格：d 层，共 T=(d+1)(d+2)/2 个点；四个面共 4T。
      // 必须让「实际发射的点数」正好等于 4T，否则第 4 个面只铺到一半——
      // 实测 count=400 时 d=14、T=120、4T=480，但只发了 401 个点，
      // 底面缺一大块（最近邻比的最小值直接 0）。所以先由目标点数解出 d，
      // 再由 4T 重新量化 step。
      // 反解 d 必须对着「真正会走多少步」，不是对着 count。
      //
      // 第一版是 `d=反解(count)` → `cells=4T` → 再 quantizedPoints(cells) 重新算 step。
      // 问题在最后这步：quantizedPoints 只会给出「能被六位小数精确表示」的步数，
      // 它未必等于 cells——实测 cells=3960 时实际只走 3953 步，于是 i 最大只到
      // 3953，而 cells-1=3959，最后 6 格永远铺不到，底面边缘缺几颗，就是用户看到的「洞」。
      //
      // 现在改成：先用 count 量化一次（这才是真正会走的步数），再由这个真实点数
      // 反解 d，保证 cells=4T ≤ 真实点数。
      // 反解公式：T=(d+1)(d+2)/2 → d=(-3+√(1+8T))/2，向下取整。
      const { step, intervals } = quantizedPoints(p.count);
      const perFaceMax = Math.floor((intervals + 1) / 4);
      // 与立方体同理：必须 cells ≤ 点数（向下取整）。
      // 早先这里多写了一个 `while (... < 点数) d += 1` 把 d 往上顶，于是 4T 略大于
      // 点数，i=floor(k*cells/total) 等比缩放时被跳过的格子等距排列，面上就是
      // 一条条规则的洞——用户报的「三棱锥面上有洞」正是这个。
      const d = Math.max(4, Math.floor((-3 + Math.sqrt(1 + 8 * perFaceMax)) / 2));
      const T = ((d + 1) * (d + 2)) / 2;
      const cells = 4 * T;
      const expr = seqIndex(intervals)
        // 与立方体同理：富余的点按比例摊到四个面上，不要全夹到最后一格
        // （那样底面边缘会出现十几颗重合，minR 掉到 0.000）。
        + `i=floor(k*${cells}*1.0/${intervals + 1});fa=floor(min(i*1.0/${T},3));m=i-fa*${T};`
        + `ro=floor(min((sqrt(8*m+1.0001)-1)*0.5+0.000001,${d}));`
        + `cc=m-ro*(ro+1)*0.5;`
        + `y1=(ro+0.5)*1.0/${d + 1};y2=(cc+0.5)/(ro+1);`
        + `w0=1-y1;w1=y1*(1-y2);w2=y1*y2;sd=(fa<3);`
        + `xs=w1*${fmt(Rv)}-w2*${fmt(Rv / 2)};`
        + `ys=w0*${fmt(a)}-${fmt(b)}*(w1+w2);`
        + `zs=w2*${fmt(Rv * S3)};`
        + `xb=w0*${fmt(Rv)}+w1*${fmt(-Rv / 2)}+w2*${fmt(-Rv / 2)};`
        + `zb=w1*${fmt(Rv * S3)}+w2*${fmt(-Rv * S3)};`
        + `px=sd*xs+(1-sd)*xb;py=sd*ys+(1-sd)*${fmt(-b)};pz=sd*zs+(1-sd)*zb;`
        + `ps=fa*${fmt((2 * Math.PI) / 3)};`
        + `x=px*cos(ps)-pz*sin(ps);y=py;z=px*sin(ps)+pz*cos(ps)`;
      return {
        command: cmd('parameter', p, { expr, step }),
        note: `每面 ${T} 个点，共 ${cells} 个点（${intervals + 1} 颗铺满）`,
      };
    },
  },
  {
    id: 'wave',
    family: 'field',
    name: '波纹面',
    note: '三路波叠加的水面，可以流动',
    params: [
      { key: 'radius', label: '范围', min: 1, max: 20, step: 0.5, value: 8 },
      { key: 'wavelength', label: '波长', min: 0.5, max: 20, step: 0.5, value: 4 },
      { key: 'amp', label: '振幅', min: 0.1, max: 8, step: 0.1, value: 1.5 },
      { key: 'cross', label: '交叉浪', min: 0, max: 1, step: 0.05, value: 0.55 },
      { key: 'ripple', label: '细碎浪', min: 0, max: 1, step: 0.05, value: 0.45 },
      { key: 'jitter', label: '毛糙度', min: 0, max: 1, step: 0.05, value: 0.35 },
      { key: 'flow', label: '流动速度', min: 0, max: 0.2, step: 0.005, value: 0.035 },
      { key: 'count', label: '每轴格数', min: 10, max: 90, step: 2, value: 50 },
    ],
    build(p) {
      const step = (2 * p.radius) / p.count;
      const k = (2 * Math.PI) / p.wavelength;
      const A = p.amp;
      const f1 = p.flow;
      // 三路波的振幅占比：主浪 1、交叉浪 0.55·cross、细碎浪 0.30·ripple。
      const a2 = A * 0.55 * p.cross;
      const a3 = A * 0.30 * p.ripple;
      // 三路的方向、频率、相位互不相同，避免任何两路出现拍频（拍频会在画面上
      // 露出一条笔直的死波纹，比单路正弦更假）。
      const k2 = k * 1.7, k3 = k * 2.6;
      const ph2 = 1.3, ph3 = 4.1;

      // 高度场：给定时间项 `dt`（相对 tick 的偏移），返回 h 的表达式片段。
      //
      // 主浪沿 +x；交叉浪沿 (0.62, 0.78) 斜着走；细碎浪沿 (0.34, −0.94)。
      // 三者的波前方向两两夹角都大于 30°，所以交线是斜网格而不是正交格。
      // `at` 是时间参数（生成时 `t`，算速度时 `(t+1)`）。三路都用同一个 `at`，
      // 所以 `height('t')` 与 `height('(t+1)')` 之差正好是「这一 tick 涨了多少」。
      //
      // 第一版写成 `t*${freq}${dt}`（dt 是字符串 '+1'），结果 `+1` 是加在**弧度**上
      // 而不是时间上：主浪频率 0.035 时真实增量是 0.035 弧度，却按 1 弧度算了 28 倍，
      // 于是 vy 远大于波面速度，粒子一路往上飘（实测高度范围 −4.50..4.62 而不是
      // −2.43..2.37）。把整个时间项包成 `(t+1)*freq` 才对。
      const height = (at) => {
        let e = `sin(x*${fmt(k)}+${at}*${fmt(f1)})`;
        if (a2 > 0) e += `+${fmt(0.55 * p.cross)}*sin((x*0.62+z*0.78)*${fmt(k2)}+${at}*${fmt(f1 * 1.3)})`;
        if (a3 > 0) e += `+${fmt(0.30 * p.ripple)}*sin((x*0.34-z*0.94)*${fmt(k3)}+${at}*${fmt(f1 * 2.1)})`;
        return `${fmt(A)}*(${e})`;
      };
      // 生成时高度场的时间项固定（用 t 也行，因为铺点那一刻 t 就是遍历参数；
      // 用 t 反而让静态形态随生成次数变化，所以静态用 0、动画用 t 与 t+1）。
      const H_STATIC = height('0');
      const H_NOW = height('t');
      const H_NEXT = height('(t+1)');

      // 毛糙度：位置哈希（不是 random()）——它只取决于 (x,z)，所以既确定又不随
      // tick 变。乘上它是为了让水面的等高线不再是完美的解析曲线；jitter=0 时
      // 整段消失，指令回到纯正弦。
      const jitter = p.jitter > 0
        ? `${fmt(A * 0.16 * p.jitter)}*(sin(x*41.3+z*27.7)*43758.5453-floor(sin(x*41.3+z*27.7)*43758.5453)-0.5)`
        : '';
      // 高度场在「生成时」和「每 tick」两处都要用，而且两处是**两个独立的编译
      // 单元**（conditional 的 expression 只在铺点时求值，speedExpression 每 tick
      // 求值），变量不共享。所以这里写成函数、各自内联一份。
      const withJitter = (h) => (jitter ? `${h}+${jitter}` : h);
      const fullHeight = (which) => withJitter(which);

      // 判据厚度固定为 0.85·step：纵向格距恰好是 step，所以每个 (x,z) 列里
      // 至少有一层格点落在 0.85·step 内 → 面是连的，不会出现断续。
      // （原来的 1.5·step 会保留两三层，面偏厚、边缘发毛。）
      // 毛糙度会把高度挪走 ±jitter/2，厚度要把它算进来，否则毛刺顶端会漏出
      // 判据带、留下零星空洞（实测 jitter 默认值时 3.9% 的列没有点，画面是麻点）。
      const jitterSpan = p.jitter > 0 ? A * 0.16 * p.jitter * 0.5 : 0;
      const th = step * 0.85 + jitterSpan;
      const expr = `h0=${fullHeight(H_STATIC)};abs(y-h0)<${fmt(th)}`;

      // 动画：不靠反馈（那会把旋转/胀缩的位移混进来，见 speedExpression 的注释），
      // 直接给「这一 tick 高度场涨了多少」——h1−h0。累加起来粒子就正好骑在移动的
      // 波面上，与形状解耦，误差只来自一个 tick 内的二阶小量。
      // 叠加而不是覆盖：`vy=vy+(h1-h0)`。写成 `vy=h1-h0` 会把混沌/胀缩算出来的
      // 竖直分量整条抹掉（cmd 里 speedExtra 拼在最后，赋值语义就是覆盖）。
      const speedSuffix = p.flow > 0
        ? `h0=${withJitter(H_NOW)};h1=${withJitter(H_NEXT)};vy=vy+(h1-h0)`
        : '';

      const peak = A * (1 + 0.55 * p.cross + 0.30 * p.ripple) + th;
      return {
        command: cmd('conditional', p, {
          expr, step, rx: p.radius, ry: peak, rz: p.radius, speedExtra: speedSuffix,
        }),
        note: `网格 ${p.count + 1}×${p.count + 1}，波峰 ${fmt(peak)}${p.flow > 0 ? '，流动中' : ''}`,
      };
    },
  },
  {
    id: 'galaxy',
    family: 'galaxy',
    name: '银河卷入',
    note: '对数螺旋多臂 + 逐颗内流，越靠银心转得越快',
    params: [
      { key: 'arms', label: '旋臂数', min: 1, max: 6, step: 1, value: 2 },
      { key: 'twist', label: '缠绕圈数', min: 1, max: 22, step: 0.5, value: 12 },
      { key: 'radius', label: '半径', min: 2, max: 30, step: 0.5, value: 10 },
      { key: 'coreRatio', label: '银心占比', min: 0.02, max: 0.3, step: 0.005, value: 0.055 },
      { key: 'count', label: '点数', min: 200, max: 6000, step: 100, value: 2000 },
      { key: 'inflow', label: '内流速度', min: 0, max: 0.02, step: 0.001, value: 0.006 },
    ],
    build(p) {
      // 移植自 galaxy-vue 的 engine.js + GalaxyCanvas.vue，两处公式原样保留：
      //   径向：r = rMax * R_CORE^u   —— 对数螺旋，u=0 在外缘、u=1 在银心
      //   角度：ang = 臂基准角 + twist*u
      // 原版一个臂内的 u 是随机的（每颗星 t=rand()），这里取均匀铺点，
      // 因为 parameter 家族只有一个自由度 t，不能同时控制「落在哪个臂」和
      // 「沿臂走多远」——用 q=t*arms 把两者串起来，q 的整数部分是臂号、
      // 小数部分是沿臂进度，于是 arms 条臂首尾相接、整体仍然均匀。
      const arms = Math.max(1, Math.round(p.arms));
      // 用整数序号而不是 `q=t*arms`：t=1 时 q 恰好等于 arms，floor 得到 arm=arms，
      // 超出了 [0,arms-1]，那一颗的角度是 arms*2π/arms=2π 落在第 0 臂的起点上，
      // 与前一颗几乎重合（实测最近点对 0.0068，正常间距约 0.3）。
      // 改成按序号分解后，arm 与 u 都由 k 决定，端点天然不会越界。
      const qg = quantizedPoints(p.count);
      const perArm = Math.max(1, Math.round((qg.intervals + 1) / arms));
      const expr = seqIndex(qg.intervals)
        + `arm=floor(min(k*1.0/${perArm},${arms - 1}));`
        + `u=(k-arm*${perArm}+0.5)*1.0/${perArm};`
        + `s1=arm*2*PI/${arms}+${fmt(p.twist)}*u;`
        + `dis=${fmt(p.radius)}*pow(${fmt(p.coreRatio)},u);s2=0`;
      // 速度式：自转（精确旋转）+ 径向内流。
      // 内流速度照 engine.js 的 `0.5 + 2.1*r01²`：越靠银心越快，
      // r01 由 dis 反解（dis = rMax*R_CORE^r01 → r01 = log(dis/rMax)/log(R_CORE)）。
      const spin = p.spin || 0.03;
      const flow = p.inflow;
      // 内流停止半径：取半径的 8%，约等于银心光晕的大小（参考实现是 rMax*0.16 的球）。
      const stop = Math.max(0.05, p.radius * 0.08);
      const inner = stop * 0.4;
      // 呼吸周期：一次「收起—放开」约 900 tick（45 秒）。写死在生成时，
      // 它决定的是整体节奏而不是形状，不值得再占一个滑杆。
      const BREATH = 0.007;
      const geo = [];
      if (flow) {
        // log 的底换成除法：log(x)/log(b)，模组的 log 是自然对数。
        geo.push(`u0=log(dis/${fmt(p.radius)})/log(${fmt(p.coreRatio)})`);
        // 越靠银心内流越快（照 engine.js 的 0.5+2.1*r01²）。
        geo.push('k=0.5+2.1*u0*u0');
        // 参考实现让粒子卷到 p.t>=1 时从外缘重生，这里没有重生机制。
        // 单向内流跑久了会把所有点压进核心，所以让它**呼吸**：
        // 径向速度按 cos(t*W) 变号，正半周往里收、负半周往外放。
        geo.push(`ph=cos(t*${fmt(BREATH)})`);
        geo.push('ci=max(ph,0)');
        geo.push('co=max(-ph,0)');
        // 两道闸：内闸挡住继续往核心塌，外闸挡住继续往外散。
        // 外闸的宽度必须很窄（半径的 6%），否则行为不对称——实测宽度取 35% 时，
        // 外圈 0.65R~1.0R 这段里 gout<1 而 gin 恒为 1，收进去的点再也推不出来，
        // 外缘半径单调收缩（10.00→9.58→8.95→8.20→7.77→7.51），整团慢慢塌。
        geo.push(`gin=max(min((dis-${fmt(inner)})/${fmt(stop - inner)},1),0)`);
        geo.push(`gout=max(min((${fmt(p.radius)}-dis)/${fmt(p.radius * 0.06)},1),0)`);
        geo.push(`f=${fmt(flow)}*k*(ci*gin-co*gout)`);
      }
      // 自转也走 spinRotationLines，否则倾斜之后它还在绕世界 y 转、点被甩出盘面
      // （实测 tiltX=90 时距盘面位移 0.000→0.245→0.750 一路上涨）。
      //
      // 顺序是 setup（轴/角速度/cos/sin）→ 内流 → spin，不能把自转提到内流前面：
      // 内流那句读的是当前 x/z，先转再拉等于按原方向又拽一下。
      const rotInfo = spin ? spinRotationLines({ ...p, spin }, p.radius) : null;
      const rot = rotInfo ? rotInfo.spin : ['vx=0', 'vz=0'];
      const pull = flow ? ['vx=vx-x/dis*f', 'vz=vz-z/dis*f'] : [];
      const setup = rotInfo ? rotInfo.setup : [];
      const tail = rotInfo && rotInfo.writesVy ? [] : ['vy=0'];
      const body = [...geo, ...setup, ...pull, ...rot, ...tail].join(';');
      // cmd() 会自己从 p.spin 生成 speedExpression，银河要额外带内流，
      // 所以这里直接给一个已经拼好的整体覆盖掉（见下面 cmd 的第四参）。
      return {
        command: cmd('polar-parameter', p, { expr, step: qg.step, speedOverride: body }),
        note: `${qg.intervals + 1} 个点，${arms} 条臂`,
      };
    },
  },
  {
    id: 'spiral',
    family: 'galaxy',
    name: '银河旋臂',
    note: '对数螺旋臂上按序铺点 + 一圈背景盘，内圈快外圈慢，边缘静止',
    params: [
      { key: 'radius', label: '半径', min: 2, max: 40, step: 0.5, value: 14 },
      { key: 'arms', label: '旋臂数', min: 1, max: 8, step: 1, value: 2 },
      { key: 'twist', label: '缠绕圈数', min: 0.2, max: 6, step: 0.1, value: 1.4 },
      { key: 'width', label: '臂宽', min: 0.04, max: 1, step: 0.01, value: 0.16 },
      { key: 'thick', label: '盘厚', min: 0.05, max: 3, step: 0.05, value: 0.9 },
      { key: 'armRatio', label: '臂上占比', min: 0.3, max: 1, step: 0.05, value: 0.85 },
      { key: 'count', label: '点数', min: 500, max: 20000, step: 500, value: 7000 },
    ],
    // 这个形状的「默认就该是转的」：旋臂不转就是一坨静止的斑点。
    // 用 defaults 覆盖通用滑杆的初值，而不是再声明一遍同名滑杆——
    // 声明两次会让面板上长出两个同名滑杆，用户不知道哪个生效。
    defaults: { spin: 0.06, edgeLock: 0.7 },
    build(p) {
      // 从「扫格点 + 密度波筛」改成「按序号直接铺」。
      //
      // 旧写法是 conditional：在 ±R 的立方体里按 count³ 个格点全扫一遍，
      // 每个格点算一次对数螺旋偏差，只保留落在臂上的。count=120 时是
      // **121³ = 177 万个候选点**，实测初始化 **244.8ms**——每改一次滑杆都要等。
      // 而且点数由格点密度决定，`count` 想调点数得靠猜。
      //
      // 新写法把一件事拆成两半：臂是「一维的对数螺旋曲线」，沿它按序铺点，
      // 半径用 R·core^f 直接给（f 是 0..1 的序号），角度 = 臂起始角 + 缠绕角；
      // 另一半是背景盘，序号后半段铺满一圈。臂内与臂间用 0/1 掩码混合，
      // 表达式里没有三元运算符，`mm=(k<A)` 直接就是 0 或 1，可以当乘数用。
      //
      // 代价：conditional 是「臂外一个点都不留」，参数化总会有背景盘，
      // 臂间的对比度从「无穷（谷=0）」变成有限值。实测 armRatio=0.85 时
      // 臂与臂间的点密度差 164 倍，肉眼看仍然是清楚的臂。
      // 想要绝对干净的臂，把「臂上占比」拉到 1 即可（那时背景盘为 0）。
      const R = p.radius;
      const core = 0.055;
      const arms = Math.max(1, Math.round(p.arms));
      const qp = quantizedPoints(p.count);
      const total = qp.intervals + 1;
      const ratio = Math.min(1, Math.max(0.3, p.armRatio));
      // A 必须是 arms 的倍数，否则 a=floor(k/per) 会在最后一臂越界半格
      let A = Math.floor((total * ratio) / arms) * arms;
      A = Math.min(A, total - 1);            // 留至少一颗给背景，避免除零
      const per = Math.max(1, Math.round(A / arms));
      const bg = Math.max(1, total - A);

      const expr = seqIndex(qp.intervals)
        + `h1=sin(k*127.1+3.7)*43758.5453;a1=h1-floor(h1);`
        + `h2=sin(k*311.7+9.1)*43758.5453;a2=h2-floor(h2);`
        + `h3=sin(k*73.3+5.9)*43758.5453;a3=h3-floor(h3);`
        + `h4=sin(k*41.3+2.1)*43758.5453;a4=h4-floor(h4);`
        + `h5=sin(k*97.7+7.3)*43758.5453;a5=h5-floor(h5);`
        // mm=1 走臂、mm=0 走背景盘
        + `mm=(k<${A});`
        // 臂：aa 是第几条臂，fa 是沿臂的位置（0=银心 1=外缘）
        + `aa=floor(min(k,${A - 1})*1.0/${per});`
        + `fa=(k-aa*${per}+0.5)*1.0/${per};`
        // 背景：fb 同样是 0..1，按序号铺满一圈
        + `fb=(max(k-${A},0)+0.5)*1.0/${bg};`
        + `ff=mm*fa+(1-mm)*fb;`
        // 半径：对数螺旋 R·core^f；背景额外乘 0.55..1.45 的散开量
        + `rb=${fmt(R)}*pow(${fmt(core)},ff);`
        + `rr=mm*rb+(1-mm)*rb*(0.55+0.9*a1);`
        // 角度：臂上 = 臂起始角 + 缠绕角 + 臂宽内的抖动（外缘宽银心窄）；背景均匀
        + `thA=aa*2*PI/${arms}+${fmt(p.twist)}*2*PI*ff+(a2-0.5)*2*${fmt(p.width)}*(0.45+0.55*ff);`
        + `thB=a2*2*PI;`
        + `th=mm*thA+(1-mm)*thB;`
        + `x=rr*cos(th);z=rr*sin(th);`
        // 厚度：臂比背景厚一倍多一点，臂内的起伏也更大（看起来是立体的臂）
        + `yA=(a3-0.5)*${fmt(p.thick)}*(0.4+1.2*a4);`
        + `yB=(a5-0.5)*${fmt(p.thick)}*0.5;`
        + `y=mm*yA+(1-mm)*yB`;

      return {
        command: cmd('parameter', p, {
          expr, step: qp.step, edgeR: R,
        }),
        note: `${total} 点，${arms} 条臂，臂上 ${Math.round((A / total) * 100)}%，盘厚 ${p.thick.toFixed(2)}`,
      };
    },
  },
  {
    id: 'vshape',
    family: 'basic',
    name: 'V 形折线',
    note: '最简单的一条曲线，用来理解 x/y 是怎么被写出来的',
    params: [
      { key: 'width', label: '宽度', min: 0.5, max: 30, step: 0.5, value: 6 },
      { key: 'open', label: '张口', min: 0, max: 5, step: 0.05, value: 1 },
      { key: 'count', label: '点数', min: 20, max: 3000, step: 20, value: 400 },
    ],
    build(p) {
      // 用序号而不是 u=t：t 从 0 走到 1，最后一颗与第一颗的 x 差正好是 width
      // 的一半，没有问题；但 step 只有六位小数（1/400=0.0025 恰好精确，1/30
      // 这种就不精确），端点会多走或少走一颗。用序号后点数与设计值一致。
      const q = quantizedPoints(p.count);
      const expr = seqIndex(q.intervals)
        + `u=k*1.0/${q.intervals};x=(u-0.5)*${fmt(p.width)};y=abs(x)*${fmt(p.open)};z=0`;
      return {
        command: cmd('parameter', p, { expr, step: q.step }),
        note: `${p.count + 1} 个点`,
      };
    },
  },
  {
    id: 'chaos',
    family: 'field',
    name: '混沌球',
    // 这个名字是直的：不是「随机的球」，是「按混沌信号持续改变旋转轴与转速、
    // 同时按带混沌扰动的弹簧振子胀缩的球」。给定同一组参数，每一帧都完全一样。
    //
    // 混沌本身是**通用能力**，任何形状把「换向幅度」「胀缩幅度」拉起来就能用；
    // 这个形状只是把两者默认打开，再配一个压扁的椭球让翻滚看得见。
    note: '混沌换轴 + 弹性胀缩，确定性但看不出规律',
    params: [
      { key: 'radius', label: '半径', min: 2, max: 20, step: 0.5, value: 6 },
      { key: 'count', label: '点数', min: 200, max: 4000, step: 100, value: 2000 },
      // 压扁：球是旋转对称的，光靠转看不出在动。把 y 压一下成椭球，
      // 旋转立刻可见（实测球面混沌的邻帧差只有旋转的话接近 0，椭球一眼能看出）。
      { key: 'squash', label: '压扁', min: 0.2, max: 1, step: 0.05, value: 0.65 },
    ],
    // 混沌的开关是**通用参数**（chaosWobble / breath），这里只是把它默认打开：
    // 这个形状的卖点就是混沌，一进来就该在翻滚。
    defaults: { spin: 0.03, chaosWobble: 1.0, breath: 0.26 },
    build(p) {
      const R = p.radius;
      const SQ = p.squash;
      // 椭球面铺点：和球面同一套等面积映射（asin(2u-1)），只是把 y 乘上压扁系数。
      //
      // 压扁不是审美选择：球是旋转对称的，光靠转看不出在动。压成椭球之后
      // 翻滚立刻可见（实测球面混沌的邻帧差接近 0，椭球一眼能看出）。
      // 纬度用序号 (k+0.5)/N 而不是 u=t：t=1 时 asin(2*1-1)=π/2 是极点，
      // 那颗点落在椭球最顶端、会与邻居挤在一起（球面 fibonacci 分支同一个坑）。
      const q = quantizedPoints(p.count);
      const expr = seqIndex(q.intervals)
        + `s2=asin(1-2*(k+0.5)*1.0/${q.intervals + 1});s1=k*2*PI*24*0.3819660112501051;`
        + `x=${fmt(R)}*cos(s2)*cos(s1);y=${fmt(R * SQ)}*sin(s2);z=${fmt(R)}*cos(s2)*sin(s1)`;
      // 速度交给通用的 speedExpression —— 它看见 chaosWobble/breath 就会走
      // chaosExpression，并把摆动/平移按正确顺序叠在后面。这里不再自己拼，
      // 免得通用滑杆和形状滑杆算出来不一样。
      return {
        command: cmd('parameter', p, { expr, step: q.step, edgeR: R }),
        note: `椭球 ${fmt(R * (1 + SQ) / 2)} 半径`,
      };
    },
  },
  {
    id: 'lightarm',
    family: 'galaxy',
    name: '光的旋臂',
    note: '盘面均匀撒点，旋臂只由亮度构成——星点会「流过」臂，而不是被筛在臂里',
    params: [
      { key: 'radius', label: '半径', min: 4, max: 40, step: 0.5, value: 14 },
      { key: 'arms', label: '旋臂数', min: 1, max: 6, step: 1, value: 2 },
      { key: 'twist', label: '缠绕圈数', min: 0.2, max: 6, step: 0.1, value: 1.6 },
      { key: 'width', label: '臂宽', min: 0.15, max: 1, step: 0.05, value: 0.75 },
      { key: 'thick', label: '盘厚', min: 0, max: 2, step: 0.05, value: 0.45 },
      { key: 'core', label: '银心占比', min: 0.02, max: 0.4, step: 0.01, value: 0.16 },
      { key: 'pattern', label: '臂转速', min: 0, max: 0.3, step: 0.01, value: 0.05 },
      // 【2026-11-20 修】上限从 0.14 提到 0.6。
      // 原来 0.14 的顶格换算成 alpha 只有 `haze*(0.65~1.15)` = 9%~16%，
      // 用户原话「底噪在我看来，基本亮度为零」是准确的——它不是感觉，
      // 上限本身就压在了看不见的区间。0.6 顶格给到 39%~69%，才是「一团星尘」。
      // 默认值仍是 0.06（老指令不变），要用的人自己拉。
      { key: 'haze', label: '星尘底噪', min: 0, max: 0.6, step: 0.01, value: 0.06 },
      { key: 'volume', label: '体积感', min: 0, max: 1, step: 0.05, value: 0.45 },
      { key: 'count', label: '点数', min: 300, max: 6000, step: 100, value: 2600 },
    ],
    defaults: { spin: 0.05, edgeLock: 0.85 },
    build(p) {
      // 这个形状和其它所有形状的根本区别：**几何不承载形状，亮度才承载形状**。
      //
      // 其它形状都是「筛掉不在图案上的点」（galaxy 用判据筛、spiral 用密度波筛），
      // 于是粒子本身就是图案，图案动起来只能靠粒子动。这里反过来：整个盘面上
      // 均匀撒满点，臂是通过**逐粒改 alpha 与 size** 画出来的。速度表达式里能写
      // alpha/size/cr/cg/cb（customMove 每 tick 都会回写这几个字段，实测有效），
      // 所以「哪些点亮着」可以每 tick 重新算，而位置完全可以独立。
      //
      // 这带来一个用筛点法做不到的效果：臂的图案按 pattern 的速度刚体旋转，
      // 星点按 edgeLock 的差速旋转公转，于是星点会**流过**臂——穿进臂里时亮起来、
      // 穿出去时暗下去。真实的密度波旋臂就是这样：图案是波，恒星各自绕转。
      // 筛点法永远是「一堆点整体转」，看起来是固体，这里看起来是光。
      const R = p.radius;
      const core = p.core;
      const arms = Math.max(1, Math.round(p.arms));
      const inner = core;
      // 均匀撒点：用两个互相独立的位置哈希当随机数（同一个 k 永远得到同一个点，
      // 所以形状是静止的、可复现的，不会每帧闪）。
      //
      // 这条路径换过一版又换回来了，原因值得记下来：
      // 曾经改成 Vogel 螺旋（黄金角 137.5° 逐点推进经度 + 面积反变换定半径），
      // 最近邻指标确实漂亮（cv 0.016、minRatio 0.98 vs 随机 0.53/0.05），
      // 但画面上多出一层**向日葵籽式的螺旋纹**——2D 傅里叶谱里它的
      // 谱峰/中位从 3.65 涨到 7.28，而条纹方向与旋臂方向无关，两者拍在一起，
      // 看起来就是「星尘自己在转」，把密度波那个效果盖掉了。
      // 所以这一版回到随机撒点：随机在统计上均匀，只是局部会有几颗挤在一起，
      // 而挤在一起的那几颗恰好让星尘有颗粒感——在这个形状里是加分项。
      //
      // 半径仍然用 sqrt 反变换（`rr = R*sqrt(inner² + (1-inner²)*u)`）：
      // 极坐标下面积 ∝ r²，线性推 r 会让内圈明显更密；平方根反变换后
      // 盘面从内到外单位面积的点数相同。inner 是银心占比，用来避开正中心
      // 那一小坨过曝。
      // y 的抖动按 (0.35+0.65u) 缩放：越往外越厚，盘面有厚度梯度，不是一块薄板。
      const qp = quantizedPoints(p.count);
      const geo = seqIndex(qp.intervals)
        + `u=(k+0.5)*1.0/${qp.intervals + 1};`
        + `h1=sin(k*127.1+3.7)*43758.5453;a1=h1-floor(h1);`
        + `h2=sin(k*311.7+9.1)*43758.5453;a2=h2-floor(h2);`
        + `rr=${fmt(R)}*sqrt(${fmt(inner * inner)}+${fmt(1 - inner * inner)}*u);`
        + `tt=a1*2*PI;`
        + `x=rr*cos(tt);z=rr*sin(tt);y=(a2-0.5)*${fmt(p.thick)}*(0.35+0.65*u)`;

      // 亮度表达式接在速度表达式后面（两者都是每 tick 求值的那一支）。
      //
      // 判据用「当前角度 − 臂在该半径处的角度」，再折到相位里取三次方：
      // 三次方让亮带比亮带外面收得紧，看起来是清楚的臂而不是一圈雾。
      // 图案自己带 t*pattern 的相位推进——它就是「波」的转速，与星点的公转
      // 无关，这正是星点能流过臂的原因。
      //
      // 亮带必须在**形状自己的坐标系**里算，不能在世界的 x/z 上算。
      // 倾斜是把生成出来的点整体转过去，转完之后世界 x/z 已经不是原来的盘面了
      // （倾斜 60° 时 z 被压扁成 cos60 倍），照世界 x/z 算出来的臂会歪成扇形。
      // 所以先用逆矩阵（Rᵀ，行就是 R 的列）把粒子还原回形状坐标再判。
      const orient = orientOf(p);
      let pre = '';
      let LX = 'x', LY = 'y', LZ = 'z';
      if (orient) {
        const m = orient;
        const rtRow = (i) => {
          const a = [m[i], m[3 + i], m[6 + i]];   // Rᵀ 的第 i 行 = R 的第 i 列
          return `${fmt(a[0])}*x+${fmt(a[1])}*y+${fmt(a[2])}*z`;
        };
        pre = `lo0=${rtRow(0)};lo1=${rtRow(1)};lo2=${rtRow(2)};`;
        LX = 'lo0'; LY = 'lo1'; LZ = 'lo2';
      }
      // 「体积感」把世界坐标混进判据，混的比例就是 volume。
      //
      // 倾斜的时候，形状自己的坐标（LX/LZ）已经跟着盘面转过了，而世界的 x/z 没有。
      // 只用自己的坐标 → 臂牢牢贴在盘面上，是一张干净但很薄的图；
      // 只用世界坐标 → 臂被世界坐标「切」开，亮带散成一团有厚度的光雾。
      // 后者最初是我写错的版本，但看上去是有体积的，所以留下做成滑杆：
      // 两套坐标按 volume 线性混合，0 = 纯结构、1 = 纯光雾，中间是"有厚度的旋臂"。
      // tilt 为 0 时两套坐标完全相同，这个滑杆不起作用——它只在形状被转过去之后才有意义。
      const vol = p.volume || 0;
      const bx = vol === 0 ? LX : `(${fmt(1 - vol)}*${LX}+${fmt(vol)}*x)`;
      const bz = vol === 0 ? LZ : `(${fmt(1 - vol)}*${LZ}+${fmt(vol)}*z)`;
      const light = pre + `bx=${bx};bz=${bz};`
        + `wl=sqrt(bx*bx+bz*bz);wt=atan2(bz,bx);`
        + `wu=log(max(wl,0.001)/${fmt(R)})/log(${fmt(inner)});`
        + `ph=${arms}*wt-${fmt(p.twist)}*2*PI*wu+t*${fmt(p.pattern)};`
        + `vv=sin(ph);band=max(vv,0);band=band*band*band*band;`
        // 闪烁：每颗星有自己的相位，暗星与亮星不同步，否则整条臂会一起呼吸。
        + `tw=sin(${LX}*91.7+${LZ}*57.3+${LY}*33.1)*43758.5453;tw=tw-floor(tw);`
        // 臂宽滑杆调的是亮带的松紧：0.15 是细线、1 是一片光。
      //
      // 「星尘底噪」haze 是臂之外那些点的基础亮度。它不是装饰，它决定这张图
      // 在**体积感**与**结构感**之间站在哪儿：
      //   haze 高（0.10 以上）→ 整个盘面都看得见，一团有厚度、有层次的星尘，
      //                        旋臂藏在里面，像真星系；
      //   haze 低（0.02 以下）→ 只有臂上亮，结构极清楚，但整盘变薄、变成一张纸。
      // 这两样都要，所以做成滑杆而不是二选一——默认 0.06 是"能看出臂、也还是团"的位置。
      // 另外四次方（band*band*band*band）把亮带边界收硬，否则臂的边缘会雾掉。
      //
      // 亮度必须先落到 la 再决定 alpha，**而且必须写成纯位置函数**：
      // 一开始我写的是 `alpha=min(alpha,la)`，想让「散开变淡」与亮度两者取小，
      // 结果整团 alpha 在第一 tick 就被压到底噪（0.04）并永远停在那儿——因为
      // customMove 每 tick 把上一 tick 的 alpha 回写给表达式，`min(当前, la)`
      // 是**单调不增**的，只能一路掉到底。实测默认参数下 alphaMean 从 1.00 掉到 0.04。
      // 只要表达式里出现「读 alpha 再写 alpha」，就是累加/衰减而不是重算。
      //
      // 没开「散开变淡」时保持原来的单句 `alpha=min(...)`，一个字节都不多——
      // 老指令与老场景要能逐字复现，这是这个仓库的既有约束。
      //
      // 【2026-11-20 再修】这里原来还留着旧的半径比公式 `la*max(1-f*(rr/br-1),0.15)`，
      // 它会**覆盖**上面 growOutward 段刚算好的、按爆发进度走的 alpha——两处都写
      // alpha，后者赢，于是修复等于没生效（实测生成出来的第 36 句仍是旧公式）。
      // 现在这里不再重算 fade，只算亮度本身；fade 交给 growOutward 段统一处理。
        + `alpha=min((${fmt(p.haze)}+${fmt(1.9 * p.width)}*band)*(0.65+0.5*tw),1);`
        // 底噪点也要有一点尺寸，否则它们只是屏幕上的像素点、撑不起厚度；
        // 亮带里的点再大上一截，这样一层层的远近感才出得来。
        + `size=${fmt(0.9 + p.haze * 5)}+${fmt(3.2 * p.width)}*band`;

      // 亮度段用 speedExtra 挂，**不要**自己先调一次 speedExpression 再当 override 传进去。
      //
      // 这是 2026-11-20 实测出来的一个真 bug：原来的写法是
      //     const base = speedExpression(p, R);
      //     const speed = `${base.slice(1, -1)};${light}`;
      //     cmd(..., { speedOverride: speed })
      // 但 speedExpression 在 override 分支里是 `parts.push(override)` 之后**继续往下
      // 走完整个函数体**（这是为 spiral 设计的：它手拼一个内流式，还要再叠散开/波/色）。
      // 于是 lightarm 的散开、爆发、变淡就各被拼了两遍。
      //
      // 两遍不是「重复但等效」：每 tick 的位移是 vx=vx+... 的累加，同一个推力给两次
      // 就等于速度翻倍再翻倍，正反馈。实测用户那条（散开 .065 + 爆发 9 + 节奏 .12）
      // 跑 2400 tick，半径从 14 涨到 330（23 倍），alpha 从 1.00 掉到 0.18；
      // 把重复的那段去掉之后同一条稳定在 14~30 之间来回。
      //
      // 正确的做法是只留一个生成点：交给 cmd() 内部调一次 speedExpression（它会
      // 自己算好自转/散开/波/色），light 作为 speedExtra 追加在后面。
      // 亮度段里不要把 alpha 直接赋死，否则会把上面算好的「散开变淡」抹掉；
      // 先落到 la，最后取两者较小值（la 通常 < 1，所以不设不透明度时行为不变）。
      return {
        command: cmd('parameter', p, {
          expr: geo, step: qp.step, edgeR: R, speedExtra: light,
        }),
        note: `${seqCount(qp.step)} 点，${arms} 条光臂`,
      };
    },
  },
  {
    id: 'circle',
    family: 'basic',
    name: '圆形',
    note: '一个平面圆：描边或填实，落在 y=0 上',
    params: [
      { key: 'radius', label: '半径', min: 0.5, max: 40, step: 0.5, value: 6 },
      {
        key: 'fill',
        label: '填充',
        value: 'outline',
        options: [
          ['outline', '只描边（默认）'],
          ['solid', '填实圆盘'],
        ],
      },
      { key: 'count', label: '点数', min: 60, max: 6000, step: 60, value: 600 },
    ],
    build(p) {
      // 圆在极坐标下只要让 s2 恒为 0（s2 是仰角，见 simulator 的换算
      // dy = dis*sin(s2)），再让 s1（方位角）转一圈就得到一个平面圆。
      //
      // **`s2=0` 必须显式写出来**：不写 s2 时它沿用原版的随机初值，铺出来
      // 是球面上的一条经线（看起来像个歪的椭圆），不是圆。这个坑第一次
      // 写的时候踩了。
      //
      // 填实用 Vogel 螺旋（半径 sqrt(t)、方位角转很多圈），任意前缀都在圆盘
      // 上均匀；只按 t 铺是同心环，按黄金角才是均匀散点。
      const q = quantizedPoints(p.count);
      const R = fmt(p.radius);
      const expr = p.fill === 'solid'
        ? seqIndex(q.intervals)
          + `u=(k+0.5)*1.0/${q.intervals + 1};dis=${R}*sqrt(u);`
          + `s1=k*2*PI*34*0.3819660112501051;s2=0`
        : seqIndex(q.intervals)
          + `dis=${R};s1=k*2*PI*1.0/${q.intervals};s2=0`;
      return {
        command: cmd('polar-parameter', p, { expr, step: q.step }),
        note: p.fill === 'solid'
          ? `${seqCount(q.step)} 个点，实心圆盘`
          : `${seqCount(q.step)} 个点，圆环`,
      };
    },
  },
  {
    id: 'polygon',
    family: 'basic',
    name: '正多边形',
    note: '正 N 边形的边或填充，N=3 是三角形、N=5 是五边形',
    params: [
      { key: 'sides', label: '边数', min: 3, max: 12, step: 1, value: 5 },
      { key: 'radius', label: '外接半径', min: 0.5, max: 40, step: 0.5, value: 6 },
      {
        key: 'fill',
        label: '填充',
        value: 'outline',
        options: [
          ['outline', '只描边（默认）'],
          ['solid', '填实'],
        ],
      },
      { key: 'count', label: '点数', min: 60, max: 6000, step: 60, value: 600 },
    ],
    build(p) {
      // 把参数 t 拆成「第几条边 × 边内进度」，再把两条边的端点线性插值。
      //
      // 三个必须知道的事：
      //  1. **f 必须 clamp**。`t*n-k` 在边界的浮点误差会让 f 变成 -1e-16 量级，
      //     不 clamp 时那颗点会顺着边方向跑出去（实测五边形填实的 x 出 NaN）。
      //  2. 顶点用 `k*2*PI/n` 而不是连续角度：序号决定顶点，进度决定边内位置，
      //     两件事分开之后每条边上的点数才均匀。
      //  3. 这个形状是 parameter 族（自己在表达式里写 x/y/z），不是极坐标族。
      //     极坐标族只能给出「到原点的距离 + 两个角」，画不出直边——用 s1 转圈
      //     得到的是圆，边数是无穷大。
      const n = Math.max(3, Math.round(p.sides));
      const q = quantizedPoints(p.count);
      const total = q.intervals + 1;
      const R = fmt(p.radius);
      const phase = n % 2 === 0 ? Math.PI / n : Math.PI / 2;
      const outline = seqIndex(q.intervals)
        + `k2=min(floor(k*${n}*1.0/${total}),${n - 1});`
        + `f=min(max(k*${n}*1.0/${total}-k2,0),1);`
        + `a=k2*2*PI/${n}+${fmt(phase)};b=(k2+1)*2*PI/${n}+${fmt(phase)};`
        + `x=(cos(a)+(cos(b)-cos(a))*f)*${R};`
        + `z=(sin(a)+(sin(b)-sin(a))*f)*${R};y=0`;
      // 填实：先在外接圆里撒点，再按「这个角的半径上限」收缩——正 N 边形的
      // 半径上限随角度呈 sec 形变化（顶点处等于外接半径、边中点处是内切半径）。
      const solid = seqIndex(q.intervals)
        + `u=(k+0.5)*1.0/${total};rho=sqrt(u);`
        + `th=k*2*PI*34*0.3819660112501051;`
        + `seg=th*${n}*1.0/(2*PI);frac2=seg-floor(seg);`
        + `edge=abs(frac2*2-1);`
        + `lim=cos(PI/${n})/max(cos(PI/${n}),cos(edge*PI/${n}));`
        + `rr=${R}*rho*lim;x=rr*cos(th);z=rr*sin(th);y=0`;
      return {
        command: cmd('parameter', p, { expr: p.fill === 'solid' ? solid : outline, step: q.step }),
        note: `${seqCount(q.step)} 个点，正 ${n} 边形${p.fill === 'solid' ? '填实' : ''}`,
      };
    },
  },
  {
    id: 'sine',
    family: 'basic',
    name: '正弦曲线',
    note: '一条沿 x 展开的正弦波，振幅/周期/相位可调',
    params: [
      { key: 'length', label: '长度', min: 2, max: 80, step: 1, value: 24 },
      { key: 'amp', label: '振幅', min: 0, max: 12, step: 0.1, value: 3 },
      { key: 'cycles', label: '周期数', min: 0.5, max: 12, step: 0.5, value: 3 },
      { key: 'phase', label: '相位°', min: 0, max: 360, step: 5, value: 0 },
      { key: 'count', label: '点数', min: 40, max: 4000, step: 40, value: 400 },
      // 「相位°」是把整条波在空间上平移一截（摆好之后不动）；
      // 这个才是让相位随 tick 推进——波峰沿着 x 走，就是用户说的「波」。
      // 两者不同：前者改的是「波现在长在哪」，后者改的是「波往哪流」。
      { key: 'flow', label: '流动速度', min: 0, max: 0.4, step: 0.01, value: 0 },
    ],
    build(p) {
      // 最朴素的写法就能跑通，但两个细节决定它好不好看：
      //  - x 用 `(t-0.5)*L` 让它居中于原点（否则整条波往 +x 方向偏半个长度，
      //    相机对准时看起来像被裁掉一半）；
      //  - 用序号 k 而不是 t 算相位，端点的采样点才会正好落在整数周期上
      //    （t 的六位小数截断会让最后一个点差一点点，波形末尾抖一下）。
      const q = quantizedPoints(p.count);
      const total = q.intervals + 1;
      const ph = (p.phase / 360) * 2 * Math.PI;
      const expr = seqIndex(q.intervals)
        + `u=(k+0.5)*1.0/${total};`
        + `x=(u-0.5)*${fmt(p.length)};`
        + `y=${fmt(p.amp)}*sin(u*2*PI*${fmt(p.cycles)}+${fmt(ph)});z=0`;
      // 相位流动：波峰沿 x 走。这里**不能**用「这一 tick 高度场涨了多少」的
      // 增量写法（波纹面用的 h1−h0）——正弦曲线是 parameter 家族，粒子生成后
      // 没有任何判定把它拉回曲线上，增量一 tick 一 tick 累加会一路漂走
      // （实测 20 tick 后 y 从 0.07 涨到 40.7，形状彻底散掉）。
      //
      // 改成**位置纠正**：每 tick 直接算出「这一点在当前相位下应该在哪」，
      // 再把速度设成指向那里的差值。粒子被持续拉住，形状不塌，
      // 而相位在推进，看起来就是波在跑。实测 y 极差恒为 6.00（±3 振幅）。
      //
      // 写成 `vy=vy+(ty-y)*...`（叠加）而不是 `vy=(ty-y)*...`（覆盖）：
      // 叠加时其余竖直通道（胀缩、上下摆、「正弦波幅」）还能同时生效，
      // 覆盖会把它们整条抹掉——实测叠加后 y 极差仍是 6.00，形状不塌，
      // 而与通用正弦波同时开时两者都看得见。这也是 cmd 里 speedExtra 的既有约定。
      const w = p.flow > 0 ? fmt(p.flow) : '';
      const kAxis = p.length > 0 ? fmt((2 * Math.PI * p.cycles) / p.length) : '1';
      const speedExtra = p.flow > 0
        ? `ty=${fmt(p.amp)}*sin(x*${kAxis}-t*${w}+${fmt(ph)});vy=vy+(ty-y)*0.85`
        : '';
      return {
        command: cmd('parameter', p, { expr, step: q.step, speedExtra }),
        note: `${seqCount(q.step)} 个点，${fmt(p.cycles)} 个周期${p.flow > 0 ? '，波峰沿 x 流动' : ''}`,
      };
    },
  },
];

/** 取某形状的默认参数（形状自己的参数 + 通用参数）。 */
export function defaultValues(shape) {
  const out = { ...COMMON_DEFAULTS, ...(shape.defaults || {}) };
  for (const f of shape.params) out[f.key] = f.value;
  return out;
}

export function findShape(id) {
  return SHAPES.find((s) => s.id === id) || SHAPES[0];
}

/**
 * 生成指令。
 *
 * 返回值里的 note 是给人看的规模提示（点数 / 网格），不参与指令本身。
 */
export function buildShapeCommand(shapeId, values) {
  const shape = findShape(shapeId);
  const p = { ...defaultValues(shape), ...values };
  let { command, note } = shape.build(p);
  // 流光在形状生成完之后再挂上去：它只改亮度与尺寸，不碰几何，所以不需要
  // 每个形状的 build 里都写一遍。相位表见 FLOW_PHASE。
  const phase = FLOW_PHASE[shape.id];
  const mode = p.glowMode || 'flow';
  // flow 靠形状自己的相位函数，没有相位的形状（光的旋臂那种自带亮度逻辑的）
  // 就还是不给它开；另外三种不依赖相位，任何形状都能用。
  if (p.glow > 0 && (phase || mode !== 'flow')) {
    command = appendFlow(command, phase ? phase(p) : null, p.glow, p.glowSpeed, mode);
    note = [note, GLOW_NOTE[mode] || '流光'].filter(Boolean).join(' · ');
  }
  return { command, note: [note, motionHint(p)].filter(Boolean).join(' · '), shape };
}

/**
 * 运动组合里的注意事项，直接说在面板上。
 *
 * <h2>2026-11-16：原来的两条提示已经删掉</h2>
 * 原来这里写着「自转与平移会互相干扰」「自转与上浮会偏斜」，理由是表达式拿到的
 * x/z 是相对生成中心的偏移，而平移改的是同一个位置，于是平移出去的点下一 tick
 * 会被转得更多，整团变成绕中心公转。实测当时确实如此（x 均值 0.1 → 20.1 只有
 * 平移；叠加自转 0.1 后变成 0.097 → -0.071）。
 *
 * 那个干扰的根因是**几何读数用了世界坐标**：平移量混进了 x/y/z，旋转与胀缩
 * 就把「整团位移」当成「离中心多远」。修法是 speedExpression / chaosExpression
 * 里先算 tx/ty/tz 再转成局部坐标 lx/ly/lz，让几何运算只读局部量（见 translationOf）。
 * 修完之后三条轨迹都是严格直线、伸展恒定：
 *   spin+drift   (12.5,0,0) → (25,0,0) → (37.5,0,0) → (50,0,0)
 *   spin+rise    (0,5,0)    → (0,10,0)  → (0,15,0)   → (0,20,0)
 *   spin+driftZ  (0,0,12.5) → (0,0,25)  → (0,0,37.5) → (0,0,50)
 * 所以这两条提示一并删掉——留着就是误导。
 *
 * 目前没有需要提示的组合，函数保留为空壳：以后再加限制时按同样方式写在这里，
 * 而不是散落到各个形状的 build 里。
 */
function motionHint() {
  return '';
}
