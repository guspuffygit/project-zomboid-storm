package io.pzstorm.storm.animal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import java.lang.reflect.Field;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.characters.animals.IsoAnimal;

class AnimalDeathCausesTest implements UnitTest {

    private static final float UNIT = 0.3F;

    private static IsoPlayer player;
    private static IsoZombie zombie;
    private static IsoAnimal bull;

    @BeforeAll
    static void characters() throws Exception {
        Unsafe unsafe = unsafe();
        player = (IsoPlayer) unsafe.allocateInstance(IsoPlayer.class);
        zombie = (IsoZombie) unsafe.allocateInstance(IsoZombie.class);
        bull = (IsoAnimal) unsafe.allocateInstance(IsoAnimal.class);
    }

    @Test
    void noDropIsUnknownEvenWithAStaleAttacker() {
        AnimalDeathCauses.Verdict verdict = AnimalDeathCauses.classify(null, null, player, UNIT);
        assertEquals(AnimalDeathCause.UNKNOWN, verdict.cause());
        assertNull(verdict.killer());
        assertNull(verdict.fatalDrop());
    }

    @Test
    void starvationBeatsAStaleBite() {
        AnimalFatalDrop drop =
                drop(
                        "zombie.characters.animals.datas.AnimalData",
                        "AnimalData.updateHealth:380 <- AnimalData.hourGrow:401",
                        0.95F,
                        0.1F,
                        false,
                        0.1F);
        AnimalDeathCauses.Verdict verdict = AnimalDeathCauses.classify(drop, null, zombie, UNIT);
        assertEquals(AnimalDeathCause.STARVATION, verdict.cause());
        assertNull(verdict.killer());
        assertSame(drop, verdict.fatalDrop());
    }

    @Test
    void thirstWhenOnlyThirstIsHigh() {
        assertEquals(
                AnimalDeathCause.THIRST,
                cause(
                        drop(
                                "zombie.characters.animals.datas.AnimalData",
                                "AnimalData.updateHealth:380",
                                0.5F,
                                0.9F,
                                false,
                                0.1F)));
    }

    @Test
    void hungerWinsTiesWhenBothAreHigh() {
        assertEquals(
                AnimalDeathCause.STARVATION,
                cause(
                        drop(
                                "zombie.characters.animals.datas.AnimalData",
                                "AnimalData.updateHealth:380",
                                0.9F,
                                0.9F,
                                false,
                                0.1F)));
    }

    @Test
    void geriatricDrainWithoutNeglectIsOldAge() {
        assertEquals(
                AnimalDeathCause.OLD_AGE,
                cause(
                        drop(
                                "zombie.characters.animals.datas.AnimalData",
                                "AnimalData.updateHealth:385",
                                0.2F,
                                0.2F,
                                true,
                                UNIT / 30.0F)));
    }

    @Test
    void stepSizeSplitsHungerFromAgeOnAnOldHungryAnimal() {
        AnimalFatalDrop hungerStep =
                drop(
                        "zombie.characters.animals.datas.AnimalData",
                        "AnimalData.updateHealth:380",
                        0.9F,
                        0.2F,
                        true,
                        UNIT / 3.0F);
        AnimalFatalDrop ageStep =
                drop(
                        "zombie.characters.animals.datas.AnimalData",
                        "AnimalData.updateHealth:385",
                        0.9F,
                        0.2F,
                        true,
                        UNIT / 30.0F);
        assertEquals(AnimalDeathCause.STARVATION, cause(hungerStep));
        assertEquals(AnimalDeathCause.OLD_AGE, cause(ageStep));
    }

