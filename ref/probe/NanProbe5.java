public class NanProbe5 {
  static double z, one = 1.0, inf = Double.POSITIVE_INFINITY, ninf = Double.NEGATIVE_INFINITY;
  static double q() { return z / z; }             // 运行期 NaN（x86 上是 fff8…）
  static void p(String n, double d) {
    System.out.println(String.format("%-26s %016x  %s", n, Double.doubleToRawLongBits(d), d));
  }
  static double h() { return 0.5; }
  public static void main(String[] a) {
    System.out.println("=== 运行期算术（输入来自字段，避免 javac 常量折叠）===");
    p("zero/zero", z / z);
    p("one/zero", one / z);
    p("-one/zero", -one / z);
    p("one%zero", one % z);
    p("-one%zero", -one % z);
    p("zero*inf", z * inf);
    p("inf-inf", inf - inf);
    p("inf+(-inf)", inf + ninf);
    p("inf/inf", inf / inf);
    p("inf%one", inf % one);
    p("nan+one", q() + one);
    p("nan*one", q() * one);
    p("nan/one", q() / one);
    p("nan-one", q() - one);
    p("one+nan", one + q());
    p("-(nan)", -(q()));
    p("nan^0", Math.pow(q(), 0));
    p("nan^nan", Math.pow(q(), q()));

    System.out.println("=== Math 库产生的新 NaN ===");
    p("sqrt(-one)", Math.sqrt(-one));
    p("log(-one)", Math.log(-one));
    p("log10(-one)", Math.log10(-one));
    p("log10(zero)", Math.log10(z));
    p("log(zero)", Math.log(z));
    p("acos(2)", Math.acos(2 * one));
    p("asin(2)", Math.asin(2 * one));
    p("pow(-one,.5)", Math.pow(-one, h()));
    p("pow(nan,1)", Math.pow(q(), one));
    p("cbrt(nan)", Math.cbrt(q()));
    p("expm1(inf)", Math.expm1(inf));
    p("log1p(-2)", Math.log1p(-2 * one));
    p("hypot(nan,one)", Math.hypot(q(), one));
    p("hypot(inf,nan)", Math.hypot(inf, q()));
    p("hypot(1,2)", Math.hypot(one, 2 * one));
    p("sinh(inf)", Math.sinh(inf));
    p("cosh(inf)", Math.cosh(inf));
    p("tanh(nan)", Math.tanh(q()));
    p("atan2(nan,0)", Math.atan2(q(), z));

    System.out.println("=== NaN 相关传播/筛选 ===");
    p("abs(nan)", Math.abs(q()));
    p("abs(-nan)", Math.abs(-(q())));
    p("signum(nan)", Math.signum(q()));
    p("min(nan,one)", Math.min(q(), one));
    p("max(one,nan)", Math.max(one, q()));
    p("min(-nan,one)", Math.min(-(q()), one));
    p("copySign(1,nan)", Math.copySign(one, q()));
    p("copySign(1,-nan)", Math.copySign(one, -(q())));
    p("copySign(-1,nan)", Math.copySign(-one, q()));
    p("copySign(1,abs(nan))", Math.copySign(one, Math.abs(q())));
    p("copySign(0,-0.0)", Math.copySign(z, -z));
    p("copySign(-0.0,1)", Math.copySign(-z, one));
    p("ceil(nan)", Math.ceil(q()));
    p("floor(nan)", Math.floor(q()));
    p("rint(nan)", Math.rint(q()));
    p("round(nan)", Math.round(q()));
    p("round(2.5)", Math.round(2.5 * one));
    p("round(-2.5)", Math.round(-2.5 * one));
    p("toRadians(nan)", Math.toRadians(q()));
    p("toDegrees(nan)", Math.toDegrees(q()));
    p("ulp(nan)", Math.ulp(q()));
    p("ulp(-nan)", Math.ulp(-(q())));
    p("IEEEremainder(1,0)", Math.IEEEremainder(one, z));
    p("scalb(1,nan)", Math.scalb(one, (int) q()));
  }
}
