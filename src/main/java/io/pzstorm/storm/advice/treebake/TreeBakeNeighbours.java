package io.pzstorm.storm.advice.treebake;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Map;
import zombie.IndieGL;
import zombie.core.SpriteRenderer;
import zombie.core.textures.ColorInfo;
import zombie.iso.IsoCamera;
import zombie.iso.IsoCell;
import zombie.iso.IsoChunk;
import zombie.iso.IsoDirections;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;
import zombie.iso.fboRenderChunk.FBORenderChunkManager;
import zombie.iso.fboRenderChunk.FBORenderLevels;
import zombie.iso.fboRenderChunk.FBORenderTrees;
import zombie.iso.fboRenderChunk.ObjectRenderLayer;
import zombie.iso.objects.IsoTree;
import zombie.iso.sprite.IsoSprite;

/**
 * Draws the parts of baked jumbo trees that stick out of their own chunk texture into the
 * neighbouring chunk textures they overlap.
 *
 * <p>A level-0 chunk texture covers 512 px either side of the chunk's north corner and 480 px above
 * it. A JUMBOXXL tree is 896 by 1024 px, so most of them reach past the top or the sides of the
 * texture that draws them, and the texture cuts them off. The game sidesteps this by drawing every
 * tree every frame.
 *
 * <p>Each level-0 redraw of a chunk does two things while the chunk's texture is still bound. It
 * lists the baked jumbo trees the chunk draws that reach outside its texture, and it draws the
 * trees that neighbouring chunks listed into its own texture where they overlap it. The tree pass
 * places each tree against the bound chunk, so a borrowed tree lands at its true screen spot and
 * depth.
 *
 * <p>When a chunk's list changes (a tree is cut down, grows, turns see-through or is relit), every
 * other chunk the old or new trees overlap is marked for a tree redraw. A redraw that finds the
 * same list marks nothing, so redraws do not spread.
 *
 * <p>A throwable latches the neighbour draw off and logs once. Baking carries on with clipped jumbo
 * trees.
 *
 * <p>All state belongs to MainThread.
 */
public final class TreeBakeNeighbours {

    private static final int REACH = 4;
    private static final int PRUNE_FRAMES = 600;
    private static final int TEXTURE_HALF_WIDTH = 512;
    private static final int TEXTURE_ABOVE = 480;
    private static final int TEXTURE_BELOW = 544;

    private static final Map<IsoChunk, Entry> ENTRIES = new IdentityHashMap<>();
    private static final ColorInfo WHITE = new ColorInfo(1.0F, 1.0F, 1.0F, 1.0F);
    private static final Field CUTAWAY_ALPHA = cutawayAlphaField();

    public static volatile boolean failed = CUTAWAY_ALPHA == null;
    public static long borrowedDraws;
    public static long neighbourInvalidations;
    private static int framesToPrune = PRUNE_FRAMES;

    private TreeBakeNeighbours() {}

    /**
     * Stands in for {@code FBORenderChunkManager.endRenderChunkLevel} inside {@code
     * renderOneLevel}.
     */
    public static void endRenderChunkLevel(
            FBORenderChunkManager manager,
            IsoChunk chunk,
            int level,
            float zoom,
            boolean clearDirty) {
        if (clearDirty && level == 0 && !failed && TreeBake.baking && manager.isCaching()) {
            try {
                redraw(chunk, IsoCamera.frameState.playerIndex);
            } catch (Throwable t) {
                failed = true;
                ENTRIES.clear();
                LOGGER.error("Neighbour tree draw is off; jumbo trees may be cut off", t);
            }
        }
        manager.endRenderChunkLevel(chunk, level, zoom, clearDirty);
    }

    static void clear() {
        ENTRIES.clear();
    }

