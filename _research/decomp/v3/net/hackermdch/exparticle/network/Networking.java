/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.neoforged.bus.api.IEventBus
 *  net.neoforged.neoforge.network.registration.PayloadRegistrar
 */
package net.hackermdch.exparticle.network;

import net.hackermdch.exparticle.network.ClearCachePayload;
import net.hackermdch.exparticle.network.ClearParticlePayload;
import net.hackermdch.exparticle.network.ConditionalPayload;
import net.hackermdch.exparticle.network.CustomConditionalPayload;
import net.hackermdch.exparticle.network.CustomImageMatrixPayload;
import net.hackermdch.exparticle.network.CustomImagePayload;
import net.hackermdch.exparticle.network.CustomNormalPayload;
import net.hackermdch.exparticle.network.CustomParameterPayload;
import net.hackermdch.exparticle.network.CustomVideoMatrixPayload;
import net.hackermdch.exparticle.network.CustomVideoPayload;
import net.hackermdch.exparticle.network.GlobalVariablePayload;
import net.hackermdch.exparticle.network.GroupChangePayload;
import net.hackermdch.exparticle.network.GroupRemovePayload;
import net.hackermdch.exparticle.network.ImageMatrixPayload;
import net.hackermdch.exparticle.network.ImagePayload;
import net.hackermdch.exparticle.network.NormalPayload;
import net.hackermdch.exparticle.network.ParameterPayload;
import net.hackermdch.exparticle.network.TextPayload;
import net.hackermdch.exparticle.network.UserFunctionPayload;
import net.hackermdch.exparticle.network.VideoMatrixPayload;
import net.hackermdch.exparticle.network.VideoPayload;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

public class Networking {
    private static void register(PayloadRegistrar registrar) {
        ClearParticlePayload.register(registrar);
        ClearCachePayload.register(registrar);
        NormalPayload.register(registrar);
        ConditionalPayload.register(registrar);
        ParameterPayload.register(registrar);
        ImagePayload.register(registrar);
        ImageMatrixPayload.register(registrar);
        VideoPayload.register(registrar);
        VideoMatrixPayload.register(registrar);
        TextPayload.register(registrar);
        GroupRemovePayload.register(registrar);
        GroupChangePayload.register(registrar);
        GlobalVariablePayload.register(registrar);
        UserFunctionPayload.register(registrar);
        CustomNormalPayload.register(registrar);
        CustomConditionalPayload.register(registrar);
        CustomParameterPayload.register(registrar);
        CustomImagePayload.register(registrar);
        CustomImageMatrixPayload.register(registrar);
        CustomVideoPayload.register(registrar);
        CustomVideoMatrixPayload.register(registrar);
    }

    public static void register(IEventBus bus) {
        bus.addListener(e -> Networking.register(e.registrar("exparticle")));
    }
}

