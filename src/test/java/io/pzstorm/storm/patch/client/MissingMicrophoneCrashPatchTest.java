package io.pzstorm.storm.patch.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import io.pzstorm.storm.UnitTest;
import java.io.InputStream;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import net.bytebuddy.jar.asm.ClassReader;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import org.junit.jupiter.api.Test;

class MissingMicrophoneCrashPatchTest implements UnitTest {

    private static final String GUARD =
            "io/pzstorm/storm/advice/client/microphoneguard/MicrophoneGuard";

    private static final String JAVAFMOD = "fmod/javafmod";

    @Test
    void hooksAudioStartAndEveryRecordingCall() throws Exception {
        byte[] raw = readClassBytes(JAVAFMOD);
        assertEquals(Map.of(), callsTo(raw, GUARD));

        Map<String, Set<String>> expected = new TreeMap<>();
        expected.put("FMOD_System_Init", Set.of("onAudioStart"));
        for (String call : MissingMicrophoneCrashPatch.RECORDING_CALLS) {
            expected.put(call, Set.of("isRecordingBlocked"));
        }
        assertEquals(expected, callsTo(new MissingMicrophoneCrashPatch().transform(raw), GUARD));
    }

    /** A recording call that a game update adds must be guarded too. */
    @Test
    void gameMakesNoUnguardedRecordingCall() throws Exception {
        Set<String> made = new TreeSet<>();
        for (String caller :
                new String[] {
                    "zombie/core/raknet/VoiceManager",
                    "zombie/core/raknet/VoiceManager$1",
                    "zombie/core/raknet/VoiceManager$2",
                    "zombie/core/raknet/VoiceManager$3",
                    "zombie/core/Core"
                }) {
            callsTo(readClassBytes(caller), JAVAFMOD).values().forEach(made::addAll);
            assertEquals(
                    Set.of(),
                    recordingCalls(callsTo(readClassBytes(caller), "fmod/javafmodJNI")),
                    caller + " bypasses javafmod");
        }
        made.removeIf(name -> !isRecordingCall(name));
        assertEquals(new TreeSet<>(Set.of(MissingMicrophoneCrashPatch.RECORDING_CALLS)), made);
    }

    private static Set<String> recordingCalls(Map<String, Set<String>> calls) {
        Set<String> names = new TreeSet<>();
        calls.values().forEach(names::addAll);
        names.removeIf(name -> !isRecordingCall(name));
        return names;
    }

    private static boolean isRecordingCall(String name) {
        return name.startsWith("FMOD_System_")
                && name.contains("Record")
                && !name.equals("FMOD_System_SetRecordVolume");
    }

    private byte[] readClassBytes(String name) throws Exception {
        try (InputStream is = getClass().getClassLoader().getResourceAsStream(name + ".class")) {
            assertNotNull(is, name + " must be on the test classpath");
            return is.readAllBytes();
        }
    }

    /** Method names called on {@code owner}, keyed by the calling method. */
    private static Map<String, Set<String>> callsTo(byte[] classBytes, String owner) {
        Map<String, Set<String>> calls = new TreeMap<>();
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
                                            String callOwner,
                                            String callName,
                                            String callDescriptor,
                                            boolean isInterface) {
                                        if (owner.equals(callOwner)) {
                                            calls.computeIfAbsent(name, k -> new TreeSet<>())
                                                    .add(callName);
                                        }
                                    }
                                };
                            }
                        },
                        0);
        return calls;
    }
}
