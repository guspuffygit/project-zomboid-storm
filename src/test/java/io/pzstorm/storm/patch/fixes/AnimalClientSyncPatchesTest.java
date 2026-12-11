package io.pzstorm.storm.patch.fixes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import net.bytebuddy.jar.asm.ClassReader;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;
import zombie.characters.IsoPlayer;
import zombie.characters.animals.IsoAnimal;
import zombie.characters.animals.datas.AnimalData;
import zombie.inventory.types.AnimalInventoryItem;
import zombie.iso.objects.IsoDeadBody;
import zombie.iso.objects.IsoHutch;
import zombie.network.GameServer;
import zombie.network.fields.character.AnimalStateVariables;
import zombie.network.packets.character.AnimalCommandPacket;
import zombie.network.packets.character.AnimalPacket;
import zombie.vehicles.BaseVehicle;

/**
 * Verifies that {@link AnimalDropBroadcastPatch}, {@link AnimalLoadOidPatch}, {@link
 * AnimalChunkUnloadReleasePatch}, {@link AnimalCellLoadAdoptPatch}, {@link AnimalHeldAdoptPatch},
 * {@link AnimalHolderDetachPatch} and the hutch nest-box client patches weave their helpers into
 * the intended methods only, and checks the drop-broadcast decision.
 */
class AnimalClientSyncPatchesTest implements UnitTest {

    private static final String DROP_HELPER = "io/pzstorm/storm/patch/fixes/AnimalDropBroadcast";
    private static final String OID_HELPER = "io/pzstorm/storm/patch/fixes/AnimalOidContinuity";
    private static final String HELD_HELPER = "io/pzstorm/storm/patch/fixes/AnimalHeldInventory";
    private static final String DETACH_HELPER = "io/pzstorm/storm/patch/fixes/AnimalHolderDetach";
    private static final String NEST_CLIENT_HELPER =
            "io/pzstorm/storm/patch/fixes/HutchNestBoxClientSync";
    private static final String TRAILER_GROW_HELPER =
            "io/pzstorm/storm/patch/fixes/AnimalTrailerGrowRelease";

    private static final String ADD_ITEM_DESC =
            "(Lzombie/inventory/InventoryItem;FFFZZ)Lzombie/inventory/InventoryItem;";
    private static final String ADD_STRING_DESC =
            "(Ljava/lang/String;FFFZZ)Lzombie/inventory/InventoryItem;";

    private boolean savedServerFlag;

    /** {@code GameServer.server} is process-wide, so every test puts it back. */
    @BeforeEach
    void captureState() {
        savedServerFlag = GameServer.server;
        AnimalFixOptions.setAll(true);
    }

    @AfterEach
    void restoreState() {
        AnimalFixOptions.setAll(false);
        GameServer.server = savedServerFlag;
    }

    @Test
    void dropPatchHooksOnlyTheItemOverloadWithTransmit() throws Exception {
        byte[] raw = readClassBytes("zombie/iso/IsoGridSquare.class");
        byte[] transformed = new AnimalDropBroadcastPatch().transform(raw);
        assertNotNull(transformed);

        assertEquals(0, countCalls(raw, DROP_HELPER, "AddWorldInventoryItem", ADD_ITEM_DESC));
        assertEquals(
                1, countCalls(transformed, DROP_HELPER, "AddWorldInventoryItem", ADD_ITEM_DESC));
        assertEquals(
                0, countCalls(transformed, DROP_HELPER, "AddWorldInventoryItem", ADD_STRING_DESC));
        assertEquals(
                1,
                countCalls(transformed, DROP_HELPER, "AddWorldInventoryItem", null),
                "the 4- and 5-arg overloads delegate to the 6-arg one and must not be hooked");
    }

