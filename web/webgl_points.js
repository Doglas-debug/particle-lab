// 点云的 WebGL 渲染通道。
//
// 为什么要有这一层：canvas 2D 逐点 fillStyle + fillRect 在几千点还行，再往上就不行。
// 本机实测（1094×532）：2000 点 2.65ms、5000 点 11.83ms、10000 点 28.46ms、
// 20000 点 53.68ms。也就是超过五千点画面就掉到 60fps 以下，而仿真本身可能只要
// 几毫秒——用户说的「GPU 都没调度」就是这个。
//
// 设计取舍：
//   · 只画点，不画网格与坐标轴。那两样仍然走 canvas 2D（线条少，成本可忽略），
//     而且它们要在视觉上压在点云下面，混进同一个通道反而更难排顺序。
//   · 走 gl.POINTS 而不是把每个点做成两个三角形的 quad。点的大小用 gl_PointSize，
//     片元着色器里按到中心的距离裁成圆形——不裁的话密集处看起来像砖墙。
//   · 每帧上传一个 Float32Array 复用同一个 buffer。几万个点也只有几百 KB，
//     bufferSubData 比每帧 createBuffer 便宜得多。
//   · 上下文拿不到时 isAvailable() 返回 false，调用方回落到 canvas 2D 那条路。

const VERT = `
attribute vec3 a_pos;
attribute float a_size;       // 半径（CSS 像素）
attribute vec4 a_rgba;
uniform mat4 u_mvp;
uniform float u_focal;
uniform float u_glow;
uniform float u_pixelRatio;
varying vec4 v_rgba;
varying float v_size;
void main() {
  vec4 clip = u_mvp * vec4(a_pos, 1.0);
  gl_Position = clip;
  // 透视缩放：与 canvas 2D 那条路同一个公式，切换渲染器时观感才一致。
  float depth = max(clip.w, 0.05);
  // gl_PointSize 的单位是设备像素，而 size 是以 CSS 像素算出来的，
  // 不乘 pixelRatio 的话高分屏上点会小一半。
  float size = a_size * u_focal / (depth * 3.2);
  gl_PointSize = clamp(size * u_pixelRatio, 1.0, 40.0 * u_pixelRatio);
  v_size = size;
  v_rgba = a_rgba;
  if (u_glow > 0.5) v_rgba.a *= 0.42;
}
`;

const FRAG = `
precision mediump float;
varying vec4 v_rgba;
varying float v_size;
void main() {
  // 裁成圆形：gl.POINTS 默认是方块，密集处像砖墙。
  // 只在点够大时裁——1~2px 的点裁不裁看不出区别，还多一次 discard。
  if (v_size > 2.0) {  // v_size 是 CSS 像素，与分辨率无关
    vec2 d = gl_PointCoord - vec2(0.5);
    if (dot(d, d) > 0.25) discard;
  }
  gl_FragColor = v_rgba;
}
`;

/** 每个点占多少个 float：x y z size r g b a = 8。 */
const STRIDE = 8;

export class WebGLPoints {
  constructor() {
    this.canvas = null;
    this.gl = null;
    this.program = null;
    this.buffer = null;
    this.data = null;
    this.capacity = 0;
    this.error = null;
    this._init();
  }

  _init() {
    try {
      const canvas = document.createElement('canvas');
      const opts = { alpha: true, antialias: false, premultipliedAlpha: false, preserveDrawingBuffer: true };
      const gl = canvas.getContext('webgl2', opts) || canvas.getContext('webgl', opts);
      if (!gl) {
        this.error = '浏览器没有可用的 WebGL 上下文';
        return;
      }
      const program = link(gl, VERT, FRAG);
      if (!program) {
        this.error = '着色器编译失败';
        return;
      }
      this.canvas = canvas;
      this.gl = gl;
      this.program = program;
      this.buffer = gl.createBuffer();
      gl.bindBuffer(gl.ARRAY_BUFFER, this.buffer);
      this.aPos = gl.getAttribLocation(program, 'a_pos');
      this.aSize = gl.getAttribLocation(program, 'a_size');
      this.aRgba = gl.getAttribLocation(program, 'a_rgba');
      this.uMvp = gl.getUniformLocation(program, 'u_mvp');
      this.uFocal = gl.getUniformLocation(program, 'u_focal');
      this.uGlow = gl.getUniformLocation(program, 'u_glow');
      this.uPixelRatio = gl.getUniformLocation(program, 'u_pixelRatio');
    } catch (e) {
      this.error = String((e && e.message) || e);
      this.gl = null;
    }
  }

  isAvailable() {
    return this.gl !== null;
  }

  resize(width, height) {
    if (!this.gl) return;
    if (this.canvas.width !== width || this.canvas.height !== height) {
      this.canvas.width = width;
      this.canvas.height = height;
    }
  }

