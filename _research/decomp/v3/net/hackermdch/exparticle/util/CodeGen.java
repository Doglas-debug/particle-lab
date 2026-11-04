/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.google.common.collect.ImmutableList
 *  com.google.common.collect.ImmutableList$Builder
 *  it.unimi.dsi.fastutil.objects.Object2IntMap
 *  it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap
 *  org.joml.Quaterniond
 *  org.objectweb.asm.ClassWriter
 *  org.objectweb.asm.Label
 *  org.objectweb.asm.MethodVisitor
 *  org.objectweb.asm.Type
 */
package net.hackermdch.exparticle.util;

import com.google.common.collect.ImmutableList;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.runtime.SwitchBootstraps;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import net.hackermdch.exparticle.util.EnumToken;
import net.hackermdch.exparticle.util.ExFunctions;
import net.hackermdch.exparticle.util.Expression;
import net.hackermdch.exparticle.util.GlobalVariableUtil;
import net.hackermdch.exparticle.util.ParticleStruct;
import net.hackermdch.exparticle.util.UserFunction;
import net.hackermdch.exparticle.util.UserFunctionUtil;
import org.joml.Quaterniond;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Type;

public class CodeGen {
    public static final int T_UNKNOW = -1;
    public static final int T_VOID = 0;
    public static final int T_INTMAT = 12;
    public static final int T_DOUBLEMAT = 13;
    public static final int T_QUATERNION = 14;
    private static final Object2IntMap<EnumToken> IOP2OOP = new Object2IntOpenHashMap();
    private static final Object2IntMap<EnumToken> DOP2OOP = new Object2IntOpenHashMap();
    private static final Object2IntMap<EnumToken> DIOP2OOP = new Object2IntOpenHashMap();
    private static final List<String> FIELDS;
    private static final Method[] METHODS;
    private final Expression[] block;
    private final ClassWriter cw = new ClassWriter(2);
    private MethodVisitor mv;
    private MethodVisitor simulationMv;
    private int simulationCount;
    private int maxLocal;
    private final Map<String, LocalVarInfo> localVars = new HashMap<String, LocalVarInfo>();
    private final Set<String> references = new HashSet<String>();
    private final Set<String> funcReferences = new HashSet<String>();

    public CodeGen(Expression[] block) {
        this.block = Arrays.copyOf(block, block.length);
    }

    public Class<?> codeGenBlock() throws Throwable {
        this.cw.visit(65, 33, "net/hackermdch/exparticle/util/CodeGen$EXP", null, "java/lang/Object", null);
        this.mv = this.cw.visitMethod(9, "invoke", "(Lnet/hackermdch/exparticle/util/ParticleStruct;)I", null, null);
        this.addLocalVar("this", -1);
        this.mv.visitCode();
        for (int i = 0; i < this.block.length - 1; ++i) {
            this.codeGenExp(this.block[i], 0);
        }
        this.codeGenExp(this.block[this.block.length - 1], 10);
        this.mv.visitInsn(172);
        this.mv.visitMaxs(0, 0);
        this.mv.visitEnd();
        this.cw.visitEnd();
        return MethodHandles.lookup().defineHiddenClass(this.cw.toByteArray(), true, new MethodHandles.Lookup.ClassOption[0]).lookupClass();
    }

    public Class<?> codeGenFunction(String signature, int retType, String ... args) throws Throwable {
        this.cw.visit(65, 33, "net/hackermdch/exparticle/util/CodeGen$FUNC", null, "java/lang/Object", null);
        this.mv = this.cw.visitMethod(9, "invoke", signature, null, null);
        for (String a : args) {
            this.addLocalVar(a, 7);
        }
        this.mv.visitCode();
        for (int i = 0; i < this.block.length - 1; ++i) {
            this.codeGenExp(this.block[i], 0);
        }
        this.codeGenExp(this.block[this.block.length - 1], retType);
        this.mv.visitInsn(switch (retType) {
            case 10 -> 172;
            case 7 -> 175;
            case 12, 13 -> 176;
            default -> throw new IllegalArgumentException();
        });
        this.mv.visitMaxs(0, 0);
        this.mv.visitEnd();
        this.cw.visitEnd();
        return MethodHandles.lookup().defineHiddenClass(this.cw.toByteArray(), true, new MethodHandles.Lookup.ClassOption[0]).lookupClass();
    }

    public List<String> references() {
        return ImmutableList.copyOf(this.references);
    }

    public List<String> funcReferences() {
        return ImmutableList.copyOf(this.funcReferences);
    }

