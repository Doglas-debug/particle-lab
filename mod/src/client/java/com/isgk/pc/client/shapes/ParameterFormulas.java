package com.isgk.pc.client.shapes;

import java.util.ArrayList;
import java.util.List;

import static com.isgk.pc.client.shapes.ParameterShapes.Body;
import static com.isgk.pc.client.shapes.ParameterShapes.P;
import static com.isgk.pc.client.shapes.ParameterShapes.spinRotationLines;
import static com.isgk.pc.client.shapes.ShapeText.Quantized;
import static com.isgk.pc.client.shapes.ShapeText.fmt;
import static com.isgk.pc.client.shapes.ShapeText.gridFit;
import static com.isgk.pc.client.shapes.ShapeText.quantizedPoints;
import static com.isgk.pc.client.shapes.ShapeText.seqCount;
import static com.isgk.pc.client.shapes.ShapeText.seqIndex;

/**
 * 十八个形状各自的「参数 → 表达式」。
 *
 * <p>每个方法只做一件事：把参数代进公式，得到一段按序号算出坐标的表达式和一个步长。
 * 外面怎么包成指令（颜色、速度、朝向、流光）不归这里管，见 {@link ParameterShapes#cmd}。
 *
 * <p>表达式里的每一句都是照着 {@code web/shapes.js} 抄的，包括乘除的先后顺序 ——
 * 写成 {@code a*b*c} 还是 {@code a*(b*c)}，末位会不一样，印到六位小数就可能差一个数。
 * 改这里之前先看 JS 那边，改完跑 {@code test/diff_cb_shapes.mjs}。
 */
final class ParameterFormulas {
    private ParameterFormulas() {
    }

    static Body build(int shape, P p) {
        return switch (shape) {
            case 0 -> sphere(p);
            case 1 -> shell(p);
            case 2 -> cylinder(p);
            case 3 -> torus(p);
            case 4 -> helix(p);
            case 5 -> heart(p);
            case 6 -> rose(p);
            case 7 -> cube(p);
            case 8 -> pyramid(p);
            case 9 -> wave(p);
            case 10 -> galaxy(p);
            case 11 -> spiral(p);
            case 12 -> vshape(p);
            case 13 -> chaos(p);
            case 14 -> lightarm(p);
            case 15 -> circle(p);
            case 16 -> polygon(p);
            case 17 -> sine(p);
            default -> throw new IllegalArgumentException("没有这个形状：" + shape);
        };
    }

    // ---------------------------------------------------------------- 球面 / 球壳
    private static Body sphere(P p) {
        Body b = new Body("polar-parameter");
        String r = fmt(p.n("radius"));
        String fill = p.s("fill");
        String fillExpr = "";
        if (fill.equals("volume") || fill.equals("dense") || fill.equals("shell")) {
            String key = "a=sin(t*127.1+3.7)*43758.5453;a=a-floor(a);";
            if (fill.equals("volume")) {
                fillExpr = key + "dis=" + r + "*pow(a,0.333333)";
            } else if (fill.equals("dense")) {
                fillExpr = key + "dis=" + r + "*sqrt(a)";
            } else {
                fillExpr = key + "dis=" + r + "*(0.7+0.3*a)";
            }
        }
        String dis = fillExpr.isEmpty() ? "dis=" + r : fillExpr;

        switch (p.s("dist")) {
            case "fibonacci" -> {
                Quantized q = quantizedPoints(p.n("count"));
                b.expr = seqIndex(q.intervals()) + "s2=asin(1-2*(k+0.5)*1.0/" + (q.intervals() + 1) + ");"
                        + "s1=k*2*PI*0.3819660112501051;" + dis;
                b.step = q.step();
            }
            case "grid" -> {
                int rows = (int) Math.max(2, Math.round(Math.sqrt(p.n("count") / 2)));
                b.expr = "u=t;row=floor(min(u*" + rows + "," + (rows - 1) + "));f=u*" + rows + "-row;"
                        + "s2=asin(2*(row+0.5)/" + rows + "-1);s1=f*2*PI;" + dis;
                b.step = quantizedPoints(p.n("count")).step();
            }
            case "random" -> {
                b.expr = "u=t;h1=sin(u*127.1+3.7)*43758.5453;a1=h1-floor(h1);"
                        + "h2=sin(u*311.7+9.1)*43758.5453;a2=h2-floor(h2);"
                        + "s2=asin(2*a1-1);s1=a2*2*PI;" + dis;
                b.step = quantizedPoints(p.n("count")).step();
            }
            default -> {
                b.expr = "u=t;s2=asin(2*u-1);s1=u*2*PI*" + fmt(p.n("turns")) + ";" + dis;
                b.step = quantizedPoints(p.n("count")).step();
            }
        }
        b.points = seqCount(b.step);
        return b;
    }

