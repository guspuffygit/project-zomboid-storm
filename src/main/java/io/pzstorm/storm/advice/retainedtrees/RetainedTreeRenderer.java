package io.pzstorm.storm.advice.retainedtrees;

import java.nio.FloatBuffer;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.joml.Matrix4f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import zombie.core.Core;
import zombie.core.ShaderHelper;
import zombie.core.SpriteRenderer;
import zombie.core.opengl.GLStateRenderThread;
import zombie.core.sprite.SpriteRenderState;
import zombie.core.textures.Texture;
import zombie.iso.PlayerCamera;

/**
 * Render-thread half of retained trees. Draws one {@link RetainedTreeDrawer} with the GL state
 * {@code FBORenderTrees.renderTree} sets for a tree without stencil or transparency, then puts the
 * state back.
 *
 * <p>Nothing here throws. A throwable or a GL error latches {@link RetainedTrees#failed}, and from
 * the next frame every tree draws as vanilla. Trees already taken out of vanilla's list for the
 * frame being drawn are missing from that one frame.
 */
final class RetainedTreeRenderer {

    private static final int GL_TRIANGLES = 4;
    private static final int GL_TEXTURE0 = 33984;
    private static final int GL_TEXTURE_2D = 3553;
    private static final int GL_DEPTH_TEST = 2929;
    private static final int GL_STENCIL_TEST = 2960;
    private static final int GL_LEQUAL = 515;
    private static final int ERROR_CHECK_WARMUP = 300;
    private static final int ERROR_CHECK_EVERY = 64;

    static final ConcurrentLinkedQueue<TreeMesh> RETIRED = new ConcurrentLinkedQueue<>();

    private static final Matrix4f PROJECTION = new Matrix4f();
    private static final Matrix4f VIEW = new Matrix4f();
    private static final FloatBuffer MATRIX = BufferUtils.createFloatBuffer(16);
    private static final FloatBuffer COLORS = BufferUtils.createFloatBuffer(TreeMesh.SLOTS * 4);
    private static final FloatBuffer SLOTS = BufferUtils.createFloatBuffer(TreeMesh.SLOTS * 2);

    private static int renders;
    private static int projectionWidth = -1;
    private static int projectionHeight = -1;
    private static int drawFrame = Integer.MIN_VALUE;
    private static int drawsInFrame;

    private RetainedTreeRenderer() {}

    static void render(RetainedTreeDrawer drawer) {
        try {
            freeRetired(drawer.frame);
            if (drawer.size == 0 || RetainedTrees.renderFailed) {
                return;
            }
            if (!RetainedTreeShader.ready()) {
                return;
            }
            draw(drawer);
        } catch (Throwable t) {
            RetainedTrees.fail("render-thread draw", t, true);
        }
    }

    /** Frees meshes retired before this drawer's frame, so no queued drawer still uses them. */
    private static void freeRetired(int frame) {
        TreeMesh mesh;
        while ((mesh = RETIRED.peek()) != null && mesh.retiredFrame <= frame) {
            RETIRED.poll();
            if (mesh.vao != 0) {
                mesh.free();
                RetainedTrees.buffersLive--;
                RetainedTrees.buffersFreed++;
            }
        }
    }

