/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.google.common.collect.Maps
 */
package net.hackermdch.exparticle.util;

import com.google.common.collect.Maps;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Map;
import net.hackermdch.exparticle.util.ClientMessageUtil;
import net.hackermdch.exparticle.util.CodeGen;
import net.hackermdch.exparticle.util.Expression;
import net.hackermdch.exparticle.util.GlobalVariableUtil;
import net.hackermdch.exparticle.util.ICacheAble;
import net.hackermdch.exparticle.util.IExecutable;
import net.hackermdch.exparticle.util.Lexer;
import net.hackermdch.exparticle.util.Parser;
import net.hackermdch.exparticle.util.ParticleStruct;
import net.hackermdch.exparticle.util.UserFunctionUtil;

public class ClassExpression
implements IExecutable,
ICacheAble {
    private static final Map<String, ClassExpression> CACHE = Maps.newHashMap();
    private final ParticleStruct struct = new ParticleStruct();
    private final MethodHandle method;
    private boolean invalid;

    private ClassExpression(String expression) {
        Lexer lexer = new Lexer(expression);
        Expression[] es = Parser.parseBlock(lexer);
        CodeGen codeGen = new CodeGen(es);
        try {
            Class<?> clazz = codeGen.codeGenBlock();
            this.method = MethodHandles.lookup().findStatic(clazz, "invoke", MethodType.methodType(Integer.TYPE, ParticleStruct.class));
            for (String r : codeGen.references()) {
                GlobalVariableUtil.handle(r, this);
            }
            for (String r : codeGen.funcReferences()) {
                UserFunctionUtil.handle(r, this);
            }
        }
        catch (Throwable e) {
            throw new RuntimeException(e);
        }
    }

    private ClassExpression(ClassExpression other) {
        this.method = other.method;
        this.invalid = other.invalid;
    }

    public static void clear() {
        CACHE.clear();
    }

    @Override
    public void invalid() {
        this.invalid = true;
    }

    private static ClassExpression create(String expression) {
        ClassExpression instance = new ClassExpression(expression);
        CACHE.put(expression, instance);
        return instance;
    }

    public static ClassExpression parse(String expression) {
        if (CACHE.containsKey(expression)) {
            ClassExpression c = CACHE.get(expression);
            if (c.invalid) {
                return ClassExpression.create(expression);
            }
            return new ClassExpression(c);
        }
        return ClassExpression.create(expression);
    }

    @Override
    public ParticleStruct getData() {
        return this.struct;
    }

    @Override
    public int invoke() {
        try {
            return this.method.invokeExact(this.struct);
        }
        catch (Throwable e) {
            ClientMessageUtil.addChatMessage(e);
            throw new RuntimeException(e);
        }
    }
}

