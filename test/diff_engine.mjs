// 表达式引擎差分对拍：JS 移植版 vs Java 原版（ref/）。
//
// 用法：
//   node test/diff_engine.mjs                 # 跑内置用例集
//   node test/diff_engine.mjs --random 100000 # 随机生成 N 条（默认 2000）
//   echo '...' | node test/diff_engine.mjs --stdin
//
// 协议与 ref/java/com/isgk/exparticle/ref/RefMain.java 完全一致：
//   输入每行  b64(expression) \t steps \t dt \t t0 \t "v0 v1 ... v24"
//   输出每行  OK \t ret \t "h0 ... h24"   或   ERR \t Class: message
//
// 比较规则（见 docs/编辑器架构.md §5）：
//   * NaN 与 NaN 视为相等，**不比较符号位与 payload**；
//   * ±0.0 严格区分（IEEE 754 明确规定，且会影响 1/x 与 copySign 的结果）；
//   * 其余情况逐位比较 raw bits；不一致再按 1e-9 相对误差复核，落在容差内记 TOLERATED；
//   * 错误用例必须错误串完全一致。
//
// 为什么 NaN 不比位：JVM 与 ECMAScript 都不规定 NaN 的符号位与 payload。实测同一台机器上
// Java 自己的 Math 方法就不一致——Math.ceil(NaN) 与 Math.floor(NaN) 返回 0xfff8…（负 NaN），
// 而 Math.rint(NaN)、Math.hypot(NaN,1)、Math.log1p(-2) 返回 0x7ff8…（正 NaN）；V8 侧
// Math.log(-1) 甚至返回 0x7ff0000000000001（带 payload 的 NaN）。把 NaN 的位模式当语义去
// 对齐，等于过拟合某一版 libm，且在升级 Node 或换 CPU 后会漂移。

import { spawn } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import fs from 'node:fs';

import { runCase, PROTOCOL_FIELDS } from '../src/engine/eval.js';
import { selectCaseExprs, generateRandomCases } from './case_gen.mjs';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const CPP = [
  '--add-opens', 'java.base/java.lang=ALL-UNNAMED',
  '-cp', [path.join(ROOT, 'ref', 'classes'), path.join(ROOT, 'ref', 'lib', 'asm.jar')].join(';'),
  'com.isgk.exparticle.ref.RefMain',
].join(' ');

/** 启动 Java 参考实现，返回 { ask(cases) -> Promise<string[]> }。 */
function startJava() {
  const child = spawn('java', [
    '--add-opens', 'java.base/java.lang=ALL-UNNAMED',
    '-cp', path.join(ROOT, 'ref', 'classes') + ';' + path.join(ROOT, 'ref', 'lib', 'asm.jar'),
    'com.isgk.exparticle.ref.RefMain',
  ], { stdio: ['pipe', 'pipe', 'pipe'] });

  const pending = [];
  let buf = '';
  child.stdout.setEncoding('utf8');
  child.stdout.on('data', (chunk) => {
    buf += chunk;
    let nl;
    while ((nl = buf.indexOf('\n')) >= 0) {
      const line = buf.slice(0, nl).replace(/\r$/, '');
      buf = buf.slice(nl + 1);
      const waiter = pending.shift();
      if (waiter) waiter(line);
    }
  });
  let stderr = '';
  child.stderr.setEncoding('utf8');
  child.stderr.on('data', (d) => { stderr += d; });
  child.on('exit', (code) => {
    while (pending.length) pending.shift()('ERR\tJavaExit: ' + code + ' ' + stderr.slice(0, 300));
  });

  return {
    ask(lines) {
      return new Promise((resolve, reject) => {
        const out = new Array(lines.length);
        let done = 0;
        for (let i = 0; i < lines.length; ++i) {
          pending.push((line) => {
            out[i] = line;
            if (++done === lines.length) resolve(out);
          });
        }
        child.stdin.write(lines.map((l) => l + '\n').join(''));
        setTimeout(() => reject(new Error('java timeout')), 60000).unref();
      });
    },
    close() { child.stdin.end(); child.kill(); },
  };
}

function b64(s) { return Buffer.from(s, 'utf8').toString('base64'); }

function encodeCase(c) {
  return [b64(c.expr), String(c.steps), String(c.dt), String(c.t0), c.init.join(' ')].join('\t');
}

function parseJavaLine(line) {
  const parts = line.split('\t');
  if (parts[0] === 'ERR') return { ok: false, error: parts.slice(1).join('\t') };
  const ret = Number(parts[1]);
  const fields = parts[2].trim() === '' ? [] : parts[2].trim().split(/\s+/).map((h) => hexToDouble(h));
  return { ok: true, ret, fields };
}