  /**
   * 画一帧点云。
   *
   * `cam` 由调用方算好（eye/right/up/dir/focal/pointSize），与 canvas 2D 那条路
   * 完全同源，所以两条渲染路径的取景一致，切换时不会突然换个角度。
   */
  draw(points, cam, glow) {
    const gl = this.gl;
    if (!gl) return;
    const { width, height, eye, right, up, dir, focal, pointSize } = cam;
    const pixelRatio = cam.pixelRatio || 1;

    gl.viewport(0, 0, width, height);
    gl.clearColor(0, 0, 0, 0);
    gl.clear(gl.COLOR_BUFFER_BIT);
    gl.enable(gl.BLEND);
    // premultipliedAlpha:false 时用 SRC_ALPHA 才是按 alpha 混合。
    // 发光模式改加法混合（对应 canvas 2D 的 'lighter'）。
    if (glow) gl.blendFunc(gl.SRC_ALPHA, gl.ONE);
    else gl.blendFunc(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA);

    // 背面与屏幕外剔除放在 CPU 侧：判据与 canvas 2D 那条路完全相同，
    // 所以两条路径画出来的点集一致，省得 GPU 白跑看不见的点。
    const cam0 = eye[0], cam1 = eye[1], cam2 = eye[2];
    const d0 = dir[0], d1 = dir[1], d2 = dir[2];
    const r0 = right[0], r1 = right[1], r2 = right[2];
    const u0 = up[0], u1 = up[1], u2 = up[2];
    const cx = width / 2;
    const cy = height / 2;
    if (!this.data || this.data.length < points.length * STRIDE) {
      this.capacity = Math.max(1024, points.length);
      this.data = new Float32Array(this.capacity * STRIDE);
    }
    const arr = this.data;
    let n = 0;
    for (let i = 0; i < points.length; i++) {
      const p = points[i];
      const a = p.a === undefined ? 1 : p.a;
      if (!(a >= 0.02)) continue;
      const rx = p.x - cam0, ry = p.y - cam1, rz = p.z - cam2;
      const depth = -(rx * d0 + ry * d1 + rz * d2);
      if (depth <= 0.05) continue;
      const sx = cx + (focal * (rx * r0 + ry * r1 + rz * r2)) / depth;
      const sy = cy - (focal * (rx * u0 + ry * u1 + rz * u2)) / depth;
      if (sx < -8 || sy < -8 || sx > width + 8 || sy > height + 8) continue;
      const scale = p.size === undefined ? 1 : Math.max(0, p.size) * 0.125;
      const o = n * STRIDE;
      arr[o] = p.x;
      arr[o + 1] = p.y;
      arr[o + 2] = p.z;
      arr[o + 3] = pointSize * scale;
      arr[o + 4] = clamp01(p.r);
      arr[o + 5] = clamp01(p.g);
      arr[o + 6] = clamp01(p.b);
      arr[o + 7] = a > 1 ? 1 : a;
      n++;
    }
    if (n === 0) return;

    gl.useProgram(this.program);
    gl.bindBuffer(gl.ARRAY_BUFFER, this.buffer);
    gl.bufferData(gl.ARRAY_BUFFER, arr.subarray(0, n * STRIDE), gl.DYNAMIC_DRAW);
    // 顶点布局（8 个 float / 32 字节）：pos.xyz @0、size @12、rgba @16。
    // 三个指针读到的总范围必须落在 stride 内，否则 drawArrays 报
    // INVALID_OPERATION(1282) —— 曾经 a_sizeColor 读 2 个 float、a_rgba 从 20
    // 开始读 4 个，20+16=36 越界，症状是画面全空且只在 getError 里能看到。
    const bytes = STRIDE * 4;
    gl.enableVertexAttribArray(this.aPos);
    gl.vertexAttribPointer(this.aPos, 3, gl.FLOAT, false, bytes, 0);
    gl.enableVertexAttribArray(this.aSize);
    gl.vertexAttribPointer(this.aSize, 1, gl.FLOAT, false, bytes, 12);
    gl.enableVertexAttribArray(this.aRgba);
    gl.vertexAttribPointer(this.aRgba, 4, gl.FLOAT, false, bytes, 16);

    gl.uniformMatrix4fv(this.uMvp, false, mvp(eye, right, up, dir, focal, width, height));
    gl.uniform1f(this.uFocal, focal);
    gl.uniform1f(this.uGlow, glow ? 1 : 0);
    gl.uniform1f(this.uPixelRatio, pixelRatio);
    gl.drawArrays(gl.POINTS, 0, n);
  }
}

