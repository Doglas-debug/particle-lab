// 由 `mod/src/main/java/com/isgk/pc/expr/ExFunctions.java` 反射生成的方法表，
// 顺序即 `Class.getMethods()` 返回顺序（CodeGen 的重载打分同分时先出现者胜）。
//
// 类型码：I=int D=double F=float J=long A=int[][] B=double[][] Q=Quaterniond。
// MATH_METHODS 里只出现过 I/D/F/J，这里多了 A/B/Q —— 所以 java_math.js 的
// selectOverload 必须能处理这三种，否则 `rotate(1,2,3)` 依然选不出重载。
export const EX_METHODS = [
  ["scale","DDD","B"],
  ["identity","I","B"],
  ["rotate","DDD","B"],
  ["rotate","Q","B"],
  ["normalize","Q","Q"],
  ["lerpInt","DII","I"],
  ["rotateDeg","DDD","B"],
  ["cubicLerp","DDDDDDD","D"],
  ["translate","DDD","B"],
  ["e2q","DDD","Q"],
  ["invert","B","B"],
  ["slerp","DQQ","Q"],
  ["e2qd","DDD","Q"],
  ["lerp","DDD","D"],
  ["transpose","B","B"],
  ["transpose","A","A"],
  ["quadraticLerp","DDDDD","D"],
];

/** 所有能出现的返回类型码 → 语义。 */
export const EX_RETURN_KIND = {
  I: 10, D: 7, F: 7, J: 10, A: 12, B: 13, Q: 14,
};