    private int codeGenExp(Expression exp, int targetType) {
        Expression expression = exp;
        int n = 0;
        return switch (SwitchBootstraps.typeSwitch("typeSwitch", new Object[]{Expression.IntegerExp.class, Expression.FloatExp.class, Expression.IntegerMatrixExp.class, Expression.FloatMatrixExp.class, Expression.MatrixExp.class, Expression.NameMatrixExp.class, Expression.UnopExp.class, Expression.BinopExp.class, Expression.NameExp.class, Expression.FunctionCallExp.class, Expression.AssignExp.class, Expression.TernaryExp.class}, (Object)expression, n)) {
            case 0 -> {
                Expression.IntegerExp integerExp = (Expression.IntegerExp)expression;
                yield this.codeGenTypeTransform(this.codeGenLoadInteger(integerExp.val), targetType);
            }
            case 1 -> {
                Expression.FloatExp floatExp = (Expression.FloatExp)expression;
                yield this.codeGenTypeTransform(this.codeGenLoadFloat(floatExp.val), targetType);
            }
            case 2 -> {
                Expression.IntegerMatrixExp integerMatrixExp = (Expression.IntegerMatrixExp)expression;
                yield this.codeGenTypeTransform(this.codeGenLoadIntegerMatrix(integerMatrixExp.val), targetType);
            }
            case 3 -> {
                Expression.FloatMatrixExp floatMatrixExp = (Expression.FloatMatrixExp)expression;
                yield this.codeGenTypeTransform(this.codeGenLoadFloatMatrix(floatMatrixExp.val), targetType);
            }
            case 4 -> {
                Expression.MatrixExp matrixExp = (Expression.MatrixExp)expression;
                yield this.codeGenTypeTransform(this.codeGenLoadMatrix(matrixExp.exps), targetType);
            }
            case 5 -> {
                Expression.NameMatrixExp nameMatrixExp = (Expression.NameMatrixExp)expression;
                yield this.codeGenTypeTransform(this.codeGenLoadMatrix(nameMatrixExp.names), targetType);
            }
            case 6 -> {
                Expression.UnopExp unopExp = (Expression.UnopExp)expression;
                yield this.codeGenTypeTransform(this.codeGenUnopExp(unopExp.op, unopExp.exp), targetType);
            }
            case 7 -> {
                Expression.BinopExp binopExp = (Expression.BinopExp)expression;
                yield this.codeGenTypeTransform(this.codeGenBinopExp(binopExp), targetType);
            }
            case 8 -> {
                Expression.NameExp nameExp = (Expression.NameExp)expression;
                yield this.codeGenTypeTransform(this.codeGenNameExp(nameExp.name), targetType);
            }
            case 9 -> {
                Expression.FunctionCallExp functionCallExp = (Expression.FunctionCallExp)expression;
                yield this.codeGenTypeTransform(this.codeGenFunctionCallExp(functionCallExp.name, functionCallExp.args), targetType);
            }
            case 10 -> {
                Expression.AssignExp assignExp = (Expression.AssignExp)expression;
                yield this.codeGenTypeTransform(this.codeGenAssignExp(assignExp.varList, assignExp.expList, targetType != 0), targetType);
            }
            case 11 -> {
                Expression.TernaryExp ternaryExp = (Expression.TernaryExp)expression;
                yield this.codeGenTypeTransform(this.codeGenTernaryExp(ternaryExp), targetType);
            }
            default -> 0;
        };
    }

    private int codeGenLoadInteger(int n) {
        if (n >= -1 && n < 6) {
            this.mv.visitInsn(3 + n);
        } else if (n >= -128 && n <= 127) {
            this.mv.visitIntInsn(16, n);
        } else if (n >= Short.MIN_VALUE && n <= Short.MAX_VALUE) {
            this.mv.visitIntInsn(17, n);
        } else {
            this.mv.visitLdcInsn((Object)n);
        }
        return 10;
    }

    private int codeGenLoadFloat(double n) {
        if (n == 0.0) {
            this.mv.visitInsn(14);
        } else if (n == 1.0) {
            this.mv.visitInsn(15);
        } else {
            this.mv.visitLdcInsn((Object)n);
        }
        return 7;
    }

    private int codeGenLoadIntegerMatrix(int[][] val) {
        this.codeGenLoadInteger(val.length);
        this.mv.visitTypeInsn(189, "[I");
        for (int i = 0; i < val.length; ++i) {
            this.mv.visitInsn(89);
            this.codeGenLoadInteger(i);
            this.codeGenLoadInteger(val[i].length);
            this.mv.visitIntInsn(188, 10);
            for (int j = 0; j < val[i].length; ++j) {
                this.mv.visitInsn(89);
                this.codeGenLoadInteger(j);
                this.codeGenLoadInteger(val[i][j]);
                this.mv.visitInsn(79);
            }
            this.mv.visitInsn(83);
        }
        return 12;
    }

    private int codeGenLoadFloatMatrix(double[][] val) {
        this.codeGenLoadInteger(val.length);
        this.mv.visitTypeInsn(189, "[D");
        for (int i = 0; i < val.length; ++i) {
            this.mv.visitInsn(89);
            this.codeGenLoadInteger(i);
            this.codeGenLoadInteger(val[i].length);
            this.mv.visitIntInsn(188, 7);
            for (int j = 0; j < val[i].length; ++j) {
                this.mv.visitInsn(89);
                this.codeGenLoadInteger(j);
                this.codeGenLoadFloat(val[i][j]);
                this.mv.visitInsn(82);
            }
            this.mv.visitInsn(83);
        }
        return 13;
    }

