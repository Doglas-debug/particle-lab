// 相机：绕原点的球面轨道相机，加一个透视投影。
//
// 为什么不用现成的矩阵库：这个页面只需要一个 lookAt + 一个 perspective，
// 引第三方库反而多一个加载失败点。而且矩阵这里必须自己对 ——
// 顶点着色器里的 `depth = clip.w` 就是相机空间的 -z，距离衰减与点尺寸都靠它。

export class OrbitCamera {
  constructor() {
    this.yaw = -0.6;      // 绕 Y 轴
    this.pitch = 0.28;    // 上下
    this.distance = 30;
    this.fov = 70;
    this.target = [0, 0, 0];
    // 相机自己不自转：自动播放时转的是形状（Sim.worldSpin），不是这里。
    // 相机一转，地面网格与坐标轴会跟着转，看起来像"静止的参考物在动"。
    this.autoRotate = false;
    this.rotSpeed = 0.12;
  }

  /**
   * @param aspect 视口宽高比
   * @param viewportHeight 视口高度（CSS 像素）。焦距必须按真实高度算 ——
   *   渲染器用它把世界尺寸换算成屏幕像素，如果用 1 会得到"1 像素高的屏幕"的焦距。
   */
  matrices(aspect, viewportHeight) {
    const cy = Math.cos(this.yaw), sy = Math.sin(this.yaw);
    const cp = Math.cos(this.pitch), sp = Math.sin(this.pitch);
    const d = this.distance;
    const [tx, ty, tz] = this.target;

    // 相机位置：球面坐标
    const eye = [
      tx + d * cp * sy,
      ty + d * sp,
      tz + d * cp * cy,
    ];

    const view = lookAt(eye, this.target, [0, 1, 0]);
    const proj = perspective((this.fov * Math.PI) / 180, aspect, 0.1, 1200);
    return {
      mvp: multiply(proj, view),
      eye,
      focal: focalFromFov(this.fov, viewportHeight),
    };
  }

  rotate(dx, dy) {
    this.yaw += dx;
    this.pitch = Math.max(-1.45, Math.min(1.45, this.pitch + dy));
  }

  zoom(factor) {
    this.distance = Math.max(2, Math.min(400, this.distance * factor));
  }
}

/** 焦距（像素/世界单位），与游戏端 focalPixels() 同一个公式：0.5*H/tan(fov/2)。 */
export function focalFromFov(fovDeg, viewportHeight) {
  return (0.5 * viewportHeight) / Math.tan((fovDeg * Math.PI) / 360);
}

function perspective(fovy, aspect, near, far) {
  const f = 1 / Math.tan(fovy / 2);
  const nf = 1 / (near - far);
  // WebGL 的 NDC z 是 -1..1
  return new Float32Array([
    f / aspect, 0, 0, 0,
    0, f, 0, 0,
    0, 0, (far + near) * nf, -1,
    0, 0, 2 * far * near * nf, 0,
  ]);
}

function lookAt(eye, center, up) {
  let zx = eye[0] - center[0], zy = eye[1] - center[1], zz = eye[2] - center[2];
  let len = Math.hypot(zx, zy, zz) || 1;
  zx /= len; zy /= len; zz /= len;

  let xx = up[1] * zz - up[2] * zy;
  let xy = up[2] * zx - up[0] * zz;
  let xz = up[0] * zy - up[1] * zx;
  len = Math.hypot(xx, xy, xz) || 1;
  xx /= len; xy /= len; xz /= len;

  const yx = zy * xz - zz * xy;
  const yy = zz * xx - zx * xz;
  const yz = zx * xy - zy * xx;

  return new Float32Array([
    xx, yx, zx, 0,
    xy, yy, zy, 0,
    xz, yz, zz, 0,
    -(xx * eye[0] + xy * eye[1] + xz * eye[2]),
    -(yx * eye[0] + yy * eye[1] + yz * eye[2]),
    -(zx * eye[0] + zy * eye[1] + zz * eye[2]),
    1,
  ]);
}

function multiply(a, b) {
  // 列主序 4×4 相乘：a 是左乘的那个（投影），b 是右乘的（视图）。
  const out = new Float32Array(16);
  for (let c = 0; c < 4; c++) {
    const b0 = b[c * 4], b1 = b[c * 4 + 1], b2 = b[c * 4 + 2], b3 = b[c * 4 + 3];
    out[c * 4] = a[0] * b0 + a[4] * b1 + a[8] * b2 + a[12] * b3;
    out[c * 4 + 1] = a[1] * b0 + a[5] * b1 + a[9] * b2 + a[13] * b3;
    out[c * 4 + 2] = a[2] * b0 + a[6] * b1 + a[10] * b2 + a[14] * b3;
    out[c * 4 + 3] = a[3] * b0 + a[7] * b1 + a[11] * b2 + a[15] * b3;
  }
  return out;
}
