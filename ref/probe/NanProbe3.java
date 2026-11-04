public class NanProbe3 {
  static void p(String n, double d) { System.out.println(n + " -> " + Long.toHexString(Double.doubleToRawLongBits(d))); }
  static final double INF = Double.POSITIVE_INFINITY;
  public static void main(String[] a) {
    p("0.0/0.0", 0.0/0.0);
    p("-0.0/0.0", -0.0/0.0);
    p("0.0/-0.0", 0.0/-0.0);
    p("-0.0/-0.0", -0.0/-0.0);
    p("1.0/0.0", 1.0/0.0);
    p("-1.0/0.0", -1.0/0.0);
    p("0.0%0.0", 0.0%0.0);
    p("-0.0%0.0", -0.0%0.0);
    p("1.0%0.0", 1.0%0.0);
    p("-1.0%0.0", -1.0%0.0);
    p("INF-INF", INF-INF);
    p("INF+(-INF)", INF+(-INF));
    p("0.0*INF", 0.0*INF);
    p("-0.0*INF", -0.0*INF);
    p("INF/INF", INF/INF);
    p("-INF/INF", -INF/INF);
    p("INF%2", INF%2.0);
    p("Math.sqrt(-1)", Math.sqrt(-1));
    p("Math.log(-1)", Math.log(-1));
    p("Math.log(0)", Math.log(0));
    p("Math.acos(2)", Math.acos(2));
    p("Math.pow(-1,0.5)", Math.pow(-1,0.5));
    p("Math.pow(NaN,0)", Math.pow(0.0/0.0, 0));
    p("Math.cbrt(-1)", Math.cbrt(-1));
    p("Math.expm1(INF)", Math.expm1(INF));
    p("Math.log1p(-2)", Math.log1p(-2));
    p("Math.hypot(INF,NaN)", Math.hypot(INF, 0.0/0.0));
    p("Math.min(NaN,1)", Math.min(0.0/0.0, 1.0));
    p("Math.max(1,NaN)", Math.max(1.0, 0.0/0.0));
    p("Math.abs(0.0/0.0)", Math.abs(0.0/0.0));
    p("Math.signum(0.0/0.0)", Math.signum(0.0/0.0));
    p("Math.copySign(1,0.0/0.0)", Math.copySign(1.0, 0.0/0.0));
    p("Math.copySign(1,INF-INF)", Math.copySign(1.0, INF-INF));
    p("Double.NaN", Double.NaN);
  }
}
