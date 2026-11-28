package io.pzstorm.storm.advice.retainedtrees;

import java.nio.FloatBuffer;
import java.util.Arrays;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import zombie.core.Core;
import zombie.core.math.PZMath;
import zombie.core.textures.Texture;
import zombie.core.textures.TextureID;
import zombie.iso.IsoDepthHelper;

/**
 * The tree quads of one chunk, built once on MainThread and uploaded once to a vertex buffer on the
 * render thread.
 *
 * <p>Each quad repeats {@code FBORenderTrees.renderTexture} for a tree without render effects.
 * Vanilla draws a quad with the matrix {@code P * V * T(tree - camera) * B}, where {@code V} is the
 * fixed view rotation and scale and {@code B} the fixed billboard turn. A vertex here stores {@code
 * T(tree - chunk origin) * B * v}, so the drawer only adds the chunk origin relative to the camera.
 * The vertex shader adds {@code 2 * userDepth} to clip-space z, and {@code userDepth} subtracts the
 * clip z of the tree's own origin. The camera therefore cancels out of the depth, which splits into
 * a per-vertex part stored here, a per-chunk part that depends on the player's chunk and the
 * per-frame stagger.
 *
 * <p>Slot {@code n} is the square at {@code (n % 8, n / 8)} of the chunk. Quads keep vanilla's draw
 * order, which sorts squares by y, then x. A sorted build groups the quads by texture, keeping
 * vanilla's order inside each group, so fewer runs draw. Trees of one chunk then no longer draw
 * back to front across groups.
 */
final class TreeMesh {

    static final int SLOTS = 64;
    static final int FLOATS_PER_VERTEX = 7;
    static final int MAX_QUADS = SLOTS * 3;
    static final int MAX_FLOATS = MAX_QUADS * 6 * FLOATS_PER_VERTEX;

    private static final int GL_FLOAT = 5126;
    private static final int STRIDE = FLOATS_PER_VERTEX * 4;

    static final float SQRT2 = (float) Math.sqrt(2.0);
    static final float LEVEL_HEIGHT = 2.44949F;
    static final float TREE_ANGLE = (float) (Math.PI * 3.0 / 4.0);

    private static final Matrix4f BILLBOARD =
            new Matrix4f()
                    .scale(-1.0F, 1.0F, 1.0F)
                    .rotate(TREE_ANGLE + (float) Math.PI, 0.0F, 1.0F, 0.0F)
                    .translate(0.0F, -0.71999997F, 0.0F);
    private static final Vector3f BILLBOARD_ORIGIN =
            BILLBOARD.transformPosition(new Vector3f(0.0F, 0.0F, 0.0F));
    private static final Vector3f DEPTH_ROW = depthRow(Core.scale);
    private static final Vector3f SCRATCH = new Vector3f();

    final int originX;
    final int originY;
    final float[] vertices;
    final int vertexCount;
    final TextureID[] runTexture;
    final int[] runFirst;
    final int[] runCount;
    final long[] runSlots;
    final int runs;

    final boolean[] has = new boolean[SLOTS];
    final Texture[] texture = new Texture[SLOTS];
    final Texture[] texture2 = new Texture[SLOTS];
    final TextureID[] textureId = new TextureID[SLOTS];
    final TextureID[] textureId2 = new TextureID[SLOTS];
    final float[] x = new float[SLOTS];
    final float[] y = new float[SLOTS];
    long slots;
    int maxSlot;

    /** Render thread only. */
    int vbo;

    /** Render thread only. */
    int vao;

    /** Frame the mesh left its chunk. Written before the mesh is queued for freeing. */
    int retiredFrame;

    private TreeMesh(
            int originX,
            int originY,
            float[] vertices,
            int vertexCount,
            TextureID[] runTexture,
            int[] runFirst,
            int[] runCount,
            long[] runSlots,
            int runs) {
        this.originX = originX;
        this.originY = originY;
        this.vertices = vertices;
        this.vertexCount = vertexCount;
        this.runTexture = runTexture;
        this.runFirst = runFirst;
        this.runCount = runCount;
        this.runSlots = runSlots;
        this.runs = runs;
    }

    boolean matches(int slot, Texture tex, Texture tex2, float treeX, float treeY) {
        return has[slot]
                && texture[slot] == tex
                && texture2[slot] == tex2
                && x[slot] == treeX
                && y[slot] == treeY
                && (tex == null || tex.getTextureId() == textureId[slot])
                && (tex2 == null || tex2.getTextureId() == textureId2[slot]);
    }