    private int codeGenLoadMatrix(Expression[][] exps) {
        this.codeGenLoadInteger(exps.length);
        this.mv.visitTypeInsn(189, "[D");
        for (int i = 0; i < exps.length; ++i) {
            this.mv.visitInsn(89);
            this.codeGenLoadInteger(i);
            this.codeGenLoadInteger(exps[i].length);
            this.mv.visitIntInsn(188, 7);
            for (int j = 0; j < exps[i].length; ++j) {
                this.mv.visitInsn(89);
                this.codeGenLoadInteger(j);
                this.codeGenExp(exps[i][j], 7);
                this.mv.visitInsn(82);
            }
            this.mv.visitInsn(83);
        }
        return 13;
    }

    private int codeGenUnopExp(EnumToken op, Expression exp) {
        switch (op) {
            case NEG: {
                return switch (this.codeGenExp(exp, -1)) {
                    case 7 -> {
                        this.mv.visitInsn(119);
                        yield 7;
                    }
                    case 10 -> {
                        this.mv.visitInsn(116);
                        yield 10;
                    }
                    case 12 -> {
                        this.mv.visitMethodInsn(184, "net/hackermdch/exparticle/util/MatrixUtil", "matNeg", "([[I)[[I", false);
                        yield 12;
                    }
                    case 13 -> {
                        this.mv.visitMethodInsn(184, "net/hackermdch/exparticle/util/MatrixUtil", "matNeg", "([[D)[[D", false);
                        yield 13;
                    }
                    default -> throw new RuntimeException("bad type");
                };
            }
            case NOT: {
                switch (this.codeGenExp(exp, -1)) {
                    case 7: {
                        this.mv.visitInsn(14);
                        this.mv.visitInsn(151);
                        Label dJumpLabel = new Label();
                        this.mv.visitJumpInsn(153, dJumpLabel);
                        this.mv.visitInsn(14);
                        Label dEndLabel = new Label();
                        this.mv.visitJumpInsn(167, dEndLabel);
                        this.mv.visitLabel(dJumpLabel);
                        this.mv.visitInsn(15);
                        this.mv.visitLabel(dEndLabel);
                        return 7;
                    }
                    case 10: {
                        Label iJumpLabel = new Label();
                        this.mv.visitJumpInsn(153, iJumpLabel);
                        this.mv.visitInsn(3);
                        Label iEndLabel = new Label();
                        this.mv.visitJumpInsn(167, iEndLabel);
                        this.mv.visitLabel(iJumpLabel);
                        this.mv.visitInsn(4);
                        this.mv.visitLabel(iEndLabel);
                        return 10;
                    }
                }
                throw new RuntimeException("bad type");
            }
        }
        throw new RuntimeException("bad operator: " + String.valueOf((Object)op));
    }

