package io.pzstorm.storm.logging;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.pzstorm.storm.UnitTest;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import zombie.debug.DebugType;
import zombie.debug.LogSeverity;

class ZomboidLoggerTest implements UnitTest {

    @Test
    void listenersSeeEveryRawLineAndAThrowingListenerDoesNotBlockOthers() {
        List<String> seen = new ArrayList<>();
        ZomboidLogger.addListener(
                (severity, line) -> {
                    throw new IllegalStateException("boom");
                });
        ZomboidLogger.addListener((severity, line) -> seen.add(severity + ":" + line));

        ZomboidLogger.log(DebugType.Network, LogSeverity.Error, "^sub$first", true);
        ZomboidLogger.log(null, null, "second", false);

        assertEquals(List.of("Error:^sub$first", "null:second"), seen);
    }

    @Test
    void formatNamesTheDebugTypeAndStripsTheSubtypePrefix() {
        assertEquals("Network> hello", ZomboidLogger.format(DebugType.Network, "hello"));
        assertEquals("General> hello", ZomboidLogger.format(null, "hello"));
        assertEquals("Network.Sub> hello", ZomboidLogger.format(DebugType.Network, "^Sub$hello"));
        assertEquals("Network> ^$hello", ZomboidLogger.format(DebugType.Network, "^$hello"));
    }
}
