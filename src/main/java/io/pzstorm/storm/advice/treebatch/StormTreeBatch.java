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
import zombie.iso.fboRenderChunk.FBORenderChunkManager;

/**
 * Client-side batching of the per-tree {@code VBORenderer.flush()} inside {@code
 * FBORenderTrees.renderTree}.
 *
 * <p>Vanilla draws every tree as up to three one-quad runs and then flushes, so each tree pays two
 * {@code glBufferData} uploads, a program bind and unbind, the attribute re-enable and the GL state
 * restore. Texture, filters, program and {@code userDepth} are per-run commands that replay in
 * order inside one flush. A flush reads the model-view matrix from the top of the matrix stack, and
 * vanilla pushes a different one for every tree, which is the only reason the flush cannot simply
 * be skipped.
 *
 * <p>This class skips the flush of every tree that draws without the stencil test and moves the
 * tree's vertices into the space of the first tree of the batch, so one matrix serves all of them.
 * The batch is drawn with that matrix pushed when the vertex buffer fills (28 quads), when a
 * stencil tree or the first blend-func change arrives, and before {@code render()} pops its
 * projection matrix. Stencil trees flush per pass as vanilla. Trees rendered into a chunk texture
 * also flush as vanilla.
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

    private static MethodHandle hasRoomFor;

    private static boolean active;
    private static boolean treeBatched;
    private static boolean refValid;
    private static boolean relValid;
    private static boolean relIdentity;
    private static boolean blendKnown;

    private static volatile boolean disabled;
    private static volatile boolean enabled = true;

    private static long trees;
    private static long skipped;
    private static long flushed;
    private static long batchFlushes;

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
        if (active && treeBatched) {
            try {
                prepare(vbo);
            } catch (Throwable t) {
                latchOff(t);
            }
        }
        if (!active || !treeBatched || relIdentity) {
            vbo.addQuad(
                    x0, y0, z0, u0, v0, x1, y1, z1, u1, v1, x2, y2, z2, u2, v2, x3, y3, z3, u3, v3,
                    r, g, b, a);
            return;
        }
        Vector3d p = REL.transformPosition(x0, y0, z0, POINT);
        float tx0 = (float) p.x;
        float ty0 = (float) p.y;
        float tz0 = (float) p.z;
        REL.transformPosition(x1, y1, z1, p);
        float tx1 = (float) p.x;
        float ty1 = (float) p.y;
        float tz1 = (float) p.z;
        REL.transformPosition(x2, y2, z2, p);
        float tx2 = (float) p.x;
        float ty2 = (float) p.y;
        float tz2 = (float) p.z;
        REL.transformPosition(x3, y3, z3, p);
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
                (float) p.x,
                (float) p.y,
                (float) p.z,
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

    private static void prepare(VBORenderer vbo) throws Throwable {
        if (refValid && !(boolean) hasRoomFor().invokeExact(vbo, QUAD_VERTICES)) {
            drawPending(vbo);
        }
        Matrix4f current = Core.getInstance().modelViewMatrixStack.peek();
        if (!refValid) {
            REF.set(current);
            REF_INVERSE.set(current).invert();
            refValid = true;
            relValid = true;
            relIdentity = true;
        } else if (!relValid) {
            relative(REF_INVERSE, current, REL);
            relValid = true;
            relIdentity = false;
        }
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
                + " enabled="
                + enabled
                + " disabled="
                + disabled;
    }
}
