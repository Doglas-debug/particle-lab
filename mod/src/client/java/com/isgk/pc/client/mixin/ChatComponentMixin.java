package com.isgk.pc.client.mixin;

import com.isgk.pc.client.http.ChatLog;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 把每一条进入聊天栏的消息抄一份给 {@link ChatLog}。
 *
 * <p>截获点选 {@code ChatComponent.logChatMessage}：这是原版"把这条消息写进 latest.log"
 * 的同一个方法，所以这里拿到的是玩家在聊天栏看到的原文，格式修饰符也在。
 * 换别的位置（比如 {@code addMessage}）会拿不到 {@code Component.getString()} 之前的
 * 最终形态，而且 {@code addMessage} 是 private、{@code logChatMessage} 也是 private，
 * 两者的注入代价一样，不如选语义最接近的那个。
 *
 * <p>注意抓的是 {@code toString()} 而非渲染后的样子：颜色用 § 码保留，
 * 验证脚本要判"是绿的还是红的"时才分得清。
 */
@Mixin(targets = "net.minecraft.client.gui.components.ChatComponent")
public class ChatComponentMixin {
    @Inject(method = "logChatMessage", at = @At("HEAD"))
    private void particlelab$captureChat(GuiMessage message, CallbackInfo ci) {
        if (message != null && message.content() != null) {
            ChatLog.add(message.content().getString());
        }
    }
}