    private static Body shell(P p) {
        Body b = new Body("polar-parameter");
        Quantized q = quantizedPoints(p.n("count"));
        b.expr = seqIndex(q.intervals())
                + "s2=asin(1-2*(k+0.5)*1.0/" + (q.intervals() + 1) + ");"
                + "s1=k*2*PI*0.3819660112501051;"
                + "h3=sin(k*73.3+5.9)*43758.5453;a3=h3-floor(h3);"
                + "dis=" + fmt(p.n("radius")) + "+(a3-0.5)*" + fmt(p.n("thick"));
        b.step = q.step();
        b.points = seqCount(b.step);
        return b;
    }

    // ---------------------------------------------------------------- 圆柱 / 圆环面 / 螺旋线
    private static Body cylinder(P p) {
        Body b = new Body("parameter");
        int rows = (int) Math.max(2, Math.round(p.n("rings")));
        Quantized q = quantizedPoints(p.n("count"));
        int intervals = q.intervals();
        int total = intervals + 1;
        int lay = (int) Math.max(2, Math.min(rows, Math.floor(total / 2.0)));
        int n0 = (int) Math.max(2, Math.floor((double) total / lay));
        int cells = n0 * lay;
        b.expr = seqIndex(intervals)
                + "q=floor(k*" + cells + "*1.0/" + total + ");"
                + "row=floor(q*1.0/" + n0 + ");n=q-row*" + n0 + ";"
                + "a=(n+0.5)*2*PI/" + n0 + "+row*" + fmt((2 * Math.PI * p.n("twist")) / lay) + ";"
                + "y=" + fmt(p.n("height")) + "*(row*1.0/" + (lay - 1) + "-0.5);"
                + "x=" + fmt(p.n("radius")) + "*cos(a);z=" + fmt(p.n("radius")) + "*sin(a)";
        b.step = q.step();
        b.points = seqCount(b.step);
        return b;
    }

    private static Body torus(P p) {
        Body b = new Body("parameter");
        String r = fmt(p.n("radius"));
        String t = fmt(p.n("tube"));
        Quantized q = quantizedPoints(p.n("count"));
        String ring = "x=(" + r + "+" + t + "*cos(b))*cos(a);"
                + "y=" + t + "*sin(b);"
                + "z=(" + r + "+" + t + "*cos(b))*sin(a)";
        if (p.s("mode").equals("wire")) {
            b.expr = "u=t;a=u*2*PI*" + fmt(p.n("turnsU")) + ";b=u*2*PI*" + fmt(p.n("turnsV")) + ";" + ring;
        } else {
            int total = q.intervals() + 1;
            ShapeText.Grid g = gridFit(total, 1, 1);
            int n0 = g.cols();
            int lay = g.rows();
            int cells = g.cells();
            b.expr = seqIndex(q.intervals())
                    + "q=floor(k*" + cells + "*1.0/" + total + ");"
                    + "row=floor(q*1.0/" + n0 + ");n=q-row*" + n0 + ";"
                    + "a=(n+0.5)*2*PI/" + n0 + ";b=(row+0.5)*1.0/" + lay + "*2*PI;"
                    + ring;
        }
        b.step = q.step();
        b.points = seqCount(b.step);
        return b;
    }

