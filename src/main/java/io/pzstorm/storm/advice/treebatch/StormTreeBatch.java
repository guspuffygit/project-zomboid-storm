package io.pzstorm.storm.advice.treebatch;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.lwjgl.opengl.GL11;
import zombie.core.Core;
import zombie.core.opengl.MatrixStack;
import zombie.core.opengl.VBORenderer;
import zombie.core.skinnedmodel.model.VertexBufferObject;
import zombie.core.textures.TextureID;
import zombie.iso.fboRenderChunk.FBORenderChunkManager;

/**
 * Client-side batching of the per-tree {@code VBORenderer.flush()} and the per-quad run inside
 * {@code FBORenderTrees}.
 *
 * <p>Vanilla draws every tree as up to three one-quad runs and then flushes, so each tree pays two
 * {@code glBufferData} uploads, a program bind and unbind, the attribute re-enable, the GL state
 * restore, and a texture bind, a {@code userDepth} upload and a draw call per quad. Two inputs
 * differ from quad to quad. A flush reads the model-view matrix from the top of the matrix stack,
 * and vanilla pushes a different one for every tree. The vertex shader adds {@code 2 * userDepth}
 * to the clip-space z of every vertex of a run.
 *
 * <p>This class folds both into the vertex positions. It moves each vertex of a tree drawn without
 * the stencil test into the space of the first tree of the batch, then shifts it along the axis
 * that maps to clip-space z by {@code 2 * userDepth}. One matrix and a zero {@code userDepth} then
 * put every vertex at the clip position vanilla computes, so the per-tree flush is skipped and
 * consecutive quads that share a texture go into one run. Quads are never reordered.
 *
 * <p>The batch is drawn with the first tree's matrix pushed when the vertex buffer fills (28
 * quads), when a stencil tree or the first blend-func change arrives, and before {@code render()}
 * pops its projection matrix. Stencil trees flush per pass as vanilla. Trees rendered into a chunk
 * texture also flush as vanilla.
 *
 * <p>Every hook runs on the render thread. Always on. Any throwable in the bookkeeping draws what
 * is pending, latches the batch off and every tree flushes as vanilla. {@link #setEnabled(boolean)}
 * and {@link #stats()} are reachable through Java eval.
 */
public final class StormTreeBatch {

    private static final int GL_STENCIL_TEST = 2960;
    private static final int QUAD_VERTICES = 4;

    private static final Matrix4f REF = new Matrix4f();
    private static final Matrix4d REF_INVERSE = new Matrix4d();
    private static final Matrix4d REL = new Matrix4d();
    private static final Matrix4d SCRATCH = new Matrix4d();
    private static final Vector3d POINT = new Vector3d();
    private static final Vector3d DEPTH_AXIS = new Vector3d();

    private static MethodHandle hasRoomFor;

    private static boolean active;
    private static boolean treeBatched;
    private static boolean refValid;
    private static boolean relValid;
    private static boolean runOpen;
    private static TextureID openTexture;
    private static int openMode;
    private static int openMinFilter;
    private static int openMagFilter;
    private static boolean openDepthTest;

    private static VertexBufferObject.VertexFormat nextFormat;
    private static TextureID nextTexture;
    private static int nextMode;
    private static int nextMinFilter;
    private static int nextMagFilter;
    private static boolean nextDepthTest;
    private static float nextDepth;
    private static boolean blendKnown;

    private static volatile boolean disabled;
    private static volatile boolean enabled = true;

    private static long trees;
    private static long skipped;
    private static long flushed;
    private static long batchFlushes;
    private static long quads;
    private static long runs;

    private StormTreeBatch() {}

    /** Enter hook of {@code FBORenderTrees.render()}. */
    public static void beginRender() {
        refValid = false;
        relValid = false;
        treeBatched = false;
        blendKnown = false;
        active = false;
        if (disabled || !enabled) {
            return;
        }
        try {
            active = FBORenderChunkManager.instance.renderThreadCurrent == null;
        } catch (Throwable t) {
            latchOff(t);
        }
    }

    /** Substitute for the {@code projectionMatrixStack.pop()} call that ends {@code render()}. */
    public static void endRender(MatrixStack projection) {
        if (refValid) {
            try {
                drawPending(VBORenderer.getInstance());
            } catch (Throwable t) {
                latchOff(t);
            }
        }
        active = false;
        treeBatched = false;
        projection.pop();
    }

    /** Substitute for {@code GL11.glEnable} in {@code renderTree}, which opens a stencil tree. */
    public static void glEnable(int cap) {
        if (active && cap == GL_STENCIL_TEST) {
            treeBatched = false;
            drawPendingSafely();
        }
        GL11.glEnable(cap);
    }

    /** Substitute for {@code GL11.glDisable} in {@code renderTree}, which opens a plain tree. */
    public static void glDisable(int cap) {
        if (active && cap == GL_STENCIL_TEST) {
            treeBatched = true;
            relValid = false;
            trees++;
        }
        GL11.glDisable(cap);
    }