    @Test
    void loadOidPatchHooksOnlyAnimalLoad() throws Exception {
        byte[] raw = readClassBytes("zombie/characters/animals/IsoAnimal.class");
        byte[] transformed = new AnimalLoadOidPatch().transform(raw);
        assertNotNull(transformed);

        assertEquals(0, countCalls(raw, OID_HELPER, null, null));
        assertEquals(1, countCalls(transformed, OID_HELPER, "load", "(Ljava/nio/ByteBuffer;IZ)V"));
        assertEquals(1, countCalls(transformed, OID_HELPER, null, null));
        assertEquals(0, countCalls(transformed, OID_HELPER, "save", null));
        assertEquals(0, countCalls(transformed, OID_HELPER, "update", null));
    }

    @Test
    void chunkUnloadPatchHooksOnlyNoArgRemoveFromWorld() throws Exception {
        byte[] raw = readClassBytes("zombie/iso/IsoChunk.class");
        byte[] transformed = new AnimalChunkUnloadReleasePatch().transform(raw);
        assertNotNull(transformed);

        assertEquals(0, countCalls(raw, OID_HELPER, "removeFromWorld", null));
        assertEquals(1, countCalls(transformed, OID_HELPER, "removeFromWorld", "()V"));
        assertEquals(1, countCalls(transformed, OID_HELPER, null, null));
    }

    @Test
    void cellLoadPatchHooksOnlyLoad2() throws Exception {
        byte[] raw = readClassBytes("zombie/network/ServerMap$ServerCell.class");
        byte[] transformed = new AnimalCellLoadAdoptPatch().transform(raw);
        assertNotNull(transformed);

        assertEquals(0, countCalls(raw, OID_HELPER, null, null));
        assertEquals(1, countCalls(transformed, OID_HELPER, "Load2", "()V"));
        assertEquals(1, countCalls(transformed, OID_HELPER, null, null));
    }

    @Test
    void heldAdoptPatchHooksOnlySendPlayerConnected() throws Exception {
        byte[] raw = readClassBytes("zombie/network/GameServer.class");
        byte[] transformed = new AnimalHeldAdoptPatch().transform(raw);
        assertNotNull(transformed);

        assertEquals(0, countCalls(raw, HELD_HELPER, null, null));
        assertEquals(1, countCalls(transformed, HELD_HELPER, "sendPlayerConnected", null));
        assertEquals(1, countCalls(transformed, HELD_HELPER, null, null));
    }

    @Test
    void trailerGrowPatchHooksOnlyGrow() throws Exception {
        byte[] raw = readClassBytes("zombie/characters/animals/datas/AnimalData.class");
        byte[] transformed = new AnimalTrailerGrowReleasePatch().transform(raw);
        assertNotNull(transformed);

        assertEquals(0, countCalls(raw, TRAILER_GROW_HELPER, null, null));
        assertEquals(
                1, countCalls(transformed, TRAILER_GROW_HELPER, "grow", "(Ljava/lang/String;)V"));
        assertEquals(1, countCalls(transformed, TRAILER_GROW_HELPER, null, null));
    }

    @Test
    void trailerGrowChainsAfterTheGrowGuard() throws Exception {
        byte[] data = readClassBytes("zombie/characters/animals/datas/AnimalData.class");
        data = new AnimalDataGrowWaterGuardPatch().transform(data);
        data = new AnimalTrailerGrowReleasePatch().transform(data);
        assertEquals(1, countCalls(data, TRAILER_GROW_HELPER, "grow", "(Ljava/lang/String;)V"));
    }

    @Test
    void trailerGrowReleaseIgnoresBadInput() {
        GameServer.server = false;
        AnimalTrailerGrowRelease.releaseReplacedParent(new Object());
        GameServer.server = true;
        AnimalTrailerGrowRelease.releaseReplacedParent(null);
        AnimalTrailerGrowRelease.releaseReplacedParent(new Object());
    }

