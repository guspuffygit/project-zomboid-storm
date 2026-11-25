package io.pzstorm.storm.advice.retainedtrees;

import zombie.core.textures.Texture;

/**
 * What MainThread has seen of the level-0 trees of one chunk, and the mesh built from it.
 * MainThread only.
 *
 * <p>A slot records the last textures and position {@code FBORenderTrees.addTree} received for its
 * square. A slot that changed recently stays out of the next build, so one tree that keeps changing
 * leaves the rest of the chunk retained.
 */
final class ChunkTrees {

    final int chunkX;
    final int chunkY;

    final boolean[] present = new boolean[TreeMesh.SLOTS];
    final Texture[] texture = new Texture[TreeMesh.SLOTS];
    final Texture[] texture2 = new Texture[TreeMesh.SLOTS];
    final float[] x = new float[TreeMesh.SLOTS];
    final float[] y = new float[TreeMesh.SLOTS];
    final int[] changedFrame = new int[TreeMesh.SLOTS];

    /** Slots seen drawn by vanilla since the last build. */
    long dirty;

    TreeMesh mesh;
    int builtFrame = Integer.MIN_VALUE / 2;
    int seenFrame;

    int segment = -1;
    int entry;

    ChunkTrees(int chunkX, int chunkY) {
        this.chunkX = chunkX;
        this.chunkY = chunkY;
    }

    void observe(int slot, Texture tex, Texture tex2, float treeX, float treeY, int frame) {
        if (!present[slot]
                || texture[slot] != tex
                || texture2[slot] != tex2
                || x[slot] != treeX
                || y[slot] != treeY) {
            present[slot] = true;
            texture[slot] = tex;
            texture2[slot] = tex2;
            x[slot] = treeX;
            y[slot] = treeY;
            changedFrame[slot] = frame;
        }
        dirty |= 1L << slot;
    }

    boolean stable(int slot, int frame) {
        return present[slot] && frame - changedFrame[slot] >= RetainedTrees.STABLE_FRAMES;
    }

    /** True when a dirty slot has settled and the last build is old enough. */
    boolean wantsBuild(int frame) {
        if (dirty == 0L
                || (mesh != null && frame - builtFrame < RetainedTrees.REBUILD_GAP_FRAMES)) {
            return false;
        }
        long bits = dirty;
        while (bits != 0L) {
            int slot = Long.numberOfTrailingZeros(bits);
            if (stable(slot, frame)) {
                return true;
            }
            bits &= bits - 1L;
        }
        return false;
    }
}
