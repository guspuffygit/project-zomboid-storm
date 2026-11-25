package io.pzstorm.storm.patch.performance;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.MemberSubstitution;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Client only. {@code ZLogger.checkSizeUnsafe} asks the file system for the log's length after
 * every line, on whichever thread wrote it, and that call has stalled the game thread for over 100
 * ms. This routes the length to {@code StormLogSize.length}, which answers from a value a worker
 * thread refreshes.
 *
 * <p>Fail-soft: a weave without exactly one helper call in that method leaves the class vanilla.
 * Re-validate on a game update that {@code checkSizeUnsafe} still calls {@code File.length()} once
 * and rolls the log over above 10000 KB.
 */
public class ZLoggerSizeCheckPatch extends StormClassTransformer {

    static final String METHOD = "checkSizeUnsafe";
    static final String HELPER = "io.pzstorm.storm.advice.client.mainthread.StormLogSize";
    static final String HELPER_INTERNAL = HELPER.replace('.', '/');

    public ZLoggerSizeCheckPatch() {
        super("zombie.core.logger.ZLogger");
    }

    @Override
    public byte[] transform(byte[] rawClass) {
        byte[] woven = super.transform(rawClass);
        try {
            requireShape(woven);
        } catch (IllegalStateException e) {
            LOGGER.error("ZLoggerSizeCheckPatch: {}; leaving ZLogger vanilla", e.getMessage());
            return rawClass;
        }
        return woven;
    }

    static void requireShape(byte[] woven) {
        WeaveCheck.require(woven, METHOD, null, HELPER_INTERNAL, "length", 1);
        WeaveCheck.require(woven, METHOD, null, "java/io/File", "length", 0);
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        TypeDescription helper = typePool.describe(HELPER).resolve();
        MethodDescription length =
                helper.getDeclaredMethods().filter(ElementMatchers.named("length")).getOnly();
        return builder.visit(
                MemberSubstitution.relaxed()
                        .method(
                                ElementMatchers.<MethodDescription>named("length")
                                        .and(ElementMatchers.takesArguments(0))
                                        .and(
                                                ElementMatchers.isDeclaredBy(
                                                        ElementMatchers.named("java.io.File"))))
                        .replaceWith(length)
                        .on(ElementMatchers.named(METHOD)));
    }
}