    @Test
    void trailerRemoveIsAnItemlessGrabFromTheTrailer() throws Exception {
        GameServer.server = true;
        IsoAnimal parent = (IsoAnimal) unsafe().allocateInstance(IsoAnimal.class);
        IsoPlayer player = (IsoPlayer) unsafe().allocateInstance(IsoPlayer.class);
        BaseVehicle vehicle = (BaseVehicle) unsafe().allocateInstance(BaseVehicle.class);

        AnimalCommandPacket packet = new AnimalCommandPacket();
        packet.setData(AnimalTrailerGrowRelease.trailerRemoveData(parent, player, vehicle));

        assertEquals(AnimalCommandPacket.Type.RemoveAndGrabAnimalFromTrailer, packet.type);
        assertNull(packet.item);
    }

    @Test
    void parentStillInTheTrailerOrAloneIsNotReplaced() {
        Object parent = new Object();
        assertFalse(AnimalTrailerGrowRelease.wasReplaced(new ArrayList<>(), parent, 7));
        ArrayList<IsoAnimal> trailer = new ArrayList<>();
        trailer.add(null);
        assertFalse(AnimalTrailerGrowRelease.wasReplaced(trailer, parent, 7));
    }

    @Test
    void loadedNestHenIsLinkedToHerCoop() throws Exception {
        IsoHutch hutch = (IsoHutch) unsafe().allocateInstance(IsoHutch.class);
        hutch.animalInside = new HashMap<>();
        setField(hutch, "maxNestBox", 1);
        IsoAnimal hen = (IsoAnimal) unsafe().allocateInstance(IsoAnimal.class);
        hen.nestBox = 1;
        IsoHutch.NestBox nest = new IsoHutch.NestBox(1);
        nest.animal = hen;
        HashMap<Integer, IsoHutch.NestBox> nests = new HashMap<>();
        nests.put(0, new IsoHutch.NestBox(0));
        nests.put(1, nest);
        setField(hutch, "nestBoxes", nests);

        assertEquals(0, AnimalOidContinuity.adoptHutch(hutch, null));
        assertSame(hutch, hen.hutch);
        assertEquals(1, hen.nestBox);
        assertSame(hen, hutch.getNestBox(1).animal);
    }

    @Test
    void nestClientSyncHooksOnlyTheAnimalPacketParse() throws Exception {
        byte[] raw = readClassBytes("zombie/characters/NetworkPlayerAI.class");
        byte[] transformed = new HutchNestBoxClientSyncPatch().transform(raw);
        assertNotNull(transformed);

        assertEquals(0, countCalls(raw, NEST_CLIENT_HELPER, null, null));
        assertEquals(
                1,
                countCalls(
                        transformed,
                        NEST_CLIENT_HELPER,
                        "parse",
                        "(Lzombie/network/packets/character/AnimalPacket;)V"));
        assertEquals(1, countCalls(transformed, NEST_CLIENT_HELPER, null, null));
    }

    @Test
    void henNeverEmptiesAnotherHensNestSlot() {
        assertEquals(
                HutchNestBoxClientSync.Action.FORGET, HutchNestBoxClientSync.decide(false, true));
        assertEquals(
                HutchNestBoxClientSync.Action.FORGET, HutchNestBoxClientSync.decide(false, false));
    }

    @Test
    void henMovingInsideLeavesHerOwnSlot() {
        assertEquals(
                HutchNestBoxClientSync.Action.LEAVE, HutchNestBoxClientSync.decide(true, true));
        assertEquals(
                HutchNestBoxClientSync.Action.KEEP, HutchNestBoxClientSync.decide(true, false));
    }

    @Test
    void nestClientSyncIgnoresBadInput() throws Exception {
        IsoAnimal hen = (IsoAnimal) unsafe().allocateInstance(IsoAnimal.class);
        hen.nestBox = 2;
        HutchNestBoxClientSync.releaseStaleSlots(null, null);
        HutchNestBoxClientSync.releaseStaleSlots(new Object(), new Object());
        HutchNestBoxClientSync.releaseStaleSlots(hen, new Object());
        assertEquals(2, hen.nestBox);
    }

