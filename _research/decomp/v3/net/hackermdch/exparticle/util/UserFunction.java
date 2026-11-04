/*
 * Decompiled with CFR 0.152.
 */
package net.hackermdch.exparticle.util;

import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.util.Arrays;
import net.hackermdch.exparticle.util.CodeGen;
import net.hackermdch.exparticle.util.Expression;
import net.hackermdch.exparticle.util.GlobalVariableUtil;
import net.hackermdch.exparticle.util.ICacheAble;
import net.hackermdch.exparticle.util.Lexer;
import net.hackermdch.exparticle.util.Parser;
import net.hackermdch.exparticle.util.UserFunctionUtil;

public class UserFunction
implements ICacheAble {
    private final String name;
    final String[] args;
    final Type retType;
    final String signature;
    final String body;
    private Method method;
    boolean invalid;

    private UserFunction(String name, String[] args, Type retType, String body) {
        this.name = name;
        this.args = args;
        this.retType = retType;
        this.signature = String.format("(%s)D", "D".repeat(args.length));
        this.body = body;
    }

    @Override
    public void invalid() {
        this.invalid = true;
        UserFunctionUtil.define(this.name, this);
    }

    void recompile() {
        Lexer lexer = new Lexer(this.body);
        Expression[] es = Parser.parseBlock(lexer);
        CodeGen codeGen = new CodeGen(es);
        try {
            Class<?> clazz = codeGen.codeGenFunction(this.signature, switch (this.retType.ordinal()) {
                default -> throw new MatchException(null, null);
                case 0 -> 10;
                case 1 -> 7;
                case 2 -> 12;
                case 3 -> 13;
            }, this.args);
            this.method = clazz.getMethod("invoke", MethodType.fromMethodDescriptorString(this.signature, Thread.currentThread().getContextClassLoader()).parameterArray());
            for (String r : codeGen.references()) {
                GlobalVariableUtil.handle(r, this);
            }
            for (String r : codeGen.funcReferences()) {
                UserFunctionUtil.handle(r, this);
            }
        }
        catch (Throwable e) {
            this.method = null;
            throw new RuntimeException(e);
        }
    }

    public static UserFunction create(String name, String args, String body) {
        UserFunction uf = new UserFunction(name, (String[])Arrays.stream(args.split(",")).map(String::trim).toArray(String[]::new), Type.Double, body);
        uf.recompile();
        return uf;
    }

    public Method getMethod() {
        return this.method;
    }

    public static enum Type {
        Int,
        Double,
        IntMatrix,
        DoubleMatrix;

    }
}