    @Test
    void drainSitesMapDirectly() {
        assertEquals(
                AnimalDeathCause.NOT_MILKED,
                cause(site("zombie.characters.animals.datas.AnimalData", "AnimalData.updateMilk")));
        assertEquals(
                AnimalDeathCause.OLD_AGE,
                cause(site("zombie.characters.animals.datas.AnimalData", "AnimalData.checkOld")));
        assertEquals(
                AnimalDeathCause.DIRTY_COOP,
                cause(site("zombie.iso.objects.IsoHutch", "IsoHutch.updateAnimalHealthInside")));
        assertEquals(
                AnimalDeathCause.FIRE,
                cause(
                        site(
                                "zombie.characters.IsoGameCharacter",
                                "IsoGameCharacter.ReduceHealthWhenBurning")));
        assertEquals(
                AnimalDeathCause.VEHICLE_CRASH,
                cause(site("zombie.characters.animals.IsoAnimal", "IsoAnimal.carCrash")));
        assertEquals(
                AnimalDeathCause.DIED_AT_BIRTH,
                cause(site("zombie.characters.animals.IsoAnimal", "IsoAnimal.addBaby")));
        assertEquals(
                AnimalDeathCause.LOADED_DEAD,
                cause(site("zombie.characters.animals.IsoAnimal", "IsoAnimal.load")));
        assertEquals(
                AnimalDeathCause.CORPSE_REMATERIALIZED,
                cause(site("zombie.characters.animals.IsoAnimal", "IsoAnimal.copyFrom")));
        assertEquals(
                AnimalDeathCause.CORPSE_REMATERIALIZED,
                cause(
                        site(
                                "zombie.inventory.InventoryItem",
                                "InventoryItem.createDefaultDeadBody")));
        assertEquals(
                AnimalDeathCause.CORPSE_REMATERIALIZED,
                cause(site("zombie.vehicles.BaseVehicle", "BaseVehicle.addAnimalInTrailer")));
        assertEquals(
                AnimalDeathCause.SPAWNED_DEAD,
                cause(
                        site(
                                "zombie.randomizedWorld.randomizedRanch.RandomizedRanchBase",
                                "RandomizedRanchBase.randomizeRanch")));
        assertEquals(
                AnimalDeathCause.SPAWNED_DEAD,
                cause(
                        site(
                                "zombie.randomizedWorld.randomizedVehicleStory.RVSRoadKill",
                                "RVSRoadKill.randomizeVehicleStory")));
        assertEquals(
                AnimalDeathCause.WILD_WOUNDED,
                cause(
                        site(
                                "zombie.characters.animals.behavior.BaseAnimalBehavior",
                                "BaseAnimalBehavior.wildAndHurt")));
    }

    @Test
    void predatorInsideTheHutchIsMetaPredator() {
        AnimalFatalDrop drop =
                site(
                        "zombie.characters.animals.IsoAnimal",
                        "IsoAnimal.checkKilledByMetaPredator:1755 <- IsoHutch.updateAnimalInside:420");
        AnimalDeathCauses.Verdict verdict = AnimalDeathCauses.classify(drop, null, player, UNIT);
        assertEquals(AnimalDeathCause.META_PREDATOR, verdict.cause());
        assertNull(verdict.killer());
    }

    @Test
    void predatorOutsideTheHutchIsMetaPredatorNotAHit() {
        AnimalFatalDrop drop =
                site(
                        "zombie.characters.animals.IsoAnimal",
                        "IsoAnimal.hitConsequences:1142 <- IsoAnimal.checkKilledByMetaPredator:1784"
                                + " <- IsoAnimal.updateStatsAway:1728");
        assertEquals(AnimalDeathCause.META_PREDATOR, cause(drop));
        assertTrue(drop.duringMetaCatchUp());
    }

    @Test
    void weaponHitNamesTheAttacker() {
        AnimalFatalDrop drop =
                site(
                        "zombie.characters.animals.IsoAnimal",
                        "IsoAnimal.hitConsequences:1142 <- IsoGameCharacter.Hit:6142");
        AnimalDeathCauses.Verdict byPlayer = AnimalDeathCauses.classify(drop, null, player, UNIT);
        assertEquals(AnimalDeathCause.PLAYER, byPlayer.cause());
        assertSame(player, byPlayer.killer());

        AnimalDeathCauses.Verdict byZombie = AnimalDeathCauses.classify(drop, null, zombie, UNIT);
        assertEquals(AnimalDeathCause.ZOMBIE, byZombie.cause());
        assertSame(zombie, byZombie.killer());

        AnimalDeathCauses.Verdict nobody = AnimalDeathCauses.classify(drop, null, null, UNIT);
        assertEquals(AnimalDeathCause.UNKNOWN, nobody.cause());
    }

