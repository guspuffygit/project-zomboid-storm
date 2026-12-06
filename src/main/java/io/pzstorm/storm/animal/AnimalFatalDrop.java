package io.pzstorm.storm.animal;

/**
 * The call that first took an animal's health from above zero to zero or below.
 *
 * @param healthBefore health before the fatal call
 * @param healthAfter health the fatal call left behind
 * @param hunger hunger at the drop, before any later feeding step
 * @param thirst thirst at the drop, before any later watering step
 * @param geriatric whether the animal was geriatric at the drop
 * @param siteClass fully qualified class of the nearest caller, empty when none
 * @param path caller frames nearest first, {@code Class.method:line} joined by {@code " <- "}
 */
public record AnimalFatalDrop(
        float healthBefore,
        float healthAfter,
        float hunger,
        float thirst,
        boolean geriatric,
        String siteClass,
        String path) {

    /** The nearest caller frame, {@code SimpleClass.method} without the line number. */
    public String site() {
        int end = path.indexOf(" <- ");
        String first = end < 0 ? path : path.substring(0, end);
        int colon = first.lastIndexOf(':');
        return colon < 0 ? first : first.substring(0, colon);
    }

    /** Whether the drop happened inside {@code IsoAnimal.updateStatsAway} (meta catch-up). */
    public boolean duringMetaCatchUp() {
        return path.contains("IsoAnimal.updateStatsAway");
    }

    /** Whether a Lua call made the drop. */
    public boolean luaDriven() {
        return path.contains("Kahlua")
                || path.contains("LuaCaller")
                || path.contains("LuaManager")
                || path.contains("LuaJavaInvoker");
    }
}