    /**
     * Builds the mesh of every settled slot whose textures are loaded, or returns null when no slot
     * qualifies. MainThread only.
     */
    static TreeMesh build(ChunkTrees chunk, int frame) {
        boolean[] include = new boolean[SLOTS];
        for (int slot = 0; slot < SLOTS; slot++) {
            include[slot] =
                    chunk.stable(slot, frame)
                            && ready(chunk.texture[slot])
                            && ready(chunk.texture2[slot]);
        }
        float[] out = new float[MAX_FLOATS];
        TextureID[] runTexture = new TextureID[MAX_QUADS];
        int[] runFirst = new int[MAX_QUADS];
        int[] runCount = new int[MAX_QUADS];
        long[] runSlots = new long[MAX_QUADS];
        Builder b = new Builder(out, runTexture, runFirst, runCount, runSlots);
        int[] order = new int[MAX_QUADS];
        TextureID[] ids = new TextureID[MAX_QUADS];
        int quads = 0;
        boolean any = false;
        for (int slot = 0; slot < SLOTS; slot++) {
            if (!include[slot]) {
                continue;
            }
            Texture tex = chunk.texture[slot];
            Texture tex2 = chunk.texture2[slot];
            if (tex != null) {
                ids[quads] = tex.getTextureId();
                order[quads++] = slot * 3;
                ids[quads] = tex.getTextureId();
                order[quads++] = slot * 3 + 1;
            }
            if (tex2 != null) {
                ids[quads] = tex2.getTextureId();
                order[quads++] = slot * 3 + 2;
            }
            any = true;
        }
        if (!any) {
            return null;
        }
        order = groupByKey(ids, order, quads);
        float originX = chunk.chunkX * 8;
        float originY = chunk.chunkY * 8;
        for (int i = 0; i < quads; i++) {
            emit(b, chunk, order[i], originX, originY);
        }
        TreeMesh mesh =
                new TreeMesh(
                        chunk.chunkX * 8,
                        chunk.chunkY * 8,
                        Arrays.copyOf(out, b.vertices * FLOATS_PER_VERTEX),
                        b.vertices,
                        runTexture,
                        runFirst,
                        runCount,
                        runSlots,
                        b.runs);
        for (int slot = 0; slot < SLOTS; slot++) {
            if (!include[slot]) {
                continue;
            }
            mesh.has[slot] = true;
            mesh.slots |= 1L << slot;
            mesh.maxSlot = slot;
            mesh.texture[slot] = chunk.texture[slot];
            mesh.texture2[slot] = chunk.texture2[slot];
            mesh.textureId[slot] =
                    chunk.texture[slot] == null ? null : chunk.texture[slot].getTextureId();
            mesh.textureId2[slot] =
                    chunk.texture2[slot] == null ? null : chunk.texture2[slot].getTextureId();
            mesh.x[slot] = chunk.x[slot];
            mesh.y[slot] = chunk.y[slot];
        }
        return mesh;
    }

    /**
     * Writes quad {@code code % 3} of slot {@code code / 3}: the lower and upper part of the first
     * texture, then the second texture.
     */
    private static void emit(Builder b, ChunkTrees chunk, int code, float originX, float originY) {
        int slot = code / 3;
        int part = code % 3;
        Texture tex = chunk.texture[slot];
        Texture tex2 = chunk.texture2[slot];
        float treeX = chunk.x[slot] + 1.0F;
        float treeY = chunk.y[slot] + 1.0F;
        float treeDepth = IsoDepthHelper.calculateDepth(treeX - 0.5F, treeY - 0.5F, 0.0F);
        float localX = treeX - originX;
        float localY = treeY - originY;
        if (part == 2) {
            float y1 = tex2.getOffsetY();
            float y2 = tex2.getOffsetY() + tex2.getHeight();
            b.quad(tex2, y1, y2, true, slot, localX, localY, treeDepth);
            return;
        }
        float y1 = tex.getOffsetY();
        float y2 = PZMath.min(tex.getHeightOrig() - 32.0F, tex.getOffsetY() + tex.getHeight());
        float y3 = tex.getOffsetY() + tex.getHeight();
        if (part == 0) {
            b.quad(tex, y1, y2, tex == tex2, slot, localX, localY, treeDepth);
        } else {
            b.quad(tex, y2, y3, tex == tex2, slot, localX, localY, treeDepth);
        }
    }