    private static Body helix(P p) {
        Body b = new Body("parameter");
        int strands = (int) Math.max(1, Math.round(p.n("strands")));
        double thick = p.n("thick");
        Quantized q = quantizedPoints(p.n("count"));
        int perStrand = (int) Math.max(1, Math.round((q.intervals() + 1) / (double) strands));
        if (strands == 1 && thick <= 0) {
            b.expr = seqIndex(q.intervals()) + "u=k*1.0/" + q.intervals() + ";a=u*2*PI*" + fmt(p.n("turns")) + ";"
                    + "x=" + fmt(p.n("radius")) + "*cos(a);y=(u-0.5)*" + fmt(p.n("height")) + ";"
                    + "z=" + fmt(p.n("radius")) + "*sin(a)";
        } else {
            b.expr = seqIndex(q.intervals())
                    + "st=floor(min(k*1.0/" + perStrand + "," + (strands - 1) + "));"
                    + "f=(k-st*" + perStrand + "+0.5)*1.0/" + perStrand + ";"
                    + "a=f*2*PI*" + fmt(p.n("turns")) + "+st*2*PI/" + strands + ";"
                    + "h1=sin(k*127.1+3.7)*43758.5453;a1=h1-floor(h1);"
                    + "rad=" + fmt(p.n("radius")) + "+(a1-0.5)*" + fmt(thick) + ";"
                    + "x=rad*cos(a);y=(f-0.5)*" + fmt(p.n("height")) + ";z=rad*sin(a)";
        }
        b.step = q.step();
        b.points = seqCount(b.step);
        return b;
    }

    // ---------------------------------------------------------------- 心形 / 玫瑰线
    private static Body heart(P p) {
        Body b = new Body("parameter");
        double scale = p.n("size") / 16;
        int n = (int) Math.max(2, Math.round(p.n("plump")));
        boolean flat = p.n("depth") * p.n("size") < 0.01;
        Quantized q = quantizedPoints(p.n("count"));
        int intervals = q.intervals();
        int points = intervals + 1;
        // 点数多时按层铺：li 是层号，每层沿心形轮廓转一圈，各层的轮廓大小不同
        int laps = flat ? 1 : (int) Math.max(6, Math.round(Math.sqrt(points / 6.0)));
        int ring = (int) Math.max(8, Math.ceil(points / (double) laps));
        int lay = (int) Math.max(1, Math.ceil(points / (double) ring));
        b.expr = seqIndex(intervals)
                + "li=floor(k*1.0/" + ring + ");ri=k-li*" + ring + ";"
                + "f=(ri+0.5)*1.0/" + ring + ";"
                + "s=(li+0.5)*2.0/" + lay + "-1;q=2*PI*f;"
                + "c=pow(max(1-pow(abs(s)," + n + "),0),1.0/" + n + ");"
                + "xf=13.9613*sin(q)+0.5216*sin(2*q)-1.9996*sin(3*q)-0.4799*sin(4*q)-0.2358*sin(5*q)+0.0075*sin(6*q);"
                + "yf=0.7409+12.3587*cos(q)-3.0416*cos(2*q)-1.217*cos(3*q)-1.6711*cos(4*q)-0.0856*cos(5*q)-0.5616*cos(6*q);"
                + "x=" + fmt(scale) + "*c*xf;y=" + fmt(scale) + "*c*yf;"
                + "z=" + fmt(p.n("depth") * p.n("size")) + "*s";
        b.step = q.step();
        b.points = seqCount(b.step);
        return b;
    }

    private static Body rose(P p) {
        Body b = new Body("parameter");
        Quantized q = quantizedPoints(p.n("count"));
        double turns = q.intervals() * 2 * Math.PI * 0.3819660112501051;
        double base = Math.min(0.9, Math.max(0, p.n("base")));
        b.expr = "u=t;rho=sqrt(u);th=u*" + fmt(turns) + ";"
                + "lobe=abs(cos(" + fmt(p.n("petals")) + "*th));"
                + "rr=" + fmt(p.n("radius")) + "*rho*(" + fmt(base) + "+" + fmt(1 - base) + "*lobe);"
                + "x=rr*cos(th);z=rr*sin(th);"
                + "y=" + fmt(p.n("height")) + "*rho*rho*lobe";
        b.step = q.step();
        b.points = seqCount(b.step);
        return b;
    }

