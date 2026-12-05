package io.pzstorm.storm.patch.fixes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import java.io.InputStream;
import net.bytebuddy.jar.asm.ClassReader;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import org.junit.jupiter.api.Test;
import zombie.network.GameServer;

/**
 * Checks that the hutch-add fallback replaces the ignored {@code addAnimalInside} calls in {@code
 * IsoHutch.removeAnimalFromNestBox} and {@code Food.checkEggHatch} and leaves the callers that
 * handle false untouched, that a laying hen stays in her nest box while the coop is full, and that
 * nest-box hens are released when the coop leaves the world.
 */
class HutchAddFallbackPatchTest implements UnitTest {

    private static final String HUTCH = "zombie/iso/objects/IsoHutch";
    private static final String FOOD = "zombie/inventory/types/Food";
    private static final String HELPER = "io/pzstorm/storm/patch/fixes/HutchAddFallback";
    private static final String STAY = "io/pzstorm/storm/patch/fixes/HutchNestBoxStay";
    private static final String RELEASE = "io/pzstorm/storm/patch/fixes/HutchNestBoxRelease";
    private static final String ADD_DESC = "(Lzombie/characters/animals/IsoAnimal;)Z";

    @Test
    void nestBoxExitCallsTheFallbackInsteadOfAddAnimalInside() throws Exception {
        byte[] raw = readClassBytes(HUTCH);
        byte[] patched = new HutchNestBoxExitFallbackPatch().transform(raw);

        assertEquals(1, vanillaAdds(raw, "removeAnimalFromNestBox"));
        assertEquals(0, vanillaAdds(patched, "removeAnimalFromNestBox"));
        assertEquals(1, helperCalls(patched, "removeAnimalFromNestBox"));
    }

    @Test
    void hutchCallersThatAreOutOfScopeKeepTheVanillaCall() throws Exception {
        byte[] raw = readClassBytes(HUTCH);
        byte[] patched = new HutchNestBoxExitFallbackPatch().transform(raw);

        for (String method : new String[] {"update", "load", "addAnimalInside"}) {
            assertEquals(0, helperCalls(patched, method), method);
            assertEquals(vanillaAdds(raw, method), vanillaAdds(patched, method), method);
        }
    }

    @Test
    void eggHatchCallsTheFallbackInsteadOfAddAnimalInside() throws Exception {
        byte[] raw = readClassBytes(FOOD);
        byte[] patched = new EggHatchHutchFallbackPatch().transform(raw);

        assertEquals(1, vanillaAdds(raw, "checkEggHatch"));
        assertEquals(0, vanillaAdds(patched, "checkEggHatch"));
        assertEquals(1, helperCalls(patched, "checkEggHatch"));
        assertEquals(0, helperCalls(patched, "update"));
    }

    @Test
    void chainsAfterTheOtherPatchesOnTheSameClasses() throws Exception {
        byte[] hutch = readClassBytes(HUTCH);
        hutch = new CoopHatchPositionFixPatch().transform(hutch);
        hutch = new HutchDirtRateFixPatch().transform(hutch);
        hutch = new HutchNestBoxStayPatch().transform(hutch);
        hutch = new HutchNestBoxExitFallbackPatch().transform(hutch);
        hutch = new HutchNestBoxReleasePatch().transform(hutch);
        assertEquals(1, releaseCalls(hutch, "removeFromWorld", "releaseOnRemove"));
        assertEquals(1, releaseCalls(hutch, "releaseAllAnimals", "releaseOnDestroy"));
        assertEquals(0, vanillaAdds(hutch, "removeAnimalFromNestBox"));
        assertEquals(1, helperCalls(hutch, "removeAnimalFromNestBox"));
        assertEquals(1, stayCalls(hutch, "addEgg"));

        byte[] food = readClassBytes(FOOD);
        food = new ContainerHatchPositionFixPatch().transform(food);
        food = new EggHatchHutchFallbackPatch().transform(food);
        assertEquals(0, vanillaAdds(food, "checkEggHatch"));
        assertEquals(1, helperCalls(food, "checkEggHatch"));
    }

    @Test
    void releasesOnlyAnAnimalNothingElseHolds() {
        assertTrue(HutchAddFallback.needsRelease(false, false, false, false));
    }

    @Test
    void leavesAnimalsThatAreStillHeld() {
        assertFalse(HutchAddFallback.needsRelease(true, false, false, false), "dead");
        assertFalse(HutchAddFallback.needsRelease(false, true, false, false), "on a square");
        assertFalse(HutchAddFallback.needsRelease(false, false, true, false), "in a trailer");
        assertFalse(HutchAddFallback.needsRelease(false, false, false, true), "already inside");
    }

    @Test
    void layingIsCheckedOnlyInAddEgg() throws Exception {
        byte[] raw = readClassBytes(HUTCH);
        byte[] patched = new HutchNestBoxStayPatch().transform(raw);

        assertEquals(0, stayCalls(raw, "addEgg"));
        assertEquals(1, stayCalls(patched, "addEgg"));
        for (String method : new String[] {"update", "removeAnimalFromNestBox", "addMetaEgg"}) {
            assertEquals(0, stayCalls(patched, method), method);
        }
    }