    private int codeGenBinopExp(Expression.BinopExp exp) {
        String arg2Name;
        String arg1Name;
        switch (exp.op) {
            case AND: {
                this.codeGenExp(exp.lexp, 10);
                Label aJumpLabel = new Label();
                this.mv.visitJumpInsn(153, aJumpLabel);
                this.codeGenExp(exp.rexp, 10);
                this.mv.visitJumpInsn(153, aJumpLabel);
                this.mv.visitInsn(4);
                Label aEndLabel = new Label();
                this.mv.visitJumpInsn(167, aEndLabel);
                this.mv.visitLabel(aJumpLabel);
                this.mv.visitInsn(3);
                this.mv.visitLabel(aEndLabel);
                return 10;
            }
            case OR: {
                this.codeGenExp(exp.lexp, 10);
                Label oJumpLabel = new Label();
                this.mv.visitJumpInsn(154, oJumpLabel);
                this.codeGenExp(exp.rexp, 10);
                this.mv.visitJumpInsn(154, oJumpLabel);
                this.mv.visitInsn(3);
                Label oEndLabel = new Label();
                this.mv.visitJumpInsn(167, oEndLabel);
                this.mv.visitLabel(oJumpLabel);
                this.mv.visitInsn(4);
                this.mv.visitLabel(oEndLabel);
                return 10;
            }
        }
        if (exp.returnType == -1) {
            this.startSimulation();
            exp.returnType = this.upwardType(this.codeGenExp(exp.lexp, -1), this.codeGenExp(exp.rexp, -1));
            this.stopSimulation();
        }
        switch (exp.returnType) {
            case 7: {
                this.codeGenExp(exp.lexp, 7);
                this.codeGenExp(exp.rexp, 7);
                switch (exp.op) {
                    case ADD: {
                        this.mv.visitInsn(99);
                        return 7;
                    }
                    case SUB: {
                        this.mv.visitInsn(103);
                        return 7;
                    }
                    case MUL: {
                        this.mv.visitInsn(107);
                        return 7;
                    }
                    case DIV: {
                        this.mv.visitInsn(111);
                        return 7;
                    }
                    case MOD: {
                        this.mv.visitInsn(115);
                        return 7;
                    }
                    case POW: {
                        this.mv.visitMethodInsn(184, "java/lang/Math", "pow", "(DD)D", false);
                        return 7;
                    }
                    case LT: 
                    case LE: 
                    case GT: 
                    case GE: 
                    case EQ: 
                    case NEQ: {
                        this.mv.visitInsn(DOP2OOP.getInt((Object)exp.op));
                        Label logicJumpLabel = new Label();
                        this.mv.visitJumpInsn(DIOP2OOP.getInt((Object)exp.op), logicJumpLabel);
                        this.mv.visitInsn(4);
                        Label logicEndLabel = new Label();
                        this.mv.visitJumpInsn(167, logicEndLabel);
                        this.mv.visitLabel(logicJumpLabel);
                        this.mv.visitInsn(3);
                        this.mv.visitLabel(logicEndLabel);
                        return 10;
                    }
                }
                throw new RuntimeException("bad operator: " + exp.op.token);
            }
            case 10: {
                this.codeGenExp(exp.lexp, 10);
                this.codeGenExp(exp.rexp, 10);
                switch (exp.op) {
                    case ADD: {
                        this.mv.visitInsn(96);
                        return 10;
                    }
                    case SUB: {
                        this.mv.visitInsn(100);
                        return 10;
                    }
                    case MUL: {
                        this.mv.visitInsn(104);
                        return 10;
                    }
                    case DIV: {
                        this.mv.visitInsn(108);
                        return 10;
                    }
                    case MOD: {
                        this.mv.visitInsn(112);
                        return 10;
                    }
                    case POW: {
                        this.mv.visitMethodInsn(184, "net/hackermdch/exparticle/util/MatrixUtil", "pow", "(II)D", false);
                        return 7;
                    }
                    case LT: 
                    case LE: 
                    case GT: 
                    case GE: 
                    case EQ: 
                    case NEQ: {
                        Label logicJumpLabel = new Label();
                        this.mv.visitJumpInsn(IOP2OOP.getInt((Object)exp.op), logicJumpLabel);
                        this.mv.visitInsn(4);
                        Label logicEndLabel = new Label();
                        this.mv.visitJumpInsn(167, logicEndLabel);
                        this.mv.visitLabel(logicJumpLabel);
                        this.mv.visitInsn(3);
                        this.mv.visitLabel(logicEndLabel);
                        return 10;
                    }
                }
                throw new RuntimeException("bad operator: " + exp.op.token);
            }
        }
        int ltype = this.codeGenExp(exp.lexp, -1);
        int rtype = this.codeGenExp(exp.rexp, -1);
        int returntype = 0;
        String returnName = null;
        switch (ltype) {
            case 12: {
                arg1Name = "[[I";
                break;
            }
            case 13: {
                arg1Name = "[[D";
                returnName = "[[D";
                returntype = 13;
                break;
            }
            default: {
                throw new RuntimeException("the number must appear on the right side of the matrix");
            }
        }
        switch (rtype) {
            case 7: {
                arg2Name = "D";
                returnName = "[[D";
                returntype = 13;
                break;
            }
            case 10: {
                arg2Name = "I";
                break;
            }
            case 12: {
                arg2Name = "[[I";
                break;
            }
            case 13: {
                arg2Name = "[[D";
                returnName = "[[D";
                returntype = 13;
                break;
            }
            default: {
                throw new RuntimeException("bad type: " + rtype);
            }
        }
        if (returnName == null) {
            returnName = "[[I";
            returntype = 12;
        }
        String functionName = switch (exp.op) {
            case EnumToken.ADD -> "matAdd";
            case EnumToken.SUB -> "matSub";
            case EnumToken.MUL -> "matMul";
            case EnumToken.DIV -> "matDiv";
            case EnumToken.MOD -> "matMod";
            case EnumToken.POW -> "matPow";
            default -> throw new RuntimeException("bad operator: " + exp.op.token);
        };
        if (!((functionName.equals("matDiv") || functionName.equals("matMod")) && arg2Name.startsWith("[[") || functionName.equals("matPow") && !arg2Name.equals("I"))) {
            this.mv.visitMethodInsn(184, "net/hackermdch/exparticle/util/MatrixUtil", functionName, "(" + arg1Name + arg2Name + ")" + returnName, false);
            return returntype;
        }
        throw new RuntimeException("bad operator: " + exp.op.token);
    }

