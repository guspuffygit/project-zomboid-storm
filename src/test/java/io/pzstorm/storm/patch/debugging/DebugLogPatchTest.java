package io.pzstorm.storm.patch.debugging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import io.pzstorm.storm.UnitTest;
import java.io.InputStream;
import java.util.Map;
import java.util.TreeMap;
import net.bytebuddy.jar.asm.ClassReader;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import org.junit.jupiter.api.Test;

/**
 * A matcher that drifts from vanilla's signatures leaves both methods unhooked without an error.
 */
class DebugLogPatchTest implements UnitTest {

    private static final String LOGGER_OWNER = "io/pzstorm/storm/logging/ZomboidLogger";
    private static final String ECHO_DESC =
            "(Lzombie/debug/DebugType;Lzombie/debug/LogSeverity;Ljava/lang/String;Ljava/lang/String;)V";

    @Test
    void patchHooksBothEchoMethodsAndNothingElse() throws Exception {
        byte[] rawClass;
        try (InputStream is =
                getClass().getClassLoader().getResourceAsStream("zombie/debug/DebugLog.class")) {
            assertNotNull(is, "DebugLog must be on the test classpath");
            rawClass = is.readAllBytes();
        }

        assertEquals(Map.of(), loggerCallsByMethod(rawClass));
        assertEquals(
                Map.of(
                        "echoExceptionLineToLogFiles" + ECHO_DESC, 1,
                        "echoToLogFiles" + ECHO_DESC, 1),
                loggerCallsByMethod(new DebugLogPatch().transform(rawClass)));
    }

    private static Map<String, Integer> loggerCallsByMethod(byte[] classBytes) {
        Map<String, Integer> calls = new TreeMap<>();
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
                                return new MethodVisitor(Opcodes.ASM9) {
                                    @Override
                                    public void visitMethodInsn(
                                            int opcode,
                                            String owner,
                                            String mName,
                                            String mDesc,
                                            boolean isInterface) {
                                        if (opcode == Opcodes.INVOKESTATIC
                                                && LOGGER_OWNER.equals(owner)) {
                                            calls.merge(name + descriptor, 1, Integer::sum);
                                        }
                                    }
                                };
                            }
                        },
                        ClassReader.SKIP_FRAMES);
        return calls;
    }
}
