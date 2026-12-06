package io.pzstorm.storm.patch.fixes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import io.pzstorm.storm.core.StormBootstrap;
import io.pzstorm.storm.util.StormEnv;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.util.List;
import net.bytebuddy.jar.asm.ClassReader;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;
import zombie.characters.animals.IsoAnimal;
import zombie.inventory.ItemContainer;

/** Verifies that {@link AnimalHutchDetachPatch} weaves into the 2-arg addAnimalInside only. */
class AnimalHutchDetachPatchTest implements UnitTest {

    private static final String DETACH_HELPER = "io/pzstorm/storm/patch/fixes/AnimalHolderDetach";
    private static final String POSITION_HELPER =
            "io/pzstorm/storm/patch/fixes/CoopHatchPositionFix";
    private static final String ADD = "addAnimalInside";
    private static final String ADD_DESC = "(Lzombie/characters/animals/IsoAnimal;Z)Z";

    @Test
    void detachRunsOnlyInTheTwoArgAdd() throws Exception {
        byte[] raw = hutchBytes();
        byte[] transformed = new AnimalHutchDetachPatch().transform(raw);
        assertNotNull(transformed);

        assertEquals(0, countCalls(raw, DETACH_HELPER, null, null));
        assertTrue(countCalls(transformed, DETACH_HELPER, ADD, ADD_DESC) >= 1);
        assertEquals(
                countCalls(transformed, DETACH_HELPER, ADD, ADD_DESC),
                countCalls(transformed, DETACH_HELPER, null, null));
        assertEquals(
                0,
                countCalls(
                        transformed,
                        DETACH_HELPER,
                        ADD,
                        "(Lzombie/characters/animals/IsoAnimal;)Z"));
        assertEquals(
                0,
                countCalls(transformed, DETACH_HELPER, "addAnimalInsideFirstFreePosition", null));
        assertEquals(0, countCalls(transformed, DETACH_HELPER, "addAnimalInNestBox", null));
        assertEquals(0, countCalls(transformed, DETACH_HELPER, "removeAnimal", null));
        assertEquals(0, countCalls(transformed, DETACH_HELPER, "load", null));
    }

    @Test
    void chainsWithTheHatchPositionPatch() throws Exception {
        byte[] first = new CoopHatchPositionFixPatch().transform(hutchBytes());
        byte[] both = new AnimalHutchDetachPatch().transform(first);

        assertTrue(countCalls(both, POSITION_HELPER, ADD, ADD_DESC) >= 1);
        assertTrue(countCalls(both, DETACH_HELPER, ADD, ADD_DESC) >= 1);
    }

    @Test
    void registeredOnlyOnTheServer() throws Exception {
        Class<?> transformers =
                Class.forName(
                        "io.pzstorm.storm.core.StormClassTransformers",
                        true,
                        StormBootstrap.CLASS_LOADER);
        List<?> registered =
                (List<?>)
                        transformers
                                .getDeclaredMethod("getRegistered", String.class)
                                .invoke(null, "zombie.iso.objects.IsoHutch");
        boolean present =
                registered.stream()
                        .anyMatch(
                                t -> t.getClass().getSimpleName().equals("AnimalHutchDetachPatch"));
        assertEquals(StormEnv.isStormServer(), present);
    }

    @Test
    void detachClearsTheContainerOfAnAddedAnimal() throws Exception {
        IsoAnimal animal = (IsoAnimal) unsafe().allocateInstance(IsoAnimal.class);
        animal.container = (ItemContainer) unsafe().allocateInstance(ItemContainer.class);

        AnimalHolderDetach.detach(animal);

        assertNull(animal.container);
    }

    private static Unsafe unsafe() throws Exception {
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return (Unsafe) field.get(null);
    }

    private byte[] hutchBytes() throws Exception {
        try (InputStream is =
                getClass()
                        .getClassLoader()
                        .getResourceAsStream("zombie/iso/objects/IsoHutch.class")) {
            assertNotNull(is, "IsoHutch must be on the test classpath");
            return is.readAllBytes();
        }
    }

    private static int countCalls(byte[] classBytes, String helper, String method, String desc) {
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
                                if ((method != null && !method.equals(name))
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
                                        if (helper.equals(owner)) {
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
