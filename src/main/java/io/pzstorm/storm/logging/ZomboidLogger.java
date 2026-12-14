package io.pzstorm.storm.logging;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.debug.DebugType;
import zombie.debug.LogSeverity;

/**
 * Mirrors every line vanilla's {@code DebugLog} writes to its log file into Storm's {@code
 * storm/debug.log}, under the {@code Zomboid} logger, and hands the raw message to listeners.
 */
public class ZomboidLogger {
    public static final Logger LOGGER = LoggerFactory.getLogger("Zomboid");

    private static final List<BiConsumer<LogSeverity, String>> LISTENERS =
            new CopyOnWriteArrayList<>();

    /**
     * Observe every line vanilla's DebugLog echoes to its log files, on the thread that logged it.
     * Listeners must return fast and never log through DebugLog themselves.
     */
    public static void addListener(BiConsumer<LogSeverity, String> listener) {
        LISTENERS.add(listener);
    }

    /**
     * @param toFile whether vanilla writes this line to its own log file; lines it filters out
     *     still reach listeners but stay out of {@code debug.log}
     */
    public static void log(
            @Nullable DebugType debugType,
            @Nullable LogSeverity logSeverity,
            @Nullable String rawMessage,
            boolean toFile) {
        String message = String.valueOf(rawMessage);
        if (toFile) {
            String line = format(debugType, message);
            switch (logSeverity) {
                case LogSeverity.Error -> LOGGER.error(line);
                case LogSeverity.Warning -> LOGGER.warn(line);
                case LogSeverity.General -> LOGGER.info(line);
                case LogSeverity.Debug, LogSeverity.Trace, LogSeverity.Noise -> LOGGER.debug(line);
                case null, default -> LOGGER.info(line);
            }
        }
        for (BiConsumer<LogSeverity, String> listener : LISTENERS) {
            try {
                listener.accept(logSeverity, message);
            } catch (Throwable ignored) {
                // a diagnostic listener must never break the game's own logging
            }
        }
    }

    /**
     * Renders {@code Type[.sub]> message}, stripping the {@code ^sub$} prefix the way vanilla does.
     */
    static String format(@Nullable DebugType debugType, String message) {
        String type = debugType == null ? DebugType.General.toString() : debugType.toString();
        if (message.startsWith("^")) {
            int close = message.indexOf('$');
            if (close > 1) {
                type = type + "." + message.substring(1, close);
                message = message.substring(close + 1);
            }
        }
        return type + "> " + message;
    }
}
