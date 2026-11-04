public class NanProbe4 {
  static void p(String n, double d) { System.out.println(n + " -> " + Long.toHexString(Double.doubleToRawLongBits(d))); }
  static double z; static double one = 1.0;
  public static void main(String[] a) {
    z = Double.parseDouble(System.getProperty("zz", "0"));
    double zero = z;
    p("zero/zero          ", zero / zero);
    p("one/zero           ", one / zero);
    p("-one/zero          ", -one / zero);
    p("one%zero           ", one % zero);
    p("zero*INF           ", zero * Double.POSITIVE_INFINITY);
    p("INF-INF            ", Double.POSITIVE_INFINITY - Double.POSITIVE_INFINITY);
    p("sqrt(-one)         ", Math.sqrt(-one));
    p("log(-one)          ", Math.log(-one));
    p("log(zero)          ", Math.log(zero));
    p("acos(2)            ", Math.acos(2 * one));
    p("asin(2)            ", Math.asin(2 * one));
    p("pow(-one,0.5)      ", Math.pow(-one, 0.5));
    p("pow(-one,3)        ", Math.pow(-one, 3));
    p("nan+one            ", (zero/zero) + one);
    p("nan*one            ", (zero/zero) * one);
    p("abs(nan)           ", Math.abs(zero/zero));
    p("-nan (negated)     ", -(zero/zero));
    p("signum(nan)        ", Math.signum(zero/zero));
    p("min(nan,one)       ", Math.min(zero/zero, one));
    p("max(one,nan)       ", Math.max(one, zero/zero));
    p("copySign(1,nan)    ", Math.copySign(one, zero/zero));
    p("copySign(1,sqrt-1) ", Math.copySign(one, Math.sqrt(-one)));
    p("copySign(1,abs(nan))", Math.copySign(one, Math.abs(zero/zero)));
    p("hypot(nan,one)     ", Math.hypot(zero/zero, one));
    p("hypot(INF,nan)     ", Math.hypot(Double.POSITIVE_INFINITY, zero/zero));
    p("cbrt(nan)          ", Math.cbrt(zero/zero));
    p("ceil(nan)          ", Math.ceil(zero/zero));
    p("round(nan)         ", Math.round(zero/zero));
    p("toRadians(nan)     ", Math.toRadians(zero/zero));
    p("exp(nan)           ", Math.exp(zero/zero));
    p("floorMod(1,0)      ", Math.floorMod(1, (int)zero));
  }
}
