/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.client.Minecraft
 *  net.minecraft.network.chat.Component
 */
package net.hackermdch.exparticle.util;

import java.io.PrintStream;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

public class ClientMessageUtil {
    private static final Minecraft CLIENT = Minecraft.getInstance();

    public static void addChatMessage(Throwable e) {
        e.printStackTrace(new PrintStream(System.out){

            @Override
            public void println(Object x) {
                ClientMessageUtil.CLIENT.gui.getChat().addMessage((Component)Component.literal((String)x.toString()));
            }
        });
    }

    public static void addChatMessage(Component message) {
        ClientMessageUtil.CLIENT.gui.getChat().addMessage(message);
    }
}