/**
 * 视图投影矩阵（列主序，WebGL 要求）。
 *
 * 相机基向量由调用方给（与 canvas 2D 同一份），这里只把它们拼成矩阵。
 *
 * 四行的分工（矩阵按行看）：
 *   第 0 行  a·right      → 裁剪空间 x
 *   第 1 行  b·up         → 裁剪空间 y
 *   第 2 行  0            → 裁剪空间 z 恒 0（不用深度缓冲，z_ndc=0 永远在可视范围内）
 *   第 3 行  −dir（带平移）→ 裁剪空间 w = depth，GPU 会自动做 w 除法
 *
 * 这里最容易写错的是 w 那一行：它必须提供「沿视线方向的深度」，透视除法才有意义。
 * 第一版把 −dir 放在了第 2 行、w 行写成 (0,0,0,1)，于是 w 恒为 1 而 z_clip 等于
 * 相机空间深度 —— 相机距离 10 时所有点的 z_clip≈10，全部落在裁剪体之外，
 * 画面全空、且不报任何 GL 错误（getError 是 0），只能在 readPixels 里看到全透明。
 *
 * 另外 dir 是「从目标指向相机」，所以深度取 −dir·(p−eye)；写成 +dir 会让画面
 * 左右前后都翻。
 *
 * 第二个不易发现的错误是**行列颠倒**（把 right 的三个分量写在同一行）。它不
 * 会报错也不会让画面变空，只会把 3D 压成平面 —— 详见下方 return 前的注释。
 */
export function mvp(eye, right, up, dir, focal, width, height) {
  const a = (2 * focal) / width;
  const b = (2 * focal) / height;
  const r0 = right[0], r1 = right[1], r2 = right[2];
  const u0 = up[0], u1 = up[1], u2 = up[2];
  const d0 = dir[0], d1 = dir[1], d2 = dir[2];
  const e0 = eye[0], e1 = eye[1], e2 = eye[2];
  // 列主序：每一列是一个基向量在该轴上的分量。三个基向量 right/up/dir 各占
  // 一列，方向分量沿列排（而不是沿行排）。
  //
  // 这里是第二版才修对的地方：第一版把 right 的三个分量写成了一行
  // （r0*a, r1*a, r2*a 连续三个位置），于是矩阵等于正确矩阵的转置 —— 屏幕 x
  // 变成 world.x 的加权，屏幕 y 变成 world.y 的加权，两个方向不再由视线坐标
  // 决定。后果不是画面全空而是**整个点云被压扁成平面**：沿视线方向的信息全丢，
  // 只有恰好落在某一根世界轴上、且该轴的分量刚好能凑出深度的点看起来还有立体
  // 感。getError() 依旧是 0，readPixels 也有像素，所以只能靠数值对拍发现。
  //
  // 验证方式：把这里的矩阵与 CPU 侧同一条投影公式（draw() 里剔除用的 sx/sy）
  // 对同一批点算屏幕坐标，偏差应为 0。第一版对照时最大偏差 209px。
  return new Float32Array([
    // 第 0 列：right 的 x 分量进屏幕 x、up 的 x 分量进屏幕 y、dir 的 x 分量进深度
    r0 * a, u0 * b, 0, -d0,
    // 第 1 列
    r1 * a, u1 * b, 0, -d1,
    // 第 2 列
    r2 * a, u2 * b, 0, -d2,
    // 第 3 列：平移
    -a * (r0 * e0 + r1 * e1 + r2 * e2),
    -b * (u0 * e0 + u1 * e1 + u2 * e2),
    0,
    d0 * e0 + d1 * e1 + d2 * e2,
  ]);
}

function compile(gl, type, src) {
  const sh = gl.createShader(type);
  gl.shaderSource(sh, src);
  gl.compileShader(sh);
  if (!gl.getShaderParameter(sh, gl.COMPILE_STATUS)) {
    const log = gl.getShaderInfoLog(sh);
    gl.deleteShader(sh);
    throw new Error('shader: ' + log);
  }
  return sh;
}

function link(gl, vs, fs) {
  let v = null;
  let f = null;
  let p = null;
  try {
    v = compile(gl, gl.VERTEX_SHADER, vs);
    f = compile(gl, gl.FRAGMENT_SHADER, fs);
    p = gl.createProgram();
    gl.attachShader(p, v);
    gl.attachShader(p, f);
    gl.linkProgram(p);
    if (!gl.getProgramParameter(p, gl.LINK_STATUS)) throw new Error('link: ' + gl.getProgramInfoLog(p));
  } catch (e) {
    p = null;
  }
  // 程序链接成功后着色器对象本身可以删（程序已持有编译产物）；失败时一并回收。
  if (v) gl.deleteShader(v);
  if (f) gl.deleteShader(f);
  return p;
}

function clamp01(v) {
  if (!(v >= 0)) return 0;
  return v > 1 ? 1 : v;
}
