public class NanProbe2 {
  static void p(String n, double d) { System.out.println(n + " = " + d + "  bits=" + Long.toHexString(Double.doubleToRawLongBits(d))); }
  public static void main(String[] a) {
    double nan = Double.NaN;
    double q = 0.0 / 0.0;
    double s = Math.sqrt(-1);
    double l = Math.log(-1);
    double m = 7.85 % 0.0;
    double ac = Math.acos(2);
    double as = Math.asin(2);
    double pw = Math.pow(-1, 0.5);
    p("copySign(1,Double.NaN)", Math.copySign(1.0, nan));
    p("copySign(1,0/0)",        Math.copySign(1.0, q));
    p("copySign(1,sqrt(-1))",   Math.copySign(1.0, s));
    p("copySign(1,log(-1))",    Math.copySign(1.0, l));
    p("copySign(1,7.85%0)",     Math.copySign(1.0, m));
    p("copySign(1,acos(2))",    Math.copySign(1.0, ac));
    p("copySign(1,asin(2))",    Math.copySign(1.0, as));
    p("copySign(1,pow(-1,.5))", Math.copySign(1.0, pw));
    p("sqrt(-1)",s); p("log(-1)",l); p("acos(2)",ac); p("asin(2)",as); p("pow(-1,.5)",pw);
    p("copySign(1,-0.0)", Math.copySign(1.0, -0.0));
    p("copySign(-0.0,1)", Math.copySign(-0.0, 1.0));
    System.out.println("signum NaN bits = " + Long.toHexString(Double.doubleToRawLongBits(Math.signum(q))));
    System.out.println("abs(NaN) bits  = " + Long.toHexString(Double.doubleToRawLongBits(Math.abs(q))));
    System.out.println("ulp(NaN) = " + Math.ulp(q));
  }
}
