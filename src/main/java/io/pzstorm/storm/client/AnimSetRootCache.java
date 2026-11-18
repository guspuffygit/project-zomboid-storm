package io.pzstorm.storm.client;

import java.io.File;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Remembers which game and mod roots have a {@code media/AnimSets} folder.
 *
 * <p>Loading one animation set asks {@code ZomboidFileSystem.walkGameAndModFilesInternal} for every
 * state folder under every root, which is two folder probes per enabled mod per state. Almost no
 * mod ships animation sets, so one probe per root answers all of them. The cache is dropped when
 * the mod list reloads.
 */
public final class AnimSetRootCache {

    private static final String PREFIX = "media/AnimSets";
    private static final ConcurrentHashMap<String, Boolean> HAS_ANIM_SETS =
            new ConcurrentHashMap<>();

    private AnimSetRootCache() {}

    /** True when {@code relPath} lies under {@code media/AnimSets} and {@code root} has none. */
    public static boolean lacks(File root, String relPath) {
        try {
            if (root == null || relPath == null || !isUnderAnimSets(relPath)) {
                return false;
            }
            String spelling = relPath.substring(0, PREFIX.length());
            String key = root.getPath() + '|' + spelling;
            Boolean has = HAS_ANIM_SETS.get(key);
            if (has == null) {
                has = new File(root, spelling).isDirectory();
                HAS_ANIM_SETS.put(key, has);
            }
            return !has;
        } catch (Throwable t) {
            return false;
        }
    }

    public static void clear() {
        HAS_ANIM_SETS.clear();
    }

    static boolean isUnderAnimSets(String relPath) {
        int n = PREFIX.length();
        if (!relPath.regionMatches(true, 0, PREFIX, 0, n)) {
            return false;
        }
        if (relPath.length() == n) {
            return true;
        }
        char next = relPath.charAt(n);
        return next == '/' || next == '\\';
    }
}
