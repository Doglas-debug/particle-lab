// 把一段文字栅格化成位图，供 `text` 命令逐像素铺成粒子。
//
// 对应模组侧的 `TextRenderer.java`（mod/src/client/java/com/isgk/pc/client/command/TextRenderer.java）：
//   BASE_HEIGHT = 9        —— MC 字体一行 9 像素，scaling 沿用这个基准
//   size = max(1, round(9 * scale))
//   Font.SANS_SERIF / PLAIN，关抗锯齿，白字透明底
//   先建 1x1 probe 取 FontMetrics 量宽高与 ascent，再建真画布 drawString(text, 0, ascent)
//
// 浏览器里的等价物是 canvas 的 measureText + fillText + getImageData。两点必须照抄：
//   1. **关抗锯齿**（`imageSmoothingEnabled` 不管文字，要的是 `ctx.filter='none'` 与整数字号）；
//      灰边会让边缘像素 alpha 落在 0~1 之间，粒子颜色被冲淡。
//   2. **字号取整**：canvas 接受小数字号，但 Java 侧是 `Math.round(9*scale)`，不取整两边
//      生成的像素数不一样，案例里的粒子数就对不上。

/** 基准字号：MC 字体一行 9 像素。 */
const BASE_HEIGHT = 9;

/** 与 Java 的 Font.SANS_SERIF 对齐的 CSS 字体栈。 */
const FONT_STACK = 'Sans-Serif, "Microsoft YaHei", "PingFang SC", sans-serif';

/**
 * 把文字画成 ARGB 位图。
 *
 * @param {string} text  要画的内容
 * @param {number} scale 字号倍数，`<= 0` 时返回 1x1 空图（与上游一致）
 * @returns {{width:number, height:number, data:Uint8ClampedArray}}
 */
export function textToImage(text, scale) {
  if (!(scale > 0) || text == null || text.length === 0) {
    return { width: 1, height: 1, data: new Uint8ClampedArray(4) };
  }
  const size = Math.max(1, Math.round(BASE_HEIGHT * scale));
  const font = `${size}px ${FONT_STACK}`;

  // 先量尺寸：宽高决定画布大小，而量尺寸又需要一个 context。
  const probe = document.createElement('canvas');
  const pctx = probe.getContext('2d');
  pctx.font = font;
  const metrics = pctx.measureText(text);
  // Java 的 metrics.stringWidth 与 canvas 的 width 都是"前进宽度"，同一含义。
  const width = Math.max(1, Math.ceil(metrics.width));
  // Java 的 metrics.getHeight() = ascent + descent + leading；canvas 用
  // actualBoundingBoxAscent/Descent 近似，兜底 1.2*size（多数无衬线字体的行高）。
  const ascent = Math.ceil(
    metrics.actualBoundingBoxAscent !== undefined ? metrics.actualBoundingBoxAscent : size * 0.8,
  );
  const descent = Math.ceil(
    metrics.actualBoundingBoxDescent !== undefined ? metrics.actualBoundingBoxDescent : size * 0.2,
  );
  const height = Math.max(1, ascent + descent);

  const canvas = document.createElement('canvas');
  canvas.width = width;
  canvas.height = height;
  const ctx = canvas.getContext('2d', { willReadFrequently: true });
  ctx.font = font;
  ctx.textBaseline = 'alphabetic';
  ctx.fillStyle = '#fff';
  // 关掉一切平滑：Java 侧是 VALUE_TEXT_ANTIALIAS_OFF。
  ctx.imageSmoothingEnabled = false;
  if ('filter' in ctx) ctx.filter = 'none';
  ctx.fillText(text, 0, ascent);

  const img = ctx.getImageData(0, 0, width, height);
  return { width, height, data: img.data };
}
