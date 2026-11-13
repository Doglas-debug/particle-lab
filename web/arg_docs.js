// 指令各部分的解释：给命令框里每一个参数配一段人话说明。
//
// 为什么单独成文件：说明文字是「给人读的」，而参数名/类型是「机器用的」，
// 两者来源不同——参数名来自 src/command/spec.generated.json（机械提取），
// 说明只能手写。混在一起会让重新生成 spec 时把说明冲掉。
//
// 键是参数名。同名参数在不同子命令里含义一致（`step` 除了 conditional 之外
// 都是"参数 t 的步长"），所以按名字索引就够了，不必按路径重复写一遍。

/** 参数名的解释。 */
export const ARG_DOCS = {
  name: '粒子种类。必须是已注册的粒子 id，比如 minecraft:end_rod。不同粒子的寿命与重力不一样，end_rod 最长（60~71 tick）。',
  pos: '生成位置。支持 ~ 相对坐标和 ^ 局部坐标；网页预览里这一项被忽略，形状总是以原点为中心。',
  color: '颜色，四个 0..1 的小数：红 绿 蓝 不透明度。顺序不能反，少写一个会报参数不足。',
  speed: '初速度，三个分量 x y z。留 0 0 0 表示静止；这个速度只决定"出生那一刻"往哪走，之后由 speedExpression 接管。',
  range: '散布范围，三个分量。normal 模式下是高斯散布的标准差，conditional 模式下是格点扫描的半边长。',
  count: '粒子数量。normal 最多 16384 个/渲染组，超过会被静默丢弃（见"粒子数上限"说明）。',
  age: '寿命（tick）。0 表示用粒子自己的默认寿命，-1 表示无限。20 tick = 1 秒。',
  speedExpression: '速度表达式，每 tick 执行一次，用 vx/vy/vz 三个变量决定这一 tick 走多远。这是唯一能让粒子"动起来"的地方。不写时填 "null"。',
  speedStep: 'speedExpression 里 t 变量的增量。默认 1.0，意思是"t 等于已经过了多少个 tick"。',
  group: '分组名。同一个组可以用 group change / group remove 批量操作，也方便 /stats dump 单独查看。',
  begin: '参数 t 的起点。parameter 家族会从 begin 走到 end，每一步按 step 前进。',
  end: '参数 t 的终点。begin 到 end 之间一共生成 (end-begin)/step+1 个点。',
  expression: '参数表达式。每生成一个点执行一次，写 x/y/z 决定这个点在哪，写 cr/cg/cb 决定颜色。t 是当前参数值。',
  step: '参数 t 的步长。步长越小点越密，但点数按 (end-begin)/step 增长，调小一半就是双倍粒子。',
  cpt: 'count per tick，每个 tick 生成几个点。只在 tick 系列参数里出现，用来把铺点摊到多个 tick 上，避免一帧生成几千个粒子。',
  condition: '条件表达式。写一个整体条件（比如 x>0&y>0）或者只写颜色分量，返回 0 表示这个点不要。',
  attr: '属性表达式，给 custom 系列用。能改 size（点大小）、light（亮度 0..1）、gravity、friction、age、颜色与速度。',
  text: '要显示的文本。中文可以，字体是系统无衬线字体，不是 MC 的像素字体。',
  scaling: '图像/文字的缩放系数。1.0 大约是一像素一个粒子，0.5 是隔一个取一个。',
  dpb: 'distance per block，相邻像素之间的间距。6 表示每 1/6 格放一个粒子，数字越大图案越紧凑。',
  matrix: '变换矩阵，4x4 的表达式字符串，默认 "E3"（单位阵）。用来对图像做旋转/缩放/错切。',
  xRotate: '绕 x 轴旋转 90° 的次数（整数）。',
  yRotate: '绕 y 轴旋转 90° 的次数（整数）。',
  zRotate: '绕 z 轴旋转 90° 的次数（整数）。',
  flip: '镜像方式：not（不镜像）/ horizontally（左右翻）/ vertical（上下翻）。',
  type: '分组操作的类型，或全局变量的类型。',
  value: '变量或分组的值。',
  args: '用户函数的参数列表。',
  body: '用户函数体，或分组变换的表达式。',
  path: '相对 particleImages/ 或 particleVideos/ 的文件名。',
  conditionalExpression: '分组变换的条件表达式，返回 0 时跳过这个粒子。',
};

/** 常见子命令的一句话说明。 */
export const SUBCMD_DOCS = {
  normal: '正态散布：在 range 范围内按高斯分布撒 count 个点。形状靠散布本身，不是靠表达式。',
  conditional: '格点扫描：在 range 范围内按 step 铺满格点，只保留表达式返回 1 的点。适合写隐函数（球壳、立方体表面）。',
  parameter: '参数曲线：t 从 begin 走到 end，每步算一个点。写 x/y/z 决定位置。',
  'polar-parameter': '极坐标参数曲线：不写 x/y/z，改写成 s1（方位角）、s2（俯仰角）、dis（半径）。球面、玫瑰线用这个最省事。',
  'tick-parameter': '参数曲线，但每 tick 只铺 cpt 个点，把生成摊到多个 tick 上，避免一次卡顿。',
  'tick-polar-parameter': '极坐标 + 每 tick 铺 cpt 个点。',
  'custom-parameter': '参数曲线 + 属性表达式：每个点还能单独设大小、亮度、重力、寿命。',
  'custom-normal': '正态散布 + 属性表达式。',
  'custom-conditional': '格点扫描 + 属性表达式。',
  image: '把图片的像素变成粒子。文件放在项目的 particleImages/ 目录。',
  'image-matrix': '带任意变换矩阵的图片模式。',
  text: '把文字栅格化成像素再变成粒子。',
  video: '把视频第一帧的像素变成粒子（网页预览只铺第一帧；游戏里逐帧改色）。',
  'clear-particle': '清空所有粒子。注意它是全局的，会连别的图层的粒子一起清掉。',
  'clear-cache': '清掉图片/视频的缓存。换了素材文件但画面没变时用这个。',
  stats: '报告引擎的粒子计数、本模组托管的数量、分组数。',
};

/** 一段可以直接给用户看的、关于粒子数上限的说明。 */
export const CAP_NOTE = [
  '每个渲染组的硬上限是 16384 个粒子，从 12288 起开始按概率丢弃（越接近 16384 丢得越多）。',
  '所有单面片粒子共用这一个额度——原版的烟、火、爆炸碎屑也在里面。',
  '在游戏里用 /particlex cap 20000 可以抬到 20000（上限 131072），/particlex cap 恢复默认。',
  '多个形状同时存在时要分额度：3 个各 3000、5 个各 2000、8 个各 1300，并留 2000 余量。',
].join('\n');

/**
 * 把解析结果整理成「一段一段」的展示结构。
 *
 * @param {{path: string[], args: Array}} parsed parseCommand 的返回值
 * @param {(name: string) => string} sub 取当前字面量路径的文字
 * @returns {Array<{label: string, text: string, key?: string}>}
 */
export function describeCommand(parsed) {
  const out = [];
  const sub = parsed.path.slice(1).join(' ');
  if (SUBCMD_DOCS[sub]) out.push({ label: sub, text: SUBCMD_DOCS[sub], key: 'sub' });
  out.push({ label: '根', text: 'particlex 是本模组注册在客户端的指令，服务端不认它。', key: 'root' });
  for (const arg of parsed.args) {
    const doc = ARG_DOCS[arg.name];
    if (!doc) continue;
    out.push({ label: arg.name, text: doc, key: arg.name });
  }
  return out;
}
