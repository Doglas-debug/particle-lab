/*
 * Decompiled with CFR 0.152.
 */
package com.isgk.exparticle.util;

import com.isgk.exparticle.util.ClientMessageUtil;
import com.isgk.exparticle.util.CodeGen;
import com.isgk.exparticle.util.Expression;
import com.isgk.exparticle.util.IExecutable;
import com.isgk.exparticle.util.Lexer;
import com.isgk.exparticle.util.Parser;
import com.isgk.exparticle.util.ParticleStruct;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

public class ClassExpression
implements IExecutable {
    private static Map<String, Method> cache = new HashMap<String, Method>();
    private static int index = 0;
    private ParticleStruct struct = new ParticleStruct();
    private Method method;

    private ClassExpression(String expression) {
        Lexer lexer = new Lexer(expression);
        Expression[] exps = Parser.parseBlock(lexer);
        CodeGen codeGen = new CodeGen(exps);
        Class<?> clazz = codeGen.codeGenBlock("EXP_" + index++);
        try {
            this.method = clazz.getMethod("invoke", ParticleStruct.class);
        }
        catch (NoSuchMethodException | SecurityException e) {
            throw new RuntimeException(e);
        }
    }

    private ClassExpression(Method method) {
        this.method = method;
    }

    public static ClassExpression parse(String expression) {
        if (cache.containsKey(expression)) {
            return new ClassExpression(cache.get(expression));
        }
        ClassExpression instance = new ClassExpression(expression);
        cache.put(expression, instance.method);
        return instance;
    }

    @Override
    public ParticleStruct getData() {
        return this.struct;
    }

    @Override
    public int invoke() {
        try {
            return (Integer)this.method.invoke(null, this.struct);
        }
        catch (IllegalAccessException | IllegalArgumentException | InvocationTargetException e) {
            ClientMessageUtil.addChatMessage(e);
            throw new RuntimeException(e);
        }
    }
}

