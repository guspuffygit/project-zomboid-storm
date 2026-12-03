package io.pzstorm.storm.advice.publicserverutilupdate;

import io.pzstorm.storm.advice.publicserverutil.PublicServerListCalls;
import io.pzstorm.storm.metrics.MainLoopStepTimings;
import io.pzstorm.storm.metrics.PublicServerUtilUpdateMetrics;
import net.bytebuddy.asm.Advice;
import zombie.network.GameServer;

public class PublicServerUtilUpdateAdvice {

    @Advice.OnMethodEnter
    public static long onEnter() {
        if (!GameServer.server || PublicServerListCalls.isRoundThread()) {
            return 0L;
        }
        return System.nanoTime();
    }

    @Advice.OnMethodExit(onThrowable = Throwable.class)
    public static void onExit(@Advice.Enter long startNanos) {
        if (!GameServer.server) {
            return;
        }
        if (startNanos == 0L) {
            return;
        }
        long elapsed = System.nanoTime() - startNanos;
        PublicServerUtilUpdateMetrics.recordNanos(elapsed);
        MainLoopStepTimings.record("PublicServerUtil.update", elapsed);
    }
}
