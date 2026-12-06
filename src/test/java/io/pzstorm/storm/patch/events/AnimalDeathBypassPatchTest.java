package io.pzstorm.storm.patch.events;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import java.io.InputStream;
import net.bytebuddy.jar.asm.ClassReader;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import org.junit.jupiter.api.Test;

/**
 * Verifies that {@link AnimalDeathBypassPatch} weaves the fatal-drop recorder into the methods that
 * drop an animal's health, and nowhere else on those classes.
 */
class AnimalDeathBypassPatchTest implements UnitTest {

    private static final String RECORDER = "io/pzstorm/storm/advice/ondeath/AnimalFatalDrops";

    @Test
    void recordsSetHealthOnIsoAnimal() throws Exception {
        byte[] woven = weave("zombie.characters.animals.IsoAnimal");
        assertTrue(recorderCalls(woven, "setHealth", "(F)V") >= 2);
        assertTrue(recorderCalls(woven, "HitByAnimal", null) >= 1);
        assertEquals(0, recorderCalls(woven, "getAnimalType", "()Ljava/lang/String;"));
    }

    @Test
    void recordsApplyDamageOnIsoGameCharacter() throws Exception {
        byte[] woven = weave("zombie.characters.IsoGameCharacter");
        assertTrue(recorderCalls(woven, "applyDamage", "(F)V") >= 2);
        assertEquals(0, recorderCalls(woven, "setHealth", "(F)V"));
    }

    @Test
    void recordsHutchKills() throws Exception {
        byte[] woven = weave("zombie.iso.objects.IsoHutch");
        assertTrue(recorderCalls(woven, "killAnimal", null) >= 1);
    }

    private byte[] weave(String className) throws Exception {
        String resource = className.replace('.', '/') + ".class";
        byte[] raw;
        try (InputStream is = getClass().getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(is, resource + " must be on the test classpath");
            raw = is.readAllBytes();
        }
        byte[] woven = new AnimalDeathBypassPatch(className).transform(raw);
        assertNotNull(woven);
        return woven;
    }

    private static int recorderCalls(byte[] classBytes, String method, String desc) {
        int[] hits = new int[1];
        new ClassReader(classBytes)
                .accept(
                        new ClassVisitor(Opcodes.ASM9) {
                            @Override
                            public MethodVisitor visitMethod(
                                    int access,
                                    String name,
                                    String descriptor,
                                    String signature,
                                    String[] exceptions) {
                                if (!method.equals(name)
                                        || (desc != null && !desc.equals(descriptor))) {
                                    return null;
                                }
                                return new MethodVisitor(Opcodes.ASM9) {
                                    @Override
                                    public void visitMethodInsn(
                                            int opcode,
                                            String owner,
                                            String mName,
                                            String mDesc,
                                            boolean isInterface) {
                                        if (opcode == Opcodes.INVOKESTATIC
                                                && RECORDER.equals(owner)) {
                                            hits[0]++;
                                        }
                                    }
                                };
                            }
                        },
                        ClassReader.SKIP_FRAMES | ClassReader.SKIP_DEBUG);
        return hits[0];
    }
}
