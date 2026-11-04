/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.client.particle.Particle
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

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.function.Predicate;
import net.hackermdch.exparticle.ExParticle;
import net.hackermdch.exparticle.network.NetworkUtils;
import net.hackermdch.exparticle.util.CustomParticleBuilder;
import net.hackermdch.exparticle.util.ExpressionUtil;
import net.hackermdch.exparticle.util.IExecutable;
import net.hackermdch.exparticle.util.MatrixUtil;
import net.hackermdch.exparticle.util.ParticleStruct;
import net.hackermdch.exparticle.util.ParticleUtil;
import net.hackermdch.exparticle.util.VideoUtil;
import net.minecraft.client.particle.Particle;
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

public class CustomVideoMatrixPayload
implements CustomPacketPayload {
    private static final CustomPacketPayload.Type<CustomVideoMatrixPayload> TYPE = new CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath((String)"exparticle", (String)"custom_video_matrix"));
    private static final StreamCodec<RegistryFriendlyByteBuf, CustomVideoMatrixPayload> CODEC = StreamCodec.ofMember(CustomVideoMatrixPayload::write, CustomVideoMatrixPayload::new);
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

    public CustomVideoMatrixPayload(ParticleOptions effect, Vec3 pos, String path, double scaling, String matrixStr, double dpb, String attrExpression, String speedExpression, double speedStep, String group) {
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

    private CustomVideoMatrixPayload(RegistryFriendlyByteBuf buf) {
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
            final IExecutable attrExe = ExpressionUtil.parse(this.attrExpression);
            final boolean hasAttrExpression = attrExe != null;
            final ParticleStruct data = hasAttrExpression ? attrExe.getData() : new ParticleStruct();
            Predicate<BufferedImage> consumer = new Predicate<BufferedImage>(){
                private int init = 0;
                private Particle[][] particles;

                @Override
                public boolean test(BufferedImage image) {
                    int width = image.getWidth();
                    int height = image.getHeight();
                    int dw = (int)((double)width * CustomVideoMatrixPayload.this.scaling);
                    int dh = (int)((double)height * CustomVideoMatrixPayload.this.scaling);
                    BufferedImage scaled = new BufferedImage(dw, dh, image.getType());
                    Graphics2D g = scaled.createGraphics();
                    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    g.drawImage(image, 0, 0, dw, dh, 0, 0, width, height, null);
                    g.dispose();
                    if (this.init == 0) {
                        this.init = 1;
                        this.particles = new Particle[dh][dw];
                        ParticleUtil.CLIENT.execute(() -> {
                            for (int row = 0; row < dh; ++row) {
                                for (int col = 0; col < dw; ++col) {
                                    int pixel = scaled.getRGB(col, row);
                                    float red = (float)((pixel & 0xFF0000) >>> 16) / 255.0f;
                                    float green = (float)((pixel & 0xFF00) >>> 8) / 255.0f;
                                    float blue = (float)(pixel & 0xFF) / 255.0f;
                                    double[][] pos = MatrixUtil.matDiv(MatrixUtil.matMul(CustomVideoMatrixPayload.this.matrix, (int[][])new int[][]{{col}, {row}, {0}, {1}}), CustomVideoMatrixPayload.this.dpb);
                                    double dx = pos[0][0];
                                    double dy = pos[1][0];
                                    double dz = pos[2][0];
                                    if (hasAttrExpression) {
                                        attrExe.invoke();
                                    }
                                    data2.cr = red;
                                    data2.cg = green;
                                    data2.cb = blue;
                                    this.particles[row][col] = CustomParticleBuilder.buildParticle(CustomVideoMatrixPayload.this.effect, CustomVideoMatrixPayload.this.x + dx, CustomVideoMatrixPayload.this.y + dy, CustomVideoMatrixPayload.this.z + dz, CustomVideoMatrixPayload.this.x, CustomVideoMatrixPayload.this.y, CustomVideoMatrixPayload.this.z, CustomVideoMatrixPayload.this.speedExpression, CustomVideoMatrixPayload.this.speedStep, CustomVideoMatrixPayload.this.group, data);
                                }
                            }
                            this.init = 2;
                        });
                        return true;
                    }
                    while (this.init != 2) {
                        try {
                            Thread.sleep(10L);
                        }
                        catch (InterruptedException e) {
                            ExParticle.LOGGER.error(e.getMessage(), (Throwable)e);
                        }
                    }
                    boolean alive = false;
                    for (int row = 0; row < dh; ++row) {
                        for (int col = 0; col < dw; ++col) {
                            if (this.particles[row][col] == null || !this.particles[row][col].isAlive()) continue;
                            int pixel = scaled.getRGB(col, row);
                            float red = (float)((pixel & 0xFF0000) >>> 16) / 255.0f;
                            float green = (float)((pixel & 0xFF00) >>> 8) / 255.0f;
                            float blue = (float)(pixel & 0xFF) / 255.0f;
                            this.particles[row][col].setColor(red, green, blue);
                            alive = true;
                        }
                    }
                    return alive;
                }
            };
            VideoUtil.decoder(this.path, consumer);
        });
    }

    @NotNull
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void register(PayloadRegistrar registrar) {
        registrar.playBidirectional(TYPE, CODEC, CustomVideoMatrixPayload::handle);
    }
}

