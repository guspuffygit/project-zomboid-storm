package io.pzstorm.storm.patch.fixes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;
import zombie.iso.zones.Zone;
import zombie.iso.zones.ZoneGeometryType;

/**
 * Runs {@code AnimalZone.getJunctionsBetween} from the vanilla and the patched class bytes, with
 * and without a junction list.
 */
class AnimalZoneNullJunctionsGuardPatchTest implements UnitTest {

    private static final String TARGET = "zombie.characters.animals.AnimalZone";
    private static final String JUNCTION = "zombie.characters.animals.AnimalZoneJunction";

    @Test
    void vanillaThrowsWhenPathHasNoJunctions() throws Exception {
        Class<?> zoneClass = define(readTarget());
        InvocationTargetException thrown =
                assertThrows(
                        InvocationTargetException.class,
                        () -> getJunctions(zoneClass, null, new ArrayList<>()));
        assertInstanceOf(NullPointerException.class, thrown.getCause());
    }

    @Test
    void patchedReturnsEmptyListWhenPathHasNoJunctions() throws Exception {
        ArrayList<Object> result = new ArrayList<>(List.of("left over from the last herd"));
        getJunctions(definePatched(), null, result);
        assertTrue(result.isEmpty());
    }

    @Test
    void patchedStillFindsJunctions() throws Exception {
        Object junction = unsafe().allocateInstance(Class.forName(JUNCTION));
        ArrayList<Object> result = new ArrayList<>(List.of("left over from the last herd"));
        getJunctions(definePatched(), new ArrayList<>(List.of(junction)), result);
        assertEquals(1, result.size());
        assertSame(junction, result.get(0));
    }

    private static void getJunctions(
            Class<?> zoneClass, ArrayList<Object> junctions, ArrayList<Object> result)
            throws Exception {
        Zone zone =
                (Zone)
                        zoneClass
                                .getConstructor(
                                        String.class,
                                        String.class,
                                        int.class,
                                        int.class,
                                        int.class,
                                        int.class,
                                        int.class,
                                        String.class,
                                        String.class,
                                        boolean.class)
                                .newInstance("", "Animal", 0, 0, 0, 10, 1, "Follow", "deer", false);
        zone.geometryType = ZoneGeometryType.Polyline;
        zone.points.add(new int[] {0, 0, 10, 0});
        zoneClass.getField("junctions").set(zone, junctions);
        zoneClass
                .getMethod("getJunctionsBetween", float.class, float.class, ArrayList.class)
                .invoke(zone, 0.0F, 1.0F, result);
    }

    private static Class<?> definePatched() throws Exception {
        return define(new AnimalZoneNullJunctionsGuardPatch().transform(readTarget()));
    }

    private static Class<?> define(byte[] bytes) {
        return new ClassLoader(AnimalZoneNullJunctionsGuardPatchTest.class.getClassLoader()) {
            Class<?> defineTarget() {
                return defineClass(TARGET, bytes, 0, bytes.length);
            }
        }.defineTarget();
    }

    private static byte[] readTarget() throws Exception {
        String path = TARGET.replace('.', '/') + ".class";
        try (InputStream is =
                AnimalZoneNullJunctionsGuardPatchTest.class
                        .getClassLoader()
                        .getResourceAsStream(path)) {
            assertNotNull(is, path + " must be on the test classpath");
            return is.readAllBytes();
        }
    }

    private static Unsafe unsafe() throws Exception {
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return (Unsafe) field.get(null);
    }
}
