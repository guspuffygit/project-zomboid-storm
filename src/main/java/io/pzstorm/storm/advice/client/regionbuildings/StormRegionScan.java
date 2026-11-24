package io.pzstorm.storm.advice.client.regionbuildings;

import java.util.ArrayList;
import java.util.HashSet;

/**
 * Answers the duplicate check of {@code DataRoot.getIsoWorldRegionsInCell} from a hash set.
 *
 * <p>Vanilla collects the world regions of a cell into a list and searches the whole list before
 * each add. A cell with thousands of regions makes that millions of comparisons, and the client's
 * building rebuild scans nine cells twice for every changed cell.
 *
 * <p>The vanilla method clears its list and then adds exactly the regions this check reports as
 * new, so a set that restarts on an empty list holds the same regions as the list.
 */
public final class StormRegionScan {

    private static final ThreadLocal<Scan> SCAN = ThreadLocal.withInitial(Scan::new);

    private static final class Scan {
        ArrayList<?> list;
        final HashSet<Object> seen = new HashSet<>();
    }

    private StormRegionScan() {}

    /** Substitute for {@code ArrayList.contains(Object)} in the scan. */
    public static boolean contains(ArrayList<?> list, Object region) {
        Scan scan = SCAN.get();
        if (scan.list != list || list.isEmpty()) {
            scan.list = list;
            scan.seen.clear();
            if (!list.isEmpty()) {
                scan.seen.addAll(list);
            }
        }
        return !scan.seen.add(region);
    }
}
