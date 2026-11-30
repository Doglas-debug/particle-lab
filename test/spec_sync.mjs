// 命令表是不是还跟源码对得上。
//
// `src/command/spec.generated.json` 不是手写的：`tools/extract_cmd_spec.py` 会把
// `ParticleLabCommand.build()` 真的执行一遍再导出来。问题是「重跑一次提取器」这件事
// 没人记得做——2026-11-30 之前它就静默坏着，只吐出 38 条分支（panel / lease / cap /
// engine 全部缺席），而网页侧照旧解析，症状只是「这些命令在编辑器里显示未实现」。
//
// 所以把「重新提取一遍，和仓库里那份逐字节比」做成一道关：模组改了命令但忘了重跑，
// 这里会红，并让人去跑 `python tools/extract_cmd_spec.py`。

import { spawnSync } from 'node:child_process';
import path from 'node:path';

const ROOT = path.resolve(import.meta.dirname, '..');
const res = spawnSync('python', ['tools/extract_cmd_spec.py', '--check'], {
  cwd: ROOT,
  encoding: 'utf8',
  env: { ...process.env, PYTHONIOENCODING: 'utf-8' },
});

if (res.error) {
  console.error('跑不动提取器：' + res.error.message + '（本机需要 python 在 PATH 里）');
  process.exit(1);
}

const out = (res.stdout || '').trim();
const err = (res.stderr || '').trim();
if (res.status !== 0) {
  if (out) console.error(out);
  if (err) console.error(err);
  process.exit(res.status ?? 1);
}

console.log(out || '命令表与源码一致');