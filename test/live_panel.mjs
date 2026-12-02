// 实机对拍：把「改完到底对不对」从眼睛判断挪到一条命令上。
//
// 用法（客户端要先开着、进了世界，调试通道在 127.0.0.1:25580）：
//     node test/live_panel.mjs
//
// 没连上调试通道时**跳过**、退出码 0 —— 「没开游戏」不是失败，别让它挡住 CI。
// 连上了但断言不成立才是失败（退出码 1）。
//
// 为什么要有这个文件：复盘 §4 第 1 条说「判据只写在文档里」是反复出问题的一大来源。
// 以前每次验证都是临时写个 .tmp 脚本、跑完就散，下次再从头写一遍，也没人知道
// 「这条功能上次验到了哪一步」。这里把四类判据固定下来：
//   1. 面板九页没有压盖/贴边（`panel overlap` 是同一个判断的无头入口）
//   2. 环带绕轴转的时候粒子必须共面（PCA 第三主成分 ≈ 0）—— 差速 bug 的判据
//   3. 生成中心偏移改多少，质心就挪多少
//   4. /stats 的总颗数与 /groups 的逐组之和一致（组被漏算/漏清会在这里露）
//
// 会临时改面板参数，跑完按开跑前的 `panel export` 原文恢复。

const BASE = process.env.MC_DEBUG || 'http://127.0.0.1:25580';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function getJson(path) {
  const res = await fetch(BASE + path, { signal: AbortSignal.timeout(10000) });
  if (!res.ok) throw new Error(`${path} → HTTP ${res.status}`);
  return res.json();
}

async function getText(path) {
  const res = await fetch(BASE + path, { signal: AbortSignal.timeout(10000) });
  if (!res.ok) throw new Error(`${path} → HTTP ${res.status}`);
  return res.text();
}

/** 发一行指令并读回它产生的那几行聊天。`prefix` 为 true 时自动补 `particlex `。 */
async function cmd(text, { wait = 900, prefix = true } = {}) {
  const { chat } = await getJson('/stats');
  await fetch(BASE + '/cmd', {
    method: 'POST',
    body: prefix ? 'particlex ' + text : text,
    signal: AbortSignal.timeout(10000),
  });
  await sleep(wait);
  const data = await getJson('/chat?since=' + chat);
  return (data.lines || []).map((s) => s.replace(/\u00a7./g, ''));
}

const results = [];
function check(name, ok, detail) {
  results.push({ name, ok, detail });
  console.log(`${ok ? '✓' : '✗'} ${name}${detail ? ' —— ' + detail : ''}`);
}

/** 3x3 对称矩阵的特征值（Jacobi 旋转，够用且没有依赖）。 */
function eigenValues(m) {
  const a = m.map((row) => row.slice());
  for (let sweep = 0; sweep < 32; sweep++) {
    let off = 0;
    for (let i = 0; i < 3; i++) for (let j = i + 1; j < 3; j++) off += a[i][j] * a[i][j];
    if (off < 1e-12) break;
    for (let p = 0; p < 2; p++) {
      for (let q = p + 1; q < 3; q++) {
        if (Math.abs(a[p][q]) < 1e-14) continue;
        const theta = (a[q][q] - a[p][p]) / (2 * a[p][q]);
        const t = Math.sign(theta || 1) / (Math.abs(theta) + Math.sqrt(theta * theta + 1));
        const c = 1 / Math.sqrt(t * t + 1);
        const s = t * c;
        for (let k = 0; k < 3; k++) {
          const akp = a[k][p];
          const akq = a[k][q];
          a[k][p] = c * akp - s * akq;
          a[k][q] = s * akp + c * akq;
        }
        for (let k = 0; k < 3; k++) {
          const apk = a[p][k];
          const aqk = a[q][k];
          a[p][k] = c * apk - s * aqk;
          a[q][k] = s * apk + c * aqk;
        }
      }
    }
  }
  return [a[0][0], a[1][1], a[2][2]].sort((x, y) => x - y);
}

function centroid(points) {
  const c = [0, 0, 0];
  for (const p of points) for (let i = 0; i < 3; i++) c[i] += p[i];
  return c.map((v) => v / Math.max(1, points.length));
}

function covariance(points, center) {
  const m = [
    [0, 0, 0],
    [0, 0, 0],
    [0, 0, 0],
  ];
  for (const p of points) {
    const d = [p[0] - center[0], p[1] - center[1], p[2] - center[2]];
    for (let i = 0; i < 3; i++) for (let j = 0; j < 3; j++) m[i][j] += d[i] * d[j];
  }
  const n = Math.max(1, points.length);
  return m.map((row) => row.map((v) => v / n));
}

