package io.pzstorm.storm.advice.soundstream;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import fmod.fmod.FMODManager;
import fmod.javafmod;
import io.pzstorm.storm.event.core.SubscribeEvent;
import io.pzstorm.storm.event.lua.OnTickEvenPausedEvent;
import java.io.File;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.LinkedBlockingQueue;
import zombie.GameWindow;
import zombie.ZomboidFileSystem;

/**
 * Keeps the first play of a file sound from decoding the whole file on the game thread.
 *
 * <p>Vanilla {@code FMODManager.loadSound} creates an FMOD sample, which reads and decodes the
 * entire file before it returns, and caches the decoded sample for the rest of the session. A 3.5
 * MB ogg costs about 345 ms of game thread and about 40 MB of memory.
 *
 * <p>{@code FMODSoundEmitter.addSound} calls this class instead. A file under {@link #SMALL_BYTES}
 * loads as vanilla. A larger file whose sample is not cached yet plays from an FMOD stream, which
 * opens in a few milliseconds and decodes while it plays. A stream serves one channel, so each play
 * gets its own and {@link #sweep()} releases it once its channel stops. A file under {@link
 * #MUSIC_BYTES} is also decoded into the vanilla sample cache on a worker thread, so later plays of
 * it take the cached sample. A file at or over {@link #MUSIC_BYTES} always streams.
 *
 * <p>The emitter hooks and the sweep run on the game thread. A call from any other thread, a stream
 * that fails to open and any throwable fall back to the vanilla load. {@link #setEnabled(boolean)}
 * and {@link #stats()} are reachable through Java eval.
 */
public final class StormSoundStreams {

    static final long SMALL_BYTES = 128L * 1024L;
    static final long MUSIC_BYTES = 1024L * 1024L;

    private static final long FMOD_3D = 16L;
    private static final long FMOD_CREATESTREAM = 128L;

    private static final HashMap<String, Long> FILE_BYTES = new HashMap<>();
    private static final HashMap<String, Boolean> DECODING = new HashMap<>();
    private static final LinkedBlockingQueue<String> TO_DECODE = new LinkedBlockingQueue<>();
    private static final ConcurrentLinkedQueue<Decoded> DECODED = new ConcurrentLinkedQueue<>();

    private static long[] channels = new long[32];
    private static long[] sounds = new long[32];
    private static int playing;
    private static long openStream;

    private static Map<String, Long> sampleCache;
    private static Thread decoder;
    private static volatile boolean enabled = true;
    private static volatile boolean disabled;

    private static long streamPlays;
    private static long streamsReleased;
    private static long samplesDecoded;
    private static long vanillaLoads;
    private static long probesSkipped;

    private record Decoded(String path, long sound) {}

    private StormSoundStreams() {}

    /** Substitute for {@code FMODManager.loadSound(String)} in {@code addSound}. */
    public static long loadSound(FMODManager manager, String file) {
        openStream = 0L;
        if (disabled || !enabled || Thread.currentThread() != GameWindow.gameThread) {
            return manager.loadSound(file);
        }
        try {
            long stream = openStream(file);
            if (stream != 0L) {
                openStream = stream;
                return stream;
            }
        } catch (Throwable t) {
            latchOff(t);
        }
        vanillaLoads++;
        return manager.loadSound(file);
    }

    /**
     * Substitute for {@code FMODManager.loadSound(String)} in {@code GameSounds.getOrCreateSound},
     * which loads a file only to learn whether it is a sound. A large file that exists counts as
     * one here, and its first play streams it through {@link #loadSound}.
     */
    public static long probeSound(FMODManager manager, String file) {
        if (disabled || !enabled || Thread.currentThread() != GameWindow.gameThread) {
            return manager.loadSound(file);
        }
        try {
            String path = ZomboidFileSystem.instance.getAbsolutePath(file);
            if (path != null && fileBytes(path) >= SMALL_BYTES) {
                Long cached = sampleCache().get(path);
                if (cached != null) {
                    return cached;
                }
                probesSkipped++;
                return 1L;
            }
        } catch (Throwable t) {
            latchOff(t);
        }
        return manager.loadSound(file);
    }

    private static long fileBytes(String path) {
        Long bytes = FILE_BYTES.get(path);
        if (bytes == null) {
            bytes = new File(path).length();
            FILE_BYTES.put(path, bytes);
        }
        return bytes;
    }