    private int codeGenNameExp(String name) {
        if (FIELDS.contains(name)) {
            this.mv.visitVarInsn(25, 0);
            this.mv.visitFieldInsn(180, "net/hackermdch/exparticle/util/ParticleStruct", name, "D");
            return 7;
        }
        if (this.localVars.containsKey(name)) {
            LocalVarInfo info = this.localVars.get(name);
            return switch (info.type) {
                case 7 -> {
                    this.mv.visitVarInsn(24, info.index);
                    yield 7;
                }
                case 10 -> {
                    this.mv.visitVarInsn(21, info.index);
                    yield 10;
                }
                case 12 -> {
                    this.mv.visitVarInsn(25, info.index);
                    yield 12;
                }
                case 13 -> {
                    this.mv.visitVarInsn(25, info.index);
                    yield 13;
                }
                default -> throw new RuntimeException("bad type: " + info.type);
            };
        }
        GlobalVariableUtil.Type type = GlobalVariableUtil.find(name);
        if (type != GlobalVariableUtil.Type.Undefined) {
            this.references.add(name);
            switch (type) {
                case Integer: {
                    this.mv.visitLdcInsn((Object)name);
                    this.mv.visitMethodInsn(184, "net/hackermdch/exparticle/util/GlobalVariableUtil", "getInt", "(Ljava/lang/String;)I", false);
                    return 10;
                }
                case Double: {
                    this.mv.visitLdcInsn((Object)name);
                    this.mv.visitMethodInsn(184, "net/hackermdch/exparticle/util/GlobalVariableUtil", "getDouble", "(Ljava/lang/String;)D", false);
                    return 7;
                }
                case Quaternion: {
                    this.mv.visitLdcInsn((Object)name);
                    this.mv.visitMethodInsn(184, "net/hackermdch/exparticle/util/GlobalVariableUtil", "getQuaternion", "(Ljava/lang/String;)Lorg/joml/Quaterniond;", false);
                    return 14;
                }
            }
        }
        throw new RuntimeException("undefine var: " + name);
    }

    private int codeGenFunctionCallExp(String name, Expression[] args) {
        UserFunction uf = UserFunctionUtil.find(name);
        if (uf != null) {
            for (Expression a : args) {
                this.codeGenExp(a, 7);
            }
            this.mv.visitMethodInsn(184, Type.getInternalName(uf.getMethod().getDeclaringClass()), "invoke", uf.signature, false);
            this.funcReferences.add(name);
            return 7;
        }
        ArrayList<Method> methods = new ArrayList<Method>();
        for (Method method : METHODS) {
            if (!method.getName().equals(name) || method.getParameterCount() != args.length) continue;
            methods.add(method);
        }
        if (methods.isEmpty()) {
            throw new RuntimeException("function not found: " + name);
        }
        for (Expression arg : args) {
            if (arg.returnType != -1) continue;
            this.startSimulation();
            arg.returnType = this.codeGenExp(arg, -1);
            this.stopSimulation();
        }
        Method method = CodeGen.getMethod(name, args, methods);
        Class<?>[] parameterTypes = method.getParameterTypes();
        Class<?> returnType = method.getReturnType();
        StringBuilder sb = new StringBuilder();
        sb.append("(");
        for (int i = 0; i < args.length; ++i) {
            if (parameterTypes[i].isArray()) {
                this.codeGenExp(args[i], parameterTypes[i] == int[][].class ? 12 : 13);
                sb.append(parameterTypes[i] == int[][].class ? "[[I" : "[[D");
                continue;
            }
            if (parameterTypes[i] == Quaterniond.class) {
                this.codeGenExp(args[i], 14);
                sb.append("Lorg/joml/Quaterniond;");
                continue;
            }
            this.codeGenExp(args[i], parameterTypes[i] == Integer.TYPE ? 10 : 7);
            sb.append(parameterTypes[i] == Integer.TYPE ? "I" : "D");
        }
        sb.append(")");
        if (returnType.isArray()) {
            if (returnType == int[][].class) {
                sb.append("[[I");
                this.mv.visitMethodInsn(184, Type.getInternalName(method.getDeclaringClass()), name, sb.toString(), false);
                return 12;
            }
            sb.append("[[D");
            this.mv.visitMethodInsn(184, Type.getInternalName(method.getDeclaringClass()), name, sb.toString(), false);
            return 13;
        }
        if (returnType == Long.TYPE) {
            sb.append("J");
            this.mv.visitMethodInsn(184, Type.getInternalName(method.getDeclaringClass()), name, sb.toString(), false);
            this.mv.visitInsn(136);
            return 10;
        }
        if (returnType == Quaterniond.class) {
            sb.append("Lorg/joml/Quaterniond;");
            this.mv.visitMethodInsn(184, Type.getInternalName(method.getDeclaringClass()), name, sb.toString(), false);
            return 14;
        }
        sb.append(returnType == Integer.TYPE ? "I" : "D");
        this.mv.visitMethodInsn(184, Type.getInternalName(method.getDeclaringClass()), name, sb.toString(), false);
        return returnType == Integer.TYPE ? 10 : 7;
    }