    @Test
    void staleCoopPositionNeverBlanksTheHenThere() throws Exception {
        IsoHutch coop = coop();
        IsoAnimal a = hen(3);
        IsoAnimal b = hen(3);
        coop.animalInside.put(3, b);
        int forgot = HutchNestBoxClientSync.stats().get("positionForgot");

        HutchNestBoxClientSync.releasePosition(a, a.getData(), packet(1, 5), coop);

        assertSame(b, coop.animalInside.get(3));
        assertEquals(-1, a.getData().getHutchPosition());
        assertEquals(3, a.getData().getPreferredHutchPosition());
        assertEquals(forgot + 1, (int) HutchNestBoxClientSync.stats().get("positionForgot"));
    }

    @Test
    void nestEntryLeavesTheCoopPosition() throws Exception {
        IsoHutch coop = coop();
        IsoAnimal a = hen(3);
        coop.animalInside.put(3, a);
        int left = HutchNestBoxClientSync.stats().get("positionLeft");

        AnimalPacket packet = packet(1, -1);
        packet.hutchNestBox = 2;
        HutchNestBoxClientSync.releasePosition(a, a.getData(), packet, coop);

        assertFalse(coop.animalInside.containsKey(3));
        assertEquals(-1, a.getData().getHutchPosition());
        assertEquals(3, a.getData().getPreferredHutchPosition());
        assertEquals(left + 1, (int) HutchNestBoxClientSync.stats().get("positionLeft"));
    }

    @Test
    void henStayingInHerPositionIsLeftToVanilla() throws Exception {
        IsoHutch coop = coop();
        IsoAnimal a = hen(3);
        coop.animalInside.put(3, a);

        HutchNestBoxClientSync.releasePosition(a, a.getData(), packet(1, 3), coop);

        assertSame(a, coop.animalInside.get(3));
        assertEquals(3, a.getData().getHutchPosition());
    }

    @Test
    void exitPacketKeepsAnotherHenAndHerBody() throws Exception {
        GameServer.server = false;
        IsoHutch coop = coop();
        IsoAnimal a = hen(3);
        IsoAnimal b = hen(3);
        a.hutch = coop;
        coop.animalInside.put(3, b);
        IsoDeadBody body = (IsoDeadBody) unsafe().allocateInstance(IsoDeadBody.class);
        coop.deadBodiesInside.put(3, body);

        HutchNestBoxClientSync.releaseSlots(a, packet(0, -1));

        assertEquals(-1, a.getData().getHutchPosition());
        assertSame(b, coop.animalInside.get(3));
        assertSame(body, coop.deadBodiesInside.get(3));

        coop.removeAnimal(a);
        assertSame(b, coop.animalInside.get(3));
        assertSame(body, coop.deadBodiesInside.get(3));
    }

    @Test
    void exitPacketForHerOwnPositionIsLeftToVanilla() throws Exception {
        GameServer.server = false;
        IsoHutch coop = coop();
        IsoAnimal a = hen(3);
        a.hutch = coop;
        coop.animalInside.put(3, a);

        HutchNestBoxClientSync.releaseSlots(a, packet(0, -1));

        assertEquals(3, a.getData().getHutchPosition());
        assertSame(a, coop.animalInside.get(3));

        coop.removeAnimal(a);
        assertFalse(coop.animalInside.containsKey(3));
    }

    @Test
    void deadHenIsLeftToVanilla() throws Exception {
        IsoHutch coop = coop();
        IsoAnimal a = hen(3);
        IsoAnimal b = hen(3);
        a.hutch = coop;
        coop.animalInside.put(3, b);

        AnimalPacket dead = packet(0, -1);
        dead.variables = AnimalStateVariables.Flags.isDead;
        HutchNestBoxClientSync.releaseSlots(a, dead);
        assertEquals(3, a.getData().getHutchPosition());

        setField(a, "health", 0.0F);
        HutchNestBoxClientSync.releaseSlots(a, packet(0, -1));
        assertEquals(3, a.getData().getHutchPosition());
    }

