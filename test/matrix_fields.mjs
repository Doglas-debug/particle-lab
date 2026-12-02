// 表达式的逐颗朝向矩阵（m00..m22）在 JS 侧的容器必须与 Java 一致。
//
// 为什么需要这道关：Java 那边 `CodeGen` 是**反射** `ParticleStruct.class.getFields()` 建字段表的，
// 加字段不用改任何一处；JS 这边字段表是手写的（`FIELDS` / `EXTRA_FIELDS`），漏一个的后果是
// `declare()` 把它当局部变量、`writeVar()` 也走局部槽 —— **不报错、不警告**，表达式照跑，
// 只是写进去的值下一个 tick 就没了。`m00..m22` 正是这样漏掉的：手册里写着可以逐颗转向，
// 网页侧写 `m00=cos(t)` 却毫无效果，谁也不会想到是字段表的问题。
//
// 两个容易改错的地方：
//  1. 不能把 m00..m22 塞进 `FIELDS` —— 那张表是 `test/case_gen.mjs` 的随机变量名来源与
//     对拍初值来源，动它等于把十万条用例一起改掉。所以单开 `MATRIX_FIELDS`。
//  2. 初值必须是**单位阵**，不能是 0。只写两三个分量的表达式（`m00=cos(t);m02=sin(t)`）
//     依赖其余对角是 1，全 0 会得到行列式 0（Java 那边按"这颗不转"处理，网页侧则直接没形）。

import { compileExpression, ParticleStruct } from '../src/engine/eval.js';

let fail = 0;
const chk = (cond, msg) => { if (!cond) { console.log('FAIL', msg); fail++; } else console.log('ok  ', msg); };

// 1) 默认单位阵
const p = new ParticleStruct();
chk(p.m00 === 1 && p.m11 === 1 && p.m22 === 1, '默认对角是 1');
chk(p.m01 === 0 && p.m02 === 0 && p.m20 === 0, '默认非对角是 0');

// 2) 写进字段而不是局部槽
const b = compileExpression('m00=0;m02=1;m20=0-1;m22=0');
b.invoke(p);
chk(p.m00 === 0 && p.m02 === 1, '写进字段（不是 __locals）');
chk(p.__locals.length === 0 || p.__locals.every(v => v === 0), '__locals 没被占用');
chk(JSON.stringify([p.m00, p.m02, p.m20, p.m22]) === '[0,1,-1,0]', '绕 Y 90° 的矩阵正确 ' + JSON.stringify([p.m00, p.m02, p.m20, p.m22]));

// 3) 跨 invoke 保留（tick 之间不丢）
p.t = 1;
b.invoke(p);
chk(p.m00 === 0 && p.m22 === 0, '第二次 invoke 后仍然保留');

// 4) 单独写一个分量不会把其余对角抹掉
const p2 = new ParticleStruct();
compileExpression('m11=0;m12=-1;m21=1;m22=0').invoke(p2);
chk(p2.m00 === 1, '没写的 m00 保持单位阵 1');
chk(p2.m11 === 0 && p2.m12 === -1 && p2.m21 === 1 && p2.m22 === 0, '绕 X 的矩阵正确');

// 5) 逐颗量可以进矩阵（m00=cos(dis)）
const p3 = new ParticleStruct();
p3.dis = 1.5;
compileExpression('m00=cos(dis)').invoke(p3);
chk(Math.abs(p3.m00 - Math.cos(1.5)) < 1e-12, 'm00=cos(dis) 逐颗生效: ' + p3.m00);

// 6) fast 快路径也要走字段（用较长表达式逼出 fastgen）
const p4 = new ParticleStruct();
const b4 = compileExpression('a1=sin(t);a2=cos(t);m00=a2;m02=a1;m20=0-a1;m22=a2;vx=a2*3');
p4.t = 0.7;
b4.invoke(p4);
chk(Math.abs(p4.m00 - Math.cos(0.7)) < 1e-12 && Math.abs(p4.m02 - Math.sin(0.7)) < 1e-12, '快路径下 m00/m02 正确 fast=' + (b4.fast !== undefined));
chk(p4.__locals.length <= 2, '__locals 只有 a1/a2 两个槽，矩阵没挤进去: ' + p4.__locals.length);

// 7) 九个分量都认得（不报 undefine var）
const p5 = new ParticleStruct();
try {
  compileExpression('m00=1;m01=0;m02=0;m10=0;m11=1;m12=0;m20=0;m21=0;m22=1').invoke(p5);
  chk(true, '九个分量全部可写');
} catch (e) {
  chk(false, '九个分量全部可写: ' + e.message);
}

console.log(fail === 0 ? '\n全部通过' : '\n失败 ' + fail + ' 条');
process.exitCode = fail === 0 ? 0 : 1;
