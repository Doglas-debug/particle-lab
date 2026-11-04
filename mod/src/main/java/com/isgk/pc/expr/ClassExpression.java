package com.isgk.pc.expr;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.HashMap;
import java.util.Map;

/**
 * 一条表达式的编译产物（对应原版 {@code util/ClassExpression}）。
 *
 * <p>与原版的三处差异，都是"让它在没有客户端的情况下也能跑"：
 * <ul>
 *   <li>诊断走 {@link Diag} 而不是 {@code Minecraft.getInstance().gui}；</li>
 *   <li>缓存键只认表达式原文（原版也是这样），但额外记 {@code compileGeneration}，
 *       让 {@link #invalidateAll()} 能一次性作废所有已编译类 —— 用户函数变更时用；
 *   <li>{@code invoke()} 捕获 {@code Throwable} 后**照原样包装成 RuntimeException 抛出**，
 *       不吞。原版行为如此，P0 的引擎也是这么对齐的，改成吞掉会让错误静默。
 * </ul>
 *
 * <p>每个实例持有自己的 {@link ParticleStruct}，共享同一个 MethodHandle —— 粒子之间互不干扰，
 * 类只编译一次。
 */
public final class ClassExpression implements IExecutable, ICacheAble {
    private static final Map<String, ClassExpression> CACHE = new HashMap<>();
    private static int generation;

    private final String source;
    private final MethodHandle method;
    private final ParticleStruct struct = new ParticleStruct();

    private ClassExpression(String source, MethodHandle method) {
        this.source = source;
        this.method = method;
    }

    public static ClassExpression parse(String expression) {
        synchronized (CACHE) {
            ClassExpression cached = CACHE.get(expression);
            if (cached != null) {
                try {
                    return cached.spawn();
                } catch (RuntimeException e) {
                    CACHE.remove(expression);
                }
            }
        }
        try {
            MethodHandle mh = compile(expression);
            ClassExpression ce = new ClassExpression(expression, mh);
            synchronized (CACHE) {
                CACHE.put(expression, ce);
            }
            return ce.spawn();
        } catch (RuntimeException e) {
            Diag.error(e);
            throw e;
        } catch (Throwable e) {
            RuntimeException wrapped = new RuntimeException(e);
            Diag.error(wrapped);
            throw wrapped;
        }
    }

    private ClassExpression spawn() {
        return new ClassExpression(source, method);
    }

    private static MethodHandle compile(String expression) throws Throwable {
        Lexer lexer = new Lexer(expression);
        Expression[] exps = Parser.parseBlock(lexer);
        CodeGen codeGen = new CodeGen(exps);
        Class<?> clazz = codeGen.codeGenBlock();
        // 用户函数/全局变量在编译期被记录下来，注册表变动时要回头作废这些编译产物
        for (String ref : codeGen.references()) {
            GlobalVariableUtil.handle(ref, GenerationGuard.INSTANCE);
        }
        for (String ref : codeGen.funcReferences()) {
            UserFunctionUtil.handle(ref, GenerationGuard.INSTANCE);
        }
        return MethodHandles.lookup().findStatic(
                clazz, "invoke", MethodType.methodType(int.class, ParticleStruct.class));
    }

    /** 让所有已编译产物失效（用户函数被重新定义时调用）。 */
    public static void invalidateAll() {
        synchronized (CACHE) {
            ++generation;
            CACHE.clear();
        }
    }

    public static int cacheSize() {
        synchronized (CACHE) {
            return CACHE.size();
        }
    }

    public String source() {
        return source;
    }

    @Override
    public ParticleStruct getData() {
        return struct;
    }

    @Override
    public int invoke() {
        try {
            return (int) method.invokeExact(struct);
        } catch (Throwable e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public void invalid() {
        // 单个实例的作废：不重建，等下次 parse 走全量 invalidateAll
        // 原版这里是 anInt 标记 + 下次 parse 时重建，但 parse 拿的是 cache 里的旧对象，
        // 所以效果等价于"缓存被清掉"，这里统一交给 invalidateAll。
    }

    /** 一个极小的句柄实现，让 GlobalVariableUtil 能挂到本代的编译产物上。 */
    private static final class GenerationGuard implements ICacheAble {
        static final GenerationGuard INSTANCE = new GenerationGuard();

        @Override
        public void invalid() {
            // 触发点由 invalidateAll 统一处理
        }
    }
}
