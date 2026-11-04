public class NanProbe {
  static String h(double d) { return d + " => " + Long.toHexString(Double.doubleToRawLongBits(d)); }
  public static void main(String[] a) {
    double z = 0.0;
    System.out.println("0.0/0.0      " + h(z / z));
    System.out.println("7.85%0.0     " + h(7.85 % z));
    System.out.println("sqrt(-1)     " + h(Math.sqrt(-1)));
    System.out.println("log(-1)      " + h(Math.log(-1)));
    System.out.println("inf-inf      " + h(Double.POSITIVE_INFINITY - Double.POSITIVE_INFINITY));
    System.out.println("signum(0/0)  " + h(Math.signum(z / z)));
    System.out.println("copySign(1, 0.0/0.0) " + h(Math.copySign(1.0, z / z)));
    System.out.println("copySign(1, 7.85%0)  " + h(Math.copySign(1.0, 7.85 % z)));
    System.out.println("copySign(1, sqrt(-1))" + h(Math.copySign(1.0, Math.sqrt(-1))));
    System.out.println("NaN bits const       " + h(Double.NaN));
  }
}
