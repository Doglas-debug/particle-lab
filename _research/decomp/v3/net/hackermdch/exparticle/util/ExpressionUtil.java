/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.google.common.base.Strings
 *  org.joml.Quaterniond
 */
package net.hackermdch.exparticle.util;

import com.google.common.base.Strings;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.hackermdch.exparticle.util.ClassExpression;
import net.hackermdch.exparticle.util.ClientMessageUtil;
import net.hackermdch.exparticle.util.ExFunctions;
import net.hackermdch.exparticle.util.IExecutable;
import org.joml.Quaterniond;

public class ExpressionUtil {
    private static final Pattern raw = Pattern.compile("^\\(\\s*([^,]+?)\\s*,\\s*([^,]+?)\\s*,\\s*([^,]+?)\\s*,\\s*([^,]+?)\\s*\\)$");
    private static final Pattern euler = Pattern.compile("^euler\\(\\s*([^,]+?)\\s*,\\s*([^,]+?)\\s*,\\s*([^,]+?)\\s*\\)$");

    public static IExecutable parse(String expression) {
        if (!Strings.isNullOrEmpty((String)expression) && !expression.equals("null")) {
            try {
                return ClassExpression.parse(expression);
            }
            catch (RuntimeException e) {
                ClientMessageUtil.addChatMessage(e);
                throw e;
            }
        }
        return null;
    }

    public static Quaterniond toQuaternion(String expression) {
        if (expression != null && !expression.isEmpty()) {
            Matcher matcher = raw.matcher(expression);
            if (matcher.matches()) {
                return new Quaterniond(Double.parseDouble(matcher.group(1)), Double.parseDouble(matcher.group(2)), Double.parseDouble(matcher.group(3)), Double.parseDouble(matcher.group(4)));
            }
            matcher = euler.matcher(expression);
            if (matcher.matches()) {
                return ExFunctions.e2qd(Double.parseDouble(matcher.group(1)), Double.parseDouble(matcher.group(2)), Double.parseDouble(matcher.group(3)));
            }
            throw new IllegalArgumentException(expression);
        }
        return new Quaterniond();
    }
}