    @Test
    void animalTestedBeforePlayerBecauseAnimalsArePlayers() {
        AnimalFatalDrop drop =
                site("zombie.characters.IsoGameCharacter", "IsoGameCharacter.Kill:14856");
        AnimalDeathCauses.Verdict verdict = AnimalDeathCauses.classify(drop, null, bull, UNIT);
        assertEquals(AnimalDeathCause.ANIMAL, verdict.cause());
        assertSame(bull, verdict.killer());
    }

    @Test
    void animalFightUsesTheNamedOpponentOverAStalePlayer() {
        AnimalFatalDrop drop =
                site(
                        "zombie.characters.animals.IsoAnimal",
                        "IsoAnimal.HitByAnimal:835 <- AnimalAttackState.execute:90");
        AnimalDeathCauses.Verdict verdict = AnimalDeathCauses.classify(drop, bull, player, UNIT);
        assertEquals(AnimalDeathCause.ANIMAL, verdict.cause());
        assertSame(bull, verdict.killer());
    }

    @Test
    void vehicleHitNamesTheDriver() {
        AnimalFatalDrop drop =
                site(
                        "zombie.network.fields.hit.VehicleDamage",
                        "VehicleDamage.process:56 <- VehicleHitAnimalPacket.process:40");
        AnimalDeathCauses.Verdict verdict = AnimalDeathCauses.classify(drop, null, player, UNIT);
        assertEquals(AnimalDeathCause.VEHICLE, verdict.cause());
        assertSame(player, verdict.killer());
    }

    @Test
    void luaKillWithoutANamedKillerIsLuaScript() {
        AnimalFatalDrop drop =
                site(
                        "se.krka.kahlua.integration.expose.caller.MethodCaller",
                        "MethodCaller.call:62 <- LuaJavaInvoker.call:199 <- KahluaThread.callJava:183");
        AnimalDeathCauses.Verdict verdict = AnimalDeathCauses.classify(drop, null, zombie, UNIT);
        assertEquals(AnimalDeathCause.LUA_SCRIPT, verdict.cause());
        assertNull(verdict.killer());
    }

    @Test
    void luaSlaughterWithANamedKillerIsAPlayerKill() {
        AnimalFatalDrop drop =
                site(
                        "se.krka.kahlua.integration.expose.caller.MethodCaller",
                        "MethodCaller.call:62 <- LuaJavaInvoker.call:199 <- KahluaThread.callJava:183");
        AnimalDeathCauses.Verdict verdict = AnimalDeathCauses.classify(drop, player, null, UNIT);
        assertEquals(AnimalDeathCause.PLAYER, verdict.cause());
        assertSame(player, verdict.killer());
    }

    @Test
    void unknownSiteIsUnknown() {
        AnimalDeathCauses.Verdict verdict =
                AnimalDeathCauses.classify(
                        site("com.example.SomeMod", "SomeMod.cull:10"), null, player, UNIT);
        assertEquals(AnimalDeathCause.UNKNOWN, verdict.cause());
        assertNull(verdict.killer());
    }

    @Test
    void siteStripsTheLineNumber() {
        AnimalFatalDrop drop =
                site("zombie.characters.animals.IsoAnimal", "IsoAnimal.load:1471 <- X.y:1");
        assertEquals("IsoAnimal.load", drop.site());
        assertFalse(drop.duringMetaCatchUp());
        assertFalse(drop.luaDriven());
    }

    private static AnimalDeathCause cause(AnimalFatalDrop drop) {
        return AnimalDeathCauses.classify(drop, null, null, UNIT).cause();
    }

    private static AnimalFatalDrop site(String siteClass, String path) {
        return new AnimalFatalDrop(0.5F, 0.0F, 0.1F, 0.1F, false, siteClass, path);
    }

    private static AnimalFatalDrop drop(
            String siteClass,
            String path,
            float hunger,
            float thirst,
            boolean geriatric,
            float step) {
        return new AnimalFatalDrop(
                step / 2.0F, -step / 2.0F, hunger, thirst, geriatric, siteClass, path);
    }

    private static Unsafe unsafe() throws Exception {
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return (Unsafe) field.get(null);
    }
}
