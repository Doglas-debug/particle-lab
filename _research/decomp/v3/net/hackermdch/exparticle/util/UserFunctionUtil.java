/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.network.chat.Component
 */
package net.hackermdch.exparticle.util;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.hackermdch.exparticle.ExParticle;
import net.hackermdch.exparticle.util.ClientMessageUtil;
import net.hackermdch.exparticle.util.ICacheAble;
import net.hackermdch.exparticle.util.UserFunction;
import net.minecraft.network.chat.Component;

public class UserFunctionUtil {
    private static final Map<String, UserFunction> functions = new HashMap<String, UserFunction>();
    private static final Map<String, List<ICacheAble>> handlers = new HashMap<String, List<ICacheAble>>();

    private static void update(String name) {
        if (handlers.containsKey(name)) {
            handlers.remove(name).forEach(ICacheAble::invalid);
        }
    }

    public static void handle(String name, ICacheAble c) {
        handlers.putIfAbsent(name, new ArrayList());
        List<ICacheAble> list = handlers.get(name);
        list.add(c);
    }

    public static void define(String name, UserFunction function) {
        functions.put(name, function);
        UserFunctionUtil.update(name);
    }

    public static void undefine(String name) {
        functions.remove(name);
        UserFunctionUtil.update(name);
    }

    public static UserFunction find(String name) {
        UserFunction f = functions.get(name);
        try {
            if (f != null) {
                if (f.invalid) {
                    f.recompile();
                }
                return f;
            }
        }
        catch (Throwable e) {
            UserFunctionUtil.undefine(name);
            ClientMessageUtil.addChatMessage(e);
            ExParticle.LOGGER.error("Recompile function failed: ", e);
        }
        return null;
    }

    public static void list() {
        for (Map.Entry<String, UserFunction> e : functions.entrySet()) {
            StringBuilder sb = new StringBuilder();
            for (String a : e.getValue().args) {
                sb.append(",");
                sb.append(a);
            }
            ClientMessageUtil.addChatMessage((Component)Component.literal((String)String.format("%s(%s) => %s", e.getKey(), sb.substring(1), e.getValue().body)));
        }
    }
}