    @Test
    void henLeavesWhenHerPreferredPositionIsFree() {
        assertTrue(HutchNestBoxStay.hasPositionFor(3, 4, position -> position != 3));
    }

    @Test
    void henLeavesForAnyFreePosition() {
        assertTrue(HutchNestBoxStay.hasPositionFor(3, 4, position -> position != 1));
        assertTrue(HutchNestBoxStay.hasPositionFor(-1, 4, position -> position != 0));
    }

    @Test
    void henStaysWhenEveryPositionIsTaken() {
        assertFalse(HutchNestBoxStay.hasPositionFor(3, 4, position -> true));
        assertFalse(HutchNestBoxStay.hasPositionFor(-1, 4, position -> true));
        assertFalse(HutchNestBoxStay.hasPositionFor(-1, 0, position -> false));
    }

    @Test
    void retryDelayStaysInsideVanillaNestTimerRange() {
        assertEquals(350, HutchNestBoxStay.RETRY_MIN);
        assertEquals(600, HutchNestBoxStay.RETRY_MAX);
    }

    @Test
    void layingRunsVanillaOffTheServerOrOnBadInput() {
        boolean saved = GameServer.server;
        try {
            GameServer.server = false;
            assertFalse(HutchNestBoxStay.holdInNest(new Object(), new Object()));
            GameServer.server = true;
            assertFalse(HutchNestBoxStay.holdInNest(new Object(), new Object()));
        } finally {
            GameServer.server = saved;
        }
    }

    @Test
    void nestReleaseHooksOnlyRemoveFromWorldAndReleaseAllAnimals() throws Exception {
        byte[] raw = readClassBytes(HUTCH);
        byte[] patched = new HutchNestBoxReleasePatch().transform(raw);

        assertEquals(1, releaseCalls(patched, "removeFromWorld", "releaseOnRemove"));
        assertEquals(1, releaseCalls(patched, "releaseAllAnimals", "releaseOnDestroy"));
        for (String method : new String[] {"removeHutchObject", "update", "load"}) {
            assertEquals(0, releaseCalls(patched, method, "releaseOnRemove"), method);
            assertEquals(0, releaseCalls(patched, method, "releaseOnDestroy"), method);
        }
    }

    @Test
    void vanillaReleaseAnimalIsStillThere() throws Exception {
        String desc = "(Lzombie/iso/IsoGridSquare;Lzombie/characters/animals/IsoAnimal;)V";
        boolean[] found = new boolean[1];
        new ClassReader(readClassBytes(HUTCH))
                .accept(
                        new ClassVisitor(Opcodes.ASM9) {
                            @Override
                            public MethodVisitor visitMethod(
                                    int access,
                                    String name,
                                    String mDesc,
                                    String signature,
                                    String[] exceptions) {
                                if ("releaseAnimal".equals(name) && desc.equals(mDesc)) {
                                    found[0] = true;
                                }
                                return null;
                            }
                        },
                        0);
        assertTrue(found[0]);
    }

    @Test
    void nestReleaseDoesNothingOffTheServerOrOnBadInput() {
        boolean saved = GameServer.server;
        try {
            GameServer.server = false;
            HutchNestBoxRelease.releaseOnRemove(new Object());
            HutchNestBoxRelease.releaseOnDestroy(new Object());
            GameServer.server = true;
            HutchNestBoxRelease.releaseOnRemove(new Object());
            HutchNestBoxRelease.releaseOnDestroy(new Object());
        } finally {
            GameServer.server = saved;
        }
    }

    private static int releaseCalls(byte[] classBytes, String method, String helper) {
        return countCalls(classBytes, method, RELEASE, helper, null);
    }

    private static int stayCalls(byte[] classBytes, String method) {
        return countCalls(classBytes, method, STAY, "holdInNest", null);
    }

    private byte[] readClassBytes(String internalName) throws Exception {
        String path = internalName + ".class";
        try (InputStream is = getClass().getClassLoader().getResourceAsStream(path)) {
            assertNotNull(is, path + " must be on the test classpath");
            return is.readAllBytes();
        }
    }

    private static int vanillaAdds(byte[] classBytes, String method) {
        return countCalls(classBytes, method, HUTCH, "addAnimalInside", ADD_DESC);
    }

    private static int helperCalls(byte[] classBytes, String method) {
        return countCalls(classBytes, method, HELPER, "addInsideOrRelease", null);
    }

    private static int countCalls(
            byte[] classBytes, String method, String owner, String name, String desc) {
        int[] hits = new int[1];
        new ClassReader(classBytes)
                .accept(
                        new ClassVisitor(Opcodes.ASM9) {
                            @Override
                            public MethodVisitor visitMethod(
                                    int access,
                                    String mName,
                                    String mDesc,
                                    String signature,
                                    String[] exceptions) {
                                if (!method.equals(mName)) {
                                    return null;
                                }
                                return new MethodVisitor(Opcodes.ASM9) {
                                    @Override
                                    public void visitMethodInsn(
                                            int opcode,
                                            String cOwner,
                                            String cName,
                                            String cDesc,
                                            boolean isInterface) {
                                        if (owner.equals(cOwner)
                                                && name.equals(cName)
                                                && (desc == null || desc.equals(cDesc))) {
                                            hits[0]++;
                                        }
                                    }
                                };
                            }
                        },
                        0);
        return hits[0];
    }
}
