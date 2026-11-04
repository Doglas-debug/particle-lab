/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.class_2561
 *  net.minecraft.class_2585
 *  net.minecraft.class_310
 */
package com.isgk.exparticle.util;

import java.io.PrintStream;
import net.minecraft.class_2561;
import net.minecraft.class_2585;
import net.minecraft.class_310;

public class ClientMessageUtil {
    private static final class_310 CLIENT = class_310.method_1551();

    public static void addChatMessage(Throwable e) {
        e.printStackTrace(new PrintStream(System.out){

            @Override
            public void println(Object x) {
                CLIENT.field_1705.method_1743().method_1812((class_2561)new class_2585(x.toString()));
            }
        });
    }
}

