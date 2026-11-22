// 点云渲染器：WebGL 点 + 加法混合，形状由片元着色器算出来。
//
// 为什么不用贴图：游戏端踩过一整轮「贴图怎么看都有点怪」的坑，最后结论是
// 光点的形状应该是**片元里算的连续函数**，不是一张 64×64 的位图。位图放大会糊出
// 台阶、缩放会各向异性，而 profile(r) 放大多少倍都是光滑的。
//
// 混合方式用加法（ONE, ONE）而不是 alpha：这是游戏端 `engine/14` 定下来的方向 ——
// 发光体应该"越叠越亮"，而不是"后画的盖住先画的"。片元里输出 premultiplied
// 颜色（rgb*a, a），加法混合下正好等于"把这一点的光加到画面上"。

const VERT = `
attribute vec3 a_pos;
attribute float a_size;
attribute vec3 a_rgb;
attribute float a_alpha;

uniform mat4 u_mvp;
uniform float u_focal;
uniform float u_pixelRatio;
uniform float u_maxPixel;
uniform float u_atten;      // 0 = 关闭；否则是参考距离（格）
uniform float u_sizeMul;

varying vec3 v_rgb;
varying float v_alpha;
varying float v_depth;

void main() {
  vec4 clip = u_mvp * vec4(a_pos, 1.0);
  gl_Position = clip;
  float depth = max(clip.w, 0.05);
  v_depth = depth;

  // 世界尺寸 → 屏幕像素：与游戏端 quad 投影同一条公式。
  float px = a_size * 2.0 * u_sizeMul * u_focal / depth;

  // 单颗最大屏幕直径。游戏里 maxpx 默认关闭（0），这里也一样；
  // 打开时按比例压世界尺寸，压的是"这颗画多大"，不是"它离多远"。
  if (u_maxPixel > 0.0 && px > u_maxPixel) {
    px = u_maxPixel;
  }
  gl_PointSize = clamp(px * u_pixelRatio, 1.0, 512.0 * u_pixelRatio);

  // 距离衰减：游戏端用 1/(1+d/ref)²，理由是「一团 N 颗在 d 处投影面积 ∝ 1/d²，
  // 所以每像素叠了几颗 ∝ d²；单颗必须 ∝ 1/d² 才能让屏幕亮度不随距离变」。
  float att = u_atten > 0.0 ? 1.0 / pow(1.0 + depth / u_atten, 2.0) : 1.0;

  v_rgb = a_rgb;
  v_alpha = a_alpha * att;
}
`;

const FRAG = `
precision highp float;

varying vec3 v_rgb;
varying float v_alpha;
varying float v_depth;

uniform int u_profile;     // 0..10，与游戏端 EngineSprite 的档位对应
uniform float u_coreFrac;  // 核心占比（剖面参数）
uniform float u_power;     // 外侧幂次
uniform float u_gain;      // 亮度增益（对应 engine lum）

// 剖面：核心内恒为 1，外侧按归一化幂次收尾。
//
// 关键在于**没有台阶**：旧版在 r=0.26 处从 1.0 直接跳到 0.55，
// 64px 贴图放大到几十像素后那圈环就是可见硬边，相邻光点一叠每张圆片轮廓全部显影 ——
// 那就是用户说的「凑近看很怪异的堆叠感」（engine/13）。
float taper(float r) {
  float t = (1.0 - r) / (1.0 - u_coreFrac);
  if (t >= 1.0) return 1.0;
  if (t <= 0.0) return 0.0;
  // 整数幂次用乘法，pow 在移动端精度差
  if (u_power < 3.5) { float t2 = t * t; return t2 * t; }
  if (u_power < 4.5) { float t2 = t * t; return t2 * t2; }
  float t2 = t * t;
  return t2 * t2 * t;
}

float gauss(float r, float w) {
  float x = r / w;
  return exp(-x * x);
}

float profile(float r) {
  if (r >= 1.0) return 0.0;
  // 0 实心圆盘：核心 80%，外面窄边
  if (u_profile == 0) {
    if (r <= 0.80) return 1.0;
    if (r >= 0.96) return 0.0;
    return 1.0 - (r - 0.80) / 0.16;
  }
  // 1 实心中心 + 平滑外沿
  if (u_profile == 1) {
    if (r <= 0.45) return 1.0;
    if (r >= 0.98) return 0.0;
    float t = (r - 0.45) / 0.53;
    return (1.0 - t) * (1.0 - t);
  }
  // 2 高斯
  if (u_profile == 2) return gauss(r, 0.42);
  // 3 亮核 + 宽晕（双瓣）
  if (u_profile == 3) return min(1.0, 0.85 * gauss(r, 0.20) + 0.55 * gauss(r, 0.62));
  // 4 宽平滑衰减 (1-r²)²
  if (u_profile == 4) {
    float s = 1.0 - r * r;
    return s <= 0.0 ? 0.0 : s * s;
  }
  // 6 旧版光点：核心 26% 恒为 1，之后**从 0.55 起跳**三次衰减。
  // 那一跳就是"堆叠感"的来源 —— 留这一档专门用来对照，别看它好看就去用。
  if (u_profile == 6) {
    float t = (1.0 - r) / 0.74;
    return t >= 1.0 ? 1.0 : 0.55 * t * t * t;
  }
  // 7 原版 end_rod：glitter_7 是一整块 alpha=255 的实心方块，硬边、无衰减。
  if (u_profile == 7) return 1.0;
  // 5 / 8 / 9 / 10 都是 taper 家族，参数由滑块与档位表给
  return taper(r);
}

void main() {
  // gl_PointCoord 是 0..1 的方块坐标，换算成半径 0..1 的圆。
  vec2 d = gl_PointCoord - vec2(0.5);
  float r = length(d) * 2.0;
  if (r >= 1.0) discard;

  float a = profile(r) * v_alpha;

  // 8 位顶点色硬件封顶 1.0，所以「更亮」只能靠增益把颜色推到饱和；
  // 超过 1.0 的部分在加法混合下仍会继续累加，不会像 alpha 混合那样被截断。
  vec3 rgb = clamp(v_rgb * u_gain, 0.0, 1.0);

  // premultiplied：加法混合 (ONE, ONE) 下这就是「把这一点的光加进去」。
  gl_FragColor = vec4(rgb * a, a);
}
`;

