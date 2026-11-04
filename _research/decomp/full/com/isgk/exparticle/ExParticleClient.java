/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.fabricmc.api.ClientModInitializer
 *  net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
 *  net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking
 *  net.minecraft.class_2960
 */
package com.isgk.exparticle;

import com.isgk.exparticle.network.ClientNetworkHandler;
import com.isgk.exparticle.network.NetworkIdentifiers;
import com.isgk.exparticle.util.ParticleUtil;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.class_2960;

public class ExParticleClient
implements ClientModInitializer {
    public void onInitializeClient() {
        ClientTickEvents.START_CLIENT_TICK.register(ParticleUtil::onStartClientTick);
        ClientTickEvents.END_CLIENT_TICK.register(ParticleUtil::onEndClientTick);
        ClientPlayNetworking.registerGlobalReceiver((class_2960)NetworkIdentifiers.CLEAR_PARTICLE_PACKET_ID, ClientNetworkHandler::clearParticle);
        ClientPlayNetworking.registerGlobalReceiver((class_2960)NetworkIdentifiers.CLEAR_CACHE_PACKET_ID, ClientNetworkHandler::clearCache);
        ClientPlayNetworking.registerGlobalReceiver((class_2960)NetworkIdentifiers.NORMAT_PACKET_ID, ClientNetworkHandler::normal);
        ClientPlayNetworking.registerGlobalReceiver((class_2960)NetworkIdentifiers.CONDITIONAL_PACKET_ID, ClientNetworkHandler::conditional);
        ClientPlayNetworking.registerGlobalReceiver((class_2960)NetworkIdentifiers.PARAMETER_PACKET_ID, ClientNetworkHandler::parameter);
        ClientPlayNetworking.registerGlobalReceiver((class_2960)NetworkIdentifiers.IMAGE_PACKET_ID, ClientNetworkHandler::image);
        ClientPlayNetworking.registerGlobalReceiver((class_2960)NetworkIdentifiers.IMAGEMATRIX_PACKET_ID, ClientNetworkHandler::imageMatrix);
        ClientPlayNetworking.registerGlobalReceiver((class_2960)NetworkIdentifiers.GROUPREMOVE_PACKET_ID, ClientNetworkHandler::groupRemove);
        ClientPlayNetworking.registerGlobalReceiver((class_2960)NetworkIdentifiers.GROUPCHANGE_PACKET_ID, ClientNetworkHandler::groupChange);
    }
}