/** 从 `/engine` 的文本行里抠坐标。 */
function parsePoints(json) {
  const points = [];
  for (const line of json.lines || []) {
    const m = /pos=\(([-\d.eE+]+), ([-\d.eE+]+), ([-\d.eE+]+)\)/.exec(line);
    if (m) points.push([Number(m[1]), Number(m[2]), Number(m[3])]);
  }
  return points;
}

async function panelGroup() {
  // `panel export` 的那行形如 `参数：shape=… group=…`，组名从里面读，
  // 免得测试自己猜「现在铺到哪个组」。
  const lines = await cmd('panel export', { wait: 700 });
  const line = lines.find((l) => l.includes('group='));
  if (!line) return null;
  const m = /group=([^\s;]+)/.exec(line);
  return m ? m[1] : null;
}

/**
 * 统计口径抽查：`/stats` 的两个颗数各对各的通道，一条都不能漏；顺带核「方块拆了粒子还在」。
 *
 * <p>`/groups` 现在每行是 `组名\t颗数\t引擎\t归属[\t方块还在吗]`，引擎列可能是
 * `engine` / `old` / `old+engine`（同名组两边都有），所以按「不等于」筛，而不是按相等。
 *
 * <p>注意 `managed` 与 `engineParticles` 不是同一件事：前者是老通道（ParticleRunner），
 * 后者是自研引擎。拿它们互比永远不等，这个坑已经踩过一次。
 */
async function checkStats() {
  const text = await getText('/groups');
  const rows = text.split('\n').filter((l) => l.includes('\t')).map((l) => l.split('\t'));
  const engineSum = rows.filter((r) => r[2] !== 'old').reduce((acc, r) => acc + Number(r[1]), 0);
  const oldSum = rows.filter((r) => r[2] !== 'engine').reduce((acc, r) => acc + Number(r[1]), 0);
  const stats = await getJson('/stats');
  check('/stats 的引擎颗数 = /groups 里引擎组之和',
    Number(stats.engineParticles) === engineSum && engineSum > 0,
    `stats.engineParticles=${stats.engineParticles}，引擎组之和=${engineSum}`);
  check('/stats 的托管颗数 = /groups 里老通道组之和',
    Number(stats.managed) === oldSum,
    `stats.managed=${stats.managed}，老通道组之和=${oldSum}`);
  const orphans = rows.filter((r) => (r[4] || '') === '方块已没了');
  check('没有「方块拆了、粒子还在」的租约组', orphans.length === 0,
    orphans.length ? orphans.map((r) => r[0]).join('、') : '0 个');
}

