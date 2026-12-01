package io.pzstorm.launcher;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.stream.Stream;

/**
 * Downloaded mod builds on disk.
 *
 * <ul>
 *   <li>{@code files/<sha256>} holds every downloaded file once.
 *   <li>{@code builds/<id>/<pz>_<platform>.json} records the newest complete build.
 *   <li>{@code sets/<hash>/<id>/} is the folder a game reads, assembled from the other two. Its
 *       name covers its content, so a running game's set is never rewritten.
 * </ul>
 */
final class ModBuildStore {

    /** A set that a game may still be reading is never this old. */
    private static final Duration SET_MAX_AGE = Duration.ofDays(7);

    /** Another launcher may still be downloading the build a younger file belongs to. */
    private static final Duration ORPHAN_FILE_MIN_AGE = Duration.ofDays(1);

    interface Fetcher {
        /** Writes exactly the named file's bytes into {@code target}, or throws. */
        void fetch(ModBuild.FileEntry file, Path target) throws IOException, InterruptedException;
    }

    private final Path root;

    ModBuildStore(Path root) {
        this.root = root;
    }

    boolean isEmpty() {
        return !Files.isDirectory(root.resolve("builds"));
    }

    /** The highest intact downloaded build that suits the player, or null. */
    ModBuild best(String modId, ModBuild.Target target) {
        Path dir = root.resolve("builds").resolve(modId);
        if (!Files.isDirectory(dir)) {
            return null;
        }
        ModBuild best = null;
        for (Path record : list(dir)) {
            ModBuild build = readRecord(modId, record);
            if (build == null || !build.suits(target)) {
                continue;
            }
            if (best != null && !CdnUpdate.isNewer(build.version(), best.version())) {
                continue;
            }
            if (isComplete(build)) {
                best = build;
            } else {
                Log.warn(
                        "The downloaded build "
                                + build.version()
                                + " of "
                                + modId
                                + " is incomplete or damaged and is not used.");
            }
        }
        return best;
    }