    static void frame() {
        if (--framesToPrune > 0 || ENTRIES.isEmpty()) {
            return;
        }
        framesToPrune = PRUNE_FRAMES;
        IsoCell cell = IsoWorld.instance.currentCell;
        Iterator<Map.Entry<IsoChunk, Entry>> it = ENTRIES.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<IsoChunk, Entry> e = it.next();
            Entry entry = e.getValue();
            if (cell == null || cell.getChunk(entry.wx, entry.wy) != e.getKey()) {
                it.remove();
            }
        }
    }

    static int entryCount() {
        return ENTRIES.size();
    }

    private static void redraw(IsoChunk chunk, int playerIndex) throws IllegalAccessException {
        Entry old = ENTRIES.get(chunk);
        Entry fresh = collect(chunk, playerIndex);
        if (!Entry.same(old, fresh)) {
            if (fresh == null) {
                ENTRIES.remove(chunk);
            } else {
                ENTRIES.put(chunk, fresh);
            }
            invalidateOverlapped(old, playerIndex);
            invalidateOverlapped(fresh, playerIndex);
        }
        drawBorrowed(chunk, playerIndex);
    }

    private static Entry collect(IsoChunk chunk, int playerIndex) {
        Entry entry = null;
        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
                entry = consider(entry, chunk, chunk.getGridSquare(x, y, 0), playerIndex);
            }
        }
        IsoGridSquare corner = chunk.getGridSquare(0, 0, 0);
        if (corner != null) {
            entry = consider(entry, chunk, corner.getAdjacentSquare(IsoDirections.N), playerIndex);
            entry = consider(entry, chunk, corner.getAdjacentSquare(IsoDirections.W), playerIndex);
        }
        return entry;
    }

    private static Entry consider(
            Entry entry, IsoChunk chunk, IsoGridSquare square, int playerIndex) {
        if (square == null) {
            return entry;
        }
        IsoTree tree = square.getTree();
        if (tree == null || tree.sprite == null || tree.sprite.name == null) {
            return entry;
        }
        String name = tree.sprite.name;
        if (!name.contains("JUMBO")) {
            return entry;
        }
        IsoGridSquare renderSquare = tree.getRenderSquare();
        if (renderSquare == null || renderSquare.chunk != chunk) {
            return entry;
        }
        if (tree.getRenderInfo(playerIndex).layer != ObjectRenderLayer.MinusFloor) {
            return entry;
        }
        int halfWidth;
        int above;
        if (name.contains("JUMBOXXL")) {
            halfWidth = 448;
            above = 960;
        } else if (name.contains("JUMBOXL")) {
            halfWidth = 320;
            above = 704;
        } else {
            halfWidth = 192;
            above = 448;
        }
        int px = (square.x - square.y) * 64;
        int py = (square.x + square.y) * 32;
        int left = px - halfWidth;
        int right = px + halfWidth;
        int top = py - above;
        int bottom = py + 64;
        int nx = (chunk.wx - chunk.wy) * 512;
        int ny = (chunk.wx + chunk.wy) * 256;
        if (left >= nx - TEXTURE_HALF_WIDTH
                && right <= nx + TEXTURE_HALF_WIDTH
                && top >= ny - TEXTURE_ABOVE
                && bottom <= ny + TEXTURE_BELOW) {
            return entry;
        }
        if (entry == null) {
            entry = new Entry(chunk.wx, chunk.wy);
        }
        ColorInfo light = square.getLightInfo(playerIndex);
        if (light == null) {
            light = WHITE;
        }
        IsoSprite foliage =
                tree.attachedAnimSprite == null || tree.attachedAnimSprite.isEmpty()
                        ? null
                        : tree.attachedAnimSprite.get(0).parentSprite;
        entry.items.add(
                new Item(
                        tree,
                        tree.sprite,
                        foliage,
                        left,
                        top,
                        right,
                        bottom,
                        light.r,
                        light.g,
                        light.b));
        return entry;
    }

    private static void invalidateOverlapped(Entry entry, int playerIndex) {
        if (entry == null) {
            return;
        }
        IsoCell cell = IsoWorld.instance.currentCell;
        for (int dy = -REACH; dy <= REACH; dy++) {
            for (int dx = -REACH; dx <= REACH; dx++) {
                if (dx == 0 && dy == 0) {
                    continue;
                }
                int wx = entry.wx + dx;
                int wy = entry.wy + dy;
                if (!entry.overlapsChunk(wx, wy)) {
                    continue;
                }
                IsoChunk other = cell.getChunk(wx, wy);
                if (other == null || other.minLevel > 0 || other.maxLevel < 0) {
                    continue;
                }
                FBORenderLevels levels = other.getRenderLevels(playerIndex);
                if (levels != null) {
                    levels.invalidateLevel(0, TreeBake.DIRTY_TREES);
                    neighbourInvalidations++;
                }
            }
        }
    }

    private static void drawBorrowed(IsoChunk chunk, int playerIndex)
            throws IllegalAccessException {
        IsoCell cell = IsoWorld.instance.currentCell;
        FBORenderTrees saved = FBORenderTrees.current;
        FBORenderTrees batch = null;
        try {
            for (int dy = -REACH; dy <= REACH; dy++) {
                for (int dx = -REACH; dx <= REACH; dx++) {
                    if (dx == 0 && dy == 0) {
                        continue;
                    }
                    IsoChunk owner = cell.getChunk(chunk.wx + dx, chunk.wy + dy);
                    Entry entry = owner == null ? null : ENTRIES.get(owner);
                    if (entry == null || entry.wx != owner.wx || entry.wy != owner.wy) {
                        continue;
                    }
                    for (int i = 0; i < entry.items.size(); i++) {
                        Item item = entry.items.get(i);
                        if (!item.overlapsChunk(chunk.wx, chunk.wy)
                                || !drawable(item.tree, playerIndex)) {
                            continue;
                        }
                        if (batch == null) {
                            batch = FBORenderTrees.alloc();
                            batch.init();
                            FBORenderTrees.current = batch;
                        }
                        draw(item.tree, playerIndex);
                        borrowedDraws++;
                    }
                }
            }
        } finally {
            if (batch != null) {
                SpriteRenderer.instance.drawGeneric(batch);
            }
            FBORenderTrees.current = saved;
        }
    }

    private static boolean drawable(IsoTree tree, int playerIndex) {
        return tree.square != null
                && tree.getObjectIndex() >= 0
                && !tree.isHighlighted()
                && tree.getRenderInfo(playerIndex).layer == ObjectRenderLayer.MinusFloor;
    }

    private static void draw(IsoTree tree, int playerIndex) throws IllegalAccessException {
        IsoGridSquare square = tree.square;
        square.cacheLightInfo();
        ColorInfo light = square.getLightInfo(playerIndex);
        if (light == null) {
            light = WHITE;
        }
        float fadeAlpha = tree.fadeAlpha;
        float cutawayAlpha = CUTAWAY_ALPHA.getFloat(tree);
        IndieGL.glDepthMask(true);
        try {
            tree.render(square.x, square.y, square.z, light, true, false, null);
        } finally {
            tree.fadeAlpha = fadeAlpha;
            CUTAWAY_ALPHA.setFloat(tree, cutawayAlpha);
        }
    }

    private static Field cutawayAlphaField() {
        try {
            Field field = IsoTree.class.getDeclaredField("cutawayAlpha");
            field.setAccessible(true);
            return field;
        } catch (Throwable t) {
            LOGGER.error("Neighbour tree draw is off: IsoTree.cutawayAlpha not found", t);
            return null;
        }
    }

    private static boolean overlaps(int left, int top, int right, int bottom, int wx, int wy) {
        int nx = (wx - wy) * 512;
        int ny = (wx + wy) * 256;
        return left < nx + TEXTURE_HALF_WIDTH
                && right > nx - TEXTURE_HALF_WIDTH
                && top < ny + TEXTURE_BELOW
                && bottom > ny - TEXTURE_ABOVE;
    }

    private static final class Entry {
        final int wx;
        final int wy;
        final ArrayList<Item> items = new ArrayList<>(2);

        Entry(int wx, int wy) {
            this.wx = wx;
            this.wy = wy;
        }

        boolean overlapsChunk(int otherWx, int otherWy) {
            for (int i = 0; i < items.size(); i++) {
                if (items.get(i).overlapsChunk(otherWx, otherWy)) {
                    return true;
                }
            }
            return false;
        }

        static boolean same(Entry a, Entry b) {
            if (a == null || b == null) {
                return a == b;
            }
            if (a.wx != b.wx || a.wy != b.wy || a.items.size() != b.items.size()) {
                return false;
            }
            for (int i = 0; i < a.items.size(); i++) {
                if (!a.items.get(i).same(b.items.get(i))) {
                    return false;
                }
            }
            return true;
        }
    }

    private static final class Item {
        final IsoTree tree;
        final IsoSprite sprite;
        final IsoSprite foliage;
        final int left;
        final int top;
        final int right;
        final int bottom;
        final float r;
        final float g;
        final float b;

        Item(
                IsoTree tree,
                IsoSprite sprite,
                IsoSprite foliage,
                int left,
                int top,
                int right,
                int bottom,
                float r,
                float g,
                float b) {
            this.tree = tree;
            this.sprite = sprite;
            this.foliage = foliage;
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
            this.r = r;
            this.g = g;
            this.b = b;
        }

        boolean overlapsChunk(int wx, int wy) {
            return overlaps(left, top, right, bottom, wx, wy);
        }

        boolean same(Item o) {
            return tree == o.tree
                    && sprite == o.sprite
                    && foliage == o.foliage
                    && left == o.left
                    && top == o.top
                    && r == o.r
                    && g == o.g
                    && b == o.b;
        }
    }
}
