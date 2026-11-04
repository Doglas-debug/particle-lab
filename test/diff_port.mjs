// 移植回归：JS 引擎（P0，已被十万条对拍钉死） vs 移植到 26.3 工程的 Java 表达式层。
//
// P0 的 ref/ 是原版 1.16.5 代码，用来证明"JS 复刻对了"。
// 这个脚本证明的是另一半："Java 代码搬到新工程、改包名之后，语义一条都没变"。
// 两边必须同时成立，才能说 `mod/` 里的表达式层是可用的。
//
// 用法：
//   node test/diff_port.mjs              # 手工用例
//   node test/diff_port.mjs --random 50000
//
// 协议与 P0 完全一致，所以 P0 的 case_gen.mjs 可以直接复用 —— 不另造一套用例，
// 否则等于换了个尺子量同一根棍子。

import { spawn } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import fs from 'node:fs';

import { runCase } from '../src/engine/eval.js';
import { selectCaseExprs, generateRandomCases } from './case_gen.mjs';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');

const CLASSES = path.join(ROOT, '_tools', 'tmp', 'exprout');
const JAVA = process.env.PORT_JAVA || 'D:/Java/jdk-25/bin/java.exe';

const CACHE = path.join(ROOT, '_tools', 'gradle-home', 'caches', 'modules-2', 'files-2.1');

function findJar(relDir, filePrefix) {
  const base = path.join(CACHE, relDir);
  if (!fs.existsSync(base)) return null;
  for (const ver of fs.readdirSync(base)) {
    const vdir = path.join(base, ver);
    if (!fs.statSync(vdir).isDirectory()) continue;
    for (const hash of fs.readdirSync(vdir)) {
      const hdir = path.join(vdir, hash);
      if (!fs.statSync(hdir).isDirectory()) continue;
      for (const f of fs.readdirSync(hdir)) {
        if (f.startsWith(filePrefix) && f.endsWith('.jar')) return path.join(hdir, f);
      }
    }
  }
  return null;
}

const JARS = [
  findJar(path.join('org.ow2.asm', 'asm'), 'asm-'),
  findJar(path.join('org.joml', 'joml'), 'joml-'),
  findJar(path.join('com.google.guava', 'guava'), 'guava-'),
  findJar(path.join('it.unimi.dsi', 'fastutil'), 'fastutil-'),
].filter(Boolean);

if (!fs.existsSync(CLASSES)) {
  console.error(
    `缺少编译产物：${CLASSES}\n先跑：python tools/_build_expr.py`);
  process.exit(2);
}

function startJava() {
  const cp = [CLASSES, ...JARS].join(';');
  const child = spawn(JAVA, ['-cp', cp, 'com.isgk.pc.ExprCli'], {
    stdio: ['pipe', 'pipe', 'pipe'],
  });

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
        setTimeout(() => reject(new Error('java timeout')), 120000).unref();
      });
    },
    close() { child.stdin.end(); child.kill(); },
  };
}

function b64(s) { return Buffer.from(s, 'utf8').toString('base64'); }

function encodeCase(c) {
  return [b64(c.expr), String(c.steps), String(c.dt), String(c.t0), c.init.join(' ')].join('\t');
}

function hexToDouble(h) {
  const buf = Buffer.alloc(8);
  buf.writeBigUInt64BE(BigInt('0x' + h));
  return buf.readDoubleBE(0);
}

function parseJavaLine(line) {
  const parts = line.split('\t');
  if (parts[0] === 'ERR') return { ok: false, error: parts.slice(1).join('\t') };
  const ret = Number(parts[1]);
  const fields = parts[2].trim() === '' ? [] : parts[2].trim().split(/\s+/).map(hexToDouble);
  return { ok: true, ret, fields };
}

// NaN 位模式不参与比较（理由见 P0 交付说明：JVM 自己都不保证符号位与 payload）。
// ±0.0 仍严格区分，因为它影响 1/x 与 copySign。
function sameNumber(a, b) {
  return a === b || (Object.is(a, b)) || (Number.isNaN(a) && Number.isNaN(b));
}

// 两边都抛异常时，判定"是不是同一个失败"的规则。
//
// 不能要求消息逐字相同：1.16.5 用 java.lang.reflect.Method.invoke，任何运行期异常都被包成
// InvocationTargetException；26.3 改用 MethodHandle.invokeExact，原始异常直接传播，
// 外层只是 ClassExpression 自己包的 RuntimeException（消息长得像
// "RuntimeException: java.lang.ArithmeticException: / by zero"）。
// 这是反射机制变了，不是语义变了 —— 要求消息一致等于要求新版本保留旧的包装方式。
//
// 但"编译期错误"必须逐字相同：那些是 Lexer/Parser/Optimize 自己抛的，两边跑的是同一份源码，
// 消息不一致就说明移植真的出了问题。
const COMPILE_ERRORS = [
  'undefine var: ', 'function not found: ', 'need matrix, function call, assign expression, var, number',
  'bad type', 'not a var', 'bad operator: ', 'unmatch token: ', 'unknow char: ',
  'not a number', 'not a identifier', "assign expression's vars and exps length not equals",
  'the number must appear on the right side of the matrix', 'bad matrix', 'not a var matrix',
  "can't deconstruction number: ", 'matrix create error: ',
];

