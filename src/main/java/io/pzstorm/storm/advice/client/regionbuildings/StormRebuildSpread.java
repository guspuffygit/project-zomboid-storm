package io.pzstorm.storm.advice.client.regionbuildings;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.util.StormFastContainsList;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import zombie.characters.IsoGameCharacter;
import zombie.iso.BuildingDef;
import zombie.iso.IsoDirections;
import zombie.iso.areas.isoregion.IsoRegions;
import zombie.iso.areas.isoregion.data.DataRoot;
import zombie.iso.areas.isoregion.metagrid.WorldRegionToMetaGrid;
import zombie.iso.areas.isoregion.regions.IsoWorldRegion;

/**
 * Spreads the client building rebuild over several frames.
 *
 * <p>The region worker fills a second {@code DataRoot} and then waits for the game thread to swap
 * it in. Vanilla swaps at once and rebuilds every player-made building of the changed cells in that
 * frame. This class holds the swap back, and on each frame spends {@link #FRAME_NANOS} on the
 * waiting root. It scans the cells, clears the building of each region the rebuild would clear,
 * builds the new {@code BuildingDef}s in the order vanilla would, discards the ones that touch a
 * map building, and joins the levels of the rest. None of that is visible to the game, because the
 * waiting root is not live and the new buildings are in no meta cell yet.
 *
 * <p>When the work is done the swap goes ahead and vanilla {@code clientProcessBuildings} runs in
 * that one frame. Its scans in the remove phase get only the regions cleared here, its {@code
 * createBuildingsFromRegions} and {@code combineBuildingLevels} calls are skipped, its map-building
 * test answers false, and the lists vanilla empties between the two phases are filled again from a
 * copy. The old buildings leave the meta grid and the new ones enter it in the same frame, as in
 * vanilla.
 *
 * <p>Any throwable, a root that changes while work is pending, or a swap request that goes away
 * drops the prepared work and lets vanilla rebuild in one frame.
 */
public final class StormRebuildSpread {

    static final long FRAME_NANOS = 3_000_000L;
    static final int MAX_FRAMES = 240;

    private static final int IDLE = 0;
    private static final int SCAN = 1;
    private static final int CREATE = 2;
    private static final int FILTER = 3;
    private static final int COMBINE = 4;
    private static final int READY = 5;
    private static final int LEVELS = 31;

    private static boolean broken;
    private static boolean enabled = true;
    private static Members members;

    private static int phase = IDLE;
    private static DataRoot root;
    private static boolean prepared;
    private static boolean finishing;
    private static boolean removing;

    private static int[] cellX;
    private static int[] cellY;
    private static int[] orderX;
    private static int[] orderY;
    private static int next;
    private static Object[] regions;
    private static int nextRegion;
    private static int level;
    private static int cursor;
    private static int discarded;
    private static int frames;
    private static long workNanos;
    private static long finishStart;

    private static HashSet<IsoWorldRegion> done;
    private static HashSet<BuildingDef> added;
    private static ArrayList<IsoWorldRegion> all;
    private static HashMap<Integer, ArrayList<BuildingDef>> levels;
    private static HashMap<BuildingDef, ArrayList<IsoWorldRegion>> buildingRegions;

    private static final HashMap<Long, ArrayList<Object[]>> CLEARED = new HashMap<>();
    private static Object[] allCopy;
    private static final HashMap<Integer, Object[]> LEVEL_COPY = new HashMap<>();
    private static final HashMap<BuildingDef, Object[]> REGION_COPY = new HashMap<>();

    private static long rebuilds;
    private static long spreadRebuilds;
    private static long dropped;
    private static String last = "";
    private static String worst = "";
    private static long worstNanos;

    private StormRebuildSpread() {}

    private record Members(
            Field worker,
            Method rootBuffer,
            Field changedCells,
            Field grid,
            Field done,
            Field added,
            Field all,
            Field levels,
            Field buildingRegions,
            Method regionToBuildingDef,
            Method touchesMapBuilding,
            Method discard,
            Method combine) {}

    /**
     * Substitute for {@code isRequestingBufferSwap.get()} in {@code IsoRegions.update}. Answers
     * false while the waiting root still has buildings to prepare.
     */
    public static boolean swapDue(AtomicBoolean requested) {
        if (!requested.get()) {
            if (phase != IDLE) {
                drop();
            }
            return false;
        }
        if (broken || !enabled) {
            if (phase != IDLE) {
                drop();
            }
            return true;
        }
        try {
            DataRoot waiting = waitingRoot();
            if (phase != IDLE && waiting != root) {
                drop();
            }
            if (phase == IDLE) {
                start(waiting);
            }
            return phase == READY || step();
        } catch (Throwable t) {
            broken = true;
            LOGGER.error("StormRebuildSpread is off, the building rebuild runs as vanilla", t);
            drop();
            return true;
        }
    }

