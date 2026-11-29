package io.pzstorm.storm.advice.worldmap;

import gnu.trove.list.array.TIntArrayList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.WeakHashMap;
import zombie.worldMap.WorldMap;
import zombie.worldMap.WorldMapCell;
import zombie.worldMap.WorldMapData;
import zombie.worldMap.WorldMapRenderer;
import zombie.worldMap.WorldMapVisited;
import zombie.worldMap.styles.WorldMapStyle;
import zombie.worldMap.styles.WorldMapStyleLayer;

/**
 * Decides whether {@code WorldMapRenderer$Drawer.filterFeatures()} can be skipped. The game tests
 * every feature of every visible cell against every style layer on each redraw and rebuilds the
 * drawer's render-cell lists, though the result depends only on the cells in view, which of them
 * are visible, the features those cells hold, and which style layers take features at this zoom. A
 * drawer keeps its lists between redraws, so they stay right while those inputs hold.
 *
 * <p>Each drawer has one {@link Key}, a record of the inputs of its last filter. The walk here
 * reads the inputs in the game's order, compares them with the record and rewrites it in the same
 * pass.
 *
 * <p>Render thread only, but for the counters.
 */
public final class StormWorldMapFilterKeep {

    public static volatile boolean enabled =
            !"false".equals(System.getProperty("storm.worldmap.filterKeep"));

    /** Filters skipped, filters the game ran, and runs forced by a cell with no priority yet. */
    public static volatile long kept;

    public static volatile long filtered;
    public static volatile long unranked;

    private static final WeakHashMap<Object, Key> KEYS = new WeakHashMap<>();

    private StormWorldMapFilterKeep() {}

    public static String stats() {
        return "mapFilterKeep on="
                + enabled
                + " kept="
                + kept
                + " filtered="
                + filtered
                + " unranked="
                + unranked;
    }

    public static void reset() {
        kept = filtered = unranked = 0;
    }

    /** True when the drawer's lists from its last filter still hold, so the game's body can go. */
    public static boolean keep(
            WorldMapRenderer.Drawer drawer, TIntArrayList rasterizeXy, int[] rasterizeXyInts) {
        if (!enabled) {
            KEYS.remove(drawer);
            return false;
        }
        Key key = KEYS.get(drawer);
        if (key == null) {
            key = new Key();
            KEYS.put(drawer, key);
        }
        key.rewind();
        boolean ranked = walk(key, drawer, rasterizeXy.size(), rasterizeXyInts);
        if (!ranked) {
            unranked++;
        }
        boolean held = key.finish() && ranked;
        if (held) {
            kept++;
        } else {
            filtered++;
        }
        return held;
    }

    /**
     * Records the inputs of {@code filterFeatures()}. False when a cell with features has no
     * priority yet, which the game's body assigns.
     */
    private static boolean walk(Key key, WorldMapRenderer.Drawer drawer, int count, int[] cells) {
        WorldMapStyle style = drawer.style;
        float zoomF = drawer.zoomF;
        int layers = style.getLayerCount();
        key.number(layers);
        for (int i = 0; i < layers; i++) {
            WorldMapStyleLayer layer = style.getLayerByIndex(i);
            key.object(layer);
            key.object(layer.filter);
            key.number(!layer.ignoreFeatures() && !(layer.minZoom > zoomF) ? 1 : 0);
        }
        WorldMap worldMap = drawer.worldMap;
        ArrayList<WorldMapData> data = worldMap.data;
        WorldMapVisited visited = drawer.renderer.getVisited();
        boolean ranked = true;
        key.number(count);
        key.number(data.size());
        for (int i = 0; i < count - 1; i += 2) {
            int cellX = cells[i];
            int cellY = cells[i + 1];
            key.number(cellX);
            key.number(cellY);
            if (visited != null && !visible(visited, cellX, cellY)) {
                key.number(0);
                continue;
            }
            key.number(1);
            for (int k = 0; k < data.size(); k++) {
                WorldMapData one = data.get(k);
                key.object(one);
                if (!one.isReady()) {
                    key.number(0);
                    continue;
                }
                WorldMapCell cell = one.getCell(cellX, cellY);
                key.object(cell);
                int features = cell == null ? 0 : cell.features.size();
                key.number(1 + features);
                if (features > 0 && cell.priority == -1) {
                    ranked = false;
                }
            }
        }
        return ranked;
    }

    /** {@code WorldMapVisited.isCellVisible}, which tests the same squares for either flag. */
    static boolean visible(WorldMapVisited visited, int cellX, int cellY) {
        int x1 = cellX * 256;
        int y1 = cellY * 256;
        int x2 = x1 + 256;
        int y2 = y1 + 256;
        return visited.isKnown(x1, y1, x2, y2) || visited.isVisited(x1, y1, x2, y2);
    }

    /** The inputs of one drawer's last filter, as the numbers and objects the walk read. */
    static final class Key {

        private int[] numbers = new int[64];
        private Object[] objects = new Object[64];
        private int numberCount;
        private int objectCount;
        private int n;
        private int o;
        private boolean same;

        void rewind() {
            n = 0;
            o = 0;
            same = true;
        }

        void number(int value) {
            if (n == numbers.length) {
                numbers = Arrays.copyOf(numbers, n * 2);
            }
            if (n >= numberCount || numbers[n] != value) {
                same = false;
                numbers[n] = value;
            }
            n++;
        }

        void object(Object value) {
            if (o == objects.length) {
                objects = Arrays.copyOf(objects, o * 2);
            }
            if (o >= objectCount || objects[o] != value) {
                same = false;
                objects[o] = value;
            }
            o++;
        }

        /** Closes the walk. True when it read what the last walk read. */
        boolean finish() {
            boolean held = same && n == numberCount && o == objectCount;
            Arrays.fill(objects, o, Math.max(o, objectCount), null);
            numberCount = n;
            objectCount = o;
            return held;
        }
    }
}
