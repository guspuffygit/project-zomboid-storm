package io.pzstorm.storm.advice.treebatch;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.pzstorm.storm.UnitTest;
import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

/**
 * A vertex moved into the reference tree's space and drawn with the reference matrix and a zero
 * {@code userDepth} must land where its own matrix and its own {@code userDepth} put it.
 */
class StormTreeBatchTest implements UnitTest {

    private static Matrix4f treeMatrix(float x, float y, float z) {
        return new Matrix4f()
                .scaling(1.5F)
                .rotate((float) (Math.PI / 6), 1.0F, 0.0F, 0.0F)
                .rotate((float) (Math.PI * 3.0 / 4.0), 0.0F, 1.0F, 0.0F)
                .translate(-x, z * 2.44949F, -y)
                .scale(-1.0F, 1.0F, 1.0F)
                .rotate((float) (Math.PI * 3.0 / 4.0 + Math.PI), 0.0F, 1.0F, 0.0F)
                .translate(0.0F, -0.71999997F, 0.0F);
    }

    @Test
    void movedVertexLandsWhereItsOwnMatrixPutsIt() {
        Matrix4f projection = new Matrix4f().setOrtho(-0.5F, 0.5F, -0.3F, 0.3F, -10.0F, 10.0F);
        Matrix4f reference = treeMatrix(3.5F, -7.25F, 0.0F);
        Matrix4d referenceInverse = new Matrix4d(reference).invert();
        float[][] trees = {{3.5F, -7.25F, 0.0F}, {-28.0F, 31.5F, 1.0F}, {40.25F, 12.0F, -2.0F}};
        Vector3d axis = StormTreeBatch.depthAxis(projection, reference, new Vector3d());
        float userDepth = -0.0137F;
        float[][] vertices = {{-2.1F, 6.5F, 0.0F}, {4.9F, 0.0F, 0.0F}, {0.0F, 0.0F, 0.0F}};

        for (float[] tree : trees) {
            Matrix4f own = treeMatrix(tree[0], tree[1], tree[2]);
            Matrix4d rel = StormTreeBatch.relative(referenceInverse, own, new Matrix4d());
            for (float[] v : vertices) {
                Vector3f expected =
                        new Matrix4f(projection)
                                .mul(own)
                                .transformPosition(new Vector3f(v[0], v[1], v[2]));
                expected.z += 2.0F * userDepth;
                Vector3d moved =
                        rel.transformPosition(new Vector3d(v[0], v[1], v[2]))
                                .add(new Vector3d(axis).mul(2.0 * userDepth));
                Vector3f actual =
                        new Matrix4f(projection)
                                .mul(reference)
                                .transformPosition(
                                        new Vector3f(
                                                (float) moved.x, (float) moved.y, (float) moved.z));
                assertEquals(expected.x, actual.x, 1.0e-4F);
                assertEquals(expected.y, actual.y, 1.0e-4F);
                assertEquals(expected.z, actual.z, 1.0e-5F);
            }
        }
    }
}
