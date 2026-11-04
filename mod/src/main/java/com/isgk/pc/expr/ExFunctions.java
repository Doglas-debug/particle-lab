/*
 * Decompiled with CFR 0.152.
 * 
 */
package com.isgk.pc.expr;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.DoubleBuffer;
import org.joml.Matrix4d;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;

public class ExFunctions {
    private static final double[][] E3 = new double[][]{{1.0, 0.0, 0.0}, {0.0, 1.0, 0.0}, {0.0, 0.0, 1.0}};
    private static final double[][] E4 = new double[][]{{1.0, 0.0, 0.0, 0.0}, {0.0, 1.0, 0.0, 0.0}, {0.0, 0.0, 1.0, 0.0}, {0.0, 0.0, 0.0, 1.0}};

    /**
     * 等同于 {@code net.minecraft.util.Mth.floor(double)}。
     *
     * <p>写成内联是为了让整个表达式层不 import 任何 Minecraft 类 —— 这样它能在纯 JVM 下
     * 跟 P0 的 JS 引擎做差分对拍。{@code Mth.floor} 的实现就是"截断后向下修正负值"，
     * 与 {@code (int) Math.floor} 在本方法会遇到的取值范围内一致。
     */
    private static int mthFloor(double value) {
        int i = (int) value;
        return value < (double) i ? i - 1 : i;
    }

    public static int lerpInt(double delta, int start, int end) {
        return start + mthFloor(delta * (double) (end - start));
    }

    public static double lerp(double delta, double start, double end) {
        return start + delta * (end - start);
    }

    public static double quadraticLerp(double delta, double start, double end, double x1, double y1) {
        double xT;
        if (delta <= 0.0) {
            return start;
        }
        if (delta >= 1.0) {
            return end;
        }
        x1 = Math.clamp(x1, 0.0, 1.0);
        double tMin = 0.0;
        double tMax = 1.0;
        double t = 0.5;
        while (tMax - tMin > 1.0E-10 && !(Math.abs((xT = 2.0 * (1.0 - t) * t * x1 + t * t) - delta) < 1.0E-10)) {
            if (xT < delta) {
                tMin = t;
            } else {
                tMax = t;
            }
            t = (tMin + tMax) * 0.5;
        }
        return start + (2.0 * (1.0 - t) * t * y1 + t * t) * (end - start);
    }

    public static double cubicLerp(double delta, double start, double end, double x1, double y1, double x2, double y2) {
        double oMT;
        double xT;
        if (delta <= 0.0) {
            return start;
        }
        if (delta >= 1.0) {
            return end;
        }
        x1 = Math.clamp(x1, 0.0, 1.0);
        x2 = Math.clamp(x2, 0.0, 1.0);
        double tMin = 0.0;
        double tMax = 1.0;
        double t = 0.5;
        while (tMax - tMin > 1.0E-10 && !(Math.abs((xT = 3.0 * (oMT = 1.0 - t) * oMT * t * x1 + 3.0 * oMT * t * t * x2 + t * t * t) - delta) < 1.0E-10)) {
            if (xT < delta) {
                tMin = t;
            } else {
                tMax = t;
            }
            t = (tMin + tMax) * 0.5;
        }
        oMT = 1.0 - t;
        return start + (3.0 * oMT * oMT * t * y1 + 3.0 * oMT * t * t * y2 + t * t * t) * (end - start);
    }

    public static Quaterniond slerp(double delta, Quaterniond start, Quaterniond end) {
        if (delta <= 0.0) {
            return start;
        }
        if (delta >= 1.0) {
            return end;
        }
        return start.slerp((Quaterniondc)end, delta, new Quaterniond());
    }

    public static double[][] transpose(double[][] matrix) {
        if (matrix == null || matrix.length == 0) {
            return new double[0][0];
        }
        int originalRows = matrix.length;
        int originalCols = matrix[0].length;
        double[][] transposed = new double[originalCols][originalRows];
        for (int i = 0; i < originalRows; ++i) {
            for (int j = 0; j < originalCols; ++j) {
                transposed[j][i] = matrix[i][j];
            }
        }
        return transposed;
    }

    public static int[][] transpose(int[][] matrix) {
        if (matrix == null || matrix.length == 0) {
            return new int[0][0];
        }
        int originalRows = matrix.length;
        int originalCols = matrix[0].length;
        int[][] transposed = new int[originalCols][originalRows];
        for (int i = 0; i < originalRows; ++i) {
            for (int j = 0; j < originalCols; ++j) {
                transposed[j][i] = matrix[i][j];
            }
        }
        return transposed;
    }

