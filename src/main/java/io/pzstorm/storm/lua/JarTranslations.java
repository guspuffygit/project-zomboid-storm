package io.pzstorm.storm.lua;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.core.StormModLoader;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.regex.Pattern;
import org.json.JSONObject;
import zombie.core.Translator;

/**
 * Adds the strings in {@code translate/<language>/<name>.json} of every Storm mod jar to the game's
 * translations. {@code <name>} is a file name the game itself reads, such as {@code UI}. A string
 * the game or a mod already defines wins.
 */
public final class JarTranslations {

    private static final Pattern FORMAT_TOKEN = Pattern.compile("%%|%([1-9])");

    private JarTranslations() {}

    public static void apply() {
        try {
            Translator.BY_NAME.forEach(
                    (name, map) -> {
                        Map<String, String> ours = new HashMap<>();
                        Translator.forLanguageStack(
                                language -> ours.putAll(read(language.name(), name)));
                        add(map, ours);
                    });
        } catch (Throwable t) {
            LOGGER.error("Unable to add the translations in the Storm mod jars", t);
        }
    }

    private static Map<String, String> read(String language, String name) {
        Map<String, String> strings = new HashMap<>();
        for (JarFile jar : StormModLoader.getModJars()) {
            read(jar, language, name).forEach(strings::putIfAbsent);
        }
        return strings;
    }

    static Map<String, String> read(JarFile jar, String language, String name) {
        String path = "translate/" + language + "/" + name + ".json";
        JarEntry entry = jar.getJarEntry(path);
        if (entry == null) {
            return Map.of();
        }
        Map<String, String> strings = new HashMap<>();
        try (InputStream is = jar.getInputStream(entry)) {
            new JSONObject(new String(is.readAllBytes(), StandardCharsets.UTF_8))
                    .toMap()
                    .forEach((key, value) -> strings.put(key, format(value.toString())));
        } catch (IOException | RuntimeException e) {
            LOGGER.error("Unable to read {} from {}", path, jar.getName(), e);
        }
        return strings;
    }

    static void add(Map<String, String> strings, Map<String, String> ours) {
        ours.forEach(strings::putIfAbsent);
    }

    /** Turns {@code %1} into {@code %1$s}, as the game does for the files it reads. */
    static String format(String text) {
        return FORMAT_TOKEN
                .matcher(text)
                .replaceAll(m -> m.group(1) == null ? "%%" : "%" + m.group(1) + "\\$s");
    }
}