    @Test
    void henMovedToAnotherCoopLeavesTheOldOneAndSparesTheNew() throws Exception {
        IsoHutch coop1 = coop();
        IsoHutch coop2 = coop();
        IsoAnimal a = hen(3);
        IsoAnimal b = hen(3);
        a.hutch = coop1;
        coop1.animalInside.put(3, a);
        coop2.animalInside.put(3, b);

        HutchNestBoxClientSync.releasePosition(a, a.getData(), packet(1, 5), coop2);

        assertSame(b, coop2.animalInside.get(3));
        assertEquals(-1, a.getData().getHutchPosition());
        assertFalse(coop1.animalInside.containsKey(3));
    }

    @Test
    void nestAndPositionHalvesDecideSeparately() throws Exception {
        IsoHutch coop = coop();
        IsoAnimal a = hen(3);
        coop.animalInside.put(3, a);
        a.nestBox = 1;
        coop.getNestBox(1).animal = a;
        AnimalPacket packet = packet(1, 5);

        HutchNestBoxClientSync.releaseNest(a, packet, coop);
        HutchNestBoxClientSync.releasePosition(a, a.getData(), packet, coop);

        assertNull(coop.getNestBox(1).animal);
        assertEquals(-1, a.nestBox);
        assertSame(a, coop.animalInside.get(3));
        assertEquals(3, a.getData().getHutchPosition());
    }

    @Test
    void deleteAfterNestEntryEmptiesTheNestNotThePosition() throws Exception {
        IsoHutch coop = coop();
        IsoAnimal a = hen(3);
        IsoAnimal b = hen(3);
        a.hutch = coop;
        coop.animalInside.put(3, a);

        HutchNestBoxClientSync.releasePosition(a, a.getData(), packet(1, -1), coop);
        coop.getNestBox(1).animal = a;
        a.nestBox = 1;
        coop.animalInside.put(3, b);

        // AnimalUpdatePacket's delete branch
        if (a.getHutch() != null) {
            if (a.getData().getHutchPosition() != -1) {
                a.getHutch().animalInside.remove(a.getData().getHutchPosition());
            } else if (a.getNestBoxIndex() != -1) {
                a.getHutch().getNestBox(a.getNestBoxIndex()).animal = null;
            }
        }

        assertNull(coop.getNestBox(1).animal);
        assertSame(b, coop.animalInside.get(3));
    }

    @Test
    void nestClientLoadHooksOnlyNestBoxLoad() throws Exception {
        byte[] raw = readClassBytes("zombie/iso/objects/IsoHutch$NestBox.class");
        byte[] transformed = new HutchNestBoxClientLoadPatch().transform(raw);
        assertNotNull(transformed);

        assertEquals(0, countCalls(raw, NEST_CLIENT_HELPER, null, null));
        assertEquals(
                1,
                countCalls(transformed, NEST_CLIENT_HELPER, "load", "(Ljava/nio/ByteBuffer;I)V"));
        assertEquals(1, countCalls(transformed, NEST_CLIENT_HELPER, null, null));
    }

    @Test
    void loadedNestHenGivesTheSlotBack() throws Exception {
        IsoHutch hutch = (IsoHutch) unsafe().allocateInstance(IsoHutch.class);
        IsoHutch.NestBox box = new IsoHutch.NestBox(0);
        IsoAnimal registered = (IsoAnimal) unsafe().allocateInstance(IsoAnimal.class);

        box.animal = (IsoAnimal) unsafe().allocateInstance(IsoAnimal.class);
        HutchNestBoxClientSync.restoreSlot(box, null);
        assertNull(box.animal, "a fresh box drops the hen built from chunk bytes");

        box.animal = (IsoAnimal) unsafe().allocateInstance(IsoAnimal.class);
        HutchNestBoxClientSync.restoreSlot(box, registered);
        assertSame(registered, box.animal, "a reused box keeps the hen the server placed");
    }

