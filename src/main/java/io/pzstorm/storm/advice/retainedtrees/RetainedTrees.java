package io.pzstorm.storm.advice.retainedtrees;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import gnu.trove.map.hash.TIntIntHashMap;
import gnu.trove.map.hash.TLongObjectHashMap;
import io.pzstorm.storm.client.render.RendererHooks;
import java.lang.reflect.Field;
import java.util.ArrayList;
import zombie.characters.IsoPlayer;
import zombie.core.Core;
import zombie.core.SpriteRenderer;
import zombie.core.math.PZMath;
import zombie.core.textures.Texture;
import zombie.core.textures.TextureDraw;
import zombie.iso.IsoCamera;
import zombie.iso.IsoDepthHelper;
import zombie.iso.IsoWorld;
import zombie.iso.fboRenderChunk.FBORenderCell;
import zombie.iso.fboRenderChunk.FBORenderTrees;
import zombie.iso.objects.ObjectRenderEffects;
import zombie.popman.ObjectPool;

/**
 * Client-side retained tree drawing. MainThread half.
 *
 * <p>Vanilla queues every tree of the per-frame translucent pass in {@code FBORenderTrees} and
 * draws it as up to three one-quad runs, each with its own matrix, depth uniform, upload and draw.
 * Here the quads of the level-0 trees of a chunk live in one vertex buffer built once. When {@code
 * FBORenderTrees.addTree} queues a tree whose textures and position match its chunk mesh, the tree
 * leaves vanilla's list and its colour and depth stagger go into the run of retained trees for the
 * current flush segment. That run is drawn just before vanilla draws the segment's remaining trees.
 *
 * <p>Only trees vanilla draws with a plain depth-tested blend are retained: no stencil, no
 * see-through, no render effects, level 0, translucent pass. Fading, cutaway and shaking trees keep
 * vanilla's path, so the fade is vanilla's own. Wind sprite effects and split screen keep every
 * tree on vanilla. Lighting is per-frame colour, so it never rebuilds a mesh.
 *
 * <p>A tree vanilla drew instead marks its slot dirty. A chunk rebuilds, at most {@value
 * #BUILDS_PER_FRAME} chunks a frame, once a dirty slot has stayed unchanged for {@value
 * #STABLE_FRAMES} frames and {@value #REBUILD_GAP_FRAMES} frames have passed since its last build.
 * A slot is left out of a build until its textures are loaded. A chunk not seen for {@value
 * #UNSEEN_FRAMES} frames is dropped and its buffer freed on the render thread.
 *
 * <p>Any throwable latches {@link #failed}, and every tree draws as vanilla from then on. {@link
 * #enabled} can be flipped at any frame and takes effect at the next frame start. Meshes are built
 * grouped by texture. {@link #stats()} is reachable through Java eval.
 */
public final class RetainedTrees {

    static final int STABLE_FRAMES = 10;
    static final int REBUILD_GAP_FRAMES = 30;
    static final int BUILDS_PER_FRAME = 4;
    static final int UNSEEN_FRAMES = 300;

    public static volatile boolean enabled =
            !"false".equalsIgnoreCase(System.getProperty("storm.client.retainedTrees"));
    public static volatile boolean failed;
    public static volatile int treesRetainedLastFrame;
    public static volatile int fallbacksLastFrame;
    public static volatile int drawsLastFrame;
    public static volatile int chunksRetained;
    public static volatile long treesRetained;
    public static volatile long fallbacks;
    public static volatile long buffersBuilt;
    public static volatile long rebuilds;
    public static volatile long buffersLive;
    public static volatile long buffersFreed;
    public static volatile long drawsTotal;
    public static volatile long droppedRuns;

    static volatile boolean renderFailed;

    private static final TLongObjectHashMap<ChunkTrees> CHUNKS = new TLongObjectHashMap<>();
    private static final ArrayList<ChunkTrees> CHUNK_LIST = new ArrayList<>();

    private static int frame;
    private static boolean active;
    private static boolean inPass;
    private static int retainedThisFrame;
    private static int fallbacksThisFrame;

    private static RetainedTreeDrawer pending;
    private static int segment;

    private static final Field VANILLA_TREES = vanillaTreesField();

    private RetainedTrees() {}

    /** Start of each frame, from {@code FBORenderTrees.startFrame()}. */
    public static void frame() {
        try {
            if (pending != null) {
                pending = null;
                segment++;
                droppedRuns++;
            }
            treesRetainedLastFrame = retainedThisFrame;
            fallbacksLastFrame = fallbacksThisFrame;
            retainedThisFrame = 0;
            fallbacksThisFrame = 0;
            inPass = false;
            frame++;

            active =
                    enabled
                            && !failed
                            && !RendererHooks.get().drawsWorld()
                            && IsoPlayer.numPlayers == 1
                            && !Core.getInstance().getOptionDoWindSpriteEffects();
            if (active) {
                buildAndSweep();
            } else {
                drawsLastFrame = 0;
                if (!CHUNK_LIST.isEmpty()) {
                    retireAll();
                }
            }
            if (!RetainedTreeRenderer.RETIRED.isEmpty()) {
                SpriteRenderer.instance.drawGeneric(
                        RetainedTreeDrawer.alloc(frame, 0.0F, 0.0F, 0.0F));
            }
        } catch (Throwable t) {
            fail("frame start", t, false);
        }
    }

