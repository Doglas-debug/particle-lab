// 从视频文件里取帧，供 `video` 命令铺成粒子。
//
// 模组侧用 jcodec 逐帧解码（mod/src/client/java/com/isgk/pc/client/command/VideoUtil.java），
// 播放逻辑是：**第一帧铺满粒子，之后每帧只改颜色，粒子全灭就停**。
//
// 网页端这里只做第一件事：把第一帧取出来铺点。理由不是做不到逐帧，而是——
//   - 逐帧要按 fps 定时 seek 并回主线程改色，和「仿真按 tick 推进」是两套时钟，
//     强行塞进现有 Simulation.step() 会让"重播/拖动时间轴"这些功能全部失真；
//   - 粒子铺好之后形状是静态的，颜色动画在预览里的信息量很低（真正要看动画去游戏里）。
// 所以这里明确只取第一帧，并在 UI 上说明，而不是假装支持了完整播放。

/** 视频文件的搜索路径，与模组侧 VideoUtil.VIDEO_DIR 一致。 */
export const VIDEO_DIR = './particleVideos/';

/** 与 ImageUtil 一样按 (路径, 缩放) 缓存，避免重复解码。 */
const CACHE = new Map();

/**
 * 取视频第一帧，缩放到 `scaling` 倍，返回像素数组（结构同 image_source.readImage）。
 *
 * @param {string} path    视频文件名
 * @param {number} scaling 缩放倍数
 * @returns {Promise<{width:number, height:number, data:Uint8ClampedArray}>}
 */
export async function readVideoFirstFrame(path, scaling) {
  const key = `${path}@${scaling}`;
  if (CACHE.has(key)) return CACHE.get(key);

  const url = VIDEO_DIR + encodeURIComponent(path);
  const video = document.createElement('video');
  video.crossOrigin = 'anonymous';
  video.muted = true;
  video.playsInline = true;
  video.preload = 'auto';
  video.src = url;

  // 必须等到 readyState >= HAVE_CURRENT_DATA(2) 才 drawImage。
  // 只等 loadedmetadata 是不够的 —— 那时元数据（宽高、时长）已就绪但**还没有解码出任何
  // 一帧**，drawImage 会画出一张全透明的图，取到的像素 alpha 全是 0，最后"0 个粒子"
  // 且不报错。这个坑实测踩过：12x12 的 canvas 上 opaque=0，而同一个视频手动等
  // loadeddata 后 32x32 全是像素。
  await new Promise((resolve, reject) => {
    const done = () => {
      if (video.readyState >= 2) resolve();
    };
    video.onloadeddata = done;
    video.oncanplay = done;
    video.onerror = () => reject(new Error(
      `读不到视频：${url}（放在项目根的 particleVideos/ 下；浏览器只认它能解码的格式，`
      + '通常是 MP4/H.264 或 WebM/VP9）',
    ));
    // 万一事件在绑定前就烧完了（缓存命中时可能发生），补一次同步检查。
    done();
  });

  // 明确 seek 到 0：部分浏览器解码后停在第一帧，但也有的停在最后一帧。
  if (video.currentTime !== 0) {
    await new Promise((resolve) => {
      video.onseeked = () => resolve();
      video.currentTime = 0;
    });
  }

  const dw = Math.max(1, Math.trunc((video.videoWidth || 1) * scaling));
  const dh = Math.max(1, Math.trunc((video.videoHeight || 1) * scaling));
  const canvas = document.createElement('canvas');
  canvas.width = dw;
  canvas.height = dh;
  const ctx = canvas.getContext('2d', { willReadFrequently: true });
  ctx.imageSmoothingQuality = 'medium';
  ctx.drawImage(video, 0, 0, dw, dh);
  const img = ctx.getImageData(0, 0, dw, dh);

  const result = { width: dw, height: dh, data: img.data };
  CACHE.set(key, result);
  return result;
}

/** 清缓存（调试用）。 */
export function clearVideoCache() {
  CACHE.clear();
}
