package io.pzstorm.storm.connection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import io.pzstorm.storm.UnitTest;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;
import zombie.core.network.ByteBufferReader;
import zombie.core.network.ByteBufferWriter;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.objects.IsoLightSwitch;

class StormSyncIsoObjectGateTest implements UnitTest {

    /** Field order of {@code GameClient.receiveSyncIsoObject}. */
    @Test
    void lightSwitchPayloadMatchesTheVanillaReader() throws Exception {
        IsoLightSwitch lightSwitch = allocate(IsoLightSwitch.class);
        lightSwitch.activated = true;
        IsoGridSquare square = allocate(IsoGridSquare.class);
        square.x = 7052;
        square.y = 5316;
        square.z = 1;
        Field objects = IsoGridSquare.class.getDeclaredField("objects");
        objects.setAccessible(true);
        List<IsoObject> list = new ArrayList<>();
        list.add(allocate(IsoObject.class));
        list.add(lightSwitch);
        objects.set(square, list);

        ByteBuffer buffer = ByteBuffer.allocate(64);
        StormSyncIsoObjectGate.writeLightSwitch(new ByteBufferWriter(buffer), lightSwitch, square);
        buffer.flip();

        ByteBufferReader b = new ByteBufferReader(buffer);
        assertEquals(7052, b.getInt());
        assertEquals(5316, b.getInt());
        assertEquals(1, b.getInt());
        assertEquals(1, b.getByte(), "object index");
        assertEquals(1, b.getByte(), "exists");
        assertEquals(1, b.getByte(), "activated");
        assertEquals(IsoObject.factoryGetClassID("LightSwitch"), b.getByte(), "class id");
        assertFalse(buffer.hasRemaining());
    }

    private static <T> T allocate(Class<T> type) throws Exception {
        Field f = Unsafe.class.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        return type.cast(((Unsafe) f.get(null)).allocateInstance(type));
    }
}