// ------------------------------------------------------------------ 地面与坐标轴

const GRID_VERT = `
attribute vec3 a_pos;
attribute vec4 a_rgb;

uniform mat4 u_mvp;

varying vec4 v_rgb;

void main() {
  gl_Position = u_mvp * vec4(a_pos, 1.0);
  v_rgb = a_rgb;
}
`;

const GRID_FRAG = `
precision mediump float;
varying vec4 v_rgb;
void main() {
  gl_FragColor = v_rgb;
}
`;

/**
 * 地面网格 + 坐标轴。
 *
 * 粒子那套 program 只画 GL_POINTS、关深度、加法混合 —— 拿它画线会把网格加亮成一团光，
 * 所以单独一套：普通 alpha 混合，在粒子之前画。
 *
 * 为什么要画这个：没有参考物的话，「重力往下掉」在画面上根本看不出来 —— 一团光点
 * 整体平移，视觉上是分辨不了的。有了 y=0 的网格，颗粒穿过去、弹起来才有相对运动；
 * 三根轴让人一眼看出哪边是上、哪边是前。
 */
export class GizmoRenderer {
  constructor(canvas, extent, step) {
    this.ok = false;
    this.extent = extent;
    this.step = step;
    this.builtY = NaN;

    const gl = canvas.getContext('webgl2', { antialias: true, alpha: false })
      || canvas.getContext('webgl', { antialias: true, alpha: false });
    if (!gl) return;
    this.gl = gl;

    const vs = compile(gl, gl.VERTEX_SHADER, GRID_VERT);
    const fs = compile(gl, gl.FRAGMENT_SHADER, GRID_FRAG);
    if (!vs || !fs) return;
    const prog = gl.createProgram();
    gl.attachShader(prog, vs);
    gl.attachShader(prog, fs);
    gl.linkProgram(prog);
    if (!gl.getProgramParameter(prog, gl.LINK_STATUS)) {
      console.error('grid link failed', gl.getProgramInfoLog(prog));
      return;
    }
    this.prog = prog;
    this.locPos = gl.getAttribLocation(prog, 'a_pos');
    this.locRgb = gl.getAttribLocation(prog, 'a_rgb');
    this.locMvp = gl.getUniformLocation(prog, 'u_mvp');

    this.buf = gl.createBuffer();
    this.ok = true;
  }