    /**
     * Substitute for {@code GL11.glBlendFunc} in {@code renderTree}. Trees ahead of the first call
     * draw under the blend func inherited from the caller, so they are drawn before it changes.
     */
    public static void glBlendFunc(int source, int destination) {
        if (active && !blendKnown) {
            blendKnown = true;
            drawPendingSafely();
        }
        GL11.glBlendFunc(source, destination);
    }

    /** Substitute for the {@code VBORenderer.flush()} calls in {@code renderTree}. */
    public static void flush(VBORenderer vbo) {
        if (active && treeBatched) {
            skipped++;
            return;
        }
        flushed++;
        vbo.flush();
    }

    /** Substitute for {@code VBORenderer.startRun} in {@code renderTexture}. */
    public static void startRun(VBORenderer vbo, VertexBufferObject.VertexFormat format) {
        if (batching()) {
            nextFormat = format;
            nextTexture = null;
            nextMode = 1;
            nextMinFilter = 0;
            nextMagFilter = 0;
            nextDepthTest = false;
            nextDepth = 0.0F;
            return;
        }
        vbo.startRun(format);
    }

    /** Substitute for {@code VBORenderer.setMode} in {@code renderTexture}. */
    public static void setMode(VBORenderer vbo, int mode) {
        if (batching()) {
            nextMode = mode;
            return;
        }
        vbo.setMode(mode);
    }

    /** Substitute for {@code VBORenderer.setTextureID} in {@code renderTexture}. */
    public static void setTextureID(VBORenderer vbo, TextureID texture) {
        if (batching()) {
            nextTexture = texture;
            return;
        }
        vbo.setTextureID(texture);
    }

    /** Substitute for {@code VBORenderer.setMinMagFilters} in {@code renderTexture}. */
    public static void setMinMagFilters(VBORenderer vbo, int minFilter, int magFilter) {
        if (batching()) {
            nextMinFilter = minFilter;
            nextMagFilter = magFilter;
            return;
        }
        vbo.setMinMagFilters(minFilter, magFilter);
    }

    /** Substitute for {@code VBORenderer.setDepthTest} in {@code renderTexture}. */
    public static void setDepthTest(VBORenderer vbo, boolean enable) {
        if (batching()) {
            nextDepthTest = enable;
            return;
        }
        vbo.setDepthTest(enable);
    }

    /** Substitute for {@code VBORenderer.setUserDepth} in {@code renderTexture}. */
    public static void setUserDepth(VBORenderer vbo, float depth) {
        if (batching()) {
            nextDepth = depth;
            return;
        }
        vbo.setUserDepth(depth);
    }

    /** Substitute for {@code VBORenderer.endRun} in {@code renderTexture}. */
    public static void endRun(VBORenderer vbo) {
        if (batching()) {
            return;
        }
        vbo.endRun();
    }

    /** Substitute for the {@code VBORenderer.addQuad} call in {@code renderTexture}. */
    public static void addQuad(
            VBORenderer vbo,
            float x0,
            float y0,
            float z0,
            float u0,
            float v0,
            float x1,
            float y1,
            float z1,
            float u1,
            float v1,
            float x2,
            float y2,
            float z2,
            float u2,
            float v2,
            float x3,
            float y3,
            float z3,
            float u3,
            float v3,
            float r,
            float g,
            float b,
            float a) {
        if (!batching()) {
            vbo.addQuad(
                    x0, y0, z0, u0, v0, x1, y1, z1, u1, v1, x2, y2, z2, u2, v2, x3, y3, z3, u3, v3,
                    r, g, b, a);
            return;
        }
        try {
            prepare(vbo);
        } catch (Throwable t) {
            latchOff(t);
            openRun(vbo, nextDepth);
            vbo.addQuad(
                    x0, y0, z0, u0, v0, x1, y1, z1, u1, v1, x2, y2, z2, u2, v2, x3, y3, z3, u3, v3,
                    r, g, b, a);
            return;
        }
        double shift = 2.0 * nextDepth;
        double sx = shift * DEPTH_AXIS.x;
        double sy = shift * DEPTH_AXIS.y;
        double sz = shift * DEPTH_AXIS.z;
        Vector3d p = REL.transformPosition(x0, y0, z0, POINT);
        float tx0 = (float) (p.x + sx);
        float ty0 = (float) (p.y + sy);
        float tz0 = (float) (p.z + sz);
        REL.transformPosition(x1, y1, z1, p);
        float tx1 = (float) (p.x + sx);
        float ty1 = (float) (p.y + sy);
        float tz1 = (float) (p.z + sz);
        REL.transformPosition(x2, y2, z2, p);
        float tx2 = (float) (p.x + sx);
        float ty2 = (float) (p.y + sy);
        float tz2 = (float) (p.z + sz);
        REL.transformPosition(x3, y3, z3, p);
        quads++;
        vbo.addQuad(
                tx0,
                ty0,
                tz0,
                u0,
                v0,
                tx1,
                ty1,
                tz1,
                u1,
                v1,
                tx2,
                ty2,
                tz2,
                u2,
                v2,
                (float) (p.x + sx),
                (float) (p.y + sy),
                (float) (p.z + sz),
                u3,
                v3,
                r,
                g,
                b,
                a);
    }

