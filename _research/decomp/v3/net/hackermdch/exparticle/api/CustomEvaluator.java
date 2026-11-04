/*
 * Decompiled with CFR 0.152.
 */
package net.hackermdch.exparticle.api;

import java.util.function.ToIntFunction;
import net.hackermdch.exparticle.util.IExecutable;
import net.hackermdch.exparticle.util.ParticleStruct;

public final class CustomEvaluator
implements IExecutable {
    private final ParticleStruct struct = new ParticleStruct();
    private final ToIntFunction<ParticleStruct> function;

    private CustomEvaluator(ToIntFunction<ParticleStruct> function) {
        this.function = function;
    }

    public static CustomEvaluator of(ToIntFunction<ParticleStruct> function) {
        return new CustomEvaluator(function);
    }

    @Override
    public ParticleStruct getData() {
        return this.struct;
    }

    @Override
    public int invoke() {
        return this.function.applyAsInt(this.struct);
    }
}