    @Test
    void nestClientLoadIgnoresBadInput() throws Exception {
        IsoHutch hutch = (IsoHutch) unsafe().allocateInstance(IsoHutch.class);
        IsoHutch.NestBox box = new IsoHutch.NestBox(0);
        HutchNestBoxClientSync.dropLoadedNestHen(null, null);
        HutchNestBoxClientSync.dropLoadedNestHen(new Object(), null);
        HutchNestBoxClientSync.dropLoadedNestHen(box, null);
        assertNull(box.animal);

        IsoAnimal hen = (IsoAnimal) unsafe().allocateInstance(IsoAnimal.class);
        box.animal = hen;
        HutchNestBoxClientSync.dropLoadedNestHen(box, hen);
        assertSame(hen, box.animal, "a load without a hen leaves the slot alone");
    }

    @Test
    void cellAdoptionIsServerOnly() {
        GameServer.server = false;
        AnimalOidContinuity.adoptCellAnimals(new Object());
    }

    @Test
    void holderDetachHooksOnlyAnimalRemoveFromWorld() throws Exception {
        byte[] raw = readClassBytes("zombie/characters/animals/IsoAnimal.class");
        byte[] transformed = new AnimalHolderDetachPatch().transform(raw);
        assertNotNull(transformed);

        assertEquals(0, countCalls(raw, DETACH_HELPER, null, null));
        assertEquals(1, countCalls(transformed, DETACH_HELPER, "removeFromWorld", "()V"));
        assertEquals(1, countCalls(transformed, DETACH_HELPER, null, null));
    }

    @Test
    void detachIgnoresNonAnimals() {
        AnimalHolderDetach.detach(new Object());
        AnimalHolderDetach.detach(null);
    }

    @Test
    void dropBroadcastForcesOnlyAnimalItemsOnTheServer() throws Exception {
        Object animalItem = unsafe().allocateInstance(AnimalInventoryItem.class);

        GameServer.server = false;
        assertFalse(AnimalDropBroadcast.shouldForce(animalItem));

        GameServer.server = true;
        assertTrue(AnimalDropBroadcast.shouldForce(animalItem));
        assertFalse(AnimalDropBroadcast.shouldForce(new Object()));
        assertFalse(AnimalDropBroadcast.shouldForce(null));
    }

    private byte[] readClassBytes(String resourcePath) throws Exception {
        try (InputStream is = getClass().getClassLoader().getResourceAsStream(resourcePath)) {
            assertNotNull(is, resourcePath + " must be on the test classpath");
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

    private static void setField(Object target, String name, Object value) throws Exception {
        for (Class<?> c = target.getClass(); c != null; c = c.getSuperclass()) {
            try {
                Field field = c.getDeclaredField(name);
                field.setAccessible(true);
                field.set(target, value);
                return;
            } catch (NoSuchFieldException ignored) {
                // keep walking up
            }
        }
        throw new NoSuchFieldException(name);
    }

    private static IsoHutch coop() throws Exception {
        IsoHutch hutch = (IsoHutch) unsafe().allocateInstance(IsoHutch.class);
        hutch.animalInside = new HashMap<>();
        hutch.deadBodiesInside = new HashMap<>();
        HashMap<Integer, IsoHutch.NestBox> nests = new HashMap<>();
        nests.put(0, new IsoHutch.NestBox(0));
        nests.put(1, new IsoHutch.NestBox(1));
        setField(hutch, "nestBoxes", nests);
        return hutch;
    }

    private static IsoAnimal hen(int position) throws Exception {
        IsoAnimal hen = (IsoAnimal) unsafe().allocateInstance(IsoAnimal.class);
        AnimalData data = (AnimalData) unsafe().allocateInstance(AnimalData.class);
        data.setHutchPosition(position);
        data.setPreferredHutchPosition(position);
        setField(hen, "data", data);
        setField(hen, "health", 1.0F);
        hen.nestBox = -1;
        return hen;
    }

    private static AnimalPacket packet(int location, int hutchPosition) {
        AnimalPacket packet = new AnimalPacket();
        packet.location = (byte) location;
        packet.hutchPosition = (byte) hutchPosition;
        packet.hutchNestBox = -1;
        return packet;
    }

    private static Unsafe unsafe() throws Exception {
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return (Unsafe) field.get(null);
    }
}