  /**
   * 按当前地面高度重建顶点。
   *
   * 颜色上做了区分：轴线是 RGB 三色（X 红 / Y 绿 / Z 蓝），其余网格是冷灰蓝，
   * 按离原点的远近轻微变淡 —— 远处不至于糊成一片，这是纯观感。
   */
  rebuild(groundY) {
    const out = [];
    const E = this.extent;
    const S = this.step;
    const grid = [0.16, 0.21, 0.30, 0.55];
    const gridFar = [0.10, 0.13, 0.20, 0.26];
    const y = groundY;

    const push = (x, yy, z, c) => out.push(x, yy, z, c[0], c[1], c[2], c[3]);

    for (let d = -E; d <= E + 1e-9; d += S) {
      // 与轴线重合的两根不画成网格色，留给轴
      if (Math.abs(d) < 1e-6) continue;
      const c = Math.abs(d) > E * 0.6 ? gridFar : grid;
      push(-E, y, d, c);
      push(E, y, d, c);
      push(d, y, -E, c);
      push(d, y, E, c);
    }

    // 三根轴：X 红、Y 绿、Z 蓝。Y 轴是竖的，用来判断哪边是「上面」。
    const ax = [0.92, 0.35, 0.38, 0.95];
    const ay = [0.45, 0.90, 0.50, 0.95];
    const az = [0.38, 0.55, 0.95, 0.95];
    push(-E, y, 0, ax); push(E, y, 0, ax);
    push(0, y, -E, az); push(0, y, E, az);
    push(0, y, 0, ay); push(0, y + Math.min(E, 12), 0, ay);

    // 地面边框：让人看出「地面到这儿为止」
    const edge = [0.30, 0.36, 0.48, 0.70];
    push(-E, y, -E, edge); push(E, y, -E, edge);
    push(E, y, -E, edge); push(E, y, E, edge);
    push(E, y, E, edge); push(-E, y, E, edge);
    push(-E, y, E, edge); push(-E, y, -E, edge);

    const gl = this.gl;
    this.verts = new Float32Array(out);
    this.count = out.length / 7;   // x y z r g b a
    gl.bindBuffer(gl.ARRAY_BUFFER, this.buf);
    gl.bufferData(gl.ARRAY_BUFFER, this.verts, gl.STATIC_DRAW);
    this.builtY = y;
  }

  /**
   * 清屏并画网格。清屏放在这里而不是粒子那边，是因为网格必须比粒子先画；
   * 谁先画谁清屏，否则后画的那一方会把先画的擦掉。
   */
  clearAndDraw(mvp, groundY) {
    if (!this.ok) return;
    const gl = this.gl;
    gl.clearColor(0.016, 0.020, 0.035, 1.0);
    gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT);
    this.draw(mvp, groundY);
  }

  /** @param mvp 与粒子同一套相机矩阵，否则网格和粒子对不上 */
  draw(mvp, groundY) {
    if (!this.ok) return;
    if (groundY !== this.builtY) this.rebuild(groundY);
    const gl = this.gl;
    gl.useProgram(this.prog);
    gl.uniformMatrix4fv(this.locMvp, false, mvp);

    gl.bindBuffer(gl.ARRAY_BUFFER, this.buf);
    const S = 7 * 4;
    gl.enableVertexAttribArray(this.locPos);
    gl.vertexAttribPointer(this.locPos, 3, gl.FLOAT, false, S, 0);
    gl.enableVertexAttribArray(this.locRgb);
    gl.vertexAttribPointer(this.locRgb, 4, gl.FLOAT, false, S, 12);

    // 网格用普通 alpha 混合：加法混合会把网格线叠成亮条，而它只是参考物。
    gl.enable(gl.BLEND);
    gl.blendFunc(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA);
    gl.drawArrays(gl.LINES, 0, this.count);
    // 切回粒子要用的加法混合
    gl.blendFunc(gl.ONE, gl.ONE);
  }
}

function compile(gl, type, src) {
  const sh = gl.createShader(type);
  gl.shaderSource(sh, src);
  gl.compileShader(sh);
  if (!gl.getShaderParameter(sh, gl.COMPILE_STATUS)) {
    console.error('grid shader', gl.getShaderInfoLog(sh), src);
    return null;
  }
  return sh;
}

/** 每个点占多少个 float：x y z size r g b a = 8 */
const STRIDE = 8;
const MAX_POINTS = 120000;

export class PointRenderer {
  constructor(canvas) {
    this.canvas = canvas;
    this.ok = false;
    this.count = 0;
    this.data = new Float32Array(MAX_POINTS * STRIDE);

    const gl = canvas.getContext('webgl2', { antialias: true, alpha: false })
      || canvas.getContext('webgl', { antialias: true, alpha: false });
    if (!gl) return;
    this.gl = gl;

    const vs = this.compile(gl.VERTEX_SHADER, VERT);
    const fs = this.compile(gl.FRAGMENT_SHADER, FRAG);
    if (!vs || !fs) return;

    const prog = gl.createProgram();
    gl.attachShader(prog, vs);
    gl.attachShader(prog, fs);
    gl.linkProgram(prog);
    if (!gl.getProgramParameter(prog, gl.LINK_STATUS)) {
      console.error('link failed', gl.getProgramInfoLog(prog));
      return;
    }
    this.prog = prog;
    gl.useProgram(prog);

    this.loc = {
      pos: gl.getAttribLocation(prog, 'a_pos'),
      size: gl.getAttribLocation(prog, 'a_size'),
      rgb: gl.getAttribLocation(prog, 'a_rgb'),
      alpha: gl.getAttribLocation(prog, 'a_alpha'),
      mvp: gl.getUniformLocation(prog, 'u_mvp'),
      focal: gl.getUniformLocation(prog, 'u_focal'),
      pixelRatio: gl.getUniformLocation(prog, 'u_pixelRatio'),
      maxPixel: gl.getUniformLocation(prog, 'u_maxPixel'),
      atten: gl.getUniformLocation(prog, 'u_atten'),
      sizeMul: gl.getUniformLocation(prog, 'u_sizeMul'),
      profile: gl.getUniformLocation(prog, 'u_profile'),
      coreFrac: gl.getUniformLocation(prog, 'u_coreFrac'),
      power: gl.getUniformLocation(prog, 'u_power'),
      gain: gl.getUniformLocation(prog, 'u_gain'),
    };

    this.buf = gl.createBuffer();
    gl.bindBuffer(gl.ARRAY_BUFFER, this.buf);
    gl.bufferData(gl.ARRAY_BUFFER, this.data.byteLength, gl.DYNAMIC_DRAW);

    // 加法混合 + 不要深度（粒子之间不互相遮挡，与游戏端 nodepth 一致）
    gl.disable(gl.DEPTH_TEST);
    gl.enable(gl.BLEND);
    gl.blendFunc(gl.ONE, gl.ONE);

    this.ok = true;
  }