    /**
     * Writes into {@code out} the matrix that moves a vertex from the space of {@code current} into
     * the space whose inverse is {@code referenceInverse}.
     */
    public static Matrix4d relative(Matrix4d referenceInverse, Matrix4f current, Matrix4d out) {
        return referenceInverse.mul(SCRATCH.set(current), out);
    }

    /**
     * Writes into {@code out} the step in the space of {@code reference} that moves a vertex by one
     * unit of clip-space z and leaves its clip-space x and y alone.
     */
    public static Vector3d depthAxis(Matrix4f projection, Matrix4f reference, Vector3d out) {
        Matrix4d inverse = SCRATCH.set(projection).mul(new Matrix4d(reference)).invert();
        return out.set(inverse.m20(), inverse.m21(), inverse.m22());
    }

    private static boolean batching() {
        return active && treeBatched;
    }

    private static void prepare(VBORenderer vbo) throws Throwable {
        if (refValid && !(boolean) hasRoomFor().invokeExact(vbo, QUAD_VERTICES)) {
            drawPending(vbo);
        }
        Core core = Core.getInstance();
        Matrix4f current = core.modelViewMatrixStack.peek();
        if (!refValid) {
            Matrix4f projection = core.projectionMatrixStack.peek();
            if (projection.m03() != 0.0F
                    || projection.m13() != 0.0F
                    || projection.m23() != 0.0F
                    || projection.m33() != 1.0F) {
                throw new IllegalStateException("tree projection matrix is not affine");
            }
            REF.set(current);
            REF_INVERSE.set(current).invert();
            depthAxis(projection, current, DEPTH_AXIS);
            REL.identity();
            refValid = true;
            relValid = true;
        } else if (!relValid) {
            relative(REF_INVERSE, current, REL);
            relValid = true;
        }
        if (runOpen
                && (openTexture != nextTexture
                        || openMode != nextMode
                        || openMinFilter != nextMinFilter
                        || openMagFilter != nextMagFilter
                        || openDepthTest != nextDepthTest)) {
            runOpen = false;
            vbo.endRun();
        }
        if (!runOpen) {
            openRun(vbo, 0.0F);
            runOpen = true;
            openTexture = nextTexture;
            openMode = nextMode;
            openMinFilter = nextMinFilter;
            openMagFilter = nextMagFilter;
            openDepthTest = nextDepthTest;
            runs++;
        }
    }

    private static void openRun(VBORenderer vbo, float userDepth) {
        vbo.startRun(nextFormat);
        vbo.setMode(nextMode);
        vbo.setTextureID(nextTexture);
        vbo.setMinMagFilters(nextMinFilter, nextMagFilter);
        vbo.setDepthTest(nextDepthTest);
        vbo.setUserDepth(userDepth);
    }

    private static void drawPendingSafely() {
        if (!refValid) {
            return;
        }
        try {
            drawPending(VBORenderer.getInstance());
        } catch (Throwable t) {
            latchOff(t);
        }
    }

    private static void drawPending(VBORenderer vbo) {
        refValid = false;
        relValid = false;
        if (runOpen) {
            runOpen = false;
            openTexture = null;
            vbo.endRun();
        }
        MatrixStack stack = Core.getInstance().modelViewMatrixStack;
        Matrix4f reference = stack.alloc();
        reference.set(REF);
        stack.push(reference);
        try {
            batchFlushes++;
            vbo.flush();
        } finally {
            stack.pop();
        }
    }

    private static MethodHandle hasRoomFor() throws ReflectiveOperationException {
        MethodHandle handle = hasRoomFor;
        if (handle == null) {
            Method method = VBORenderer.class.getDeclaredMethod("hasRoomFor", int.class);
            method.setAccessible(true);
            handle = MethodHandles.lookup().unreflect(method);
            hasRoomFor = handle;
        }
        return handle;
    }

    private static void latchOff(Throwable t) {
        disabled = true;
        boolean pending = refValid;
        active = false;
        treeBatched = false;
        LOGGER.error(
                "Storm: tree flush batching failed — every tree flushes its own VBO for the rest"
                        + " of this session",
                t);
        if (pending) {
            try {
                drawPending(VBORenderer.getInstance());
            } catch (Throwable ignored) {
                refValid = false;
                runOpen = false;
            }
        }
    }

    public static void setEnabled(boolean value) {
        enabled = value;
    }

    public static String stats() {
        return "trees="
                + trees
                + " skipped="
                + skipped
                + " flushed="
                + flushed
                + " batchFlushes="
                + batchFlushes
                + " quads="
                + quads
                + " runs="
                + runs
                + " enabled="
                + enabled
                + " disabled="
                + disabled;
    }
}