    private static void draw(RetainedTreeDrawer drawer) {
        boolean checkErrors = renders < ERROR_CHECK_WARMUP || renders % ERROR_CHECK_EVERY == 0;
        renders++;
        if (checkErrors) {
            drainErrors();
        }
        int draws = 0;

        try {
            SpriteRenderState renderState = SpriteRenderer.instance.getRenderingState();
            PlayerCamera camera = renderState.playerCamera[renderState.playerIndex];
            float tox = camera.getTOffX();
            float toy = camera.getTOffY();
            float cx =
                    drawer.playerX
                            - camera.XToIso(
                                    -tox - camera.rightClickX, -toy - camera.rightClickY, 0.0F)
                            + camera.deferedX;
            float cy =
                    drawer.playerY
                            - camera.YToIso(
                                    -tox - camera.rightClickX, -toy - camera.rightClickY, 0.0F)
                            + camera.deferedY;

            GL13.glActiveTexture(GL_TEXTURE0);
            GL11.glDepthMask(true);
            GL11.glDepthFunc(GL_LEQUAL);
            GL11.glDisable(GL_STENCIL_TEST);
            GL11.glEnable(GL_DEPTH_TEST);
            GL11.glEnable(GL_TEXTURE_2D);
            ShaderHelper.glUseProgramObjectARB(RetainedTreeShader.program);
            GL33.glBindSampler(0, RetainedTreeShader.sampler);
            setProjection(camera.offscreenWidth, camera.offscreenHeight);

            for (int i = 0; i < drawer.size; i++) {
                RetainedTreeDrawer.Entry entry = drawer.entries[i];
                TreeMesh mesh = entry.mesh;
                mesh.bind();
                GL20.glUniform3f(
                        RetainedTreeShader.uOrigin,
                        -(mesh.originX - cx),
                        -drawer.playerZ * TreeMesh.LEVEL_HEIGHT,
                        -(mesh.originY - cy));
                GL20.glUniform1f(RetainedTreeShader.uChunkDepth, entry.chunkDepth);
                COLORS.clear();
                COLORS.put(entry.color, 0, (entry.maxDrawn + 1) * 4).flip();
                GL20.glUniform4fv(RetainedTreeShader.uColor, COLORS);
                SLOTS.clear();
                SLOTS.put(entry.slot, 0, (mesh.maxSlot + 1) * 2).flip();
                GL20.glUniform2fv(RetainedTreeShader.uSlot, SLOTS);

                for (int run = 0; run < mesh.runs; run++) {
                    if ((mesh.runSlots[run] & entry.drawn) == 0L) {
                        continue;
                    }
                    mesh.runTexture[run].bind();
                    GL11.glDrawArrays(GL_TRIANGLES, mesh.runFirst[run], mesh.runCount[run]);
                    draws++;
                }
            }
        } finally {
            GL30.glBindVertexArray(0);
            GL33.glBindSampler(0, 0);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            ShaderHelper.glUseProgramObjectARB(0);
            Texture.lastTextureID = -1;
            SpriteRenderer.ringBuffer.restoreVbos = true;
            SpriteRenderer.ringBuffer.restoreBoundTextures = true;
            GLStateRenderThread.restore();
            countDraws(drawer.frame, draws);
        }

        if (checkErrors) {
            int error = GL11.glGetError();
            if (error != 0) {
                RetainedTrees.fail("GL error " + error + " after a retained tree draw", null, true);
            }
        }
    }

    /** The projection depends only on the view size, so the program keeps it between draws. */
    private static void setProjection(int offscreenWidth, int offscreenHeight) {
        if (offscreenWidth == projectionWidth && offscreenHeight == projectionHeight) {
            return;
        }
        float width = offscreenWidth / 1920.0F;
        float height = offscreenHeight / 1920.0F;
        PROJECTION
                .setOrtho(-width / 2.0F, width / 2.0F, -height / 2.0F, height / 2.0F, -10.0F, 10.0F)
                .mul(TreeMesh.viewRotation(Core.scale, VIEW));
        MATRIX.clear();
        PROJECTION.get(MATRIX);
        GL20.glUniformMatrix4fv(RetainedTreeShader.uProjection, false, MATRIX);
        projectionWidth = offscreenWidth;
        projectionHeight = offscreenHeight;
    }

    private static void drainErrors() {
        for (int i = 0; i < 16 && GL11.glGetError() != 0; i++) {}
    }

    private static void countDraws(int frame, int draws) {
        if (frame != drawFrame) {
            if (drawFrame != Integer.MIN_VALUE) {
                RetainedTrees.drawsLastFrame = drawsInFrame;
            }
            drawFrame = frame;
            drawsInFrame = 0;
        }
        drawsInFrame += draws;
        RetainedTrees.drawsTotal += draws;
    }
}