    private static DataRoot waitingRoot() throws ReflectiveOperationException {
        if (members == null) {
            Class<?> grid = WorldRegionToMetaGrid.class;
            Field worker = accessible(IsoRegions.class.getDeclaredField("regionWorker"));
            Method rootBuffer = worker.getType().getDeclaredMethod("getRootBuffer");
            rootBuffer.setAccessible(true);
            Method toBuilding =
                    grid.getDeclaredMethod(
                            "regionToBuildingDef",
                            IsoWorldRegion.class,
                            HashSet.class,
                            HashSet.class);
            toBuilding.setAccessible(true);
            Method touches =
                    grid.getDeclaredMethod(
                            "isAdjacentToOrOverlappingAPredefinedBuilding", BuildingDef.class);
            touches.setAccessible(true);
            Method discard =
                    grid.getDeclaredMethod("discardBuilding", BuildingDef.class, boolean.class);
            discard.setAccessible(true);
            Method combine =
                    grid.getDeclaredMethod(
                            "combineBuildingLevels", BuildingDef.class, HashMap.class);
            combine.setAccessible(true);
            members =
                    new Members(
                            worker,
                            rootBuffer,
                            accessible(DataRoot.class.getDeclaredField("changedCells")),
                            accessible(DataRoot.class.getDeclaredField("wrtmg")),
                            accessible(grid.getDeclaredField("done")),
                            accessible(grid.getDeclaredField("added")),
                            accessible(grid.getDeclaredField("allWorldRegions")),
                            accessible(grid.getDeclaredField("buildingsByLevel")),
                            accessible(grid.getDeclaredField("buildingToRegions")),
                            toBuilding,
                            touches,
                            discard,
                            combine);
        }
        return (DataRoot) members.rootBuffer.invoke(members.worker.get(null));
    }

    private static Field accessible(Field field) {
        field.setAccessible(true);
        return field;
    }

    @SuppressWarnings("unchecked")
    private static void start(DataRoot waiting) throws ReflectiveOperationException {
        root = waiting;
        prepared = false;
        frames = 0;
        workNanos = 0L;
        discarded = 0;
        ArrayList<IsoGameCharacter.Location> changed =
                (ArrayList<IsoGameCharacter.Location>) members.changedCells.get(waiting);
        if (changed.isEmpty()) {
            phase = READY;
            return;
        }
        Object grid = members.grid.get(null);
        done = (HashSet<IsoWorldRegion>) members.done.get(grid);
        added = (HashSet<BuildingDef>) members.added.get(grid);
        all = (ArrayList<IsoWorldRegion>) members.all.get(grid);
        levels = (HashMap<Integer, ArrayList<BuildingDef>>) members.levels.get(grid);
        buildingRegions =
                (HashMap<BuildingDef, ArrayList<IsoWorldRegion>>) members.buildingRegions.get(grid);

        IsoDirections[] directions = IsoDirections.values();
        int calls = changed.size() * (directions.length + 1);
        orderX = new int[calls];
        orderY = new int[calls];
        LinkedHashSet<Long> unique = new LinkedHashSet<>();
        int at = 0;
        for (IsoGameCharacter.Location location : changed) {
            at = order(at, location.x, location.y, unique);
            for (IsoDirections direction : directions) {
                at = order(at, location.x + direction.dx(), location.y + direction.dy(), unique);
            }
        }
        cellX = new int[unique.size()];
        cellY = new int[unique.size()];
        at = 0;
        for (long key : unique) {
            cellX[at] = (int) (key >> 32);
            cellY[at++] = (int) key;
        }

        done.clear();
        added.clear();
        all.clear();
        clearLists(levels);
        clearLists(buildingRegions);
        CLEARED.clear();
        StormRegionScan.begin(waiting);
        next = 0;
        phase = SCAN;
    }

    private static int order(int at, int x, int y, LinkedHashSet<Long> unique) {
        orderX[at] = x;
        orderY[at] = y;
        unique.add(StormRegionScan.key(x, y));
        return at + 1;
    }

