// 画布渲染：把仿真出来的点云画成能看出形状的图。
//
// 分两层画：点云走 WebGL（web/webgl_points.js），背景网格与坐标轴仍然走 canvas 2D。
// 分层的理由是它们的遮挡关系相反——网格要在点云**下面**（它是个地平面），坐标轴要
// 在点云**上面**（它是个标注）。canvas 2D 用一个画布就能按顺序画出来，但点云一旦
// 挪到另一个画布上，就只能在它的上边或下边选一边。
//
// 曾经不用 WebGL：几千个点时 canvas 2D 的 fillRect 完全够用。实测 1094×532 下
// 2000 点 2.65ms、5000 点 11.83ms、10000 点 28.46ms、20000 点 53.68ms——超过五千
// 点就掉到 60fps 以下，而仿真本身可能只要几毫秒，于是渲染成了瓶颈。WebGL 那条路
// 只受限于显存带宽，两万点仍在 60fps 以上。
//
// 拿不到 WebGL 上下文（老浏览器、禁用了硬件加速）时自动回落到 canvas 2D，
// 代码路径与以前完全一致，只是慢。
//
// 相机是绕轴心的球坐标：yaw 左右转、pitch 上下转、distance 远近。
// 目标是让「同一条指令换个角度看」这件事零成本，因为三维形状在单个视角下容易误判。

import { WebGLPoints } from './webgl_points.js';

export class PointRenderer {
  constructor(canvas) {
    this.canvas = canvas;
    this.ctx = canvas.getContext('2d', { alpha: false });
    // 点云层：盖在底图上。坐标轴层：再盖在点云上。
    // 两个附加画布都 pointer-events:none，鼠标事件仍旧落在 #canvas 上。
    this.gl = new WebGLPoints();
    if (this.gl.isAvailable()) {
      this.glCanvas = this.gl.canvas;
      this.glCanvas.className = 'gl-points';
      canvas.parentNode.insertBefore(this.glCanvas, canvas.nextSibling);
    }
    this.axisCanvas = document.createElement('canvas');
    this.axisCanvas.className = 'axis-layer';
    const after = this.glCanvas || canvas;
    canvas.parentNode.insertBefore(this.axisCanvas, after.nextSibling);
    this.axisCtx = this.axisCanvas.getContext('2d');
    // 坐标轴层的底是透明的（默认就是），显式写清楚，免得以后有人给它填背景
    this.axisCtx.clearRect(0, 0, this.axisCanvas.width, this.axisCanvas.height);
    /** 用户可以在界面上强关 WebGL（排查显示问题用） */
    this.useWebGL = this.gl.isAvailable();
    this.yaw = 0.6;
    this.pitch = 0.35;
    this.distance = 30;
    this.target = [0, 0, 0];
    this.fov = Math.PI / 3;
    this.pointSize = 1.6;
    // 默认不做叠加混合：上千个点挤在一起时，叠加会把密集处一路加爆成白色，
    // 颜色信息全丢（菊型球实测就是这样）。想要「发光」的观感可以手动勾上，
    // 那时会顺带把每个点的 alpha 压到 0.42 缓解过曝。
    this.glow = false;
    this._dragging = null;
    // 用户一旦自己动过相机，就不再自动对准——否则视角会被悄悄抢走
    this.userMovedCamera = false;
    this._bind();
    this._resize();
  }