    private static Method getMethod(String name, Expression[] args, ArrayList<Method> methods) {
        int maxSimilarity = 0;
        int maxSimilarityIndex = -1;
        if (args.length == 0) {
            return methods.getFirst();
        }
        block7: for (int i = 0; i < methods.size(); ++i) {
            Method method = methods.get(i);
            Class<?>[] parameterTypes = method.getParameterTypes();
            int similarity = 0;
            int j = 0;
            while (true) {
                block24: {
                    block23: {
                        if (j >= args.length) break block23;
                        switch (args[j].returnType) {
                            case 7: {
                                if (parameterTypes[j] == Integer.TYPE) {
                                    similarity += 4;
                                } else {
                                    if (parameterTypes[j] != Double.TYPE) continue block7;
                                    similarity += 6;
                                }
                                break block24;
                            }
                            case 10: {
                                if (parameterTypes[j] == Integer.TYPE) {
                                    similarity += 6;
                                } else {
                                    if (parameterTypes[j] != Double.TYPE) continue block7;
                                    similarity += 5;
                                }
                                break block24;
                            }
                            case 12: {
                                if (parameterTypes[j] == int[][].class) {
                                    similarity += 6;
                                } else if (parameterTypes[j] == Integer.TYPE) {
                                    similarity += 3;
                                } else {
                                    if (parameterTypes[j] != Double.TYPE) continue block7;
                                    similarity += 2;
                                }
                                break block24;
                            }
                            case 13: {
                                if (parameterTypes[j] == double[][].class) {
                                    similarity += 6;
                                } else if (parameterTypes[j] == Integer.TYPE) {
                                    ++similarity;
                                } else {
                                    if (parameterTypes[j] != Double.TYPE) continue block7;
                                    similarity += 3;
                                }
                                break block24;
                            }
                            case 14: {
                                if (parameterTypes[j] != Quaterniond.class) continue block7;
                                similarity += 999;
                                break block24;
                            }
                            default: {
                                throw new RuntimeException("bad type: " + args[j].returnType);
                            }
                        }
                    }
                    if (similarity <= maxSimilarity) continue block7;
                    maxSimilarity = similarity;
                    maxSimilarityIndex = i;
                    continue block7;
                }
                ++j;
            }
        }
        if (maxSimilarityIndex == -1) {
            throw new RuntimeException("function not found: " + name);
        }
        return methods.get(maxSimilarityIndex);
    }

    private int codeGenAssignExp(Expression[] varList, Expression[] expList, boolean needReturn) {
        int i;
        int[] types = new int[expList.length];
        for (i = 0; i < expList.length; ++i) {
            Expression expression = varList[i];
            if (expression instanceof Expression.NameExp) {
                Expression.NameExp ne = (Expression.NameExp)expression;
                if (FIELDS.contains(ne.name)) {
                    this.mv.visitVarInsn(25, 0);
                }
            }
            types[i] = this.codeGenExp(expList[i], -1);
        }
        if (needReturn) {
            this.mv.visitInsn(types[expList.length - 1] == 7 ? 92 : 89);
            this.codeGenStore("__RETURN", types[expList.length - 1]);
        }
        for (i = varList.length - 1; i >= 0; --i) {
            Expression expression = varList[i];
            if (expression instanceof Expression.NameMatrixExp) {
                Expression.NameMatrixExp nme = (Expression.NameMatrixExp)expression;
                if (types[i] != 12 && types[i] != 13) {
                    throw new RuntimeException("can't deconstruction number: " + types[i]);
                }
                Expression.NameExp[][] names = nme.names;
                for (int j = 0; j < names.length; ++j) {
                    if (j < names.length - 1) {
                        this.mv.visitInsn(89);
                    }
                    this.codeGenLoadInteger(j);
                    this.mv.visitInsn(50);
                    for (int k = 0; k < names[j].length; ++k) {
                        if (k < names[j].length - 1) {
                            this.mv.visitInsn(89);
                        }
                        this.codeGenLoadInteger(k);
                        this.mv.visitInsn(types[i] == 12 ? 46 : 49);
                        this.codeGenStore("__TEMP", types[i] == 12 ? 10 : 7);
                        this.mv.visitVarInsn(25, 0);
                        this.codeGenNameExp("__TEMP");
                        this.codeGenStore(names[j][k].name, types[i] == 12 ? 10 : 7);
                    }
                }
                continue;
            }
            expression = varList[i];
            if (!(expression instanceof Expression.NameExp)) continue;
            Expression.NameExp ne = (Expression.NameExp)expression;
            this.codeGenStore(ne.name, types[i]);
        }
        if (needReturn) {
            this.codeGenNameExp("__RETURN");
        }
        return needReturn ? types[expList.length - 1] : 0;
    }

