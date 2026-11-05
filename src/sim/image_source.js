// 图像源：把一张 PNG/JPG 变成「按像素读 RGBA」的东西，供 image / custom-image 两种模式铺点。
//
// 对应模组的 ImageUtil（mod/src/client/java/com/isgk/pc/client/command/ImageUtil.java）：
//   - 目录 `./particleImages/`，命令里的 path 是相对该目录的文件名
//   - `resize` 用双线性插值，`dw = max(1, (int)(width * scaling))`
//   - 缓存键是「文件 + scaling」两元组
//
// 与 Java 那边的差别只有一处：浏览器读图是异步的（`Image.decode()`），所以这里返回
// Promise，由调用方（simulator）挂到 `sim.promise` 上等它。
//
// 另一个差别：Java 的 `resize` 是「原图 → 目标尺寸」一次绘制，浏览器 canvas 的
// `drawImage` 缩放质量取决于 `imageSmoothingQuality`，这里显式设成 `'medium'`
// 以贴近 `VALUE_INTERPOLATION_BILINEAR`，但不可能逐像素一致 —— 预览只要形状对。

/** 和模组一致的图片根目录（相对页面 URL）。 */
export const IMAGE_DIR = './particleImages/';

/** 缓存：`路径@scaling` → ImageData 风格的 { width, height, data }。 */
const CACHE = new Map();

/** 清缓存（对应模组的 `clear-cache` 顺手清图像缓存那部分语义）。 */
export function clearImageCache() {
  CACHE.clear();
}

/**
 * 读一张图并缩放到 `scaling` 倍。
 *
 * 返回 Promise<{width, height, data: Uint8ClampedArray}>，`data` 是标准的
 * RGBA 连续数组（每像素 4 字节，行优先），可以直接按 `(row * width + col) * 4` 索引。
 *
 * 失败时抛 Error，调用方负责显示 —— 路径写错是常态，不该让整个页面挂掉。
 */
export async function readImage(path, scaling) {
  const key = `${path}@${scaling}`;
  const hit = CACHE.get(key);
  if (hit) return hit;

  if (!path) throw new Error('图像模式需要给出文件名，例如 heart16.png');

  const img = await loadImage(IMAGE_DIR + encodeURIComponent(path));
  // 与模组一致：`Math.max(1, (int)(w * scaling))`，`(int)` 是截断不是四舍五入。
  const dw = Math.max(1, Math.trunc(img.naturalWidth * scaling));
  const dh = Math.max(1, Math.trunc(img.naturalHeight * scaling));

  const canvas = document.createElement('canvas');
  canvas.width = dw;
  canvas.height = dh;
  const ctx = canvas.getContext('2d', { willReadFrequently: true });
  ctx.imageSmoothingEnabled = true;
  ctx.imageSmoothingQuality = 'medium';
  ctx.drawImage(img, 0, 0, dw, dh);

  const out = { width: dw, height: dh, data: ctx.getImageData(0, 0, dw, dh).data };
  CACHE.set(key, out);
  return out;
}

function loadImage(url) {
  return new Promise((resolve, reject) => {
    const img = new Image();
    // 同源加载，但设 anonymous 让 canvas 不会被污染（getImageData 才读得到像素）
    img.crossOrigin = 'anonymous';
    img.onload = () => resolve(img);
    img.onerror = () => reject(new Error(`读不到图片：${url}（放在项目根的 particleImages/ 下）`));
    img.src = url;
  });
}

/**
 * 从像素数组里取一个像素，归一化成 0..1 的四个 float。
 *
 * Java 侧 `getRGB(col,row)` 返回 ARGB int，然后逐通道 `/255f`；
 * 这里 `ImageData.data` 本来就是 RGBA 0..255，除以 255 即可，语义完全一致。
 */
export function pixelAt(image, col, row) {
  const i = (row * image.width + col) * 4;
  const d = image.data;
  return [d[i] / 255, d[i + 1] / 255, d[i + 2] / 255, d[i + 3] / 255];
}