    /**
     * Reorders the first {@code n} entries of {@code order} so equal keys sit together. Groups
     * follow the first appearance of their key, and each group keeps its input order.
     */
    static int[] groupByKey(Object[] keys, int[] order, int n) {
        int[] out = new int[n];
        boolean[] taken = new boolean[n];
        int k = 0;
        for (int i = 0; i < n; i++) {
            if (taken[i]) {
                continue;
            }
            Object key = keys[i];
            for (int j = i; j < n; j++) {
                if (!taken[j] && keys[j] == key) {
                    out[k++] = order[j];
                    taken[j] = true;
                }
            }
        }
        return out;
    }

    private static boolean ready(Texture tex) {
        return tex == null || (tex.isReady() && tex.getTextureId() != null);
    }

    /**
     * Binds the mesh's vertex array, uploading it on first use. The vertex array keeps the
     * attribute setup out of the default one vanilla draws with. Render thread only.
     */
    void bind() {
        if (vao != 0) {
            GL30.glBindVertexArray(vao);
            return;
        }
        int floats = vertexCount * FLOATS_PER_VERTEX;
        FloatBuffer data = RetainedTreeDrawer.uploadBuffer();
        data.clear();
        data.put(vertices, 0, floats);
        data.flip();
        vao = GL30.glGenVertexArrays();
        GL30.glBindVertexArray(vao);
        vbo = GL15.glGenBuffers();
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
        GL15.glBufferData(GL15.GL_ARRAY_BUFFER, data, GL15.GL_STATIC_DRAW);
        for (int i = 0; i < 4; i++) {
            GL20.glEnableVertexAttribArray(i);
        }
        GL20.glVertexAttribPointer(0, 3, GL_FLOAT, false, STRIDE, 0L);
        GL20.glVertexAttribPointer(1, 2, GL_FLOAT, false, STRIDE, 12L);
        GL20.glVertexAttribPointer(2, 1, GL_FLOAT, false, STRIDE, 20L);
        GL20.glVertexAttribPointer(3, 1, GL_FLOAT, false, STRIDE, 24L);
        RetainedTrees.buffersLive++;
    }

    /** Render thread only. */
    void free() {
        if (vao != 0) {
            GL30.glDeleteVertexArrays(vao);
            vao = 0;
        }
        if (vbo != 0) {
            GL15.glDeleteBuffers(vbo);
            vbo = 0;
        }
    }

    static FloatBuffer newUploadBuffer() {
        return BufferUtils.createFloatBuffer(MAX_FLOATS);
    }

    /** Row of {@code P * V} that gives clip-space z, for vanilla's tree projection. */
    static Vector3f depthRow(float scale) {
        Matrix4f m =
                new Matrix4f()
                        .setOrtho(-1.0F, 1.0F, -1.0F, 1.0F, -10.0F, 10.0F)
                        .mul(viewRotation(scale, new Matrix4f()));
        return new Vector3f(m.m02(), m.m12(), m.m22());
    }

    /** {@code V} of {@code FBORenderTrees.pushModelViewMatrix}. */
    static Matrix4f viewRotation(float scale, Matrix4f out) {
        return out.scaling(scale)
                .scale(1.0F)
                .rotate((float) (Math.PI / 6), 1.0F, 0.0F, 0.0F)
                .rotate(TREE_ANGLE, 0.0F, 1.0F, 0.0F);
    }

    /**
     * Writes one vertex of a tree quad: position relative to the chunk origin, then the depth term
     * that stays fixed for the tree. {@code adjust} is vanilla's per-quad {@code userDepth} offset.
     */
    static void vertex(
            float[] out,
            int at,
            float vx,
            float vy,
            float localX,
            float localY,
            float u,
            float v,
            float treeDepth,
            float adjust,
            int slot) {
        Vector3f p = BILLBOARD.transformPosition(SCRATCH.set(vx, vy, 0.0F));
        float zLin =
                DEPTH_ROW.x * (p.x - BILLBOARD_ORIGIN.x)
                        + DEPTH_ROW.y * (p.y - BILLBOARD_ORIGIN.y)
                        + DEPTH_ROW.z * (p.z - BILLBOARD_ORIGIN.z);
        out[at] = -localX + p.x;
        out[at + 1] = p.y;
        out[at + 2] = -localY + p.z;
        out[at + 3] = u;
        out[at + 4] = v;
        out[at + 5] = zLin - 1.0F + 2.0F * (treeDepth + adjust);
        out[at + 6] = slot;
    }