    // ---------------------------------------------------------------- 立方体 / 四棱锥
    private static Body cube(P p) {
        Body b = new Body("parameter");
        String dist = p.s("dist");
        Quantized q = quantizedPoints(p.n("count"));
        int intervals = q.intervals();
        String h = fmt(p.n("half"));
        if (dist.equals("edge") || dist.equals("both")) {
            // 把十二条棱首尾接成一条线，序号落在哪里就在哪条棱上
            b.expr = seqIndex(intervals)
                    + "e=min(floor(k*12*1.0/" + (intervals + 1) + "),11);"
                    + "f=min(max(k*12*1.0/" + (intervals + 1) + "-e,0),1);"
                    + "ax=floor(e*0.25);m=e-ax*4;u=m-2*floor(m*0.5);v=floor(m*0.5);"
                    + "pp=(2*f-1)*" + h + ";qq=(2*u-1)*" + h + ";rr=(2*v-1)*" + h + ";"
                    + "X0=(ax<1);Y0=(ax>0)*(ax<2);Z0=(ax>1);"
                    + "x=X0*pp+(1-X0)*qq;"
                    + "y=Y0*pp+(1-Y0)*(X0*qq+Z0*rr);"
                    + "z=Z0*pp+(1-Z0)*rr";
            b.edgeR = p.n("half");
        } else {
            int total = intervals + 1;
            int r = (int) Math.max(4, Math.floor(Math.sqrt(total / 6.0)));
            int perFace = r * r;
            int cells = 6 * perFace;
            String inv = "1.0/" + r;
            b.expr = seqIndex(intervals)
                    + "q=floor(k*" + cells + "*1.0/" + (intervals + 1) + ");fa=floor(q*1.0/" + perFace + ");m=q-fa*"
                    + perFace + ";"
                    + "ro=floor(m*1.0/" + r + ");cc=m-ro*" + r + ";"
                    + "a=(2*(cc+0.5)*" + inv + "-1)*" + h + ";"
                    + "b=(2*(ro+0.5)*" + inv + "-1)*" + h + ";"
                    + "ax=floor(fa*0.5);sg=1-2*(fa-2*ax);"
                    + "e0=(ax<1);e2=(ax>1);e1=1-e0-e2;"
                    + "x=e0*sg*" + h + "+(e1+e2)*a;"
                    + "y=e1*sg*" + h + "+e0*a+e2*b;"
                    + "z=e2*sg*" + h + "+(e0+e1)*b";
        }
        b.step = q.step();
        b.points = seqCount(b.step);
        return b;
    }

    private static Body pyramid(P p) {
        Body b = new Body("parameter");
        double rv = p.n("radius");
        double height = p.n("height");
        double bottom = height / 4;
        double top = (3 * height) / 4;
        double s3 = Math.sqrt(3) / 2;
        Quantized q = quantizedPoints(p.n("count"));
        int intervals = q.intervals();
        int perFaceMax = (int) Math.floor((intervals + 1) / 4.0);
        // 第 d 层三角形有 (d+1)(d+2)/2 个点：从想要的数量倒推出层数
        int d = (int) Math.max(4, Math.floor((-3 + Math.sqrt(1 + 8 * perFaceMax)) / 2));
        int t = ((d + 1) * (d + 2)) / 2;
        int cells = 4 * t;
        b.expr = seqIndex(intervals)
                + "i=floor(k*" + cells + "*1.0/" + (intervals + 1) + ");fa=floor(min(i*1.0/" + t + ",3));m=i-fa*"
                + t + ";"
                + "ro=floor(min((sqrt(8*m+1.0001)-1)*0.5+0.000001," + d + "));"
                + "cc=m-ro*(ro+1)*0.5;"
                + "y1=(ro+0.5)*1.0/" + (d + 1) + ";y2=(cc+0.5)/(ro+1);"
                + "w0=1-y1;w1=y1*(1-y2);w2=y1*y2;sd=(fa<3);"
                + "xs=w1*" + fmt(rv) + "-w2*" + fmt(rv / 2) + ";"
                + "ys=w0*" + fmt(top) + "-" + fmt(bottom) + "*(w1+w2);"
                + "zs=w2*" + fmt(rv * s3) + ";"
                + "xb=w0*" + fmt(rv) + "+w1*" + fmt(-rv / 2) + "+w2*" + fmt(-rv / 2) + ";"
                + "zb=w1*" + fmt(rv * s3) + "+w2*" + fmt(-rv * s3) + ";"
                + "px=sd*xs+(1-sd)*xb;py=sd*ys+(1-sd)*" + fmt(-bottom) + ";pz=sd*zs+(1-sd)*zb;"
                + "ps=fa*" + fmt((2 * Math.PI) / 3) + ";"
                + "x=px*cos(ps)-pz*sin(ps);y=py;z=px*sin(ps)+pz*cos(ps)";
        b.step = q.step();
        b.points = seqCount(b.step);
        return b;
    }

