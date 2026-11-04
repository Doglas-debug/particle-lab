/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.core.Registry
 *  net.minecraft.core.particles.ParticleOptions
 *  net.minecraft.core.particles.ParticleType
 *  net.minecraft.core.registries.BuiltInRegistries
 *  net.minecraft.network.FriendlyByteBuf
 *  net.minecraft.network.RegistryFriendlyByteBuf
 *  net.minecraft.network.codec.StreamCodec
 *  net.minecraft.network.protocol.common.custom.CustomPacketPayload
 *  net.minecraft.network.protocol.common.custom.CustomPacketPayload$Type
 *  net.minecraft.resources.ResourceLocation
 *  net.minecraft.world.phys.Vec3
 *  net.neoforged.neoforge.network.handling.IPayloadContext
 *  net.neoforged.neoforge.network.registration.PayloadRegistrar
 *  org.jetbrains.annotations.NotNull
 */
package net.hackermdch.exparticle.network;

import java.awt.image.BufferedImage;
import java.io.IOException;
import net.hackermdch.exparticle.network.NetworkUtils;
import net.hackermdch.exparticle.util.ClientMessageUtil;
import net.hackermdch.exparticle.util.CustomParticleBuilder;
import net.hackermdch.exparticle.util.ExpressionUtil;
import net.hackermdch.exparticle.util.IExecutable;
import net.hackermdch.exparticle.util.ImageUtil;
import net.hackermdch.exparticle.util.MatrixUtil;
import net.hackermdch.exparticle.util.ParticleStruct;
import net.minecraft.core.Registry;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import org.jetbrains.annotations.NotNull;

