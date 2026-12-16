package io.pzstorm.storm.core;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StormClassLoaderCodeSourceTest {

    private static final String SAMPLE = "io.pzstorm.storm.core.CodeSourceSample";
    private static final String SAMPLE_FILE = SAMPLE.replace('.', '/') + ".class";

    @TempDir Path dir;

    @Test
    void shouldResolveJarLocationFromJarResource() throws IOException {
        URL resource =
                URI.create("jar:file:/C:/game%20dir/projectzomboid.jar!/zombie/core/Core.class")
                        .toURL();

        URL location = StormClassLoader.codeSourceLocation(resource, "zombie/core/Core.class");

        Assertions.assertEquals(
                "file:/C:/game%20dir/projectzomboid.jar", location.toExternalForm());
    }

    @Test
    void shouldResolveDirectoryLocationFromFileResource() throws IOException {
        URL resource = URI.create("file:/opt/pz/java/zombie/core/Core.class").toURL();

        URL location = StormClassLoader.codeSourceLocation(resource, "zombie/core/Core.class");

        Assertions.assertEquals("file:/opt/pz/java/", location.toExternalForm());
    }

    @Test
    void shouldReturnNullForUnknownResourceShapes() throws IOException {
        Assertions.assertNull(
                StormClassLoader.codeSourceLocation(
                        URI.create("jrt:/java.base/java/lang/Object.class").toURL(),
                        "java/lang/Object.class"));
        Assertions.assertNull(
                StormClassLoader.codeSourceLocation(
                        URI.create("file:/opt/pz/java/Other.class").toURL(),
                        "zombie/core/Core.class"));
    }

    @Test
    void shouldDefineClassesWithTheJarTheyCameFrom() throws Exception {
        Path jar = dir.resolve("sample.jar");
        try (OutputStream out = Files.newOutputStream(jar);
                JarOutputStream jarOut = new JarOutputStream(out);
                InputStream classBytes =
                        getClass().getClassLoader().getResourceAsStream(SAMPLE_FILE)) {
            jarOut.putNextEntry(new JarEntry(SAMPLE_FILE));
            classBytes.transferTo(jarOut);
            jarOut.closeEntry();
        }
        StormClassLoader loader = new StormClassLoader(new URL[0]);
        loader.setModResourceLoader(
                new URLClassLoader(new URL[] {jar.toUri().toURL()}, (ClassLoader) null));

        Class<?> sample = loader.loadClass(SAMPLE);

        Assertions.assertSame(loader, sample.getClassLoader());
        URL location = sample.getProtectionDomain().getCodeSource().getLocation();
        Assertions.assertEquals(jar.toRealPath(), Path.of(location.toURI()).toRealPath());
    }
}
