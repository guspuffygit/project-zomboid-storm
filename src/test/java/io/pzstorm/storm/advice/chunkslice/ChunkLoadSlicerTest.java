package io.pzstorm.storm.advice.chunkslice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import org.junit.jupiter.api.Test;

class ChunkLoadSlicerTest implements UnitTest {

    @Test
    void theBudgetGrowsWithTheBacklogAndStopsAtTheCap() {
        assertEquals(ChunkLoadSlicer.budgetNanos, ChunkLoadSlicer.budgetFor(0));
        assertEquals(ChunkLoadSlicer.budgetNanos, ChunkLoadSlicer.budgetFor(38));
        long last = ChunkLoadSlicer.budgetFor(38);
        for (int queued = 39; queued <= 57; queued++) {
            long budget = ChunkLoadSlicer.budgetFor(queued);
            assertTrue(budget > last);
            last = budget;
        }
        assertEquals(ChunkLoadSlicer.backlogBudgetNanos, ChunkLoadSlicer.budgetFor(57));
        assertEquals(ChunkLoadSlicer.backlogBudgetNanos, ChunkLoadSlicer.budgetFor(500));
    }
}
