package io.pzstorm.storm.event;

import io.pzstorm.storm.UnitTest;
import io.pzstorm.storm.event.core.PacketEventDispatcher;
import io.pzstorm.storm.event.packet.PacketEvent;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import zombie.core.raknet.UdpConnection;
import zombie.network.PacketSetting;

/**
 * Verifies that every packet class listed in {@link PacketEventDispatcher#SUPPORTED_PACKETS} has a
 * corresponding typed event class in {@code io.pzstorm.storm.event.packet}.
 */
class PacketEventTypesTest implements UnitTest {

    private static final String EVENT_PACKAGE = "io.pzstorm.storm.event.packet.";

    /**
     * Base packet classes patched only so their {@code processServer} advice fires for the subclass
     * wire types (PlayerPacketReliable/Unreliable etc.). Typed events resolve by runtime class
     * simple name, so a base-named event class could never fire and none exists.
     */
    private static final Set<String> BASE_PACKETS_WITHOUT_TYPED_EVENT =
            Set.of(
                    "zombie.network.packets.character.AnimalUpdatePacket",
                    "zombie.network.packets.character.PlayerPacket",
                    "zombie.network.packets.vehicle.VehiclePhysicsPacket");

    /**
     * Server-handled packets that inherit a listed packet's {@code processServer}. The advice fires
     * with the subclass as the runtime class, so each needs a typed event of its own.
     */
    private static final List<String> INHERITING_SERVER_PACKETS =
            List.of("zombie.network.packets.service.DebugRemoveItemPacket");

    @Test
    void inheritingServerPacketsShouldHaveTypedEventClass() throws ClassNotFoundException {
        ClassLoader loader = getClass().getClassLoader();
        for (String fqcn : INHERITING_SERVER_PACKETS) {
            Class<?> packetClass = Class.forName(fqcn, false, loader);
            Assertions.assertTrue(
                    PacketEventDispatcher.SUPPORTED_PACKETS.contains(
                            packetClass.getSuperclass().getName()),
                    fqcn + " no longer extends a listed packet");
            PacketSetting setting = packetClass.getAnnotation(PacketSetting.class);
            Assertions.assertTrue(
                    setting != null && (setting.handlingType() & 1) != 0,
                    fqcn + " is no longer handled by the server");

            String simpleName = fqcn.substring(fqcn.lastIndexOf('.') + 1);
            Class<?> eventClass = Class.forName(EVENT_PACKAGE + simpleName + "Event");
            Assertions.assertTrue(PacketEvent.class.isAssignableFrom(eventClass));
            Assertions.assertDoesNotThrow(
                    () -> eventClass.getConstructor(Object.class, UdpConnection.class));
        }
    }

    @Test
    void allSupportedPacketsShouldHaveTypedEventClass() {
        List<String> missing = new ArrayList<>();

        for (String fqcn : PacketEventDispatcher.SUPPORTED_PACKETS) {
            if (BASE_PACKETS_WITHOUT_TYPED_EVENT.contains(fqcn)) {
                continue;
            }
            String simpleName = fqcn.substring(fqcn.lastIndexOf('.') + 1);
            String eventClassName = EVENT_PACKAGE + simpleName + "Event";

            try {
                Class.forName(eventClassName);
            } catch (ClassNotFoundException e) {
                missing.add(simpleName + " -> " + eventClassName);
            }
        }

        Assertions.assertTrue(
                missing.isEmpty(),
                "Missing typed event classes for "
                        + missing.size()
                        + " packet(s):\n"
                        + String.join("\n", missing));
    }

    /**
     * PacketReceivedPatch advises {@code processServer} declared on each listed class. A packet
     * that loses that method, or stops being server-handled, matches nothing and its typed event
     * never fires. Base packets take their handling type from the wire subclasses, so only their
     * method is checked.
     */
    @Test
    void allSupportedPacketsShouldBeReceivedByTheServer() throws ClassNotFoundException {
        List<String> invalid = new ArrayList<>();
        ClassLoader loader = getClass().getClassLoader();

        for (String fqcn : PacketEventDispatcher.SUPPORTED_PACKETS) {
            Class<?> packetClass = Class.forName(fqcn, false, loader);
            boolean declaresProcessServer = false;
            for (Method method : packetClass.getDeclaredMethods()) {
                if (method.getName().equals("processServer")) {
                    declaresProcessServer = true;
                    break;
                }
            }
            if (!declaresProcessServer) {
                invalid.add(fqcn + " declares no processServer");
            }
            if (BASE_PACKETS_WITHOUT_TYPED_EVENT.contains(fqcn)) {
                continue;
            }
            PacketSetting setting = packetClass.getAnnotation(PacketSetting.class);
            if (setting != null && (setting.handlingType() & 1) == 0) {
                invalid.add(fqcn + " has handlingType " + setting.handlingType());
            }
        }

        Assertions.assertTrue(
                invalid.isEmpty(),
                "Packets the server never processes:\n" + String.join("\n", invalid));
    }

    @Test
    void allTypedEventsShouldExtendPacketEvent() {
        List<String> invalid = new ArrayList<>();

        for (String fqcn : PacketEventDispatcher.SUPPORTED_PACKETS) {
            String simpleName = fqcn.substring(fqcn.lastIndexOf('.') + 1);
            String eventClassName = EVENT_PACKAGE + simpleName + "Event";

            try {
                Class<?> eventClass = Class.forName(eventClassName);
                if (!PacketEvent.class.isAssignableFrom(eventClass)) {
                    invalid.add(eventClassName + " does not extend PacketEvent");
                }
            } catch (ClassNotFoundException e) {
                // Covered by the other test
            }
        }

        Assertions.assertTrue(
                invalid.isEmpty(), "Invalid typed event classes:\n" + String.join("\n", invalid));
    }

    @Test
    void allTypedEventsShouldHaveRequiredConstructor() {
        List<String> invalid = new ArrayList<>();

        for (String fqcn : PacketEventDispatcher.SUPPORTED_PACKETS) {
            String simpleName = fqcn.substring(fqcn.lastIndexOf('.') + 1);
            String eventClassName = EVENT_PACKAGE + simpleName + "Event";

            try {
                Class<?> eventClass = Class.forName(eventClassName);
                Constructor<?> ctor = eventClass.getConstructor(Object.class, UdpConnection.class);
                if (ctor == null) {
                    invalid.add(eventClassName + " missing constructor(Object, UdpConnection)");
                }
            } catch (ClassNotFoundException e) {
                // Covered by the other test
            } catch (NoSuchMethodException e) {
                invalid.add(eventClassName + " missing constructor(Object, UdpConnection)");
            }
        }

        Assertions.assertTrue(
                invalid.isEmpty(),
                "Event classes with missing constructors:\n" + String.join("\n", invalid));
    }
}
