package io.pzstorm.storm.advice.retainedtrees;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import io.pzstorm.storm.UnitTest;
import org.junit.jupiter.api.Test;

class TreeMeshGroupByKeyTest implements UnitTest {

    @Test
    void groupsFollowFirstAppearanceAndKeepInputOrder() {
        Object a = new Object();
        Object b = new Object();
        Object c = new Object();
        Object[] keys = {a, b, a, c, b, a};
        int[] order = {10, 11, 12, 13, 14, 15};
        assertArrayEquals(new int[] {10, 12, 15, 11, 14, 13}, TreeMesh.groupByKey(keys, order, 6));
    }

    @Test
    void onlyTheFirstNEntriesAreGrouped() {
        Object a = new Object();
        Object b = new Object();
        Object[] keys = {a, b, a, b};
        int[] order = {0, 1, 2, 3};
        assertArrayEquals(new int[] {0, 2, 1}, TreeMesh.groupByKey(keys, order, 3));
    }

    @Test
    void keysCompareByIdentity() {
        String a = new String("tex");
        String b = new String("tex");
        Object[] keys = {a, b, a};
        assertArrayEquals(new int[] {0, 2, 1}, TreeMesh.groupByKey(keys, new int[] {0, 1, 2}, 3));
    }

    @Test
    void aSingleKeyKeepsVanillaOrder() {
        Object a = new Object();
        Object[] keys = {a, a, a};
        assertArrayEquals(new int[] {3, 4, 5}, TreeMesh.groupByKey(keys, new int[] {3, 4, 5}, 3));
    }
}
