package io.pzstorm.launcher;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * One published build of a mod, for one PZ version and one platform. The CDN manifest and the
 * launcher's record of a downloaded build share this JSON form. It names files by hash and carries
 * no URLs, so a manifest can only ever point inside its own mod's folder.
 */
record ModBuild(
        String version, String pzVersion, String minStorm, String platform, List<FileEntry> files) {

    static final String ANY_PLATFORM = "any";

    private static final int MAX_FILES = 2000;
    private static final long MAX_BUILD_BYTES = 512L * 1024 * 1024;

    private static final Pattern MOD_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,99}");
    private static final Pattern PLATFORM = Pattern.compile("[a-z0-9]+(?:-[a-z0-9]+)?");
    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern PATH =
            Pattern.compile(
                    "[A-Za-z0-9_-][A-Za-z0-9 ._+()-]{0,99}"
                            + "(?:/[A-Za-z0-9_-][A-Za-z0-9 ._+()-]{0,99}){0,9}");

    record FileEntry(String path, String sha256, long size) {}

    /** The player's setup that a build has to suit. */
    record Target(String pzVersion, String stormVersion, String platform) {}

    static boolean isModId(String id) {
        return id != null && MOD_ID.matcher(id).matches();
    }

    boolean suits(Target target) {
        return pzVersion.equals(target.pzVersion())
                && (platform.equals(ANY_PLATFORM) || platform.equals(target.platform()))
                && !CdnUpdate.isNewer(minStorm, target.stormVersion());
    }

    /** Changes whenever any byte the game would load changes. */
    String contentHash() {
        StringBuilder content = new StringBuilder(version);
        for (FileEntry file : files) {
            content.append('\n').append(file.sha256()).append(' ').append(file.path());
        }
        return Sha256.of(content.toString().getBytes(StandardCharsets.UTF_8));
    }

    static String write(String modId, ModBuild build) {
        List<Object> files = new ArrayList<>();
        for (FileEntry file : build.files()) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("path", file.path());
            entry.put("sha256", file.sha256());
            entry.put("size", file.size());
            files.add(entry);
        }
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("version", build.version());
        json.put("pz", build.pzVersion());
        json.put("minStorm", build.minStorm());
        json.put("platform", build.platform());
        json.put("files", files);
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("id", modId);
        root.put("builds", List.of(json));
        return Json.write(root);
    }

    /**
     * Throws when the document is not this mod's manifest. A build that fails validation is dropped
     * on its own.
     */
    static List<ModBuild> parse(String modId, String json) {
        Map<String, Object> root = Json.parseObject(json);
        if (!modId.equals(root.get("id"))) {
            throw new IllegalArgumentException(
                    "the manifest is for '" + root.get("id") + "', not '" + modId + "'");
        }
        if (!(root.get("builds") instanceof List<?> entries)) {
            throw new IllegalArgumentException("the manifest lists no builds");
        }
        List<ModBuild> builds = new ArrayList<>();
        for (Object entry : entries) {
            try {
                builds.add(parseBuild(entry));
            } catch (IllegalArgumentException e) {
                Log.warn("Ignoring a published build of " + modId + ": " + e.getMessage());
            }
        }
        return builds;
    }

    private static ModBuild parseBuild(Object value) {
        Map<?, ?> json = object(value, "build");
        String version = string(json, "version");
        require(ModCopy.isVersion(version), "bad version " + version);
        String pzVersion = string(json, "pz");
        require(ModCopy.isVersion(pzVersion), "bad PZ version " + pzVersion);
        String minStorm = string(json, "minStorm");
        require(ModCopy.isVersion(minStorm), "bad Storm version " + minStorm);
        String platform = string(json, "platform");
        require(PLATFORM.matcher(platform).matches(), "bad platform " + platform);
        require(json.get("files") instanceof List<?>, "no files");
        List<?> entries = (List<?>) json.get("files");
        require(!entries.isEmpty() && entries.size() <= MAX_FILES, "bad file count");

        List<FileEntry> files = new ArrayList<>();
        Set<String> paths = new HashSet<>();
        long total = 0;
        for (Object entry : entries) {
            FileEntry file = parseFile(entry);
            require(
                    paths.add(file.path().toLowerCase(Locale.ROOT)),
                    "duplicate path " + file.path());
            total += file.size();
            require(total <= MAX_BUILD_BYTES, "too large");
            files.add(file);
        }
        return new ModBuild(version, pzVersion, minStorm, platform, List.copyOf(files));
    }

    private static FileEntry parseFile(Object value) {
        Map<?, ?> json = object(value, "file");
        String path = string(json, "path");
        require(PATH.matcher(path).matches(), "bad path " + path);
        String sha256 = string(json, "sha256");
        require(SHA256.matcher(sha256).matches(), "bad hash for " + path);
        require(
                json.get("size") instanceof Long size && size >= 0 && size <= MAX_BUILD_BYTES,
                "bad size for " + path);
        return new FileEntry(path, sha256, (Long) json.get("size"));
    }

    private static Map<?, ?> object(Object value, String what) {
        require(value instanceof Map<?, ?>, "bad " + what);
        return (Map<?, ?>) value;
    }

    private static String string(Map<?, ?> json, String key) {
        require(json.get(key) instanceof String, "no " + key);
        return (String) json.get(key);
    }

    private static void require(boolean condition, String problem) {
        if (!condition) {
            throw new IllegalArgumentException(problem);
        }
    }
}