function hexToDouble(h) {
  const buf = Buffer.alloc(8);
  buf.writeBigUInt64BE(BigInt('0x' + h));
  return buf.readDoubleBE(0);
}

function doubleToHex(d) {
  const buf = Buffer.alloc(8);
  buf.writeDoubleBE(d, 0);
  return buf.readBigUInt64BE(0).toString(16);
}

/** 相对误差比较；两边都是 0 或都非有限且同号时视为相等。 */
/** NaN 与 NaN 相等（不看符号/payload）；其余走相对误差。 */
function sameNumber(a, b) {
  return a === b || (Number.isNaN(a) && Number.isNaN(b));
}

function closeEnough(a, b) {
  if (Object.is(a, b)) return true;
  if (Number.isNaN(a) && Number.isNaN(b)) return true;
  if (!Number.isFinite(a) || !Number.isFinite(b)) return false;
  const diff = Math.abs(a - b);
  if (diff === 0) return true;
  const scale = Math.max(Math.abs(a), Math.abs(b));
  return diff / scale <= 1e-9;
}

async function main() {
  const argv = process.argv.slice(2);
  let cases;
  if (argv.includes('--stdin')) {
    const text = fs.readFileSync(0, 'utf8');
    cases = text.trim().split('\n').filter(Boolean).map((line) => {
      const p = line.split('\t');
      return {
        expr: Buffer.from(p[0], 'base64').toString('utf8'),
        steps: Number(p[1]), dt: Number(p[2]), t0: Number(p[3]),
        init: p[4].trim().split(/\s+/).map(Number),
      };
    });
  } else {
    const nIdx = argv.indexOf('--random');
    const count = nIdx >= 0 ? Number(argv[nIdx + 1]) : 2000;
    cases = selectCaseExprs().concat(generateRandomCases(count));
  }

  const java = startJava();
  const lines = cases.map(encodeCase);
  const javaOut = await java.ask(lines);
  java.close();

  let pass = 0, tolerated = 0, failed = 0, errPass = 0, errFail = 0;
  const failures = [];
  for (let i = 0; i < cases.length; ++i) {
    const c = cases[i];
    const ref = parseJavaLine(javaOut[i]);
    const got = runCase(c.expr, c.steps, c.dt, c.t0, c.init);

    if (!ref.ok || !got.ok) {
      if (!ref.ok && !got.ok && ref.error === got.error) { ++errPass; ++pass; continue; }
      ++errFail; ++failed;
      if (failures.length < 20) {
        failures.push({
          expr: c.expr, kind: 'error-mismatch',
          java: ref.ok ? 'OK' : ref.error,
          js: got.ok ? 'OK' : got.error,
        });
      }
      continue;
    }

    if (ref.ret !== got.ret) {
      ++failed;
      if (failures.length < 20) failures.push({ expr: c.expr, kind: 'ret', java: ref.ret, js: got.ret });
      continue;
    }

    let exact = true, withinTol = true;
    for (let k = 0; k < ref.fields.length; ++k) {
      if (sameNumber(ref.fields[k], got.fields[k])) continue;
      exact = false;
      if (!closeEnough(ref.fields[k], got.fields[k])) {
        withinTol = false;
        if (failures.length < 20) {
          failures.push({
            expr: c.expr, kind: 'field:' + PROTOCOL_FIELDS[k],
            java: ref.fields[k], js: got.fields[k],
            javaHex: doubleToHex(ref.fields[k]), jsHex: doubleToHex(got.fields[k]),
          });
        }
        break;
      }
    }
    if (exact) { ++pass; continue; }
    if (withinTol) { ++tolerated; ++pass; continue; }
    ++failed;
  }

  const total = cases.length;
  console.log('='.repeat(72));
  console.log(`用例总数 ${total}`);
  console.log(`通过 ${pass}（其中按 1e-9 相对误差容忍 ${tolerated}，错误串一致 ${errPass}）`);
  console.log(`失败 ${failed}（错误串不一致 ${errFail}）`);
  if (failures.length) {
    console.log('-'.repeat(72));
    for (const f of failures) {
      console.log(`[${f.kind}] ${f.expr}`);
      console.log(`  java: ${f.java} ${f.javaHex ? '(' + f.javaHex + ')' : ''}`);
      console.log(`  js  : ${f.js} ${f.jsHex ? '(' + f.jsHex + ')' : ''}`);
    }
  }
  console.log('='.repeat(72));
  process.exitCode = failed === 0 ? 0 : 1;
}

main().catch((e) => {
  console.error(e);
  process.exitCode = 1;
});
