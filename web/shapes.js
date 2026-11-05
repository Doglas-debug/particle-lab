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
};

export const PARTICLE_CHOICES = [
  'minecraft:end_rod',
  'minecraft:firework',
  'minecraft:crit',
  'minecraft:smoke',
  'minecraft:flame',
];

/**
 * 组装指令。
 *
 * @param {string} kind  particlex 的子命令（parameter / polar-parameter / conditional）
 * @param {object} p     已合并的参数
 * @param {object} body  形状自己算出来的部分
 */
function cmd(kind, p, body) {
  const [r, g, b] = rgb(p.color);
  const color = `${fmt(r)} ${fmt(g)} ${fmt(b)} ${fmt(p.alpha)}`;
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
  const speedExpr = p.spin
    ? `"a=${fmt(p.spin)};n=sqrt(1+a*a);c=1/n-1;s=a/n;vx=x*c-z*s;vz=x*s+z*c"`
    : '"null"';
  const tail = `${speedExpr} 1.0 shape`;

  if (kind === 'conditional') {
    const range = `${fmt(body.rx)} ${fmt(body.ry)} ${fmt(body.rz)}`;
    return `particlex conditional ${p.particle} ~ ~ ~ ${color} 0 0 0 ${range} "${body.expr}" ${fmt(body.step)} ${p.age} ${tail}`;
  }
  return `particlex ${kind} ${p.particle} ~ ~ ~ ${color} 0 0 0 0 1 "${body.expr}" ${fmt(body.step)} ${p.age} ${tail}`;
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
    name: '球面',
    note: '球极坐标等距螺旋，表面均匀铺点',
    params: [
      { key: 'radius', label: '半径', min: 0.5, max: 30, step: 0.5, value: 5 },
      { key: 'turns', label: '螺线圈数', min: 1, max: 60, step: 1, value: 24 },
      { key: 'count', label: '点数', min: 100, max: 6000, step: 100, value: 2000 },
    ],
    build(p) {
      // u∈[0,1]：s2 从 0 扫到 π（纬度），s1 转 turns 圈（经度）。
      // acos(1-2u) 是球面上的等面积映射，比线性扫纬度更均匀。
      const expr = `u=t;s2=acos(1-2*u);s1=u*2*PI*${fmt(p.turns)};dis=${fmt(p.radius)}`;
      return {
        command: cmd('polar-parameter', p, { expr, step: 1 / p.count }),
        note: `${p.count + 1} 个点`,
      };
    },
  },
  {
    id: 'shell',
    name: '球壳',
    note: '按格点扫描，只保留到球心距离接近半径的点',
    params: [
      { key: 'radius', label: '半径', min: 0.5, max: 20, step: 0.5, value: 5 },
      { key: 'count', label: '每轴格数', min: 10, max: 90, step: 2, value: 40 },
      { key: 'thick', label: '厚度', min: 0.05, max: 2, step: 0.05, value: 0.2 },
    ],
    build(p) {
      const step = (2 * p.radius) / p.count;
      const expr = `abs(dis-${fmt(p.radius)})<${fmt(p.thick)}`;
      return {
        command: cmd('conditional', p, {
          expr, step, rx: p.radius, ry: p.radius, rz: p.radius,
        }),
        note: `网格 ${p.count + 1}³，实心候选约 ${Math.round(((p.radius + p.thick) ** 3 - (p.radius - p.thick) ** 3) / ((p.radius + p.thick) ** 3) * 100)}% 被保留`,
      };
    },
  },
  {
    id: 'cylinder',
    name: '圆柱面',
    note: '高度线性上升，角度绕圈',
    params: [
      { key: 'radius', label: '半径', min: 0.5, max: 20, step: 0.5, value: 4 },
      { key: 'height', label: '高度', min: 0.5, max: 40, step: 0.5, value: 8 },
      { key: 'turns', label: '绕圈数', min: 1, max: 80, step: 1, value: 20 },
      { key: 'count', label: '点数', min: 100, max: 6000, step: 100, value: 1500 },
    ],
    build(p) {
      const expr = `u=t;a=u*2*PI*${fmt(p.turns)};x=${fmt(p.radius)}*cos(a);y=(u-0.5)*${fmt(p.height)};z=${fmt(p.radius)}*sin(a)`;
      return {
        command: cmd('parameter', p, { expr, step: 1 / p.count }),
        note: `${p.count + 1} 个点`,
      };
    },
  },
  {
    id: 'torus',
    name: '环面',
    note: '甜甜圈：大圈套小圈',
    params: [
      { key: 'radius', label: '大半径', min: 1, max: 20, step: 0.5, value: 6 },
      { key: 'tube', label: '小半径', min: 0.2, max: 8, step: 0.1, value: 2 },
      { key: 'turnsU', label: '大圈数', min: 1, max: 60, step: 1, value: 17 },
      { key: 'turnsV', label: '小圈数', min: 1, max: 200, step: 1, value: 61 },
      { key: 'count', label: '点数', min: 200, max: 8000, step: 100, value: 3000 },
    ],
    build(p) {
      const expr = `u=t;a=u*2*PI*${fmt(p.turnsU)};b=u*2*PI*${fmt(p.turnsV)};`
        + `x=(${fmt(p.radius)}+${fmt(p.tube)}*cos(b))*cos(a);`
        + `y=${fmt(p.tube)}*sin(b);`
        + `z=(${fmt(p.radius)}+${fmt(p.tube)}*cos(b))*sin(a)`;
      return {
        command: cmd('parameter', p, { expr, step: 1 / p.count }),
        note: `${p.count + 1} 个点`,
      };
    },
  },
  {
    id: 'helix',
    name: '螺旋线',
    note: '绕垂直轴上升的弹簧',
    params: [
      { key: 'radius', label: '半径', min: 0.2, max: 15, step: 0.2, value: 3 },
      { key: 'height', label: '高度', min: 0.5, max: 40, step: 0.5, value: 10 },
      { key: 'turns', label: '圈数', min: 1, max: 60, step: 1, value: 8 },
      { key: 'count', label: '点数', min: 100, max: 6000, step: 100, value: 1200 },
    ],
    build(p) {
      const expr = `u=t;a=u*2*PI*${fmt(p.turns)};x=${fmt(p.radius)}*cos(a);y=(u-0.5)*${fmt(p.height)};z=${fmt(p.radius)}*sin(a)`;
      return {
        command: cmd('parameter', p, { expr, step: 1 / p.count }),
        note: `${p.count + 1} 个点`,
      };
    },
  },
  {
    id: 'heart',
    name: '心形',
    note: '经典心形隐函数曲线，落在竖直平面上',
    params: [
      { key: 'size', label: '大小', min: 1, max: 40, step: 0.5, value: 8 },
      { key: 'count', label: '点数', min: 100, max: 4000, step: 100, value: 1200 },
    ],
    build(p) {
      const k = p.size / 16;
      // 经典参数式 x=16sin³θ, y=13cosθ-5cos2θ-2cos3θ-cos4θ。
      // 立方写成 s*s*s：`^` 在常量折叠路径下是整数循环乘，语义不同。
      const expr = `u=t;th=u*2*PI;k=${fmt(k)};s=sin(th);`
        + `x=k*16*s*s*s;y=k*(13*cos(th)-5*cos(2*th)-2*cos(3*th)-cos(4*th));z=0`;
      return {
        command: cmd('parameter', p, { expr, step: 1 / p.count }),
        note: `${p.count + 1} 个点`,
      };
    },
  },
  {
    id: 'rose',
    name: '玫瑰线',
    note: '极坐标花瓣，花瓣数决定形状',
    params: [
      { key: 'petals', label: '花瓣数', min: 2, max: 16, step: 1, value: 5 },
      { key: 'radius', label: '半径', min: 0.5, max: 20, step: 0.5, value: 6 },
      { key: 'spiral', label: '外圈抬升', min: 0, max: 10, step: 0.5, value: 0 },
      { key: 'count', label: '点数', min: 100, max: 6000, step: 100, value: 2000 },
    ],
    build(p) {
      const expr = `u=t;s1=u*2*PI;s2=${fmt(p.spiral)}*u;dis=${fmt(p.radius)}*abs(cos(${fmt(p.petals)}*s1))`;
      return {
        command: cmd('polar-parameter', p, { expr, step: 1 / p.count }),
        note: `${p.count + 1} 个点`,
      };
    },
  },
  {
    id: 'cube',
    name: '立方体表面',
    note: '六个面，格点条件保留',
    params: [
      { key: 'half', label: '半边长', min: 0.5, max: 20, step: 0.5, value: 3 },
      { key: 'count', label: '每轴格数', min: 10, max: 80, step: 2, value: 40 },
    ],
    build(p) {
      const step = (2 * p.half) / p.count;
      const t = step * 0.6;
      // 用 |abs(x)-h| < t 而不是官方案例里的 abs(x)==h：等式要求格点恰好落在面上，
      // 一旦 step 除不尽就一个点都不剩（用户改滑杆时最容易踩到这个）。
      const h = fmt(p.half);
      const expr = `abs(abs(x)-${h})<${fmt(t)}|abs(abs(y)-${h})<${fmt(t)}|abs(abs(z)-${h})<${fmt(t)}`;
      return {
        command: cmd('conditional', p, {
          expr, step, rx: p.half, ry: p.half, rz: p.half,
        }),
        note: `网格 ${p.count + 1}³，保留六个面`,
      };
    },
  },
  {
    id: 'wave',
    name: '波纹面',
    note: '沿 x 起伏的褶皱面，向 z 方向拉成一张布',
    params: [
      { key: 'radius', label: '范围', min: 1, max: 20, step: 0.5, value: 8 },
      { key: 'wavelength', label: '波长', min: 0.5, max: 20, step: 0.5, value: 4 },
      { key: 'amp', label: '振幅', min: 0.1, max: 8, step: 0.1, value: 1.5 },
      { key: 'count', label: '每轴格数', min: 10, max: 90, step: 2, value: 50 },
    ],
    build(p) {
      const step = (2 * p.radius) / p.count;
      const k = (2 * Math.PI) / p.wavelength;
      const expr = `abs(y-${fmt(p.amp)}*sin(x*${fmt(k)}))<${fmt(step * 1.5)}`;
      return {
        command: cmd('conditional', p, {
          expr, step, rx: p.radius, ry: p.amp + step, rz: p.radius,
        }),
        note: `网格 ${p.count + 1}×${Math.round((2 * (p.amp + step)) / step) + 1}×${p.count + 1}`,
      };
    },
  },
  {
    id: 'vshape',
    name: 'V 形折线',
    note: '最简单的一条曲线，用来理解 x/y 是怎么被写出来的',
    params: [
      { key: 'width', label: '宽度', min: 0.5, max: 30, step: 0.5, value: 6 },
      { key: 'open', label: '张口', min: 0, max: 5, step: 0.05, value: 1 },
      { key: 'count', label: '点数', min: 20, max: 3000, step: 20, value: 400 },
    ],
    build(p) {
      const expr = `u=t;x=(u-0.5)*${fmt(p.width)};y=abs(x)*${fmt(p.open)};z=0`;
      return {
        command: cmd('parameter', p, { expr, step: 1 / p.count }),
        note: `${p.count + 1} 个点`,
      };
    },
  },
];

/** 取某形状的默认参数（形状自己的参数 + 通用参数）。 */
export function defaultValues(shape) {
  const out = { ...COMMON_DEFAULTS };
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
  const { command, note } = shape.build(p);
  return { command, note, shape };
}
