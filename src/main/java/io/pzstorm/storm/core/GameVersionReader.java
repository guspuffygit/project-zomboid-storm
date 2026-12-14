package io.pzstorm.storm.core;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import java.io.IOException;
import java.io.InputStream;
import net.bytebuddy.jar.asm.ClassReader;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import net.bytebuddy.utility.OpenedClassReader;
import org.jetbrains.annotations.Nullable;
import zombie.core.Core;
import zombie.core.GameVersion;

/**
 * Reads the game version out of the bytecode of {@code Core}. Mods are cataloged before their
 * transformers register, and a class loaded by then takes no mod patch.
 *
 * <p>PZ-update re-validation: {@code Core.gameVersion} still a static field assigned from {@code
 * new GameVersion(major, minor, patch, suffix)} with int constants and a string suffix. Any other
 * shape falls back to {@code Core.getInstance()}, which loads the class early.
 */
final class GameVersionReader {

    private static final String CORE = "zombie/core/Core";
    private static final String VERSION = "zombie/core/GameVersion";
    private static final String FIELD = "gameVersion";

    private GameVersionReader() {}

    static GameVersion read() {
        GameVersion version = fromBytecode(GameVersionReader.class.getClassLoader());
        if (version != null) {
            return version;
        }
        LOGGER.warn("Game version not found in Core's bytecode, loading Core early to ask it");
        return Core.getInstance().getGameVersion();
    }

    static @Nullable GameVersion fromBytecode(ClassLoader loader) {
        try (InputStream in = loader.getResourceAsStream(CORE + ".class")) {
            return in == null ? null : fromBytecode(in.readAllBytes());
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Unable to read the game version from Core's bytecode", e);
            return null;
        }
    }

    static @Nullable GameVersion fromBytecode(byte[] core) {
        Initializer initializer = new Initializer();
        new ClassReader(core)
                .accept(
                        new ClassVisitor(OpenedClassReader.ASM_API) {
                            @Override
                            public MethodVisitor visitMethod(
                                    int access,
                                    String name,
                                    String descriptor,
                                    String signature,
                                    String[] exceptions) {
                                return name.equals("<clinit>") ? initializer : null;
                            }
                        },
                        ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return initializer.found;
    }

    private static final class Initializer extends MethodVisitor {

        private final int[] ints = new int[3];
        private int count;
        private String suffix = "";
        private @Nullable GameVersion found;

        Initializer() {
            super(OpenedClassReader.ASM_API);
        }

        @Override
        public void visitTypeInsn(int opcode, String type) {
            if (opcode == Opcodes.NEW && type.equals(VERSION)) {
                count = 0;
                suffix = "";
            }
        }

        @Override
        public void visitInsn(int opcode) {
            if (opcode >= Opcodes.ICONST_M1 && opcode <= Opcodes.ICONST_5) {
                add(opcode - Opcodes.ICONST_0);
            }
        }

        @Override
        public void visitIntInsn(int opcode, int operand) {
            if (opcode == Opcodes.BIPUSH || opcode == Opcodes.SIPUSH) {
                add(operand);
            }
        }

        @Override
        public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
            if (opcode == Opcodes.PUTSTATIC
                    && owner.equals(CORE)
                    && name.equals(FIELD)
                    && count >= ints.length) {
                found = new GameVersion(ints[0], ints[1], ints[2], suffix);
            }
        }

        @Override
        public void visitLdcInsn(Object value) {
            if (value instanceof String s) {
                suffix = s;
            } else if (value instanceof Integer i) {
                add(i);
            }
        }

        private void add(int value) {
            if (count < ints.length) {
                ints[count] = value;
            }
            count++;
        }
    }
}