    // ---------------------------------------------------------------- 波纹面（按条件筛格点）
    private static Body wave(P p) {
        Body b = new Body("conditional");
        double radius = p.n("radius");
        double count = p.n("count");
        double amp = p.n("amp");
        double flow = p.n("flow");
        double step = (2 * radius) / count;
        double k = (2 * Math.PI) / p.n("wavelength");
        double a2 = amp * 0.55 * p.n("cross");
        double a3 = amp * 0.30 * p.n("ripple");
        double k2 = k * 1.7;
        double k3 = k * 2.6;

        double f1 = flow;
        String hStatic = waveHeight(p, amp, k, a2, a3, k2, k3, f1, "0");
        String hNow = waveHeight(p, amp, k, a2, a3, k2, k3, f1, "t");
        String hNext = waveHeight(p, amp, k, a2, a3, k2, k3, f1, "(t+1)");

        double jitter = p.n("jitter");
        String jitterLine = jitter > 0
                ? fmt(amp * 0.16 * jitter) + "*(sin(x*41.3+z*27.7)*43758.5453-floor(sin(x*41.3+z*27.7)*43758.5453)-0.5)"
                : "";
        String th = fmt(step * 0.85 + (jitter > 0 ? amp * 0.16 * jitter * 0.5 : 0));
        b.expr = "h0=" + waveWith(hStatic, jitterLine) + ";abs(y-h0)<" + th;
        if (flow > 0) {
            b.speedExtra = "h0=" + waveWith(hNow, jitterLine) + ";h1=" + waveWith(hNext, jitterLine)
                    + ";vy=vy+(h1-h0)";
        }
        b.step = step;
        b.rx = radius;
        b.ry = amp * (1 + 0.55 * p.n("cross") + 0.30 * p.n("ripple")) + step * 0.85
                + (jitter > 0 ? amp * 0.16 * jitter * 0.5 : 0);
        b.rz = radius;
        return b;
    }

    private static String waveHeight(P p, double amp, double k, double a2, double a3, double k2, double k3,
            double flow, String at) {
        String e = "sin(x*" + fmt(k) + "+" + at + "*" + fmt(flow) + ")";
        if (a2 > 0) {
            e += "+" + fmt(0.55 * p.n("cross")) + "*sin((x*0.62+z*0.78)*" + fmt(k2) + "+" + at + "*"
                    + fmt(flow * 1.3) + ")";
        }
        if (a3 > 0) {
            e += "+" + fmt(0.30 * p.n("ripple")) + "*sin((x*0.34-z*0.94)*" + fmt(k3) + "+" + at + "*"
                    + fmt(flow * 2.1) + ")";
        }
        return fmt(amp) + "*(" + e + ")";
    }

    private static String waveWith(String height, String jitterLine) {
        return jitterLine.isEmpty() ? height : height + "+" + jitterLine;
    }

