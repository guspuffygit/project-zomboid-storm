package io.pzstorm.storm.core;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StormClassLoaderLibrariesTest {

    @TempDir Path dir;

    @Test
    void shouldServeLibraryResourcesOnlyAfterTheyAreAdded() throws IOException {
        Path first = jar("first.jar", "lib/one.txt", "one");
        Path second = jar("second.jar", "lib/two.txt", "two");
        StormClassLoader loader = new StormClassLoader(new URL[0]);

        Assertions.assertNull(loader.getResource("lib/one.txt"));
        Assertions.assertNull(loader.getResourceAsStream("lib/one.txt"));

        loader.addLibraries(first.toUri().toURL());
        loader.addLibraries(second.toUri().toURL());

        Assertions.assertNotNull(loader.getResource("lib/one.txt"));
        Assertions.assertNotNull(loader.findResource("lib/two.txt"));
        try (InputStream one = loader.getResourceAsStream("lib/one.txt");
                InputStream two = loader.getResourceAsStream("lib/two.txt")) {
            Assertions.assertEquals("one", new String(one.readAllBytes(), StandardCharsets.UTF_8));
            Assertions.assertEquals("two", new String(two.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private Path jar(String name, String entry, String content) throws IOException {
        Path path = dir.resolve(name);
        try (OutputStream out = Files.newOutputStream(path);
                JarOutputStream jar = new JarOutputStream(out)) {
            jar.putNextEntry(new JarEntry(entry));
            jar.write(content.getBytes(StandardCharsets.UTF_8));
            jar.closeEntry();
        }
        return path;
    }
}