  compile(type, src) {
    const gl = this.gl;
    const sh = gl.createShader(type);
    gl.shaderSource(sh, src);
    gl.compileShader(sh);
    if (!gl.getShaderParameter(sh, gl.COMPILE_STATUS)) {
      console.error('shader', gl.getShaderInfoLog(sh), src);
      return null;
    }
    return sh;
  }

  resize(w, h, pixelRatio) {
    if (!this.ok) return;
    const c = this.canvas;
    if (c.width !== Math.round(w * pixelRatio) || c.height !== Math.round(h * pixelRatio)) {
      c.width = Math.round(w * pixelRatio);
      c.height = Math.round(h * pixelRatio);
      c.style.width = `${w}px`;
      c.style.height = `${h}px`;
    }
    this.gl.viewport(0, 0, c.width, c.height);
  }

  /** 把仿真状态写进顶点缓冲。positions 是 Float32Array(x,y,z) 长度 count*3。 */
  upload(state, view) {
    if (!this.ok) return;
    const { positions, rgb, size, alpha, count } = state;
    const d = this.data;
    const n = Math.min(count, MAX_POINTS);
    for (let i = 0; i < n; i++) {
      const o = i * STRIDE;
      d[o] = positions[i * 3];
      d[o + 1] = positions[i * 3 + 1];
      d[o + 2] = positions[i * 3 + 2];
      d[o + 3] = size[i];
      d[o + 4] = rgb[i * 3];
      d[o + 5] = rgb[i * 3 + 1];
      d[o + 6] = rgb[i * 3 + 2];
      d[o + 7] = alpha[i];
    }
    this.count = n;
    this.view = view;
  }

  draw() {
    if (!this.ok || this.count === 0) return;
    const gl = this.gl;
    const v = this.view;

    // 不清屏：网格已经先画过了（app.js 里 gizmo.clearAndDraw 负责清 + 画地面）。
    gl.useProgram(this.prog);
    gl.bindBuffer(gl.ARRAY_BUFFER, this.buf);
    gl.bufferSubData(gl.ARRAY_BUFFER, 0, this.data, 0, this.count * STRIDE);

    const S = STRIDE * 4;
    gl.enableVertexAttribArray(this.loc.pos);
    gl.vertexAttribPointer(this.loc.pos, 3, gl.FLOAT, false, S, 0);
    gl.enableVertexAttribArray(this.loc.size);
    gl.vertexAttribPointer(this.loc.size, 1, gl.FLOAT, false, S, 12);
    gl.enableVertexAttribArray(this.loc.rgb);
    gl.vertexAttribPointer(this.loc.rgb, 3, gl.FLOAT, false, S, 16);
    gl.enableVertexAttribArray(this.loc.alpha);
    gl.vertexAttribPointer(this.loc.alpha, 1, gl.FLOAT, false, S, 28);

    gl.uniformMatrix4fv(this.loc.mvp, false, v.mvp);
    gl.uniform1f(this.loc.focal, v.focal);
    gl.uniform1f(this.loc.pixelRatio, v.pixelRatio);
    gl.uniform1f(this.loc.maxPixel, v.maxPixel);
    gl.uniform1f(this.loc.atten, v.atten);
    gl.uniform1f(this.loc.sizeMul, v.sizeMul);
    gl.uniform1i(this.loc.profile, v.profile);
    gl.uniform1f(this.loc.coreFrac, v.coreFrac);
    gl.uniform1f(this.loc.power, v.power);
    gl.uniform1f(this.loc.gain, v.gain);

    gl.drawArrays(gl.POINTS, 0, this.count);
  }
}
