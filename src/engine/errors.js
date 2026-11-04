// Java 异常层次的 JS 复刻。
//
// 原版 Parser 用 `catch (RuntimeException e)` 做回溯，而 ArithmeticException、
// NumberFormatException 等都是 RuntimeException 的子类——所以 `1/0` 在常量折叠期抛出的
// 除零异常**会**被回溯逻辑吞掉，最终报的是通用错误
// "need matrix, function call, assign expression, var, number"。
// 如果 JS 侧把这些类做成互不相关的 Error 子类，这个行为就会消失，对拍立刻分叉。
//
// 所以整个引擎只认这一份定义：谁抛谁 import 同一个类。

export class RuntimeException extends Error {
  constructor(message) {
    super(message);
    this.name = 'RuntimeException';
  }
}

export class ArithmeticException extends RuntimeException {
  constructor(message) {
    super(message);
    this.name = 'ArithmeticException';
  }
}

/** java.lang.NumberFormatException（Integer.parseInt / Float.parseFloat 失败时抛）。 */
export class NumberFormatException extends RuntimeException {
  constructor(message) {
    super(message);
    this.name = 'NumberFormatException';
  }
}

/**
 * 复刻 `Integer.parseInt(String)`：不合法或超出 int32 范围都要抛，
 * 而不是像 JS 的 parseInt 那样静默截断/返回 NaN。
 */
export function javaParseInt(text) {
  if (!/^[+-]?\d+$/.test(text)) throw new NumberFormatException('For input string: "' + text + '"');
  const v = Number(text);
  if (v < -2147483648 || v > 2147483647) throw new NumberFormatException('For input string: "' + text + '"');
  return v | 0;
}

/**
 * 复刻 `Float.parseFloat(String)`：返回 float32 精度舍入后的 double。
 * 词法分析器只会产出"数字 + 至多一个小数点"，所以这里要判的非法情况只有
 * 孤立的 "."（`Float.parseFloat(".")` 抛 NumberFormatException）。
 * 溢出为 Infinity 是合法的，不抛。
 */
export function javaParseFloat(text) {
  // Java 接受的形态：数字串，或 数字[.数字]，允许前导/尾随小数点
  if (!/^(\d+\.?\d*|\.\d+)$/.test(text)) {
    throw new NumberFormatException('For input string: "' + text + '"');
  }
  const v = Number(text);
  if (Number.isNaN(v)) throw new NumberFormatException('For input string: "' + text + '"');
  // Java 的 Float.parseFloat 先转 float32 再提升为 double，精度损失必须保留：
  // 因此 0.1 变成 0.10000000149011612，而不是 0.1。
  return Math.fround(v);
}