    private static final class Builder {
        final float[] out;
        final TextureID[] runTexture;
        final int[] runFirst;
        final int[] runCount;
        final long[] runSlots;
        int vertices;
        int runs;

        Builder(
                float[] out,
                TextureID[] runTexture,
                int[] runFirst,
                int[] runCount,
                long[] runSlots) {
            this.out = out;
            this.runTexture = runTexture;
            this.runFirst = runFirst;
            this.runCount = runCount;
            this.runSlots = runSlots;
        }

        void quad(
                Texture tex,
                float top,
                float bottom,
                boolean isTexture2,
                int slot,
                float localX,
                float localY,
                float treeDepth) {
            int unitsX;
            int unitsY;
            if (tex.getWidthOrig() == 384) {
                unitsX = 6;
                unitsY = 8;
            } else if (tex.getWidthOrig() == 640) {
                unitsX = 10;
                unitsY = 12;
            } else if (tex.getWidthOrig() == 896) {
                unitsX = 14;
                unitsY = 16;
            } else {
                unitsX = 2;
                unitsY = 4;
            }
            float adjust = 0.0F;
            if (isTexture2) {
                adjust -= 1.0E-4F;
            }
            if (top > tex.getOffsetY()) {
                adjust -= 0.0015F;
            }
            float x1 = tex.getOffsetX();
            float x2 = tex.getOffsetX() + tex.getWidth();
            float dx = unitsX / SQRT2 / 2.0F;
            float xLeft = x1 / tex.getWidthOrig() * (unitsX / SQRT2) - dx;
            float xRight = x2 / tex.getWidthOrig() * (unitsX / SQRT2) - dx;
            float yTop = (unitsY - top / tex.getHeightOrig() * unitsY) * 0.8164967F;
            float yBottom =
                    ((tex.getHeightOrig() - bottom) / tex.getHeightOrig() * unitsY) * 0.8164967F;
            float vTop =
                    tex.getYStart()
                            + (top - tex.getOffsetY())
                                    / tex.getHeight()
                                    * (tex.getYEnd() - tex.getYStart());
            float vBottom =
                    tex.getYStart()
                            + (bottom - tex.getOffsetY())
                                    / tex.getHeight()
                                    * (tex.getYEnd() - tex.getYStart());
            float uLeft = tex.getXStart();
            float uRight = tex.getXEnd();

            TextureID id = tex.getTextureId();
            if (runs == 0 || runTexture[runs - 1] != id) {
                runTexture[runs] = id;
                runFirst[runs] = vertices;
                runCount[runs] = 0;
                runSlots[runs] = 0L;
                runs++;
            }
            int at = vertices * FLOATS_PER_VERTEX;
            int s = FLOATS_PER_VERTEX;
            vertex(out, at, xLeft, yTop, localX, localY, uLeft, vTop, treeDepth, adjust, slot);
            vertex(
                    out, at + s, xRight, yTop, localX, localY, uRight, vTop, treeDepth, adjust,
                    slot);
            vertex(
                    out,
                    at + 2 * s,
                    xRight,
                    yBottom,
                    localX,
                    localY,
                    uRight,
                    vBottom,
                    treeDepth,
                    adjust,
                    slot);
            vertex(
                    out,
                    at + 3 * s,
                    xLeft,
                    yTop,
                    localX,
                    localY,
                    uLeft,
                    vTop,
                    treeDepth,
                    adjust,
                    slot);
            vertex(
                    out,
                    at + 4 * s,
                    xRight,
                    yBottom,
                    localX,
                    localY,
                    uRight,
                    vBottom,
                    treeDepth,
                    adjust,
                    slot);
            vertex(
                    out,
                    at + 5 * s,
                    xLeft,
                    yBottom,
                    localX,
                    localY,
                    uLeft,
                    vBottom,
                    treeDepth,
                    adjust,
                    slot);
            vertices += 6;
            runCount[runs - 1] += 6;
            runSlots[runs - 1] |= 1L << slot;
        }
    }
}