    private static void clearLists(Map<?, ? extends ArrayList<?>> lists) {
        for (ArrayList<?> list : lists.values()) {
            list.clear();
        }
    }

    private static boolean step() throws ReflectiveOperationException {
        long start = System.nanoTime();
        long deadline = ++frames > MAX_FRAMES ? Long.MAX_VALUE : start + FRAME_NANOS;
        long now;
        do {
            switch (phase) {
                case SCAN -> scanNextCell();
                case CREATE -> createNext();
                case FILTER -> filterNext();
                default -> combineNext();
            }
            now = System.nanoTime();
        } while (phase != READY && now < deadline);
        workNanos += now - start;
        return phase == READY;
    }

    private static void scanNextCell() {
        int x = cellX[next];
        int y = cellY[next];
        ArrayList<IsoWorldRegion> scanned = new StormFastContainsList<>();
        root.getIsoWorldRegionsInCell(x, y, scanned);
        if (StormRegionScan.cell(x, y) == null) {
            throw new IllegalStateException("cell scans are not being remembered");
        }
        ArrayList<Object[]> cleared = null;
        for (int i = 0; i < scanned.size(); i++) {
            IsoWorldRegion region = scanned.get(i);
            BuildingDef building = region.getBuildingDef();
            if (building != null) {
                region.setBuildingDef(null);
                if (cleared == null) {
                    cleared = new ArrayList<>();
                    CLEARED.put(StormRegionScan.key(x, y), cleared);
                }
                cleared.add(new Object[] {region, building});
            }
        }
        if (++next == cellX.length) {
            next = 0;
            regions = null;
            phase = CREATE;
        }
    }

    /** One region of {@code createBuildingsFromRegions}, in the order vanilla walks them. */
    private static void createNext() throws ReflectiveOperationException {
        if (regions == null) {
            if (next == orderX.length) {
                level = 0;
                cursor = size(0) - 1;
                phase = FILTER;
                return;
            }
            regions = StormRegionScan.cell(orderX[next], orderY[next]);
            nextRegion = 0;
        }
        if (nextRegion == regions.length) {
            regions = null;
            next++;
            return;
        }
        IsoWorldRegion region = (IsoWorldRegion) regions[nextRegion++];
        if (!region.isEnclosed() || region.getRoofedPercentage() < 0.5F || done.contains(region)) {
            return;
        }
        BuildingDef building = region.getBuildingDef();
        if (building != null && added.contains(building)) {
            return;
        }
        building =
                (BuildingDef)
                        members.regionToBuildingDef.invoke(
                                members.grid.get(null), region, done, added);
        levels.computeIfAbsent(building.getMinLevel(), level -> new ArrayList<>()).add(building);
        added.add(building);
    }

    private static int size(int z) {
        ArrayList<BuildingDef> buildings = levels.get(z);
        return buildings == null ? 0 : buildings.size();
    }

    /** One building of the loop that discards new buildings touching a map building. */
    private static void filterNext() throws ReflectiveOperationException {
        if (cursor < 0) {
            if (++level == LEVELS) {
                level = 0;
                cursor = 0;
                phase = COMBINE;
                return;
            }
            cursor = size(level) - 1;
            return;
        }
        ArrayList<BuildingDef> buildings = levels.get(level);
        BuildingDef building = buildings.get(cursor);
        Object grid = members.grid.get(null);
        if ((Boolean) members.touchesMapBuilding.invoke(grid, building)) {
            members.discard.invoke(grid, building, true);
            buildings.remove(cursor);
            discarded++;
        }
        cursor--;
    }

    /** One building of the loop that joins the levels of a building. */
    private static void combineNext() throws ReflectiveOperationException {
        if (cursor >= size(level)) {
            cursor = 0;
            if (++level == LEVELS) {
                finishPreparing();
            }
            return;
        }
        members.combine.invoke(members.grid.get(null), levels.get(level).get(cursor++), levels);
    }

    private static void finishPreparing() {
        allCopy = all.toArray();
        LEVEL_COPY.clear();
        for (Map.Entry<Integer, ArrayList<BuildingDef>> entry : levels.entrySet()) {
            if (!entry.getValue().isEmpty()) {
                LEVEL_COPY.put(entry.getKey(), entry.getValue().toArray());
            }
        }
        REGION_COPY.clear();
        for (Map.Entry<BuildingDef, ArrayList<IsoWorldRegion>> entry : buildingRegions.entrySet()) {
            if (!entry.getValue().isEmpty()) {
                REGION_COPY.put(entry.getKey(), entry.getValue().toArray());
            }
        }
        prepared = true;
        phase = READY;
    }