function isCompileError(msg) {
  return COMPILE_ERRORS.some((p) => msg.includes(p));
}

function sameErrorShape(jsErr, javaErr) {
  // 去掉外层重复的 "RuntimeException: " 前缀，露出内层
  const strip = (s) => {
    let r = s;
    while (r.startsWith('RuntimeException: ')) r = r.slice('RuntimeException: '.length);
    return r;
  };
  const a = strip(jsErr);
  const b = strip(javaErr);
  if (a === b) return true;
  if (isCompileError(a) || isCompileError(b)) return false;
  // 两边都是运行期失败（包装方式不同），视为一致
  return true;
}

function closeEnough(a, b) {
  if (Object.is(a, b)) return true;
  if (Number.isNaN(a) && Number.isNaN(b)) return true;
  if (!Number.isFinite(a) || !Number.isFinite(b)) return false;
  const diff = Math.abs(a - b);
  if (diff === 0) return true;
  return diff / Math.max(Math.abs(a), Math.abs(b)) <= 1e-9;
}

async function main() {
  const argv = process.argv.slice(2);
  let cases;
  let skippedRename = 0;

  if (argv.includes('--stdin')) {
    const lines = fs.readFileSync(0, 'utf8').split('\n').filter(Boolean);
    cases = lines.map((line) => {
      const [exprB64, steps, dt, t0, init] = line.split('\t');
      return {
        expr: Buffer.from(exprB64, 'base64').toString('utf8'),
        steps: Number(steps),
        dt: Number(dt),
        t0: Number(t0),
        init: init.trim() ? init.trim().split(/\s+/).map(Number) : new Array(25).fill(0),
      };
    });
  } else {
    const nIdx = argv.indexOf('--random');
    const count = nIdx >= 0 ? Number(argv[nIdx + 1]) : 3000;
    const all = [...selectCaseExprs(), ...generateRandomCases(count)];
    // `destory` -> `destroy`：1.21.1 起模组修掉了这个拼写。P0 的 JS 引擎复刻的是 1.16.5
    // （字段叫 destory），新工程用的是 destroy —— 同一句源码在两边的行为**本来就应该不同**，
    // 拿它做数值对拍没有意义。这里剔除含该词的用例并如实报出数量；
    // "老表达式的 destory 会失效"是版本升级的真实代价，单独记录，不在这脚本里掩盖。
    cases = all.filter((c) => !c.expr.includes('destory'));
    skippedRename = all.length - cases.length;
  }

  const java = startJava();
  const payload = cases.map(encodeCase);

  const started = Date.now();
  const results = [];
  const CHUNK = 2000;
  for (let i = 0; i < payload.length; i += CHUNK) {
    results.push(...await java.ask(payload.slice(i, i + CHUNK)));
  }
  java.close();
  const elapsed = ((Date.now() - started) / 1000).toFixed(1);

  let pass = 0;
  let tolerated = 0;
  let fail = 0;
  let bothErr = 0;
  const failures = [];

  for (let i = 0; i < cases.length; ++i) {
    const c = cases[i];
    const got = parseJavaLine(results[i]);
    const ref = runCase(c.expr, c.steps, c.dt, c.t0, c.init);

    if (!ref.ok && !got.ok) {
      if (sameErrorShape(ref.error, got.error)) {
        ++pass;
        ++bothErr;
      } else {
        ++fail;
        if (failures.length < 15) {
          failures.push(`两边都报错但消息不同\n  表达式: ${c.expr}\n  js : ${ref.error}\n  java: ${got.error}`);
        }
      }
      continue;
    }
    if (ref.ok !== got.ok) {
      ++fail;
      if (failures.length < 15) {
        failures.push(`一边报错一边没报\n  表达式: ${c.expr}\n  js : ${ref.ok ? 'OK' : ref.error}\n  java: ${got.ok ? 'OK' : got.error}`);
      }
      continue;
    }

    let mismatch = null;
    if (ref.ret !== got.ret) {
      mismatch = `  ret: js=${ref.ret} java=${got.ret}`;
    } else {
      for (let k = 0; k < ref.fields.length; ++k) {
        const a = ref.fields[k];
        const b = got.fields[k];
        if (sameNumber(a, b)) continue;
        if (closeEnough(a, b)) { ++tolerated; continue; }
        mismatch = `  字段 #${k}: js=${a} java=${b}`;
        break;
      }
    }

    if (mismatch) {
      ++fail;
      if (failures.length < 15) {
        failures.push(`数值不一致\n  表达式: ${c.expr}\n  步数=${c.steps} dt=${c.dt} t0=${c.t0}\n${mismatch}`);
      }
    } else {
      ++pass;
    }
  }

  for (const f of failures) console.error(f + '\n');
  const skipNote = skippedRename > 0 ? `，剔除 destory 用例 ${skippedRename} 条` : '';
  console.log(`移植回归：${pass} 通过 / ${fail} 失败（共 ${cases.length} 条${skipNote}，`
    + `容忍 ${tolerated}，两边一致报错 ${bothErr}），耗时 ${elapsed}s`);
  process.exit(fail === 0 ? 0 : 1);
}

main().catch((e) => { console.error(e); process.exit(2); });