    /** Substitute for {@code javafmod.FMOD_System_PlaySound} in {@code addSound}. */
    public static long playSound(long sound, boolean paused) {
        long channel = javafmod.FMOD_System_PlaySound(sound, paused);
        if (sound != 0L && sound == openStream) {
            openStream = 0L;
            if (channel == 0L) {
                javafmod.FMOD_Sound_Release(sound);
            } else {
                track(channel, sound);
            }
        }
        return channel;
    }

    @SubscribeEvent
    public static void onFrame(OnTickEvenPausedEvent event) {
        sweep();
    }

    /** Releases every stream whose channel stopped and caches the samples the worker decoded. */
    public static void sweep() {
        if (Thread.currentThread() != GameWindow.gameThread) {
            return;
        }
        try {
            for (int i = playing - 1; i >= 0; i--) {
                if (!javafmod.FMOD_Channel_IsPlaying(channels[i])) {
                    javafmod.FMOD_Sound_Release(sounds[i]);
                    streamsReleased++;
                    playing--;
                    channels[i] = channels[playing];
                    sounds[i] = sounds[playing];
                }
            }
            for (Decoded done = DECODED.poll(); done != null; done = DECODED.poll()) {
                DECODING.remove(done.path);
                if (done.sound == 0L) {
                    continue;
                }
                if (sampleCache().putIfAbsent(done.path, done.sound) == null) {
                    samplesDecoded++;
                } else {
                    javafmod.FMOD_Sound_Release(done.sound);
                }
            }
        } catch (Throwable t) {
            latchOff(t);
        }
    }

    public static void setEnabled(boolean value) {
        enabled = value;
    }

    public static String stats() {
        return "streamPlays="
                + streamPlays
                + " streamsOpen="
                + playing
                + " streamsReleased="
                + streamsReleased
                + " samplesDecoded="
                + samplesDecoded
                + " vanillaLoads="
                + vanillaLoads
                + " probesSkipped="
                + probesSkipped
                + " enabled="
                + enabled
                + " disabled="
                + disabled;
    }

    /** Returns a new stream for {@code file}, or 0 when the vanilla load should serve it. */
    private static long openStream(String file) throws ReflectiveOperationException {
        String path = ZomboidFileSystem.instance.getAbsolutePath(file);
        if (path == null) {
            return 0L;
        }
        if (fileBytes(path) < SMALL_BYTES || sampleCache().containsKey(path)) {
            return 0L;
        }
        long stream = javafmod.FMOD_System_CreateSound(path, FMOD_3D | FMOD_CREATESTREAM);
        if (stream == 0L) {
            return 0L;
        }
        streamPlays++;
        if (fileBytes(path) < MUSIC_BYTES && DECODING.putIfAbsent(path, Boolean.TRUE) == null) {
            decoder();
            TO_DECODE.add(path);
        }
        return stream;
    }

    private static void track(long channel, long sound) {
        if (playing == channels.length) {
            channels = java.util.Arrays.copyOf(channels, playing * 2);
            sounds = java.util.Arrays.copyOf(sounds, playing * 2);
        }
        channels[playing] = channel;
        sounds[playing] = sound;
        playing++;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Long> sampleCache() throws ReflectiveOperationException {
        Map<String, Long> cache = sampleCache;
        if (cache == null) {
            Field field = FMODManager.class.getDeclaredField("fileToSoundMap");
            field.setAccessible(true);
            cache = (Map<String, Long>) field.get(FMODManager.instance);
            sampleCache = cache;
        }
        return cache;
    }

    private static void decoder() {
        if (decoder != null) {
            return;
        }
        decoder = new Thread(StormSoundStreams::decode, "StormSoundDecoder");
        decoder.setDaemon(true);
        decoder.setPriority(Thread.MIN_PRIORITY);
        decoder.start();
    }

    private static void decode() {
        while (true) {
            String path;
            try {
                path = TO_DECODE.take();
            } catch (InterruptedException e) {
                return;
            }
            long sound = 0L;
            try {
                sound = javafmod.FMOD_System_CreateSound(path, FMOD_3D);
            } catch (Throwable t) {
                LOGGER.error("Storm: background decode of sound {} failed", path, t);
            }
            DECODED.add(new Decoded(path, sound));
        }
    }

    private static void latchOff(Throwable t) {
        disabled = true;
        LOGGER.error(
                "Storm: sound streaming failed — file sounds load as vanilla for the rest of this"
                        + " session",
                t);
    }
}