    private int codeGenTernaryExp(Expression.TernaryExp exp) {
        if (exp.returnType == -1) {
            this.startSimulation();
            int t1 = this.codeGenExp(exp.trueExp, -1);
            int t2 = this.codeGenExp(exp.falseExp, -1);
            this.stopSimulation();
            if (t1 == 10 && t2 == 10) {
                exp.returnType = 10;
            } else if (!(t1 != 10 && t1 != 7 || t2 != 10 && t2 != 7)) {
                exp.returnType = 7;
            } else if (t1 == 12 && t2 == 12) {
                exp.returnType = 12;
            } else if (t1 == 13 && t2 == 13) {
                exp.returnType = 13;
            } else if (!(t1 != 12 && t1 != 13 || t2 != 12 && t2 != 13)) {
                exp.returnType = 13;
            } else {
                throw new RuntimeException("Ternary operator only supports numeric or matrix types, got: " + t1 + " and " + t2);
            }
        }
        int targetType = exp.returnType;
        Label falseLabel = new Label();
        Label endLabel = new Label();
        this.codeGenExp(exp.cond, 10);
        this.mv.visitJumpInsn(153, falseLabel);
        this.codeGenExp(exp.trueExp, targetType);
        int resultVar = this.maxLocal++;
        if (targetType == 7) {
            this.mv.visitVarInsn(57, resultVar);
            this.maxLocal += 2;
        } else if (targetType == 12 || targetType == 13) {
            this.mv.visitVarInsn(58, resultVar);
            ++this.maxLocal;
        } else {
            this.mv.visitVarInsn(54, resultVar);
        }
        this.mv.visitJumpInsn(167, endLabel);
        this.mv.visitLabel(falseLabel);
        this.codeGenExp(exp.falseExp, targetType);
        if (targetType == 7) {
            this.mv.visitVarInsn(57, resultVar);
        } else if (targetType == 12 || targetType == 13) {
            this.mv.visitVarInsn(58, resultVar);
        } else {
            this.mv.visitVarInsn(54, resultVar);
        }
        this.mv.visitLabel(endLabel);
        if (targetType == 7) {
            this.mv.visitVarInsn(24, resultVar);
        } else if (targetType == 12 || targetType == 13) {
            this.mv.visitVarInsn(25, resultVar);
        } else {
            this.mv.visitVarInsn(21, resultVar);
        }
        return targetType;
    }

    private int codeGenTypeTransform(int sourceType, int targetType) {
        if (targetType == -1) {
            return sourceType;
        }
        if (sourceType == targetType) {
            return targetType;
        }
        if (targetType == 0) {
            if (sourceType == 7) {
                this.mv.visitInsn(88);
            } else {
                this.mv.visitInsn(87);
            }
            return targetType;
        }
        switch (sourceType) {
            case 7: {
                switch (targetType) {
                    case 10: {
                        this.mv.visitInsn(142);
                        return targetType;
                    }
                    case 12: {
                        this.mv.visitInsn(142);
                        this.mv.visitMethodInsn(184, "net/hackermdch/exparticle/util/MatrixUtil", "toMat", "(I)[[I", false);
                        return targetType;
                    }
                    case 13: {
                        this.mv.visitMethodInsn(184, "net/hackermdch/exparticle/util/MatrixUtil", "toMat", "(D)[[D", false);
                        return targetType;
                    }
                }
                throw new RuntimeException("bad type: " + targetType);
            }
            case 10: {
                switch (targetType) {
                    case 7: {
                        this.mv.visitInsn(135);
                        return targetType;
                    }
                    case 12: {
                        this.mv.visitMethodInsn(184, "net/hackermdch/exparticle/util/MatrixUtil", "toMat", "(I)[[I", false);
                        return targetType;
                    }
                    case 13: {
                        this.mv.visitInsn(135);
                        this.mv.visitMethodInsn(184, "net/hackermdch/exparticle/util/MatrixUtil", "toMat", "(D)[[D", false);
                        return targetType;
                    }
                }
                throw new RuntimeException("bad type: " + targetType);
            }
            case 12: {
                switch (targetType) {
                    case 7: {
                        this.mv.visitMethodInsn(184, "net/hackermdch/exparticle/util/MatrixUtil", "toNumber", "([[I)I", false);
                        this.mv.visitInsn(135);
                        return targetType;
                    }
                    case 10: {
                        this.mv.visitMethodInsn(184, "net/hackermdch/exparticle/util/MatrixUtil", "toNumber", "([[I)I", false);
                        return targetType;
                    }
                    case 13: {
                        this.mv.visitMethodInsn(184, "net/hackermdch/exparticle/util/MatrixUtil", "matToMat", "([[I)[[D", false);
                        return targetType;
                    }
                }
                throw new RuntimeException("bad type: " + targetType);
            }
            case 13: {
                switch (targetType) {
                    case 7: {
                        this.mv.visitMethodInsn(184, "net/hackermdch/exparticle/util/MatrixUtil", "toNumber", "([[D)D", false);
                        return targetType;
                    }
                    case 10: {
                        this.mv.visitMethodInsn(184, "net/hackermdch/exparticle/util/MatrixUtil", "toNumber", "([[D)D", false);
                        this.mv.visitInsn(142);
                        return targetType;
                    }
                    case 12: {
                        this.mv.visitMethodInsn(184, "net/hackermdch/exparticle/util/MatrixUtil", "matToMat", "([[D)[[I", false);
                        return targetType;
                    }
                }
                throw new RuntimeException("bad type: " + targetType);
            }
        }
        throw new RuntimeException("bad type: " + targetType);
    }

