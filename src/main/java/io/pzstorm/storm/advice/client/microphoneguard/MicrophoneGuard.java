package io.pzstorm.storm.advice.client.microphoneguard;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.jna.pulse.PulseSources;
import java.util.function.Supplier;

/**
 * Decides whether FMOD's recording calls are safe in this process.
 *
 * <p>FMOD lists the recording devices once, while it starts. If the audio server names a default
 * source that it does not list, FMOD keeps an entry with a null name, and the first recording call
 * of any kind copies that name and kills the process with a SIGSEGV. The state cannot be repaired
 * afterwards, so the answer holds until the game exits.
 */
public final class MicrophoneGuard {

    private static final MicrophoneGuard INSTANCE = new MicrophoneGuard(PulseSources::query);

    private final Supplier<PulseSources> query;

    private String missingSource;

    private Boolean blocked;

    MicrophoneGuard(Supplier<PulseSources> query) {
        this.query = query;
    }

    public static void onAudioStart() {
        if (isLinux()) {
            INSTANCE.check();
        }
    }

    public static boolean isRecordingBlocked() {
        return isLinux() && INSTANCE.decide();
    }

    private static boolean isLinux() {
        return System.getProperty("os.name", "").startsWith("Linux");
    }

    synchronized void check() {
        try {
            PulseSources sources = query.get();
            if (sources.isDefaultMissing()) {
                missingSource = sources.defaultSource();
            }
        } catch (Throwable t) {
            LOGGER.debug("Microphone check skipped: {}", t.toString());
        }
    }

    /**
     * Checks a second time on the first recording call, because a source can vanish between the
     * check before FMOD starts and FMOD's own listing.
     */
    synchronized boolean decide() {
        if (blocked == null) {
            if (missingSource == null) {
                check();
            }
            blocked = missingSource != null;
            if (blocked) {
                LOGGER.warn(
                        "The default microphone '{}' is not connected, which crashes the game's"
                                + " audio library. Storm turned the microphone off for this run."
                                + " You can still hear other players. To talk, connect that"
                                + " microphone or choose another default input in the system sound"
                                + " settings, then restart the game.",
                        missingSource);
            }
        }
        return blocked;
    }
}
