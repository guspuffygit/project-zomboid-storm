package io.pzstorm.storm.client;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class HitchJfrEventsTest {

    @Test
    void streamDeliversGarbageCollectionsInsideTheirWindow() throws Exception {
        HitchJfrEvents events = HitchJfrEvents.start();
        long from = System.currentTimeMillis() * 1_000_000L;

        boolean seen = false;
        for (int i = 0; i < 40 && !seen; i++) {
            System.gc();
            Thread.sleep(250);
            long to = System.currentTimeMillis() * 1_000_000L;
            List<HitchJfrEvents.Event> hits = events.overlapping(from, to, 5_000_000L);
            seen = hits.stream().anyMatch(event -> event.text().startsWith("GarbageCollection"));
        }

        assertTrue(seen, "no GarbageCollection event reached the stream within 10 s");
    }
}