  _bind() {
    const c = this.canvas;
    c.addEventListener('pointerdown', (e) => {
      this._dragging = { x: e.clientX, y: e.clientY, button: e.button };
      c.setPointerCapture(e.pointerId);
    });
    c.addEventListener('pointermove', (e) => {
      if (!this._dragging) return;
      this.userMovedCamera = true;
      const dx = e.clientX - this._dragging.x;
      const dy = e.clientY - this._dragging.y;
      this._dragging.x = e.clientX;
      this._dragging.y = e.clientY;
      if (this._dragging.button === 2 || e.shiftKey) {
        // 右键/Shift 拖拽平移：把屏幕位移换算到相机平面
        const s = this.distance * 0.0016;
        const cy = Math.cos(this.yaw);
        const sy = Math.sin(this.yaw);
        this.target[0] -= (dx * cy) * s;
        this.target[2] += (dx * sy) * s;
        this.target[1] += dy * s;
      } else {
        this.yaw -= dx * 0.008;
        this.pitch = clamp(this.pitch + dy * 0.008, -1.5, 1.5);
      }
      this.onchange?.();
    });
    const end = (e) => {
      if (this._dragging && this.canvas.hasPointerCapture?.(e.pointerId)) {
        this.canvas.releasePointerCapture(e.pointerId);
      }
      this._dragging = null;
    };
    c.addEventListener('pointerup', end);
    c.addEventListener('pointercancel', end);
    c.addEventListener('contextmenu', (e) => e.preventDefault());
    c.addEventListener(
      'wheel',
      (e) => {
        e.preventDefault();
        this.userMovedCamera = true;
        this.distance = clamp(this.distance * Math.exp(e.deltaY * 0.0012), 0.5, 4000);
        this.onchange?.();
      },
      { passive: false },
    );
    window.addEventListener('resize', () => {
      this._resize();
      this.onchange?.();
    });
  }

  _resize() {
    const dpr = Math.min(window.devicePixelRatio || 1, 2);
    const rect = this.canvas.getBoundingClientRect();
    this.width = Math.max(1, Math.round(rect.width));
    this.height = Math.max(1, Math.round(rect.height));
    this.dpr = dpr;
    this.canvas.width = Math.round(this.width * dpr);
    this.canvas.height = Math.round(this.height * dpr);
    this.ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    // 附加画布用 CSS 绝对定位铺满 #stage，所以这里的像素尺寸要和底图一致。
    this.axisCanvas.width = this.canvas.width;
    this.axisCanvas.height = this.canvas.height;
    this.axisCtx.setTransform(dpr, 0, 0, dpr, 0, 0);
    if (this.glCanvas) this.gl.resize(this.canvas.width, this.canvas.height);
  }

  /** 把相机对准一坨点：中心取包围盒中心，距离按包围球半径推。 */
  fit(points) {
    if (!points || points.length === 0) {
      this.target = [0, 0, 0];
      this.distance = 30;
      return;
    }
    let minX = Infinity, minY = Infinity, minZ = Infinity;
    let maxX = -Infinity, maxY = -Infinity, maxZ = -Infinity;
    for (const p of points) {
      if (p.x < minX) minX = p.x;
      if (p.y < minY) minY = p.y;
      if (p.z < minZ) minZ = p.z;
      if (p.x > maxX) maxX = p.x;
      if (p.y > maxY) maxY = p.y;
      if (p.z > maxZ) maxZ = p.z;
    }
    this.fitBox([minX, minY, minZ], [maxX, maxY, maxZ]);
  }

  /**
   * 直接给包围盒对准。
   *
   * 存在的理由：tick 模式刚建立仿真时只有第一批（cpt 个）粒子，用那时的点去
   * fit，相机会缩放到贴着底部尖端，等后续批次铺开时形状早就飞出视野了。
   * 调用方先用一个一次性仿真把整条轨迹的包围盒算出来，再对准。
   */
  fitBox(min, max) {
    this.target = [(min[0] + max[0]) / 2, (min[1] + max[1]) / 2, (min[2] + max[2]) / 2];
    const r = Math.hypot(max[0] - min[0], max[1] - min[1], max[2] - min[2]) / 2;
    this.distance = Math.max(1, (r * 1.9) / Math.tan(this.fov / 2));
  }

  /** 相机基向量：forward 从相机指向目标。 */
  _basis() {
    const cp = Math.cos(this.pitch);
    const sp = Math.sin(this.pitch);
    const cy = Math.cos(this.yaw);
    const sy = Math.sin(this.yaw);
    const dir = [cp * sy, sp, cp * cy]; // 从目标指向相机
    const eye = [
      this.target[0] + dir[0] * this.distance,
      this.target[1] + dir[1] * this.distance,
      this.target[2] + dir[2] * this.distance,
    ];
    return { eye, dir };
  }

