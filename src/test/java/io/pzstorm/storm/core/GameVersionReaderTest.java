package io.pzstorm.storm.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.pzstorm.storm.UnitTest;
import org.junit.jupiter.api.Test;
import zombie.core.Core;
import zombie.core.GameVersion;

class GameVersionReaderTest implements UnitTest {

    @Test
    void theBytecodeGivesTheVersionTheGameReports() {
        GameVersion read = GameVersionReader.fromBytecode(getClass().getClassLoader());
        assertNotNull(read);
        GameVersion game = Core.getInstance().getGameVersion();
        assertEquals(game.getMajor(), read.getMajor());
        assertEquals(game.getMinor(), read.getMinor());
        assertEquals(game.getPatch(), read.getPatch());
        assertEquals(game.getSuffix(), read.getSuffix());
    }

    @Test
    void aLoaderWithoutTheGameGivesNothing() {
        assertNull(GameVersionReader.fromBytecode(new ClassLoader(null) {}));
    }
}