    private void codeGenLocal(String name, int targetType) {
        LocalVarInfo info = this.localVars.get(name);
        switch (info.type) {
            case 7: {
                this.codeGenTypeTransform(targetType, 7);
                this.mv.visitVarInsn(57, info.index);
                return;
            }
            case 10: {
                this.codeGenTypeTransform(targetType, 10);
                this.mv.visitVarInsn(54, info.index);
                return;
            }
            case 12: {
                this.codeGenTypeTransform(targetType, 12);
                this.mv.visitVarInsn(58, info.index);
                return;
            }
            case 13: {
                this.codeGenTypeTransform(targetType, 13);
                this.mv.visitVarInsn(58, info.index);
                return;
            }
        }
        throw new RuntimeException("bad type: " + info.type);
    }

    private void codeGenStore(String name, int targetType) {
        if (FIELDS.contains(name)) {
            this.codeGenTypeTransform(targetType, 7);
            this.mv.visitFieldInsn(181, "net/hackermdch/exparticle/util/ParticleStruct", name, "D");
        } else {
            if (this.localVars.containsKey(name)) {
                this.codeGenLocal(name, targetType);
                return;
            }
            GlobalVariableUtil.Type type = GlobalVariableUtil.find(name);
            if (type != GlobalVariableUtil.Type.Undefined) {
                this.references.add(name);
                switch (type) {
                    case Integer: {
                        this.codeGenTypeTransform(targetType, 10);
                        this.mv.visitLdcInsn((Object)name);
                        this.mv.visitMethodInsn(184, "net/hackermdch/exparticle/util/GlobalVariableUtil", "setInt", "(ILjava/lang/String;)V", false);
                        break;
                    }
                    case Double: {
                        this.codeGenTypeTransform(targetType, 7);
                        this.mv.visitLdcInsn((Object)name);
                        this.mv.visitMethodInsn(184, "net/hackermdch/exparticle/util/GlobalVariableUtil", "setDouble", "(DLjava/lang/String;)V", false);
                        break;
                    }
                    case Quaternion: {
                        this.codeGenTypeTransform(targetType, 14);
                        this.mv.visitLdcInsn((Object)name);
                        this.mv.visitMethodInsn(184, "net/hackermdch/exparticle/util/GlobalVariableUtil", "setQuaternion", "(Lorg/joml/Quaterniond;Ljava/lang/String;)V", false);
                    }
                }
                return;
            }
            this.addLocalVar(name, targetType);
            this.codeGenLocal(name, targetType);
        }
    }

    private int upwardType(int ltype, int rtype) {
        if (Math.max(ltype, rtype) <= 0) {
            throw new RuntimeException("bad type");
        }
        if (ltype == 10 && rtype == 10) {
            return 10;
        }
        return !(ltype == 10 && rtype == 7 || ltype == 7 && rtype == 10 || ltype == 7 && rtype == 7) ? -1 : 7;
    }

    private void addLocalVar(String name, int type) {
        int index = this.maxLocal++;
        if (type == 7) {
            this.maxLocal += 2;
        }
        this.localVars.put(name, new LocalVarInfo(type, index));
    }

    private void startSimulation() {
        if (this.simulationCount++ == 0) {
            this.simulationMv = this.mv;
            this.mv = new MethodVisitor(this, 589824){};
        }
    }

    private void stopSimulation() {
        if (--this.simulationCount == 0) {
            this.mv = this.simulationMv;
        }
    }

    static {
        METHODS = (Method[])Stream.concat(Arrays.stream(Math.class.getMethods()), Arrays.stream(ExFunctions.class.getMethods())).toArray(Method[]::new);
        IOP2OOP.put((Object)EnumToken.LT, 162);
        IOP2OOP.put((Object)EnumToken.LE, 163);
        IOP2OOP.put((Object)EnumToken.GT, 164);
        IOP2OOP.put((Object)EnumToken.GE, 161);
        IOP2OOP.put((Object)EnumToken.EQ, 160);
        IOP2OOP.put((Object)EnumToken.NEQ, 159);
        DOP2OOP.put((Object)EnumToken.LT, 152);
        DOP2OOP.put((Object)EnumToken.LE, 152);
        DOP2OOP.put((Object)EnumToken.GT, 151);
        DOP2OOP.put((Object)EnumToken.GE, 151);
        DOP2OOP.put((Object)EnumToken.EQ, 151);
        DOP2OOP.put((Object)EnumToken.NEQ, 151);
        DIOP2OOP.put((Object)EnumToken.LT, 156);
        DIOP2OOP.put((Object)EnumToken.LE, 157);
        DIOP2OOP.put((Object)EnumToken.GT, 158);
        DIOP2OOP.put((Object)EnumToken.GE, 155);
        DIOP2OOP.put((Object)EnumToken.EQ, 154);
        DIOP2OOP.put((Object)EnumToken.NEQ, 153);
        ImmutableList.Builder builder = ImmutableList.builder();
        for (Field field : ParticleStruct.class.getFields()) {
            int modifiers = field.getModifiers();
            if (!Modifier.isPublic(modifiers) || Modifier.isStatic(modifiers)) continue;
            builder.add((Object)field.getName());
        }
        FIELDS = builder.build();
    }

    private record LocalVarInfo(int type, int index) {
    }
}