public class CustomImageMatrixPayload
implements CustomPacketPayload {
    private static final CustomPacketPayload.Type<CustomImageMatrixPayload> TYPE = new CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath((String)"exparticle", (String)"custom_image_matrix"));
    private static final StreamCodec<RegistryFriendlyByteBuf, CustomImageMatrixPayload> CODEC = StreamCodec.ofMember(CustomImageMatrixPayload::write, CustomImageMatrixPayload::new);
    private final double x;
    private final double y;
    private final double z;
    private final String path;
    private final double scaling;
    private final double[][] matrix;
    private final double dpb;
    private final String attrExpression;
    private final boolean hasSpeedExpression;
    private final String speedExpression;
    private final double speedStep;
    private final String group;
    private final ParticleOptions effect;

    public CustomImageMatrixPayload(ParticleOptions effect, Vec3 pos, String path, double scaling, String matrixStr, double dpb, String attrExpression, String speedExpression, double speedStep, String group) {
        this.effect = effect;
        this.x = pos.x;
        this.y = pos.y;
        this.z = pos.z;
        this.path = path;
        this.scaling = scaling;
        this.matrix = MatrixUtil.toMat(matrixStr);
        this.dpb = dpb;
        this.attrExpression = attrExpression;
        this.hasSpeedExpression = NetworkUtils.validString(speedExpression);
        this.speedExpression = speedExpression;
        this.speedStep = speedStep;
        this.group = group;
    }

    private CustomImageMatrixPayload(RegistryFriendlyByteBuf buf) {
        ParticleType type = (ParticleType)buf.readById(arg_0 -> ((Registry)BuiltInRegistries.PARTICLE_TYPE).byId(arg_0));
        this.x = buf.readDouble();
        this.y = buf.readDouble();
        this.z = buf.readDouble();
        this.path = buf.readUtf();
        this.scaling = buf.readDouble();
        int rows = buf.readInt();
        int cols = buf.readInt();
        this.matrix = new double[rows][cols];
        for (int i = 0; i < rows; ++i) {
            for (int j = 0; j < cols; ++j) {
                this.matrix[i][j] = buf.readDouble();
            }
        }
        this.dpb = buf.readDouble();
        this.attrExpression = NetworkUtils.readString((FriendlyByteBuf)buf, buf.readBoolean(), null);
        this.hasSpeedExpression = buf.readBoolean();
        this.speedExpression = NetworkUtils.readString((FriendlyByteBuf)buf, this.hasSpeedExpression, null);
        this.speedStep = NetworkUtils.readDouble((FriendlyByteBuf)buf, this.hasSpeedExpression, 1.0);
        this.group = NetworkUtils.readString((FriendlyByteBuf)buf, buf.readBoolean(), null);
        this.effect = (ParticleOptions)type.streamCodec().decode((Object)buf);
    }

    private void write(RegistryFriendlyByteBuf buf) {
        ParticleType type = this.effect.getType();
        buf.writeById(arg_0 -> ((Registry)BuiltInRegistries.PARTICLE_TYPE).getId(arg_0), (Object)type);
        buf.writeDouble(this.x);
        buf.writeDouble(this.y);
        buf.writeDouble(this.z);
        buf.writeUtf(this.path);
        buf.writeDouble(this.scaling);
        buf.writeInt(this.matrix.length);
        buf.writeInt(this.matrix[0].length);
        double[][] dArray = this.matrix;
        int n = dArray.length;
        for (int i = 0; i < n; ++i) {
            double[] row;
            for (double val : row = dArray[i]) {
                buf.writeDouble(val);
            }
        }
        buf.writeDouble(this.dpb);
        boolean hasAttrExpression = NetworkUtils.validString(this.attrExpression);
        buf.writeBoolean(hasAttrExpression);
        if (hasAttrExpression) {
            buf.writeUtf(this.attrExpression);
        }
        buf.writeBoolean(this.hasSpeedExpression);
        if (this.hasSpeedExpression) {
            buf.writeUtf(this.speedExpression);
            buf.writeDouble(this.speedStep);
        }
        boolean flag = NetworkUtils.validString(this.group);
        buf.writeBoolean(flag);
        if (flag) {
            buf.writeUtf(this.group);
        }
        type.streamCodec().encode((Object)buf, (Object)this.effect);
    }

    private void handle(IPayloadContext context) {
        context.enqueueWork(() -> {
            IExecutable attrExe = ExpressionUtil.parse(this.attrExpression);
            boolean hasAttrExpression = attrExe != null;
            ParticleStruct data = hasAttrExpression ? attrExe.getData() : new ParticleStruct();
            try {
                BufferedImage image = ImageUtil.readImage(this.path, this.scaling, true);
                int rows = image.getHeight();
                int cols = image.getWidth();
                for (int row = 0; row < rows; ++row) {
                    for (int col = 0; col < cols; ++col) {
                        if (hasAttrExpression) {
                            attrExe.invoke();
                        }
                        int pixel = image.getRGB(col, row);
                        float alpha = (float)((pixel & 0xFF000000) >>> 24) / 255.0f;
                        float red = (float)((pixel & 0xFF0000) >>> 16) / 255.0f;
                        float green = (float)((pixel & 0xFF00) >>> 8) / 255.0f;
                        float blue = (float)(pixel & 0xFF) / 255.0f;
                        double[][] pos = MatrixUtil.matDiv(MatrixUtil.matMul(this.matrix, (int[][])new int[][]{{col}, {row}, {0}, {1}}), this.dpb);
                        double dx = pos[0][0];
                        double dy = pos[1][0];
                        double dz = pos[2][0];
                        if (alpha == 0.0f) continue;
                        data.cr = red;
                        data.cg = green;
                        data.cb = blue;
                        data.alpha = alpha;
                        CustomParticleBuilder.buildParticle(this.effect, this.x + dx, this.y + dy, this.z + dz, this.x, this.y, this.z, this.speedExpression, this.speedStep, this.group, data);
                    }
                }
            }
            catch (IOException e) {
                ClientMessageUtil.addChatMessage(e);
            }
        });
    }

    @NotNull
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void register(PayloadRegistrar registrar) {
        registrar.playBidirectional(TYPE, CODEC, CustomImageMatrixPayload::handle);
    }
}

