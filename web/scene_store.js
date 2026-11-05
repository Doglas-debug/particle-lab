// 场景的本地持久化：刷新页面不丢。
//
// 只存一份（「上次打开的工程」），不做工程列表。理由：这是随手做的编辑，
// 多工程管理要配一套命名、切换、删除的 UI，收益远小于成本；真要留多份，
// 导出 JSON 本来就是现成的。
//
// 存的是 `sceneToJSON()` 的文本而不是 Scene 对象：读取时统一走 `sceneFromJSON`，
// 于是「字段少了」「tick 是负数」「有条指令是 null」这些情况都由同一套宽容逻辑
// 兜住，不需要为持久化再写一份校验。
//
// 空场景不写盘而是删键：删光所有图层之后刷新还看到上次的空壳，会让人以为
// 保存坏了；键不存在就等于「没有存档」，语义更干净。

import { emptyScene, sceneFromJSON, sceneToJSON } from '../src/scene/scene.js';

export const STORAGE_KEY = 'particle-lab.scene.v1';

/**
 * 默认存储后端。
 *
 * 取不到就返回 null 而不是抛：无痕模式、被策略禁用的 iframe、纯 node 环境
 * 里 `localStorage` 可能不存在或一访问就抛 SecurityError，而编辑器的其它
 * 功能并不依赖持久化，不该因此整个打不开。
 */
export function defaultStorage() {
  try {
    const s = globalThis.localStorage;
    return s && typeof s.getItem === 'function' ? s : null;
  } catch (e) {
    return null;
  }
}

/** 存场景。空场景 = 删键。 */
export function saveScene(scene, storage = defaultStorage()) {
  if (!storage) return { ok: false, error: '当前环境没有 localStorage，场景不会被保存' };
  const hasContent = !!scene && Array.isArray(scene.layers) && scene.layers.length > 0;
  try {
    if (!hasContent) {
      storage.removeItem(STORAGE_KEY);
      return { ok: true, cleared: true };
    }
    storage.setItem(STORAGE_KEY, sceneToJSON(scene));
    return { ok: true, cleared: false };
  } catch (e) {
    // 配额满是最常见的失败（一个场景几百条指令也才几十 KB，但浏览器给
    // 每个源的配额可能被别的数据占掉了）。这里只回报，不重试、不清空——
    // 清空会把用户还能导出的内容先毁掉。
    return { ok: false, error: `保存失败：${e && e.message ? e.message : e}` };
  }
}

/** 读场景。没有存档、存档损坏、环境不支持，都返回一个空场景。 */
export function loadScene(storage = defaultStorage()) {
  if (!storage) return { scene: emptyScene(), restored: false };
  let text;
  try {
    text = storage.getItem(STORAGE_KEY);
  } catch (e) {
    return { scene: emptyScene(), restored: false, error: `读取存档失败：${e && e.message ? e.message : e}` };
  }
  if (!text) return { scene: emptyScene(), restored: false };

  try {
    const scene = sceneFromJSON(JSON.parse(text));
    if (scene.layers.length === 0) return { scene: emptyScene(), restored: false };
    return { scene, restored: true };
  } catch (e) {
    // 损坏的存档不自动删：用户可能还想把那段文本捞出来看看，而它就在
    // localStorage 里躺着。下次正常编辑时会被覆盖。
    return { scene: emptyScene(), restored: false, error: `存档损坏，已忽略：${e && e.message ? e.message : e}` };
  }
}

/** 手动清掉存档（工具栏的「清空场景」用）。 */
export function clearScene(storage = defaultStorage()) {
  if (!storage) return false;
  try {
    storage.removeItem(STORAGE_KEY);
    return true;
  } catch (e) {
    return false;
  }
}