  draw(points, opts = {}) {
    const { ctx } = this;
    const W = this.width;
    const H = this.height;
    const bg = opts.background || '#0a0d12';
    ctx.fillStyle = bg;
    ctx.fillRect(0, 0, W, H);

    // 地面网格：没有它就没有空间感，点云会看起来像贴在屏幕上的噪点
    this._drawGrid(ctx, W, H);

    const { eye, dir } = this._basis();
    // 相机朝 -dir 看。构造视图矩阵的行：right / up / back
    // right 必须是 cross(up0, dir) 而不是 cross(dir, up0)：后者在 yaw=0 时得 (-1,0,0)，
    // 屏幕右方指向世界 -x，整个画面左右镜像（对称形状看不出来，文字/V字形一眼就歪）。
    const up0 = [0, 1, 0];
    let right = cross(up0, dir);
    if (Math.hypot(...right) < 1e-6) right = [1, 0, 0];
    right = normalize(right);
    const up = normalize(cross(dir, right));

    const focal = H / 2 / Math.tan(this.fov / 2);
    const cx = W / 2;
    const cy = H / 2;

    const cam = {
      width: this.canvas.width,
      height: this.canvas.height,
      eye, right, up, dir, focal, cx, cy,
      pointSize: this.pointSize,
      pixelRatio: this.dpr || 1,
    };

    if (this.useWebGL) {
      // 清掉底图上不该留下的东西：网格画在底图，点云画在 gl 层，坐标轴画在顶层。
      this.gl.draw(points, cam, this.glow);
      this.axisCtx.clearRect(0, 0, W, H);
      this._drawAxes(this.axisCtx, eye, right, up, dir, focal, cx, cy);
      return;
    }

    // ── 回落路径：canvas 2D 逐点画（与 WebGL 之前的行为完全一致）──
    this.axisCtx.clearRect(0, 0, W, H);
    this._drawPoints2D(points, eye, right, up, dir, focal, cx, cy);
    this._drawAxes(ctx, eye, right, up, dir, focal, cx, cy);
  }

  /** canvas 2D 逐点画。WebGL 不可用、或用户在界面上关掉时的回落路径。 */
  _drawPoints2D(points, eye, right, up, dir, focal, cx, cy) {
    const { ctx } = this;
    const W = this.width;
    const H = this.height;
    const pts = points;
    ctx.globalCompositeOperation = this.glow ? 'lighter' : 'source-over';
    for (let i = 0; i < pts.length; i++) {
      const p = pts[i];
      const rx = p.x - eye[0];
      const ry = p.y - eye[1];
      const rz = p.z - eye[2];
      // 相机空间深度（沿 -dir）
      const depth = -(rx * dir[0] + ry * dir[1] + rz * dir[2]);
      if (depth <= 0.05) continue;
      const sx = cx + (focal * (rx * right[0] + ry * right[1] + rz * right[2])) / depth;
      const sy = cy - (focal * (rx * up[0] + ry * up[1] + rz * up[2])) / depth;
      if (sx < -8 || sy < -8 || sx > W + 8 || sy > H + 8) continue;

      const a = clamp(p.a, 0, 1);
      if (a < 0.02) continue;
      // 远处缩小、近处放大：不加这个，远近的点看起来一样大，透失就白做了。
      // p.size 来自 custom-* 的 `size=` 属性（模组侧 setCustomSize 乘 0.125 后存进
      // quadSize，这里同样按 0.125 换算，让同一个 size 值在两边的视觉大小一致）。
      const scale = p.size === undefined ? 1 : Math.max(0, p.size) * 0.125;
      const size = clamp((this.pointSize * scale * focal) / (depth * 3.2), 0.6, 40);
      // 叠加混合下每个点都要压暗，否则密集处（球、星这种上千点）会一路加爆成白球，
      // 颜色信息全丢。0.42 是折中：稀的地方还是亮的，密的地方能看出层次。
      const alphaOut = this.glow ? a * 0.42 : a;
      const r = clamp(p.r, 0, 1);
      const g = clamp(p.g, 0, 1);
      const b = clamp(p.b, 0, 1);
      ctx.fillStyle = `rgba(${(r * 255) | 0},${(g * 255) | 0},${(b * 255) | 0},${alphaOut.toFixed(3)})`;
      if (size <= 1.6) ctx.fillRect(sx, sy, size, size);
      else {
        ctx.beginPath();
        ctx.arc(sx, sy, size / 2, 0, Math.PI * 2);
        ctx.fill();
      }
    }
    ctx.globalCompositeOperation = 'source-over';
  }