    /** Entry of vanilla {@code clientProcessBuildings}. */
    public static void enterRebuild() {
        rebuilds++;
        finishStart = System.nanoTime();
        if (phase == READY && prepared) {
            finishing = true;
            removing = true;
            StormRegionScan.anyRoot();
            return;
        }
        if (phase != IDLE) {
            drop();
        }
        StormRegionScan.begin();
    }

    /** Exit of vanilla {@code clientProcessBuildings}. */
    public static void exitRebuild() {
        long finishNanos = System.nanoTime() - finishStart;
        if (finishing) {
            spreadRebuilds++;
            last =
                    "cells="
                            + cellX.length
                            + " regions="
                            + allCopy.length
                            + " discarded="
                            + discarded
                            + " frames="
                            + frames
                            + " prepareMs="
                            + workNanos / 1_000_000L
                            + " finishMs="
                            + finishNanos / 1_000_000L;
            if (finishNanos > worstNanos) {
                worstNanos = finishNanos;
                worst = last;
            }
        } else if (finishNanos > 2_000_000L) {
            last = "unspread finishMs=" + finishNanos / 1_000_000L;
        }
        StormRegionScan.end();
        reset();
    }

    /**
     * Entry of vanilla {@code isAdjacentToOrOverlappingAPredefinedBuilding} and {@code
     * combineBuildingLevels}. True skips the call, because a prepared rebuild has already run it.
     */
    public static boolean finishing() {
        return finishing;
    }

    /** True while the remove phase of a prepared rebuild is scanning cells. */
    static boolean removing() {
        return removing;
    }

    /**
     * Fills {@code out} with the regions of a cell whose building was cleared while preparing and
     * that got no new one, with the old building put back, so the vanilla remove phase clears them
     * and marks their chunks dirty itself.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    static void serveCleared(int x, int y, ArrayList out) {
        ArrayList<Object[]> cleared = CLEARED.remove(StormRegionScan.key(x, y));
        if (cleared == null) {
            return;
        }
        for (Object[] pair : cleared) {
            IsoWorldRegion region = (IsoWorldRegion) pair[0];
            if (region.getBuildingDef() == null) {
                region.setBuildingDef((BuildingDef) pair[1]);
                out.add(region);
            }
        }
    }

    /**
     * Entry of vanilla {@code createBuildingsFromRegions}. True skips the call, because a prepared
     * rebuild has already built the buildings.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static boolean skipCreate() {
        if (!finishing) {
            return false;
        }
        if (removing) {
            removing = false;
            all.addAll((java.util.List) java.util.Arrays.asList(allCopy));
            for (Map.Entry<Integer, Object[]> entry : LEVEL_COPY.entrySet()) {
                ArrayList list = levels.computeIfAbsent(entry.getKey(), k -> new ArrayList<>());
                list.addAll(java.util.Arrays.asList(entry.getValue()));
            }
            for (Map.Entry<BuildingDef, Object[]> entry : REGION_COPY.entrySet()) {
                ArrayList list =
                        buildingRegions.computeIfAbsent(entry.getKey(), k -> new ArrayList<>());
                list.addAll(java.util.Arrays.asList(entry.getValue()));
            }
        }
        return true;
    }

    /** Takes back the buildings given to regions of a root that will not be finished. */
    private static void drop() {
        dropped++;
        try {
            if ((phase >= CREATE && phase < READY) || prepared) {
                for (int i = 0; i < all.size(); i++) {
                    all.get(i).setBuildingDef(null);
                }
                all.clear();
                clearLists(levels);
                clearLists(buildingRegions);
            }
        } catch (Throwable t) {
            LOGGER.error("StormRebuildSpread could not drop its prepared buildings", t);
        }
        StormRegionScan.end();
        reset();
    }

    private static void reset() {
        phase = IDLE;
        root = null;
        prepared = false;
        finishing = false;
        removing = false;
        regions = null;
        allCopy = null;
        CLEARED.clear();
        LEVEL_COPY.clear();
        REGION_COPY.clear();
    }

    public static void setEnabled(boolean value) {
        enabled = value;
    }

    public static String stats() {
        return "rebuilds="
                + rebuilds
                + " spread="
                + spreadRebuilds
                + " dropped="
                + dropped
                + " enabled="
                + enabled
                + " broken="
                + broken
                + " last=["
                + last
                + "] worst=["
                + worst
                + "]";
    }
}