    // ---------------------------------------------------------------- 星系 / 银河旋臂 / 光的旋臂
    private static Body galaxy(P p) {
        Body b = new Body("polar-parameter");
        int arms = (int) Math.max(1, Math.round(p.n("arms")));
        Quantized q = quantizedPoints(p.n("count"));
        int perArm = (int) Math.max(1, Math.round((q.intervals() + 1) / (double) arms));
        b.expr = seqIndex(q.intervals())
                + "arm=floor(min(k*1.0/" + perArm + "," + (arms - 1) + "));"
                + "u=(k-arm*" + perArm + "+0.5)*1.0/" + perArm + ";"
                + "s1=arm*2*PI/" + arms + "+" + fmt(p.n("twist")) + "*u;"
                + "dis=" + fmt(p.n("radius")) + "*pow(" + fmt(p.n("coreRatio")) + ",u);s2=0";

        // spin 为 0 时按 0.03 算（JS：spin = p.spin || 0.03）
        double spin = ShapeText.truthy(p.n("spin")) ? p.n("spin") : 0.03;
        double flow = p.n("inflow");
        double radius = p.n("radius");
        double stop = Math.max(0.05, radius * 0.08);
        double inner = stop * 0.4;
        double breath = 0.007;
        List<String> geo = new ArrayList<>();
        if (ShapeText.truthy(flow)) {
            geo.add("u0=log(dis/" + fmt(radius) + ")/log(" + fmt(p.n("coreRatio")) + ")");
            geo.add("k=0.5+2.1*u0*u0");
            geo.add("ph=cos(t*" + fmt(breath) + ")");
            geo.add("ci=max(ph,0)");
            geo.add("co=max(-ph,0)");
            geo.add("gin=max(min((dis-" + fmt(inner) + ")/" + fmt(stop - inner) + ",1),0)");
            geo.add("gout=max(min((" + fmt(radius) + "-dis)/" + fmt(radius * 0.06) + ",1),0)");
            geo.add("f=" + fmt(flow) + "*k*(ci*gin-co*gout)");
        }
        // 内流那两句要排在自转之前：反过来写的话，内流那句 vx=vx-x/dis*f 读到的 x 还是这一 tick
        // 的出生位置，等于把旋转后的位置又按原方向拽一下。
        ParameterShapes.Spin rot = spinRotationLines(p, radius, spin);
        List<String> body = new ArrayList<>(geo);
        body.addAll(rot.setup);
        if (ShapeText.truthy(flow)) {
            body.add("vx=vx-x/dis*f");
            body.add("vz=vz-z/dis*f");
        }
        body.addAll(rot.spin);
        if (!rot.writesVy) {
            body.add("vy=0");
        }
        b.speedOverride = String.join(";", body);
        b.step = q.step();
        b.points = seqCount(b.step);
        return b;
    }

    private static Body spiral(P p) {
        Body b = new Body("parameter");
        double rv = p.n("radius");
        double core = 0.055;
        int arms = (int) Math.max(1, Math.round(p.n("arms")));
        Quantized q = quantizedPoints(p.n("count"));
        int total = q.intervals() + 1;
        double ratio = Math.min(1, Math.max(0.3, p.n("armRatio")));
        int a = (int) (Math.floor((total * ratio) / arms) * arms);
        a = Math.min(a, total - 1);
        int per = (int) Math.max(1, Math.round(a / (double) arms));
        int bg = Math.max(1, total - a);
        b.expr = seqIndex(q.intervals())
                + "h1=sin(k*127.1+3.7)*43758.5453;a1=h1-floor(h1);"
                + "h2=sin(k*311.7+9.1)*43758.5453;a2=h2-floor(h2);"
                + "h3=sin(k*73.3+5.9)*43758.5453;a3=h3-floor(h3);"
                + "h4=sin(k*41.3+2.1)*43758.5453;a4=h4-floor(h4);"
                + "h5=sin(k*97.7+7.3)*43758.5453;a5=h5-floor(h5);"
                + "mm=(k<" + a + ");"
                + "aa=floor(min(k," + (a - 1) + ")*1.0/" + per + ");"
                + "fa=(k-aa*" + per + "+0.5)*1.0/" + per + ";"
                + "fb=(max(k-" + a + ",0)+0.5)*1.0/" + bg + ";"
                + "ff=mm*fa+(1-mm)*fb;"
                + "rb=" + fmt(rv) + "*pow(" + fmt(core) + ",ff);"
                + "rr=mm*rb+(1-mm)*rb*(0.55+0.9*a1);"
                + "thA=aa*2*PI/" + arms + "+" + fmt(p.n("twist")) + "*2*PI*ff+(a2-0.5)*2*" + fmt(p.n("width"))
                + "*(0.45+0.55*ff);"
                + "thB=a2*2*PI;"
                + "th=mm*thA+(1-mm)*thB;"
                + "x=rr*cos(th);z=rr*sin(th);"
                + "yA=(a3-0.5)*" + fmt(p.n("thick")) + "*(0.4+1.2*a4);"
                + "yB=(a5-0.5)*" + fmt(p.n("thick")) + "*0.5;"
                + "y=mm*yA+(1-mm)*yB";
        b.step = q.step();
        b.edgeR = rv;
        b.points = seqCount(b.step);
        return b;
    }