    /** Start of {@code FBORenderCell.renderTranslucentObjects}. */
    public static void beginPass() {
        inPass = active;
    }

    /** End of {@code FBORenderCell.renderTranslucentObjects}, also when it throws. */
    public static void endPass() {
        inPass = false;
        submitPending();
    }

    /** Replaces vanilla's {@code trees.isEmpty()} flush test in {@code renderTranslucent}. */
    public static boolean treesEmpty(ArrayList<?> trees) {
        return trees.isEmpty() && pending == null;
    }

    /**
     * Replaces vanilla's tree flush, so the retained run draws first. A vanilla drawer left with no
     * trees goes straight back to its pool, because its render only sets and restores GL state.
     */
    public static TextureDraw drawGeneric(
            SpriteRenderer renderer, TextureDraw.GenericDrawer drawer) {
        submitPending();
        if (active && noTrees(drawer)) {
            drawer.postRender();
            return null;
        }
        return renderer.drawGeneric(drawer);
    }

    private static boolean noTrees(TextureDraw.GenericDrawer drawer) {
        if (VANILLA_TREES == null || !(drawer instanceof FBORenderTrees)) {
            return false;
        }
        try {
            return ((ArrayList<?>) VANILLA_TREES.get(drawer)).isEmpty();
        } catch (Throwable t) {
            fail("empty flush check", t, false);
            return false;
        }
    }

    private static Field vanillaTreesField() {
        try {
            Field field = FBORenderTrees.class.getDeclaredField("trees");
            field.setAccessible(true);
            return field;
        } catch (Throwable t) {
            LOGGER.warn("[RetainedTrees] FBORenderTrees.trees not found; empty flushes stay", t);
            return null;
        }
    }

    private static void submitPending() {
        RetainedTreeDrawer drawer = pending;
        if (drawer == null) {
            return;
        }
        pending = null;
        segment++;
        try {
            SpriteRenderer.instance.drawGeneric(drawer);
        } catch (Throwable t) {
            fail("run submit", t, false);
        }
    }

    /**
     * Exit of {@code FBORenderTrees.addTree}. Takes the tree vanilla just queued back out of its
     * list when the chunk mesh already holds it.
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    public static void onAddTree(
            ArrayList trees,
            TIntIntHashMap depthDone,
            Object treePool,
            Texture texture,
            Texture texture2,
            float x,
            float y,
            float z,
            float r,
            float g,
            float b,
            float a,
            ObjectRenderEffects ore,
            boolean useStencil,
            boolean transparent) {
        if (!inPass || failed) {
            return;
        }
        try {
            if (useStencil
                    || transparent
                    || z != 0.0F
                    || (texture == null && texture2 == null)
                    || hasEffects(ore)
                    || !FBORenderCell.instance.renderTranslucentOnly) {
                return;
            }
            float treeX = x + 1.0F;
            float treeY = y + 1.0F;
            float depthX = treeX - 0.5F;
            float depthY = treeY - 0.5F;
            int chunkX = PZMath.fastfloor(depthX / 8.0F);
            int chunkY = PZMath.fastfloor(depthY / 8.0F);
            int localX = PZMath.fastfloor(depthX) - chunkX * 8;
            int localY = PZMath.fastfloor(depthY) - chunkY * 8;
            if (localX < 0 || localX > 7 || localY < 0 || localY > 7) {
                return;
            }
            int slot = localY * 8 + localX;
            ChunkTrees chunk = chunk(chunkX, chunkY);
            chunk.seenFrame = frame;
            TreeMesh mesh = chunk.mesh;
            if (mesh == null || !mesh.matches(slot, texture, texture2, x, y)) {
                chunk.observe(slot, texture, texture2, x, y, frame);
                fallbacksThisFrame++;
                fallbacks++;
                return;
            }
            int last = trees.size() - 1;
            if (last < 0) {
                return;
            }
            RetainedTreeDrawer drawer = pending;
            if (drawer == null) {
                drawer =
                        RetainedTreeDrawer.alloc(
                                frame,
                                IsoCamera.frameState.camCharacterX,
                                IsoCamera.frameState.camCharacterY,
                                IsoCamera.frameState.camCharacterZ);
                pending = drawer;
            }
            if (chunk.segment != segment) {
                chunk.segment = segment;
                chunk.entry = drawer.add(mesh, chunkDepth(drawer, chunkX, chunkY));
            } else if (drawer.has(chunk.entry, slot)) {
                return;
            }
            int depthKey =
                    PZMath.fastfloor(treeX)
                            + PZMath.fastfloor(treeY)
                                    * IsoWorld.instance.getMetaGrid().getMaxX()
                                    * 256;
            float stagger = depthDone.get(depthKey) * 4.0E-4F;
            Object tree = trees.remove(last);
            drawer.put(chunk.entry, slot, r, g, b, a, stagger);
            ((ObjectPool) treePool).release(tree);
            retainedThisFrame++;
            treesRetained++;
        } catch (Throwable t) {
            fail("addTree", t, false);
        }
    }

    /** Twice the chunk part of vanilla's square depth, for the drawer's player position. */
    private static float chunkDepth(RetainedTreeDrawer drawer, int chunkX, int chunkY) {
        int centreX = PZMath.fastfloor(PZMath.fastfloor(drawer.playerX) / 8.0F);
        int centreY = PZMath.fastfloor(PZMath.fastfloor(drawer.playerY) / 8.0F);
        return 2.0F
                * IsoDepthHelper.getChunkDepthData(centreX, centreY, chunkX, chunkY, 0).depthStart;
    }

