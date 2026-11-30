package io.pzstorm.storm.lua;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import zombie.core.Translator;

class JarTranslationsTest implements UnitTest {

    private static final String ADDED = "UI_JarTranslationsTest_added";
    private static final String TAKEN = "UI_JarTranslationsTest_taken";

    @TempDir Path dir;

    @AfterEach
    void clear() {
        Translator.BY_NAME.get("UI").keySet().removeIf(k -> k.startsWith("UI_JarTranslationsTest"));
    }

    @Test
    void readsTheStringsInTheJar() throws IOException {
        try (JarFile jar = jar("translate/EN/UI.json", "{\"" + ADDED + "\": \"%1 frames\"}")) {
            assertEquals(Map.of(ADDED, "%1$s frames"), JarTranslations.read(jar, "EN", "UI"));
        }
    }

    @Test
    void aFileTheJarLacksIsEmpty() throws IOException {
        try (JarFile jar = jar("translate/EN/UI.json", "{}")) {
            assertTrue(JarTranslations.read(jar, "EN", "NoSuchFile").isEmpty());
            assertTrue(JarTranslations.read(jar, "XX", "UI").isEmpty());
        }
    }

    @Test
    void aBrokenFileIsEmpty() throws IOException {
        try (JarFile jar = jar("translate/EN/UI.json", "{")) {
            assertTrue(JarTranslations.read(jar, "EN", "UI").isEmpty());
        }
    }

    @Test
    void addsMissingStringsAndKeepsTheOnesAlreadyThere() {
        Map<String, String> ui = Translator.BY_NAME.get("UI");
        ui.put(TAKEN, "from a mod");
        JarTranslations.add(ui, Map.of(TAKEN, "from the jar", ADDED, "from the jar"));
        assertEquals("from a mod", ui.get(TAKEN));
        assertEquals("from the jar", ui.get(ADDED));
    }

    @Test
    void formatsPlaceholdersAsTheGameDoes() {
        assertEquals("%1$s of %2$s, 50%%", JarTranslations.format("%1 of %2, 50%%"));
    }

    private JarFile jar(String path, String text) throws IOException {
        Path file = dir.resolve("mod.jar");
        try (OutputStream out = Files.newOutputStream(file);
                JarOutputStream jar = new JarOutputStream(out)) {
            jar.putNextEntry(new JarEntry(path));
            jar.write(text.getBytes(StandardCharsets.UTF_8));
            jar.closeEntry();
        }
        return new JarFile(file.toFile());
    }
}
