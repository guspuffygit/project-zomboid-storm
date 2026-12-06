package io.pzstorm.storm.patch.fixes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import io.pzstorm.storm.patch.performance.WeaveCheck;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicInteger;
import net.bytebuddy.jar.asm.ClassReader;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import org.junit.jupiter.api.Test;

/**
 * Verifies the apop fix weaves the audited 42.22 shapes: every unlocked {@code SliceBuffer} read
 * moves to the per-thread buffer, {@code AnimalCell} takes both advices on top of that, and a site
 * whose read count no longer matches is refused instead of half-woven.
 */
class AnimalCellSafeIoPatchTest implements UnitTest {

    private static final String SLICE_Y = "zombie/iso/SliceY";
    private static final String HELPER = "io/pzstorm/storm/advice/apop/ThreadSliceBuffer";
    private static final String CELL = "zombie.characters.animals.AnimalCell";

    private static byte[] classBytes(String className) throws Exception {
        try (InputStream is =
                AnimalCellSafeIoPatchTest.class
                        .getClassLoader()
                        .getResourceAsStream(className.replace('.', '/') + ".class")) {
            assertNotNull(is, className + " must be on the test classpath");
            return is.readAllBytes();
        }
    }

    private static void assertRedirected(
            byte[] woven, String method, String descriptor, int reads) {
        assertEquals(
                0, WeaveCheck.countFieldReads(woven, method, descriptor, SLICE_Y, "SliceBuffer"));
        assertEquals(reads, WeaveCheck.count(woven, method, descriptor, HELPER, "get"));
    }

    private static void assertDefines(String className, byte[] woven) throws Exception {
        ClassLoader loader =
                new ClassLoader(AnimalCellSafeIoPatchTest.class.getClassLoader()) {
                    @Override
                    protected Class<?> loadClass(String name, boolean resolve)
                            throws ClassNotFoundException {
                        if (!name.equals(className)) {
                            return super.loadClass(name, resolve);
                        }
                        synchronized (getClassLoadingLock(name)) {
                            Class<?> loaded = findLoadedClass(name);
                            return loaded != null
                                    ? loaded
                                    : defineClass(name, woven, 0, woven.length);
                        }
                    }
                };
        Class<?> cls = Class.forName(className, CELL.equals(className), loader);
        assertTrue(cls.getDeclaredMethods().length > 0);
    }

    private static int calls(byte[] bytes, String method, String descriptor, String owner) {
        AtomicInteger count = new AtomicInteger();
        new ClassReader(bytes)
                .accept(
                        new ClassVisitor(Opcodes.ASM9) {
                            @Override
                            public MethodVisitor visitMethod(
                                    int access, String name, String desc, String sig, String[] ex) {
                                if (!name.equals(method) || !desc.equals(descriptor)) {
                                    return null;
                                }
                                return new MethodVisitor(Opcodes.ASM9) {
                                    @Override
                                    public void visitMethodInsn(
                                            int op, String o, String n, String d, boolean itf) {
                                        if (o.equals(owner)) {
                                            count.incrementAndGet();
                                        }
                                    }
                                };
                            }
                        },
                        ClassReader.SKIP_FRAMES);
        return count.get();
    }

    @Test
    void animalCellLoadUsesThePrivateBufferAndBothAdvicesApply() throws Exception {
        byte[] raw = classBytes(CELL);
        byte[] safe = new AnimalCellSafeIoPatch().transform(raw);
        assertNotSame(raw, safe);
        byte[] woven =
                new SliceBufferPrivatePatch(
                                CELL,
                                new SliceBufferPrivatePatch.Site(
                                        "load", "(Ljava/lang/String;)Z", 1))
                        .transform(safe);
        assertNotSame(safe, woven);
        assertRedirected(woven, "load", "(Ljava/lang/String;)Z", 1);
        assertTrue(
                calls(
                                woven,
                                "load",
                                "(Ljava/lang/String;)Z",
                                "io/pzstorm/storm/advice/apop/ApopCellFiles")
                        > 0);
        for (String hook : new String[] {"beforeLoad", "afterLoad", "onLoadFailed"}) {
            assertTrue(
                    WeaveCheck.count(
                                    woven,
                                    "load",
                                    "(Ljava/lang/String;)Z",
                                    "io/pzstorm/storm/advice/apop/ApopCellFiles",
                                    hook)
                            > 0,
                    hook);
        }
        for (String hook : new String[] {"seen", "loaded"}) {
            assertTrue(
                    WeaveCheck.count(
                                    woven,
                                    "load",
                                    "(Ljava/lang/String;)Z",
                                    "io/pzstorm/storm/advice/apop/ApopAnimalTracker",
                                    hook)
                            > 0,
                    hook);
        }
        assertTrue(calls(woven, "save", "()V", "io/pzstorm/storm/advice/apop/ApopCellFiles") > 0);
        assertEquals(
                5,
                WeaveCheck.countFieldReads(
                        woven,
                        "saveToBufferMap",
                        "(Lzombie/iso/SaveBufferMap;)V",
                        SLICE_Y,
                        "SliceBuffer"),
                "locked users stay on the shared buffer");
        assertDefines(CELL, woven);
    }

    @Test
    void otherUnlockedReadersMoveToThePrivateBuffer() throws Exception {
        Object[][] sites = {
            {"zombie.ReanimatedPlayers", "saveReanimatedPlayers", "()V"},
            {
                "zombie.worldMap.WorldMapVisitedServer",
                "loadUser",
                "(Lzombie/network/IConnection;)V"
            },
            {"zombie.worldMap.WorldMapVisitedServer", "saveUser", "(Ljava/lang/String;)V"},
            {"zombie.worldMap.network.WorldMapServer", "writeSavefile", "()V"},
            {"zombie.worldMap.network.WorldMapServer", "readSavefile", "()V"},
        };
        for (Object[] site : sites) {
            String className = (String) site[0];
            String method = (String) site[1];
            String descriptor = (String) site[2];
            byte[] raw = classBytes(className);
            byte[] woven =
                    new SliceBufferPrivatePatch(
                                    className,
                                    new SliceBufferPrivatePatch.Site(method, descriptor, 1))
                            .transform(raw);
            assertNotSame(raw, woven, className + "." + method);
            assertRedirected(woven, method, descriptor, 1);
            assertDefines(className, woven);
        }
    }

    @Test
    void readCountMismatchLeavesTheClassVanilla() throws Exception {
        byte[] raw = classBytes(CELL);
        byte[] result =
                new SliceBufferPrivatePatch(
                                CELL,
                                new SliceBufferPrivatePatch.Site(
                                        "load", "(Ljava/lang/String;)Z", 2))
                        .transform(raw);
        assertSame(raw, result);
    }
}