    private static Body lightarm(P p) {
        Body b = new Body("parameter");
        double rv = p.n("radius");
        double inner = p.n("core");
        int arms = (int) Math.max(1, Math.round(p.n("arms")));
        Quantized q = quantizedPoints(p.n("count"));
        String geo = seqIndex(q.intervals())
                + "u=(k+0.5)*1.0/" + (q.intervals() + 1) + ";"
                + "h1=sin(k*127.1+3.7)*43758.5453;a1=h1-floor(h1);"
                + "h2=sin(k*311.7+9.1)*43758.5453;a2=h2-floor(h2);"
                + "rr=" + fmt(rv) + "*sqrt(" + fmt(inner * inner) + "+" + fmt(1 - inner * inner) + "*u);"
                + "tt=a1*2*PI;"
                + "x=rr*cos(tt);z=rr*sin(tt);"
                + "y=(a2-0.5)*" + fmt(p.n("thick")) + "*(0.35+0.65*u)";

        // 有朝向时，下面亮度那几句里的盘面坐标改用 lo0/lo1/lo2。
        double[] m = ParameterShapes.orientOf(p);
        String pre = "";
        String lx = "x";
        String ly = "y";
        String lz = "z";
        if (m != null) {
            pre = "lo0=" + lightRow(m, 0) + ";lo1=" + lightRow(m, 1) + ";lo2=" + lightRow(m, 2) + ";";
            lx = "lo0";
            ly = "lo1";
            lz = "lo2";
        }
        double vol = ShapeText.truthy(p.n("volume")) ? p.n("volume") : 0;
        String bx = vol == 0 ? lx : "(" + fmt(1 - vol) + "*" + lx + "+" + fmt(vol) + "*x)";
        String bz = vol == 0 ? lz : "(" + fmt(1 - vol) + "*" + lz + "+" + fmt(vol) + "*z)";
        b.speedExtra = pre
                + "bx=" + bx + ";bz=" + bz + ";"
                + "wl=sqrt(bx*bx+bz*bz);wt=atan2(bz,bx);"
                + "wu=log(max(wl,0.001)/" + fmt(rv) + ")/log(" + fmt(inner) + ");"
                + "ph=" + arms + "*wt-" + fmt(p.n("twist")) + "*2*PI*wu+t*" + fmt(p.n("pattern")) + ";"
                + "vv=sin(ph);band=max(vv,0);band=band*band*band*band;"
                + "tw=sin(" + lx + "*91.7+" + lz + "*57.3+" + ly + "*33.1)*43758.5453;tw=tw-floor(tw);"
                + "alpha=min((" + fmt(p.n("haze")) + "+" + fmt(1.9 * p.n("width")) + "*band)*(0.65+0.5*tw),1);"
                + "size=" + fmt(0.9 + p.n("haze") * 5) + "+" + fmt(3.2 * p.n("width")) + "*band";
        b.expr = geo;
        b.step = q.step();
        b.edgeR = rv;
        b.points = seqCount(b.step);
        return b;
    }

    private static String lightRow(double[] m, int i) {
        return fmt(m[i]) + "*x+" + fmt(m[3 + i]) + "*y+" + fmt(m[6 + i]) + "*z";
    }

    // ---------------------------------------------------------------- V 形 / 混沌球
    private static Body vshape(P p) {
        Body b = new Body("parameter");
        Quantized q = quantizedPoints(p.n("count"));
        b.expr = seqIndex(q.intervals()) + "u=k*1.0/" + q.intervals() + ";"
                + "x=(u-0.5)*" + fmt(p.n("width")) + ";"
                + "y=abs(x)*" + fmt(p.n("open")) + ";z=0";
        b.step = q.step();
        b.points = seqCount(b.step);
        return b;
    }

