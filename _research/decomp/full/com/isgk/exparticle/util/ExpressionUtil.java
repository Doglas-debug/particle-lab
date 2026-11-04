/*
 * Decompiled with CFR 0.152.
 */
package com.isgk.exparticle.util;

import com.isgk.exparticle.util.ClassExpression;
import com.isgk.exparticle.util.ClientMessageUtil;
import com.isgk.exparticle.util.IExecutable;

public class ExpressionUtil {
    public static IExecutable prase(String expression) {
        if (expression == null || expression.equals("null")) {
            return null;
        }
        try {
            return ClassExpression.parse(expression);
        }
        catch (RuntimeException e) {
            ClientMessageUtil.addChatMessage(e);
            throw e;
        }
    }
}