  _drawGrid(ctx, W, H) {
    const { eye, dir } = this._basis();
    const up0 = [0, 1, 0];
    let right = cross(dir, up0);
    if (Math.hypot(...right) < 1e-6) return;
    right = normalize(right);
    const up = normalize(cross(right, dir));
    const focal = H / 2 / Math.tan(this.fov / 2);
    // 网格尺寸随相机距离伸缩，避免近处一格太大、远处密成一片
    const span = Math.max(10, this.distance * 1.6);
    const stepSize = niceStep(span / 10);
    const half = Math.ceil(span / stepSize) * stepSize;
    const y = Math.round(this.target[1] * 2) / 2;

    ctx.strokeStyle = 'rgba(90,120,160,0.13)';
    ctx.lineWidth = 1;
    ctx.beginPath();
    for (let v = -half; v <= half; v += stepSize) {
      // 沿 X 方向的一条线（z = v）
      const a1 = project([-half, y, v], eye, right, up, dir, focal, W / 2, H / 2);
      const a2 = project([half, y, v], eye, right, up, dir, focal, W / 2, H / 2);
      if (a1 && a2) {
        ctx.moveTo(a1[0], a1[1]);
        ctx.lineTo(a2[0], a2[1]);
      }
      // 沿 Z 方向的一条线（x = v）
      const b1 = project([v, y, -half], eye, right, up, dir, focal, W / 2, H / 2);
      const b2 = project([v, y, half], eye, right, up, dir, focal, W / 2, H / 2);
      if (b1 && b2) {
        ctx.moveTo(b1[0], b1[1]);
        ctx.lineTo(b2[0], b2[1]);
      }
    }
    ctx.stroke();
  }

  _drawAxes(ctx, eye, right, up, dir, focal, cx, cy) {
    const len = Math.max(2, this.distance * 0.18);
    const o = this.target;
    const axes = [
      [[o[0] + len, o[1], o[2]], 'rgba(255,90,90,0.75)'], // X
      [[o[0], o[1] + len, o[2]], 'rgba(120,255,140,0.75)'], // Y
      [[o[0], o[1], o[2] + len], 'rgba(120,160,255,0.75)'], // Z
    ];
    ctx.lineWidth = 1.5;
    for (const [p, color] of axes) {
      const a = project(o, eye, right, up, dir, focal, cx, cy);
      const b = project(p, eye, right, up, dir, focal, cx, cy);
      if (!a || !b) continue;
      ctx.strokeStyle = color;
      ctx.beginPath();
      ctx.moveTo(a[0], a[1]);
      ctx.lineTo(b[0], b[1]);
      ctx.stroke();
    }
  }
}

function project(p, eye, right, up, dir, focal, cx, cy) {
  const rx = p[0] - eye[0];
  const ry = p[1] - eye[1];
  const rz = p[2] - eye[2];
  const depth = -(rx * dir[0] + ry * dir[1] + rz * dir[2]);
  if (depth <= 0.05) return null;
  return [
    cx + (focal * (rx * right[0] + ry * right[1] + rz * right[2])) / depth,
    cy - (focal * (rx * up[0] + ry * up[1] + rz * up[2])) / depth,
  ];
}

function niceStep(raw) {
  const e = Math.pow(10, Math.floor(Math.log10(Math.max(raw, 1e-6))));
  const n = raw / e;
  return (n >= 5 ? 5 : n >= 2 ? 2 : 1) * e;
}

function cross(a, b) {
  return [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]];
}

function normalize(v) {
  const l = Math.hypot(v[0], v[1], v[2]) || 1;
  return [v[0] / l, v[1] / l, v[2] / l];
}

function clamp(v, lo, hi) {
  return v < lo ? lo : v > hi ? hi : v;
}
