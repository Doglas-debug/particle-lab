/*
 * Decompiled with CFR 0.152.
 */
package net.hackermdch.exparticle.util;

import net.hackermdch.exparticle.util.EnumToken;

public class Expression {
    public final int line;
    public int returnType;

    protected Expression(int line, int returnType) {
        this.line = line;
        this.returnType = returnType;
    }

    public static class TernaryExp
    extends Expression {
        public final Expression cond;
        public final Expression trueExp;
        public final Expression falseExp;

        public TernaryExp(int line, Expression cond, Expression trueExp, Expression falseExp) {
            super(line, -1);
            this.cond = cond;
            this.trueExp = trueExp;
            this.falseExp = falseExp;
        }

        public String toString() {
            return this.cond.toString() + "?" + this.trueExp.toString() + ":" + this.falseExp.toString();
        }
    }

    public static class AssignExp
    extends Expression {
        public final Expression[] varList;
        public final Expression[] expList;

        public AssignExp(int line, Expression[] varList, Expression[] expList) {
            super(line, expList[expList.length - 1].returnType);
            this.varList = varList;
            this.expList = expList;
        }

        public String toString() {
            StringBuilder sb = new StringBuilder();
            for (Expression exp : this.varList) {
                sb.append(exp.toString()).append(",");
            }
            sb.deleteCharAt(sb.length() - 1).append("=");
            for (Expression exp : this.expList) {
                sb.append(exp.toString()).append(",");
            }
            return sb.deleteCharAt(sb.length() - 1).toString();
        }
    }

    public static class FunctionCallExp
    extends Expression {
        public final int lastLine;
        public final String name;
        public final Expression[] args;

        public FunctionCallExp(int line, int lastLine, String name, Expression[] args) {
            super(line, -1);
            this.lastLine = lastLine;
            this.name = name;
            this.args = args;
        }

        public String toString() {
            StringBuilder sb = new StringBuilder();
            sb.append(this.name).append("(");
            for (Expression arg : this.args) {
                sb.append(arg.toString()).append(",");
            }
            return sb.deleteCharAt(sb.length() - 1).append(")").toString();
        }
    }

    public static class BinopExp
    extends Expression {
        public final EnumToken op;
        public final Expression lexp;
        public final Expression rexp;

        public BinopExp(int line, EnumToken op, Expression lexp, Expression rexp) {
            super(line, -1);
            if (op == EnumToken.MINUS || op == EnumToken.NEG) {
                op = EnumToken.SUB;
            }
            this.op = op;
            this.lexp = lexp;
            this.rexp = rexp;
            if (op == EnumToken.AND || op == EnumToken.OR) {
                this.returnType = 10;
            }
            if (lexp.returnType != -1 && rexp.returnType != -1) {
                this.returnType = lexp.returnType == 10 && rexp.returnType == 10 ? (op == EnumToken.POW ? 7 : 10) : (!(lexp.returnType == 10 && rexp.returnType == 7 || lexp.returnType == 7 && rexp.returnType == 10 || lexp.returnType == 7 && rexp.returnType == 7) ? (lexp.returnType != 12 || rexp.returnType != 10 && rexp.returnType != 12 ? 13 : 12) : 7);
            }
        }

        public String toString() {
            return this.lexp.toString() + this.op.token + this.rexp.toString();
        }
    }

    public static class UnopExp
    extends Expression {
        public final EnumToken op;
        public final Expression exp;

        public UnopExp(int line, EnumToken op, Expression exp) {
            super(line, exp.returnType);
            if (op == EnumToken.MINUS || op == EnumToken.SUB) {
                op = EnumToken.NEG;
            }
            this.op = op;
            this.exp = exp;
        }

        public String toString() {
            return this.op.token + this.exp.toString();
        }
    }

    public static class NameExp
    extends Expression {
        public final String name;

        public NameExp(int line, String name) {
            super(line, -1);
            this.name = name;
        }

        public String toString() {
            return this.name;
        }
    }

    public static class NameMatrixExp
    extends Expression {
        public final int lastLine;
        public final NameExp[][] names;

        public NameMatrixExp(int line, int lastLine, NameExp[][] names) {
            super(line, 0);
            this.lastLine = lastLine;
            this.names = names;
        }

        public String toString() {
            StringBuilder sb = new StringBuilder();
            sb.append("(");
            NameExp[][] nameExpArray = this.names;
            int n = nameExpArray.length;
            for (int i = 0; i < n; ++i) {
                NameExp[] name;
                for (NameExp exp : name = nameExpArray[i]) {
                    sb.append(exp.name).append(",");
                }
                sb.deleteCharAt(sb.length() - 1).append(",,");
            }
            sb.delete(sb.length() - 2, sb.length()).append(")");
            return sb.toString();
        }
    }

    public static class MatrixExp
    extends Expression {
        public final int lastLine;
        public final Expression[][] exps;

        public MatrixExp(int line, int lastLine, Expression[][] exps) {
            super(line, 13);
            this.lastLine = lastLine;
            this.exps = exps;
        }

        public String toString() {
            StringBuilder sb = new StringBuilder();
            sb.append("(");
            Expression[][] expressionArray = this.exps;
            int n = expressionArray.length;
            for (int i = 0; i < n; ++i) {
                Expression[] exp;
                for (Expression expression : exp = expressionArray[i]) {
                    sb.append(expression.toString()).append(",");
                }
                sb.deleteCharAt(sb.length() - 1).append(",,");
            }
            sb.delete(sb.length() - 2, sb.length()).append(")");
            return sb.toString();
        }
    }

    public static class FloatMatrixExp
    extends Expression {
        public final int lastLine;
        public final double[][] val;

        public FloatMatrixExp(int line, int lastLine, double[][] val) {
            super(line, 13);
            this.lastLine = lastLine;
            this.val = val;
        }

        public String toString() {
            StringBuilder sb = new StringBuilder();
            sb.append("(");
            double[][] dArray = this.val;
            int n = dArray.length;
            for (int i = 0; i < n; ++i) {
                double[] doubles;
                for (double v : doubles = dArray[i]) {
                    sb.append(v).append(",");
                }
                sb.deleteCharAt(sb.length() - 1).append(",,");
            }
            sb.delete(sb.length() - 2, sb.length()).append(")");
            return sb.toString();
        }
    }

    public static class IntegerMatrixExp
    extends Expression {
        public final int lastLine;
        public final int[][] val;

        public IntegerMatrixExp(int line, int lastLine, int[][] val) {
            super(line, 12);
            this.lastLine = lastLine;
            this.val = val;
        }

        public String toString() {
            StringBuilder sb = new StringBuilder();
            sb.append("(");
            int[][] nArray = this.val;
            int n = nArray.length;
            for (int i = 0; i < n; ++i) {
                int[] ints;
                for (int anInt : ints = nArray[i]) {
                    sb.append(anInt).append(",");
                }
                sb.deleteCharAt(sb.length() - 1).append(",,");
            }
            sb.delete(sb.length() - 2, sb.length()).append(")");
            return sb.toString();
        }
    }

    public static class FloatExp
    extends Expression {
        public final double val;

        public FloatExp(int line, double val) {
            super(line, 7);
            this.val = val;
        }

        public String toString() {
            return String.valueOf(this.val);
        }
    }

    public static class IntegerExp
    extends Expression {
        public final int val;

        public IntegerExp(int line, int val) {
            super(line, 10);
            this.val = val;
        }

        public String toString() {
            return String.valueOf(this.val);
        }
    }
}

