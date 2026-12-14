package io.pzstorm.storm.patch.debugging;

import static net.bytebuddy.matcher.ElementMatchers.named;
import static net.bytebuddy.matcher.ElementMatchers.takesArgument;
import static net.bytebuddy.matcher.ElementMatchers.takesArguments;

import io.pzstorm.storm.core.StormClassTransformer;
import io.pzstorm.storm.logging.ZomboidLogger;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatcher;
import net.bytebuddy.pool.TypePool;
import zombie.debug.DebugType;
import zombie.debug.LogSeverity;

/** Mirrors vanilla {@code DebugLog} file output into {@link ZomboidLogger}. */
public class DebugLogPatch extends StormClassTransformer {

    public DebugLogPatch() {
        super("zombie.debug.DebugLog");
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        return builder.visit(Advice.to(EchoToLogFilesAdvice.class).on(echo("echoToLogFiles")))
                .visit(
                        Advice.to(EchoExceptionLineAdvice.class)
                                .on(echo("echoExceptionLineToLogFiles")));
    }

    /** {@code (DebugType, LogSeverity, String, String)}; the last argument is the message. */
    private static ElementMatcher.Junction<MethodDescription> echo(String name) {
        return named(name)
                .and(takesArguments(4))
                .and(takesArgument(0, named("zombie.debug.DebugType")))
                .and(takesArgument(1, named("zombie.debug.LogSeverity")))
                .and(takesArgument(3, String.class));
    }

    public static class EchoToLogFilesAdvice {
        @Advice.OnMethodEnter
        public static void onEchoToLogFiles(
                @Advice.Argument(0) DebugType debugType,
                @Advice.Argument(1) LogSeverity logSeverity,
                @Advice.Argument(3) String rawOutString) {
            ZomboidLogger.log(
                    debugType,
                    logSeverity,
                    rawOutString,
                    debugType == null || debugType.isLogToLogFilesEnabled(logSeverity));
        }
    }

    public static class EchoExceptionLineAdvice {
        @Advice.OnMethodEnter
        public static void onEchoExceptionLine(
                @Advice.Argument(0) DebugType debugType,
                @Advice.Argument(1) LogSeverity logSeverity,
                @Advice.Argument(3) String outString) {
            ZomboidLogger.log(debugType, logSeverity, outString, true);
        }
    }
}