async function main() {
  // 1) 通道探活
  try {
    const stats = await getJson('/stats');
    if (!stats.inWorld) {
      console.log('跳过：客户端开着但没进世界（inWorld=false）。');
      return 0;
    }
  } catch {
    console.log(`跳过：连不上调试通道 ${BASE}（客户端没在跑）。`);
    return 0;
  }

  const NAMES = ['造型', '力场', '外观', '表达式', '效果', '轨迹', '媒体', '存取', '库'];

  const before = await cmd('panel export', { wait: 700 });
  const saved = before.find((l) => l.includes('shape='));
  await cmd('panel', { wait: 1200 });
  // 开跑时停在哪一页 —— 跑完要放回去，否则用户回到面板会莫名其妙换了页
  const firstWidgets = (await cmd('panel widgets', { wait: 700 })).join(' ');
  const currentTabName = (firstWidgets.match(/▶\s*(\S+)/) || [])[1] || '';
  const savedTab = Math.max(0, NAMES.indexOf(currentTabName));

  // 2) 九页：每页都有控件、都没有压盖/贴边。
  //
  // 只在顶部查是不够的 —— 2026-12-02 用户报「库页最底下提示重叠两处」，
  // 而那时这条关是绿的：库页的「指令：…」那行在页面最末，滚到底才进可视区。
  // 所以每页查两次：顶上、以及滚到底之后。
  let pageFails = 0;
  for (let i = 0; i < NAMES.length; i++) {
    const tabOut = (await cmd('panel tab ' + i, { wait: 900 })).join(' ');
    const widgets = (await cmd('panel widgets', { wait: 700 })).join(' ');
    const count = /共 (\d+) 个/.exec(widgets);
    const topOverlap = (await cmd('panel overlap', { wait: 700 })).join(' ');
    const problems = [];
    if (!tabOut.includes('面板页：')) problems.push('切页失败');
    if (!count || Number(count[1]) === 0) problems.push('没有控件');
    if (!topOverlap.includes('这一页没有压盖')) problems.push('顶部：' + topOverlap.slice(0, 160));

    // 滚到底再查一遍。单次上限 400，多滚几次把长页滚穿。
    for (let k = 0; k < 4; k++) {
      await cmd('panel scroll 400', { wait: 250 });
    }
    const bottomOverlap = (await cmd('panel overlap', { wait: 700 })).join(' ');
    if (!bottomOverlap.includes('这一页没有压盖')) {
      problems.push('滚到底：' + bottomOverlap.slice(0, 160));
    }
    await cmd('panel scroll -400', { wait: 200 });
    await cmd('panel scroll -400', { wait: 200 });

    if (problems.length) {
      pageFails++;
      check(`第 ${i} 页（${NAMES[i]}）`, false, `控件 ${count ? count[1] : '?'} 个；${problems.join('；')}`);
    }
  }
  check('九页排版：顶部与滚到底都没有压盖/贴边', pageFails === 0, pageFails ? `${pageFails} 页不合格` : '9/9 两处都干净');

  // 3) 环带共面 + 4) 偏移生效 + 5) 总数口径（只在预览组里做，别碰世界的方块）
  const group = await panelGroup();
  if (!group || !group.startsWith('panel')) {
    check('环带共面 / 偏移生效', true, `跳过：当前写向 ${group || '未知组'}，不是面板预览组`);
    // 面板写向方块时不碰它，改用引擎自己铺一小团来验统计口径，跑完清掉。
    await cmd('engine ring 200 5', { wait: 1200 });
    await checkStats();
    await cmd('engine clear', { wait: 600 });
  } else {
    await cmd('panel tab 0', { wait: 900 });
    await cmd('panel params shape=ring;radius=8;count=500;spin=40;axis=1,0,0;offx=0;offy=0;offz=0', { wait: 1000 });
    await cmd('panel spawn', { wait: 1400 });
    const ring = parsePoints(await getJson(`/engine?group=${encodeURIComponent(group)}&limit=600`));
    if (ring.length < 100) {
      check('环带共面', false, `只取到 ${ring.length} 颗，铺不起来`);
      check('偏移生效', false, '同上');
    } else {
      const c = centroid(ring);
      const lam = eigenValues(covariance(ring, c));
      // 共面 = 最小特征值远小于最大特征值（eigenValues 返回升序）。
      // 差速 bug 的症状是「法向」那个特征值随时间长大，环摊成盘。
      const ratio = lam[0] / Math.max(1e-9, lam[2]);
      check('环带绕轴自转时共面（最小/最大特征值 ≈ 0）', ratio < 0.02,
        `${ring.length} 颗 λ=${lam.map((v) => v.toFixed(2)).join('/')} λmin/λmax=${ratio.toFixed(5)}`);
      await checkStats();

      await cmd('panel params offx=3;offy=1;offz=-2', { wait: 1000 });
      await cmd('panel spawn', { wait: 1400 });
      const moved = parsePoints(await getJson(`/engine?group=${encodeURIComponent(group)}&limit=600`));
      const c2 = centroid(moved);
      const d = [c2[0] - c[0], c2[1] - c[1], c2[2] - c[2]];
      const ok = Math.abs(d[0] - 3) < 0.3 && Math.abs(d[1] - 1) < 0.3 && Math.abs(d[2] + 2) < 0.3;
      check('生成中心偏移改多少、质心挪多少', ok,
        `Δ=(${d.map((v) => v.toFixed(2)).join(', ')}) 期望 (3.00, 1.00, -2.00)`);
      await cmd('panel params offx=0;offy=0;offz=0', { wait: 800 });
    }
  }

  // 6) 轨迹页归老通道：按「铺」出的必须是旧通道的粒子，不是引擎的
  await cmd('panel tab 5', { wait: 900 });
  await cmd('panel spawn', { wait: 1800 });
  const trackText = await getText('/groups');
  const trackRows = trackText.split('\n').filter((l) => l.includes('\t')).map((l) => l.split('\t'));
  const oldRow = trackRows.find((r) => r[0] === 'panel-cb');
  check('轨迹页按「铺」出的是老通道粒子（进 panel-cb，不是引擎的 panel）',
    Boolean(oldRow) && (oldRow[2] || '').includes('old'),
    oldRow ? `${oldRow[0]} ${oldRow[1]} 颗（${oldRow[2]}）` : '没看到 panel-cb 组');
  await checkStats();
  await cmd('panel tab ' + savedTab, { wait: 800 });

  // 恢复跑之前的面板参数
  if (saved) {
    await cmd('panel params ' + saved.replace(/^参数[：:]\s*/, ''), { wait: 800 });
  }

  const failed = results.filter((r) => !r.ok).length;
  console.log(`\n合计 ${results.length} 项：${results.length - failed} 通过${failed ? `，${failed} 失败` : '，全部通过'}`);
  return failed ? 1 : 0;
}

main().then(
  (code) => process.exit(code),
  (err) => {
    console.error('实机对拍异常：', err && err.message ? err.message : err);
    process.exit(1);
  },
);