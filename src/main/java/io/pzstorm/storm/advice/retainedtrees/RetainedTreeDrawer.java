package io.pzstorm.storm.advice.retainedtrees;

import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.concurrent.ConcurrentLinkedQueue;
import zombie.core.textures.TextureDraw;

/**
 * One run of retained trees, handed to the render thread through {@code SpriteRenderer.drawGeneric}
 * at the point where vanilla would have drawn them. An entry is one chunk mesh with the colour and
 * stagger of each slot drawn this frame. A slot left at zero is not drawn.
 *
 * <p>The sprite renderer calls {@link #render()} with no try/catch around it, so {@link
 * RetainedTreeRenderer#render} never lets a throwable out. {@code postRender} runs on MainThread
 * when the render state is reused, so it only returns the drawer to its pool.
 */
final class RetainedTreeDrawer extends TextureDraw.GenericDrawer {

    private static final ConcurrentLinkedQueue<RetainedTreeDrawer> POOL =
            new ConcurrentLinkedQueue<>();
    private static FloatBuffer uploadBuffer;

    int frame;
    float playerX;
    float playerY;
    float playerZ;
    int size;
    Entry[] entries = new Entry[16];

    static RetainedTreeDrawer alloc(int frame, float playerX, float playerY, float playerZ) {
        RetainedTreeDrawer drawer = POOL.poll();
        if (drawer == null) {
            drawer = new RetainedTreeDrawer();
        }
        drawer.frame = frame;
        drawer.playerX = playerX;
        drawer.playerY = playerY;
        drawer.playerZ = playerZ;
        drawer.size = 0;
        return drawer;
    }

    /** Adds a chunk and returns its entry index. */
    int add(TreeMesh mesh, float chunkDepth) {
        if (size == entries.length) {
            entries = Arrays.copyOf(entries, size * 2);
        }
        Entry entry = entries[size];
        if (entry == null) {
            entry = new Entry();
            entries[size] = entry;
        }
        entry.mesh = mesh;
        entry.chunkDepth = chunkDepth;
        entry.drawn = 0L;
        entry.maxDrawn = -1;
        Arrays.fill(entry.slot, 0.0F);
        return size++;
    }

    boolean has(int index, int slot) {
        return (entries[index].drawn & (1L << slot)) != 0L;
    }

    void put(int index, int slot, float r, float g, float b, float a, float stagger) {
        Entry entry = entries[index];
        int c = slot * 4;
        entry.color[c] = r;
        entry.color[c + 1] = g;
        entry.color[c + 2] = b;
        entry.color[c + 3] = a;
        entry.slot[slot * 2] = 1.0F;
        entry.slot[slot * 2 + 1] = stagger;
        entry.drawn |= 1L << slot;
        entry.maxDrawn = Math.max(entry.maxDrawn, slot);
    }

    @Override
    public void render() {
        RetainedTreeRenderer.render(this);
    }

    @Override
    public void postRender() {
        for (int i = 0; i < size; i++) {
            entries[i].mesh = null;
        }
        size = 0;
        POOL.offer(this);
    }

    /** Render thread only. */
    static FloatBuffer uploadBuffer() {
        if (uploadBuffer == null) {
            uploadBuffer = TreeMesh.newUploadBuffer();
        }
        return uploadBuffer;
    }

    static final class Entry {
        TreeMesh mesh;
        float chunkDepth;
        long drawn;
        int maxDrawn;
        final float[] color = new float[TreeMesh.SLOTS * 4];
        final float[] slot = new float[TreeMesh.SLOTS * 2];
    }
}