    private static Body chaos(P p) {
        Body b = new Body("parameter");
        double rv = p.n("radius");
        Quantized q = quantizedPoints(p.n("count"));
        b.expr = seqIndex(q.intervals())
                + "s2=asin(1-2*(k+0.5)*1.0/" + (q.intervals() + 1) + ");"
                + "s1=k*2*PI*24*0.3819660112501051;"
                + "x=" + fmt(rv) + "*cos(s2)*cos(s1);"
                + "y=" + fmt(rv * p.n("squash")) + "*sin(s2);"
                + "z=" + fmt(rv) + "*cos(s2)*sin(s1)";
        b.step = q.step();
        b.edgeR = rv;
        b.points = seqCount(b.step);
        return b;
    }

    // ---------------------------------------------------------------- 圆形 / 正多边形 / 正弦曲线
    private static Body circle(P p) {
        Body b = new Body("polar-parameter");
        Quantized q = quantizedPoints(p.n("count"));
        String r = fmt(p.n("radius"));
        if (p.s("fill").equals("solid")) {
            b.expr = seqIndex(q.intervals()) + "u=(k+0.5)*1.0/" + (q.intervals() + 1) + ";dis=" + r
                    + "*sqrt(u);"
                    + "s1=k*2*PI*34*0.3819660112501051;s2=0";
        } else {
            b.expr = seqIndex(q.intervals()) + "dis=" + r + ";s1=k*2*PI*1.0/" + q.intervals() + ";s2=0";
        }
        b.step = q.step();
        b.points = seqCount(b.step);
        return b;
    }

    private static Body polygon(P p) {
        Body b = new Body("parameter");
        int n = (int) Math.max(3, Math.round(p.n("sides")));
        Quantized q = quantizedPoints(p.n("count"));
        int total = q.intervals() + 1;
        String r = fmt(p.n("radius"));
        // 偶数边让一条边正对 +x，奇数边让一个顶点朝上
        String phase = fmt(n % 2 == 0 ? Math.PI / n : Math.PI / 2);
        if (p.s("fill").equals("solid")) {
            b.expr = seqIndex(q.intervals())
                    + "u=(k+0.5)*1.0/" + total + ";rho=sqrt(u);"
                    + "th=k*2*PI*34*0.3819660112501051;"
                    + "seg=th*" + n + "*1.0/(2*PI);frac2=seg-floor(seg);"
                    + "edge=abs(frac2*2-1);"
                    + "lim=cos(PI/" + n + ")/max(cos(PI/" + n + "),cos(edge*PI/" + n + "));"
                    + "rr=" + r + "*rho*lim;x=rr*cos(th);z=rr*sin(th);y=0";
        } else {
            b.expr = seqIndex(q.intervals())
                    + "k2=min(floor(k*" + n + "*1.0/" + total + ")," + (n - 1) + ");"
                    + "f=min(max(k*" + n + "*1.0/" + total + "-k2,0),1);"
                    + "a=k2*2*PI/" + n + "+" + phase + ";b=(k2+1)*2*PI/" + n + "+" + phase + ";"
                    + "x=(cos(a)+(cos(b)-cos(a))*f)*" + r + ";"
                    + "z=(sin(a)+(sin(b)-sin(a))*f)*" + r + ";y=0";
        }
        b.step = q.step();
        b.points = seqCount(b.step);
        return b;
    }

    private static Body sine(P p) {
        Body b = new Body("parameter");
        Quantized q = quantizedPoints(p.n("count"));
        int total = q.intervals() + 1;
        double ph = (p.n("phase") / 360) * 2 * Math.PI;
        b.expr = seqIndex(q.intervals())
                + "u=(k+0.5)*1.0/" + total + ";"
                + "x=(u-0.5)*" + fmt(p.n("length")) + ";"
                + "y=" + fmt(p.n("amp")) + "*sin(u*2*PI*" + fmt(p.n("cycles")) + "+" + fmt(ph) + ");z=0";
        double flow = p.n("flow");
        if (flow > 0) {
            String w = fmt(flow);
            String kAxis = p.n("length") > 0 ? fmt((2 * Math.PI * p.n("cycles")) / p.n("length")) : "1";
            b.speedExtra = "ty=" + fmt(p.n("amp")) + "*sin(x*" + kAxis + "-t*" + w + "+" + fmt(ph)
                    + ");vy=vy+(ty-y)*0.85";
        }
        b.step = q.step();
        b.points = seqCount(b.step);
        return b;
    }
}
