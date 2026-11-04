/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.mojang.blaze3d.pipeline.TextureTarget
 *  com.mojang.blaze3d.platform.NativeImage
 *  com.mojang.blaze3d.platform.NativeImage$Format
 *  com.mojang.blaze3d.systems.RenderSystem
 *  com.mojang.blaze3d.vertex.ByteBufferBuilder
 *  com.mojang.blaze3d.vertex.VertexSorting
 *  net.minecraft.client.Minecraft
 *  net.minecraft.client.gui.Font
 *  net.minecraft.client.gui.Font$DisplayMode
 *  net.minecraft.client.renderer.MultiBufferSource
 *  net.minecraft.client.renderer.MultiBufferSource$BufferSource
 *  net.minecraft.network.chat.Component
 *  net.minecraft.network.chat.FormattedText
 *  org.joml.Matrix4f
 *  org.lwjgl.opengl.GL32
 *  org.lwjgl.system.MemoryUtil
 */
package net.hackermdch.exparticle.util;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.VertexSorting;
import java.nio.ByteBuffer;
import java.util.Objects;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL32;
import org.lwjgl.system.MemoryUtil;

public class TextUtil {
    private static final ByteBufferBuilder buffer = new ByteBufferBuilder(0x200000);

    public static NativeImage toImage(Component text, float scale) {
        Font font = Minecraft.getInstance().font;
        int width = (int)((float)font.width((FormattedText)text) * scale);
        Objects.requireNonNull(font);
        int height = (int)(9.0f * scale);
        if (scale == 0.0f) {
            return new NativeImage(NativeImage.Format.RGBA, 1, 1, false);
        }
        TextureTarget rt = new TextureTarget(width, height, false, false);
        NativeImage img = new NativeImage(NativeImage.Format.RGBA, width, height, false);
        ByteBuffer buff = ByteBuffer.allocateDirect(width * height * 4);
        MultiBufferSource.BufferSource bufferSource = MultiBufferSource.immediate((ByteBufferBuilder)buffer);
        Matrix4f pm = RenderSystem.getProjectionMatrix();
        VertexSorting vs = RenderSystem.getVertexSorting();
        rt.setClearColor(0.0f, 0.0f, 0.0f, 0.0f);
        rt.clear(false);
        rt.bindWrite(true);
        RenderSystem.setProjectionMatrix((Matrix4f)new Matrix4f().setOrtho(0.0f, (float)width, (float)height, 0.0f, 0.0f, 1000.0f), (VertexSorting)VertexSorting.ORTHOGRAPHIC_Z);
        font.drawInBatch(text, 0.0f, 0.0f, -1, false, new Matrix4f().scale(scale, scale, 1.0f), (MultiBufferSource)bufferSource, Font.DisplayMode.NORMAL, 0, 0xF000F0);
        bufferSource.endBatch();
        RenderSystem.setProjectionMatrix((Matrix4f)pm, (VertexSorting)vs);
        GL32.glPixelStorei((int)3333, (int)1);
        GL32.glReadPixels((int)0, (int)0, (int)width, (int)height, (int)6408, (int)5121, (ByteBuffer)buff);
        MemoryUtil.memCopy((long)MemoryUtil.memAddress((ByteBuffer)buff), (long)img.pixels, (long)buff.capacity());
        rt.destroyBuffers();
        Minecraft.getInstance().getMainRenderTarget().bindWrite(true);
        return img;
    }
}

