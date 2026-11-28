package com.isgk.pc.client.engine;

import com.isgk.pc.client.command.ParticleLabCommand;
import net.minecraft.world.phys.Vec3;

/**
 * 「默认值作用域」：在一段代码里改引擎的默认值，出来时全部还回去。
 *
 * <p>面板、生成器重铺、效果配方都从这里走。以前它们直接改世界共用的默认值，谁最后改谁说了算 ——
 * 面板关掉重开、别的生成器重铺，都会动到对方。现在默认值只在作用域里有效，
 * 一份效果长什么样只看它自己的 {@link EngineParams}。
 *
 * <p>一起抄走的还有生成原点和当前组：生成器方块的指令第一句是 {@code origin x y z}，
 * 不还原的话原点会留在最后重铺的那块方块上。
 */
public final class EngineDefaults {
    /** 面板固定涡流轴为世界 Y，与造型页一致。 */
    private static final Vec3 UP = new Vec3(0.0, 1.0, 0.0);

    private EngineDefaults() {
    }

    /** 跑一段代码，跑完把引擎默认值、生成原点、当前组还原。可以嵌套。代码抛异常也照样还原。 */
    public static void scope(Runnable body) {
        EngineParticles.Defaults defaults = EngineParticles.captureDefaults();
        ParticleLabCommand.OriginState origin = ParticleLabCommand.captureOrigin();
        try {
            body.run();
        } finally {
            ParticleLabCommand.restoreOrigin(origin);
            EngineParticles.restoreDefaults(defaults);
        }
    }

    /**
     * 这条表达式能不能编译。面板在用户敲下、或读入一行参数时用它把写错的表达式挡在外面 ——
     * 否则要等到推给引擎那一刻才报错，而且是在按钮回调里。
     */
    public static boolean compiles(String source) {
        try {
            return com.isgk.pc.expr.ExpressionUtil.parse(source) != null;
        } catch (RuntimeException e) {
            // 表达式是用户手敲的，语法错是正常输入而不是程序错误；面板会把它显示出来
            return false;
        }
    }

    /**
     * 反过来：把引擎当前的默认值抄回面板。
     *
     * <p>给「现成效果」用 —— 一条配方发出去的是 {@code engine} 子命令，改的是引擎的默认值，
     * 面板那份 {@link EngineParams} 并不知道。不抄回来的话，点完效果滑杆还停在旧位置，
     * 看着像「效果和滑杆对不上」。抄完再重建控件，滑杆显示的就是场上跑的那一份。
     *
     * <p>只抄面板有的那些键（渲染外观里的 sprite / atten / trail / collide 不在面板参数里，
     * 由「外观」页另管）。
     */
    public static void pull(EngineParams p) {
        EngineParticles.Defaults d = EngineParticles.captureDefaults();
        p.breathe = d.breatheAmplitude();
        p.pulse = d.pulseAmplitude();
        p.pulseSpeed = d.pulseSpeed();
        // spin 在面板里是「度/秒」，引擎里是「弧度/tick」：setSpinSpeed 那一侧是 /20，这里乘回来
        p.spin = Math.toDegrees(d.spinSpeed() * 20.0);
        p.axisX = d.spinAxisX();
        p.axisY = d.spinAxisY();
        p.axisZ = d.spinAxisZ();
        p.orientFixed = d.orientFixed();
        p.orientX = d.orientX();
        p.orientY = d.orientY();
        p.orientZ = d.orientZ();
        p.lifeTicks = d.defLifeTicks();
        p.lifeFadeIn = d.defLifeFadeIn();
        p.lifeFadeOut = d.defLifeFadeOut();
        p.lifeStart = d.defLifeStart();
        p.lifeEnd = d.defLifeEnd();
        p.gravity = d.defGravity();
        p.drag = d.defDrag();
        p.waveAccel = d.defWaveAccel();
        p.waveSpeed = d.defWaveSpeed();
        p.vortexStrength = d.defVortexStrength();
        p.vortexRadius = d.defVortexRadius();
        p.attract = d.defAttractStrength();
        p.capture = d.attractorCapture();
        p.expression = d.expressionSource() == null ? "" : d.expressionSource();
        p.expressionMode = d.expressionMode();
        p.expressionStep = d.expressionStep();
        p.luminance = d.targetLuminance();
        p.hue = d.tintHue();
        p.sat = d.tintSat();
    }

    /**
     * 把一份参数写进引擎：默认值（之后生成的继承）和当前组里在场的粒子各写一遍。
     * 要在 {@link #scope} 里调，当前组要先设好。
     *
     * @param center 引力的中心，一般是这一批预览的中心；没有预览时传 {@code null}，引力这一遍不推。
     * @return 写到了几颗粒子上（在场为 0 时是 0，默认值照样记下）
     */
    public static int push(EngineParams p, Vec3 center) {
        int hit = 0;
        hit += EngineParticles.applyBreatheAmplitude(p.breathe);
        hit += EngineParticles.applyPulse(p.pulse, p.pulseSpeed);
        EngineParticles.setSpinSpeed(p.spinRadPerTick());
        EngineParticles.setSpinAxis(p.axisX, p.axisY, p.axisZ);
        if (p.orientFixed) {
            EngineParticles.setOrient(p.orientX, p.orientY, p.orientZ);
        } else {
            EngineParticles.clearOrient();
        }
        hit += EngineParticles.applyGravity(p.gravity);
        hit += EngineParticles.applyDrag(p.drag);
        hit += EngineParticles.applyWave(p.waveAccel, p.waveSpeed);
        hit += EngineParticles.applyVortex(UP, p.vortexStrength, p.vortexRadius);
        EngineParticles.setAttractorCapture(p.capture);
        if (center != null) {
            hit += EngineParticles.applyAttractToCenter(center, p.attract);
        }
        hit += EngineParticles.applyLife(p.lifeTicks, p.lifeFadeIn, p.lifeFadeOut, p.lifeStart, p.lifeEnd);
        if (p.expression.isEmpty()) {
            hit += EngineParticles.clearExpression();
        } else {
            hit += EngineParticles.applyExpression(p.expression, p.expressionStep);
        }
        EngineParticles.setExpressionMode(p.expressionMode);
        EngineParticles.setTargetLuminance(p.luminance);
        hit += EngineParticles.applyLuminance();
        hit += EngineParticles.applyTint(p.hue, p.sat);
        hit += EngineParticles.applyRange(p.rangeNear, p.rangeFar);
        return hit;
    }
}