    /** Fetches the files the store lacks, checks they form the mod, then records the build. */
    void download(String modId, ModBuild build, Fetcher fetcher)
            throws IOException, InterruptedException {
        Files.createDirectories(filesDir());
        for (ModBuild.FileEntry file : build.files()) {
            if (isIntact(file)) {
                continue;
            }
            Path tmp = Files.createTempFile(filesDir(), ".download-", ".tmp");
            try {
                fetcher.fetch(file, tmp);
                String actual = Sha256.of(tmp);
                if (!actual.equals(file.sha256())) {
                    throw new IOException(
                            file.path() + " has hash " + actual + ", expected " + file.sha256());
                }
                replace(tmp, stored(file));
            } finally {
                Files.deleteIfExists(tmp);
            }
        }
        check(modId, build);
        Path dir = Files.createDirectories(root.resolve("builds").resolve(modId));
        Path tmp = Files.createTempFile(dir, ".record-", ".tmp");
        try {
            Files.writeString(tmp, ModBuild.write(modId, build), StandardCharsets.UTF_8);
            replace(tmp, dir.resolve(build.pzVersion() + "_" + build.platform() + ".json"));
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    /** The folder to pass to the game, holding exactly the given builds. */
    Path assemble(SortedMap<String, ModBuild> builds, String pzVersion) throws IOException {
        Path set = root.resolve("sets").resolve(setName(builds));
        if (Files.isDirectory(set) && !isExactly(set, builds)) {
            LauncherStage.deleteRecursively(set);
        }
        if (!Files.isDirectory(set)) {
            Files.createDirectories(set.getParent());
            Path tmp = Files.createTempDirectory(set.getParent(), ".tmp-");
            try {
                for (Map.Entry<String, ModBuild> entry : builds.entrySet()) {
                    assembleMod(tmp, entry.getKey(), entry.getValue(), pzVersion);
                }
                LauncherStage.move(tmp, set);
            } catch (IOException e) {
                LauncherStage.deleteRecursively(tmp);
                if (!Files.isDirectory(set)) {
                    throw e;
                }
            }
        }
        if (!isExactly(set, builds)) {
            throw new IOException("Could not rebuild " + set);
        }
        Files.setLastModifiedTime(set, FileTime.from(Instant.now()));
        return set;
    }

    /** Removes sets no game has used for a while and files no recorded build names. */
    void sweep(Path currentSet) {
        for (Path set : list(root.resolve("sets"))) {
            if (!set.equals(currentSet) && olderThan(set, SET_MAX_AGE)) {
                LauncherStage.deleteRecursively(set);
            }
        }
        Set<String> referenced = new HashSet<>();
        for (Path dir : list(root.resolve("builds"))) {
            for (Path record : list(dir)) {
                ModBuild build = readRecord(dir.getFileName().toString(), record);
                if (build != null) {
                    build.files().forEach(file -> referenced.add(file.sha256()));
                }
            }
        }
        for (Path file : list(filesDir())) {
            if (!referenced.contains(file.getFileName().toString())
                    && olderThan(file, ORPHAN_FILE_MIN_AGE)) {
                try {
                    Files.deleteIfExists(file);
                } catch (IOException ignored) {
                    // a later sweep gets it
                }
            }
        }
    }

    private void check(String modId, ModBuild build) throws IOException {
        Path sets = Files.createDirectories(root.resolve("sets"));
        Path tmp = Files.createTempDirectory(sets, ".check-");
        try {
            assembleMod(tmp, modId, build, build.pzVersion());
        } finally {
            LauncherStage.deleteRecursively(tmp);
        }
    }

    private void assembleMod(Path setDir, String modId, ModBuild build, String pzVersion)
            throws IOException {
        Path modDir = setDir.resolve(modId);
        Files.createDirectories(modDir.resolve("common"));
        for (ModBuild.FileEntry file : build.files()) {
            Path target = modDir.resolve(file.path()).normalize();
            if (!target.startsWith(modDir)) {
                throw new IOException(file.path() + " leaves the mod folder");
            }
            Files.createDirectories(target.getParent());
            Files.copy(stored(file), target);
        }
        ModCopy copy = ModCopy.read(modDir, pzVersion);
        if (copy == null
                || !copy.hasJar()
                || !modId.equals(copy.id())
                || !build.version().equals(copy.version())) {
            throw new IOException(
                    "The files of " + modId + " " + build.version() + " are not that mod: " + copy);
        }
    }

    private static boolean isExactly(Path set, Map<String, ModBuild> builds) throws IOException {
        int expected = 0;
        for (Map.Entry<String, ModBuild> entry : builds.entrySet()) {
            Path modDir = set.resolve(entry.getKey());
            for (ModBuild.FileEntry file : entry.getValue().files()) {
                if (!matches(modDir.resolve(file.path()), file)) {
                    return false;
                }
                expected++;
            }
        }
        try (Stream<Path> tree = Files.walk(set)) {
            return tree.filter(path -> !Files.isDirectory(path)).count() == expected;
        }
    }

    private static String setName(SortedMap<String, ModBuild> builds) {
        StringBuilder content = new StringBuilder();
        builds.forEach(
                (id, build) ->
                        content.append(id).append(' ').append(build.contentHash()).append('\n'));
        return Sha256.of(content.toString().getBytes(StandardCharsets.UTF_8)).substring(0, 16);
    }

    private boolean isComplete(ModBuild build) {
        return build.files().stream().allMatch(this::isIntact);
    }

    private boolean isIntact(ModBuild.FileEntry file) {
        return matches(stored(file), file);
    }

    private static boolean matches(Path path, ModBuild.FileEntry file) {
        try {
            return Files.isRegularFile(path)
                    && Files.size(path) == file.size()
                    && Sha256.of(path).equals(file.sha256());
        } catch (IOException e) {
            return false;
        }
    }

    private static ModBuild readRecord(String modId, Path record) {
        if (!record.getFileName().toString().endsWith(".json")) {
            return null;
        }
        try {
            List<ModBuild> builds =
                    ModBuild.parse(modId, Files.readString(record, StandardCharsets.UTF_8));
            return builds.size() == 1 ? builds.get(0) : null;
        } catch (IOException | RuntimeException e) {
            Log.warn("Could not read " + record + ": " + e);
            return null;
        }
    }

    private static void replace(Path from, Path to) throws IOException {
        Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
    }

    private static boolean olderThan(Path path, Duration age) {
        try {
            return Files.getLastModifiedTime(path).toInstant().isBefore(Instant.now().minus(age));
        } catch (IOException e) {
            return false;
        }
    }

    private static List<Path> list(Path dir) {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> entries = Files.list(dir)) {
            return new ArrayList<>(entries.sorted().toList());
        } catch (IOException e) {
            return List.of();
        }
    }

    private Path filesDir() {
        return root.resolve("files");
    }

    private Path stored(ModBuild.FileEntry file) {
        return filesDir().resolve(file.sha256());
    }
}