    public static double[][] invert(double[][] matrix) {
        int i;
        int n = matrix.length;
        if (n == 0) {
            return new double[0][0];
        }
        for (double[] row : matrix) {
            if (row.length == n) continue;
            return new double[0][0];
        }
        double[][] augmented = new double[n][2 * n];
        for (i = 0; i < n; ++i) {
            System.arraycopy(matrix[i], 0, augmented[i], 0, n);
            augmented[i][n + i] = 1.0;
        }
        for (i = 0; i < n; ++i) {
            int maxRow = i;
            double maxVal = Math.abs(augmented[i][i]);
            for (int j = i + 1; j < n; ++j) {
                if (!(Math.abs(augmented[j][i]) > maxVal)) continue;
                maxVal = Math.abs(augmented[j][i]);
                maxRow = j;
            }
            if (maxVal < 1.0E-10) {
                return new double[0][0];
            }
            if (maxRow != i) {
                double[] temp = augmented[i];
                augmented[i] = augmented[maxRow];
                augmented[maxRow] = temp;
            }
            double pivot = augmented[i][i];
            int j = i;
            while (j < 2 * n) {
                double[] dArray = augmented[i];
                int n2 = j++;
                dArray[n2] = dArray[n2] / pivot;
            }
            for (j = 0; j < n; ++j) {
                if (j == i || !(Math.abs(augmented[j][i]) > 1.0E-10)) continue;
                double factor = augmented[j][i];
                for (int k = i; k < 2 * n; ++k) {
                    double[] dArray = augmented[j];
                    int n3 = k;
                    dArray[n3] = dArray[n3] - factor * augmented[i][k];
                }
            }
        }
        double[][] inverse = new double[n][n];
        for (int i2 = 0; i2 < n; ++i2) {
            System.arraycopy(augmented[i2], n, inverse[i2], 0, n);
        }
        return inverse;
    }

    public static double[][] translate(double x, double y, double z) {
        double[][] mat = new double[4][4];
        mat[0][0] = 1.0;
        mat[1][1] = 1.0;
        mat[2][2] = 1.0;
        mat[3][3] = 1.0;
        mat[3][0] = x;
        mat[3][1] = y;
        mat[3][2] = z;
        return mat;
    }

    public static Quaterniond e2qd(double pitch, double yaw, double roll) {
        return ExFunctions.e2q(Math.toRadians(pitch), Math.toRadians(yaw), Math.toRadians(roll));
    }

    public static Quaterniond e2q(double pitch, double yaw, double roll) {
        return new Quaterniond().rotationXYZ(pitch, yaw, roll);
    }

    public static Quaterniond normalize(Quaterniond q) {
        return q.normalize();
    }

    public static double[][] rotateDeg(double pitch, double yaw, double roll) {
        return ExFunctions.rotate(ExFunctions.e2qd(pitch, yaw, roll));
    }

    public static double[][] rotate(double pitch, double yaw, double roll) {
        return ExFunctions.rotate(ExFunctions.e2q(pitch, yaw, roll));
    }

    public static double[][] rotate(Quaterniond q) {
        DoubleBuffer buf = new Matrix4d().rotate((Quaterniondc)q).get(ByteBuffer.allocateDirect(128).order(ByteOrder.nativeOrder()).asDoubleBuffer());
        double[][] mat = new double[4][4];
        buf.get(mat[0], 0, 4);
        buf.get(mat[1], 0, 4);
        buf.get(mat[2], 0, 4);
        buf.get(mat[3], 0, 4);
        return mat;
    }

    public static double[][] scale(double x, double y, double z) {
        double[][] mat = new double[4][4];
        mat[0][0] = x;
        mat[1][1] = y;
        mat[2][2] = z;
        mat[3][3] = 1.0;
        return mat;
    }

    public static double[][] identity(int n) {
        if (n <= 0) {
            throw new IllegalArgumentException();
        }
        if (n == 3) {
            return E3;
        }
        if (n == 4) {
            return E4;
        }
        double[][] mat = new double[n][n];
        for (int i = 0; i < n; ++i) {
            mat[i][i] = 1.0;
        }
        return mat;
    }
}