    private static boolean hasEffects(ObjectRenderEffects ore) {
        return ore != null
                && (ore.x1 != 0.0
                        || ore.y1 != 0.0
                        || ore.x2 != 0.0
                        || ore.y2 != 0.0
                        || ore.x3 != 0.0
                        || ore.y3 != 0.0
                        || ore.x4 != 0.0
                        || ore.y4 != 0.0);
    }

    private static ChunkTrees chunk(int chunkX, int chunkY) {
        long key = key(chunkX, chunkY);
        ChunkTrees chunk = CHUNKS.get(key);
        if (chunk == null) {
            chunk = new ChunkTrees(chunkX, chunkY);
            CHUNKS.put(key, chunk);
            CHUNK_LIST.add(chunk);
        }
        return chunk;
    }

    private static long key(int chunkX, int chunkY) {
        return ((long) chunkX << 32) | (chunkY & 0xFFFFFFFFL);
    }

    private static void buildAndSweep() {
        int builds = 0;
        int retained = 0;
        for (int i = CHUNK_LIST.size() - 1; i >= 0; i--) {
            ChunkTrees chunk = CHUNK_LIST.get(i);
            if (frame - chunk.seenFrame > UNSEEN_FRAMES) {
                retire(chunk.mesh);
                CHUNKS.remove(key(chunk.chunkX, chunk.chunkY));
                int last = CHUNK_LIST.size() - 1;
                CHUNK_LIST.set(i, CHUNK_LIST.get(last));
                CHUNK_LIST.remove(last);
                continue;
            }
            if (builds < BUILDS_PER_FRAME && chunk.wantsBuild(frame)) {
                builds++;
                TreeMesh mesh = TreeMesh.build(chunk, frame);
                boolean rebuild = chunk.mesh != null;
                retire(chunk.mesh);
                chunk.mesh = mesh;
                chunk.builtFrame = frame;
                chunk.segment = -1;
                if (mesh != null) {
                    chunk.dirty &= ~mesh.slots;
                    buffersBuilt++;
                    if (rebuild) {
                        rebuilds++;
                    }
                }
            }
            if (chunk.mesh != null) {
                retained++;
            }
        }
        chunksRetained = retained;
    }

    private static void retireAll() {
        for (int i = 0; i < CHUNK_LIST.size(); i++) {
            retire(CHUNK_LIST.get(i).mesh);
        }
        CHUNKS.clear();
        CHUNK_LIST.clear();
        chunksRetained = 0;
    }

    private static void retire(TreeMesh mesh) {
        if (mesh != null) {
            mesh.retiredFrame = frame;
            RetainedTreeRenderer.RETIRED.offer(mesh);
        }
    }

    /**
     * Latches retained trees off. A MainThread failure stops retaining at once, and runs already
     * queued still draw. A render-thread failure also stops drawing queued runs.
     */
    static void fail(String where, Throwable t, boolean renderThread) {
        if (renderThread) {
            renderFailed = true;
        }
        if (failed) {
            return;
        }
        failed = true;
        if (t == null) {
            LOGGER.error("[RetainedTrees] {} failed; trees draw as vanilla from now on", where);
        } else {
            LOGGER.error(
                    "[RetainedTrees] " + where + " failed; trees draw as vanilla from now on", t);
        }
    }

    public static String stats() {
        return "RetainedTrees enabled="
                + enabled
                + " failed="
                + failed
                + " active="
                + active
                + " chunksRetained="
                + chunksRetained
                + " treesRetainedLastFrame="
                + treesRetainedLastFrame
                + " fallbacksLastFrame="
                + fallbacksLastFrame
                + " drawsLastFrame="
                + drawsLastFrame
                + " treesRetained="
                + treesRetained
                + " fallbacks="
                + fallbacks
                + " buffersBuilt="
                + buffersBuilt
                + " rebuilds="
                + rebuilds
                + " buffersLive="
                + buffersLive
                + " buffersFreed="
                + buffersFreed
                + " drawsTotal="
                + drawsTotal
                + " droppedRuns="
                + droppedRuns;
    }
}
