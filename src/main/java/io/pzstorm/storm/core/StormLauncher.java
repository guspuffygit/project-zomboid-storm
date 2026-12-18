package io.pzstorm.storm.core;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.logging.StormLogger;
import io.pzstorm.storm.util.StormEnv;
import java.lang.instrument.Instrumentation;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import net.bytebuddy.ByteBuddy;
import net.bytebuddy.dynamic.loading.ClassLoadingStrategy;
import net.bytebuddy.implementation.FixedValue;
import net.bytebuddy.matcher.ElementMatchers;
import org.jetbrains.annotations.Nullable;

public class StormLauncher {

    public static final String CLIENT_ENTRY_POINT_CLASS = "zombie.gameStates.MainScreenState";
    public static final String SERVER_ENTRY_POINT_CLASS = "zombie.network.GameServer";

    /**
     * Name of the method that is the entry point to Project Zomboid execution. This will be invoked
     * through reflection from {@link #main(String[])} to launch the game
     */
    private static final String ZOMBOID_ENTRY_POINT = "main";

    /** Calls {@link io.pzstorm.storm.event.core.StormEventHandler} * */
    public static void main(String[] args) {
        long mainEnteredMs = System.currentTimeMillis();
        try {
            System.out.println("Storm version: " + StormVersion.getVersion());
            LOGGER.info("Storm version: {}", StormVersion.getVersion());
            StormPrivacyNotice.log();
            LOGGER.info("Preparing to launch Project Zomboid...");

            // launcher-supplied per-join data (server mod list, prewarm properties) arrives in a
            // file — a long mod list can't ride the exe's command line — and must become system
            // properties before anything reads storm.*
            StormJoinHandoff.apply();

            verifyByteBuddy();

            StormClassLoader classLoader = StormBootstrap.CLASS_LOADER;

            Class.forName("io.pzstorm.storm.core.StormClassTransformers", true, classLoader);
            Class.forName("io.pzstorm.storm.logging.ZomboidLogger", true, classLoader);

            // Set Storm's uncaught exception handler BEFORE applying agent transformers,
            // since ThreadPatch will block all subsequent setDefaultUncaughtExceptionHandler calls.
            Thread.setDefaultUncaughtExceptionHandler(
                    new StormLogger.Log4JUncaughtExceptionHandler());

            // Retrieve the Instrumentation instance stored by StormBootstrapper.premain()
            // via reflection (bootstrap and core are in different classloaders).
            long transformersAppliedMs = 0L;
            Instrumentation instrumentation = getInstrumentation();
            if (instrumentation != null) {
                StormClassTransformers.applyAgentTransformers(instrumentation);
                transformersAppliedMs = System.currentTimeMillis();
            } else {
                LOGGER.warn(
                        "Instrumentation not available, agent-based transformers will not be applied");
            }

            // Mod cataloging below gates workshop-folder mods on the server's enabled mod
            // list, which lives at <cachedir>/Server/<servername>.ini — both come from args.
            StormWorkshopModGate.captureGameArgs(args);

            StormBootstrap.loadAndRegisterMods();
            long modsRegisteredMs = System.currentTimeMillis();

            classLoader.loadClass("io.pzstorm.storm.event.core.LuaEventFactory");

            Class<?> eventHandler =
                    classLoader.loadClass("io.pzstorm.storm.event.core.StormEventHandler");
            Class<?> eventDispatcher =
                    classLoader.loadClass("io.pzstorm.storm.event.core.StormEventDispatcher");
            eventDispatcher
                    .getDeclaredMethod("registerEventHandler", Class.class)
                    .invoke(null, eventHandler);

            Class<?> transferHandler =
                    classLoader.loadClass("io.pzstorm.storm.transfer.StormTransferHandler");
            eventDispatcher
                    .getDeclaredMethod("registerEventHandler", Class.class)
                    .invoke(null, transferHandler);

            Class<?> ramAllocTracker =
                    classLoader.loadClass("io.pzstorm.storm.diagnostics.RamAllocationTracker");
            eventDispatcher
                    .getDeclaredMethod("registerEventHandler", Class.class)
                    .invoke(null, ramAllocTracker);

            Class<?> stormPlayersHandler =
                    classLoader.loadClass("io.pzstorm.storm.connection.StormPlayersHandler");
            eventDispatcher
                    .getDeclaredMethod("registerEventHandler", Class.class)
                    .invoke(null, stormPlayersHandler);

            Class<?> perfSandboxApplier =
                    classLoader.loadClass(
                            "io.pzstorm.storm.sandbox.StormPerformanceSandboxApplier");
            eventDispatcher
                    .getDeclaredMethod("registerEventHandler", Class.class)
                    .invoke(null, perfSandboxApplier);

            // Game-port HTTP server (TCP on the game's UDP port, for game communication with
            // clients). The @SubscribeEvent on GamePortHttpServer starts it on OnServerStarted,
            // once GameServer.defaultPort is final.
            if (StormEnv.isStormServer()) {
                Class<?> gamePortHttpServer =
                        classLoader.loadClass("io.pzstorm.storm.http.GamePortHttpServer");
                eventDispatcher
                        .getDeclaredMethod("registerEventHandler", Class.class)
                        .invoke(null, gamePortHttpServer);

                Class<?> gamePortBuiltinEndpoints =
                        classLoader.loadClass("io.pzstorm.storm.http.GamePortBuiltinEndpoints");
                eventDispatcher
                        .getDeclaredMethod("registerEventHandler", Class.class)
                        .invoke(null, gamePortBuiltinEndpoints);

                Class<?> gamePortHandshakeEndpoints =
                        classLoader.loadClass("io.pzstorm.storm.http.GamePortHandshakeEndpoints");
                eventDispatcher
                        .getDeclaredMethod("registerEventHandler", Class.class)
                        .invoke(null, gamePortHandshakeEndpoints);

                Class<?> gamePortRequestDataEndpoints =
                        classLoader.loadClass("io.pzstorm.storm.http.GamePortRequestDataEndpoints");
                eventDispatcher
                        .getDeclaredMethod("registerEventHandler", Class.class)
                        .invoke(null, gamePortRequestDataEndpoints);

                Class<?> gamePortPlayerProfileEndpoints =
                        classLoader.loadClass(
                                "io.pzstorm.storm.http.GamePortPlayerProfileEndpoints");
                eventDispatcher
                        .getDeclaredMethod("registerEventHandler", Class.class)
                        .invoke(null, gamePortPlayerProfileEndpoints);

                Class<?> gamePortChunkEndpoints =
                        classLoader.loadClass("io.pzstorm.storm.http.GamePortChunkEndpoints");
                eventDispatcher
                        .getDeclaredMethod("registerEventHandler", Class.class)
                        .invoke(null, gamePortChunkEndpoints);

                Class<?> gamePortLoginQueueEndpoints =
                        classLoader.loadClass("io.pzstorm.storm.http.GamePortLoginQueueEndpoints");
                eventDispatcher
                        .getDeclaredMethod("registerEventHandler", Class.class)
                        .invoke(null, gamePortLoginQueueEndpoints);

                Class<?> gamePortChecksumEndpoints =
                        classLoader.loadClass("io.pzstorm.storm.http.GamePortChecksumEndpoints");
                eventDispatcher
                        .getDeclaredMethod("registerEventHandler", Class.class)
                        .invoke(null, gamePortChecksumEndpoints);

                Class<?> gamePortLoginEndpoints =
                        classLoader.loadClass("io.pzstorm.storm.http.GamePortLoginEndpoints");
                eventDispatcher
                        .getDeclaredMethod("registerEventHandler", Class.class)
                        .invoke(null, gamePortLoginEndpoints);

                Class<?> gamePortClientEventEndpoints =
                        classLoader.loadClass("io.pzstorm.storm.http.GamePortClientEventEndpoints");
                eventDispatcher
                        .getDeclaredMethod("registerEventHandler", Class.class)
                        .invoke(null, gamePortClientEventEndpoints);

                // Reply cache for LoginPacket-over-TCP retries; swept every game minute.
                Class<?> tcpLogin =
                        classLoader.loadClass("io.pzstorm.storm.connection.StormTcpLogin");
                eventDispatcher
                        .getDeclaredMethod("registerEventHandler", Class.class)
                        .invoke(null, tcpLogin);

                // Outbox for login-queue messages of TCP joiners; closes on UDP fallback / done.
                Class<?> loginQueueMailbox =
                        classLoader.loadClass("io.pzstorm.storm.connection.StormLoginQueueMailbox");
                eventDispatcher
                        .getDeclaredMethod("registerEventHandler", Class.class)
                        .invoke(null, loginQueueMailbox);

                Class<?> rolePositionPin =
                        classLoader.loadClass("io.pzstorm.storm.connection.RolePositionPin");
                eventDispatcher
                        .getDeclaredMethod("registerEventHandler", Class.class)
                        .invoke(null, rolePositionPin);

                // Frees the login-queue slot at the joiner's WorldMap download request (the
                // last server round-trip) instead of at LoginQueueDone; the default
                // Storm.LoginQueueMaxConcurrentLoaders=1 preserves vanilla admission.
                Class<?> loginQueueEarlyRelease =
                        classLoader.loadClass("io.pzstorm.storm.connection.LoginQueueEarlyRelease");
                eventDispatcher
                        .getDeclaredMethod("registerEventHandler", Class.class)
                        .invoke(null, loginQueueEarlyRelease);

                // Frees characters that left the world from the animation pools.
                Class<?> animPlayerSweep =
                        classLoader.loadClass(
                                "io.pzstorm.storm.patch.performance.StormAnimationPlayerSweep");
                eventDispatcher
                        .getDeclaredMethod("registerEventHandler", Class.class)
                        .invoke(null, animPlayerSweep);

                // Puts animals a joining player holds on the server's item tick and takes a
                // leaving player's items off it.
                Class<?> animalHeldInventory =
                        classLoader.loadClass("io.pzstorm.storm.patch.fixes.AnimalHeldInventory");
                eventDispatcher
                        .getDeclaredMethod("registerEventHandler", Class.class)
                        .invoke(null, animalHeldInventory);

                Class<?> hoursSurvivedSync =
                        classLoader.loadClass("io.pzstorm.storm.patch.fixes.HoursSurvivedSync");
                eventDispatcher
                        .getDeclaredMethod("registerEventHandler", Class.class)
                        .invoke(null, hoursSurvivedSync);
            }

            // Property name mirrors io.pzstorm.storm.client.LauncherAutoJoin.AUTOJOIN_FILE_PROPERTY
            if (!StormEnv.isStormServer() && System.getProperty("storm.autojoin.file") != null) {
                Class<?> launcherAutoJoin =
                        classLoader.loadClass("io.pzstorm.storm.client.LauncherAutoJoin");
                eventDispatcher
                        .getDeclaredMethod("registerEventHandler", Class.class)
                        .invoke(null, launcherAutoJoin);
            }

            if (!StormEnv.isStormServer()) {
                try {
                    // pins server-required mod ids to the server's own workshop items, so a
                    // local duplicate of a mod id can never shadow the copy the server checksums
                    Class<?> serverModDirs =
                            classLoader.loadClass("io.pzstorm.storm.client.StormServerModDirs");
                    eventDispatcher
                            .getDeclaredMethod("registerEventHandler", Class.class)
                            .invoke(null, serverModDirs);
                } catch (Throwable t) {
                    // resolution pinning is an assist; never take the client down
                    LOGGER.error("Failed to register server mod-dir pinning", t);
                }

                try {
                    Class<?> checksumCache =
                            classLoader.loadClass("io.pzstorm.storm.client.StormJoinChecksumCache");
                    eventDispatcher
                            .getDeclaredMethod("registerEventHandler", Class.class)
                            .invoke(null, checksumCache);
                } catch (Throwable t) {
                    // cache bookkeeping for the join fast path; never take the client down
                    LOGGER.error("Failed to register join checksum cache", t);
                }

                try {
                    Class<?> checksumGuard =
                            classLoader.loadClass("io.pzstorm.storm.client.StormChecksumGuard");
                    eventDispatcher
                            .getDeclaredMethod("registerEventHandler", Class.class)
                            .invoke(null, checksumGuard);
                } catch (Throwable t) {
                    // pre-spawn checksum verification; never take the client down
                    LOGGER.error("Failed to register checksum guard", t);
                }

                try {
                    // records a server checksum kick for the launcher's auto-repair and tells
                    // the player, below the vanilla error, what happens next
                    Class<?> kickNotice =
                            classLoader.loadClass(
                                    "io.pzstorm.storm.client.StormChecksumKickNotice");
                    eventDispatcher
                            .getDeclaredMethod("registerEventHandler", Class.class)
                            .invoke(null, kickNotice);
                } catch (Throwable t) {
                    // kick diagnostics only; never take the client down
                    LOGGER.error("Failed to register checksum kick notice", t);
                }

                try {
                    Class<?> joinTimeline =
                            classLoader.loadClass("io.pzstorm.storm.client.JoinTimeline");
                    joinTimeline.getDeclaredMethod("start").invoke(null);
                    Method markAt =
                            joinTimeline.getDeclaredMethod("markAt", String.class, long.class);
                    markAt.invoke(null, "storm: main entered (bootstrap done)", mainEnteredMs);
                    if (transformersAppliedMs != 0L) {
                        markAt.invoke(null, "storm: transformers applied", transformersAppliedMs);
                    }
                    markAt.invoke(null, "storm: mods registered", modsRegisteredMs);
                    markAt.invoke(
                            null, "storm: handing over to the game", System.currentTimeMillis());
                    eventDispatcher
                            .getDeclaredMethod("registerEventHandler", Class.class)
                            .invoke(null, joinTimeline);
                } catch (Throwable t) {
                    // timing diagnostics only; never take the client down
                    LOGGER.error("Failed to start the join timeline", t);
                }

                try {
                    classLoader
                            .loadClass("io.pzstorm.storm.client.ClientLoadingWatchdog")
                            .getDeclaredMethod("start")
                            .invoke(null);
                } catch (Throwable t) {
                    // diagnostics only — a broken watchdog must never take the client down
                    LOGGER.error("Failed to start client loading watchdog", t);
                }

                try {
                    classLoader
                            .loadClass("io.pzstorm.storm.client.MainThreadStallWatchdog")
                            .getDeclaredMethod("start")
                            .invoke(null);
                } catch (Throwable t) {
                    LOGGER.error("Failed to start main thread stall watchdog", t);
                }

                try {
                    Class<?> chunkLoadSlicer =
                            classLoader.loadClass(
                                    "io.pzstorm.storm.advice.chunkslice.ChunkLoadSlicer");
                    eventDispatcher
                            .getDeclaredMethod("registerEventHandler", Class.class)
                            .invoke(null, chunkLoadSlicer);
                } catch (Throwable t) {
                    // a part-loaded chunk then keeps the old world in memory until the next join
                    LOGGER.error("Failed to register the chunk load slicer", t);
                }

                try {
                    Class<?> animPlayerSweep =
                            classLoader.loadClass(
                                    "io.pzstorm.storm.patch.performance.StormAnimationPlayerSweep");
                    eventDispatcher
                            .getDeclaredMethod("registerEventHandler", Class.class)
                            .invoke(null, animPlayerSweep);
                } catch (Throwable t) {
                    // characters that left the world then stay in memory; the game still runs
                    LOGGER.error("Failed to register the animation pool sweep", t);
                }

                List<String> prewarms = new ArrayList<>();
                if (Boolean.getBoolean("storm.client.animsetpreload")) {
                    prewarms.add("io.pzstorm.storm.client.AnimSetFileWarmup");
                    prewarms.add("io.pzstorm.storm.client.AnimSetPreload");
                }
                prewarms.add("io.pzstorm.storm.client.WorldMapStreetPrewarm");
                for (String prewarm : prewarms) {
                    try {
                        eventDispatcher
                                .getDeclaredMethod("registerEventHandler", Class.class)
                                .invoke(null, classLoader.loadClass(prewarm));
                    } catch (Throwable t) {
                        // a missing prewarm only moves its work back to first use
                        LOGGER.error("Failed to register " + prewarm, t);
                    }
                }

                try {
                    eventDispatcher
                            .getDeclaredMethod("registerEventHandler", Class.class)
                            .invoke(
                                    null,
                                    classLoader.loadClass(
                                            "io.pzstorm.storm.advice.soundstream.StormSoundStreams"));
                } catch (Throwable t) {
                    // without the sweep, finished sound streams stay open until the game exits
                    LOGGER.error("Failed to register the sound stream sweep", t);
                }

                try {
                    eventDispatcher
                            .getDeclaredMethod("registerEventHandler", Class.class)
                            .invoke(
                                    null,
                                    classLoader.loadClass(
                                            "io.pzstorm.storm.client.AnimalEmitterSweep"));
                } catch (Throwable t) {
                    // without the sweep, SoundManager keeps every client animal until the game
                    // exits
                    LOGGER.error("Failed to register the animal emitter sweep", t);
                }

                // Property name mirrors io.pzstorm.storm.client.HitchMonitor.ENABLED_PROPERTY
                if (Boolean.getBoolean("storm.client.hitches")) {
                    try {
                        Class<?> hitchMonitor =
                                classLoader.loadClass("io.pzstorm.storm.client.HitchMonitor");
                        hitchMonitor.getDeclaredMethod("start").invoke(null);
                        eventDispatcher
                                .getDeclaredMethod("registerEventHandler", Class.class)
                                .invoke(null, hitchMonitor);
                    } catch (Throwable t) {
                        // diagnostics only; never take the client down
                        LOGGER.error("Failed to start the hitch monitor", t);
                    }
                }

                try {
                    eventDispatcher
                            .getDeclaredMethod("registerEventHandler", Class.class)
                            .invoke(
                                    null,
                                    classLoader.loadClass(
                                            "io.pzstorm.storm.client.StormTcpChannel"));
                } catch (Throwable t) {
                    // a broken TCP channel just means UDP-only; never take the client down
                    LOGGER.error("Failed to register Storm TCP channel", t);
                }

                try {
                    // main-thread drain for the LoginPacket-over-TCP reply
                    Class<?> loginOverTcp =
                            classLoader.loadClass("io.pzstorm.storm.client.StormLoginOverTcp");
                    eventDispatcher
                            .getDeclaredMethod("registerEventHandler", Class.class)
                            .invoke(null, loginOverTcp);
                } catch (Throwable t) {
                    // without the drain the held Login is released over UDP by the watcher
                    LOGGER.error("Failed to register login-over-TCP drain", t);
                }
            }

            // PZ starts its Prometheus HTTP server on this property alone, so without it the
            // client samples every frame into a registry nothing can ever scrape
            if (!StormEnv.isStormServer() && System.getProperty("prometheusPort") != null) {
                try {
                    // initialize = true so the ~20 Prometheus registrations happen here, inside
                    // this catch. Left to run lazily they fire on the first event dispatch — on a
                    // game thread — as an ExceptionInInitializerError, which is neither a
                    // RuntimeException nor a ReflectiveOperationException and so routes around
                    // every guard between here and the frame.
                    Class<?> clientChunkMetrics =
                            Class.forName(
                                    "io.pzstorm.storm.client.ClientChunkStreamMetrics",
                                    true,
                                    classLoader);
                    eventDispatcher
                            .getDeclaredMethod("registerEventHandler", Class.class)
                            .invoke(null, clientChunkMetrics);
                } catch (Throwable t) {
                    LOGGER.error("Failed to register client chunk stream metrics", t);
                }

                try {
                    Class.forName(
                            "io.pzstorm.storm.client.ClientAnimalEmitterMetrics",
                            true,
                            classLoader);
                } catch (Throwable t) {
                    LOGGER.error("Failed to register client animal emitter metrics", t);
                }
            }

            LOGGER.debug("Preparing to launch Entry Point: {}", getEntryPointClass());

            Class<?> entryPointClass = classLoader.loadClass(getEntryPointClass());
            Method entryPoint = entryPointClass.getMethod(ZOMBOID_ENTRY_POINT, String[].class);

            /* we invoke the entry point using reflection because we don't want to reference
             the entry point class which would to the class being loaded by application class loader
            */
            LOGGER.debug("Launching Project Zomboid...");
            entryPoint.invoke(null, (Object) args);
        } catch (Throwable e) {
            LOGGER.error("An unhandled exception occurred while running Project Zomboid", e);
            throw new RuntimeException(e);
        }
    }

    public static String getEntryPointClass() {
        if (StormEnv.isStormServer()) {
            return SERVER_ENTRY_POINT_CLASS;
        }

        return CLIENT_ENTRY_POINT_CLASS;
    }

    /**
     * Retrieves the {@link Instrumentation} instance stored by {@code StormBootstrapper.premain()}
     * via reflection, since the bootstrap jar is loaded by a different classloader.
     */
    private static @Nullable Instrumentation getInstrumentation() {
        try {
            Class<?> bootstrapperClass =
                    Class.forName(
                            "io.pzstorm.storm.StormBootstrapper",
                            false,
                            ClassLoader.getSystemClassLoader());
            return (Instrumentation)
                    bootstrapperClass.getDeclaredField("instrumentation").get(null);
        } catch (Exception e) {
            LOGGER.warn("Failed to retrieve Instrumentation from StormBootstrapper", e);
            return null;
        }
    }

    private static void verifyByteBuddy()
            throws NoSuchMethodException,
                    InvocationTargetException,
                    InstantiationException,
                    IllegalAccessException {
        Class<?> dynamicType =
                new ByteBuddy()
                        .subclass(Object.class)
                        .method(ElementMatchers.named("toString"))
                        .intercept(FixedValue.value("Hello from ByteBuddy!"))
                        .make()
                        .load(
                                StormLauncher.class.getClassLoader(),
                                ClassLoadingStrategy.Default.WRAPPER)
                        .getLoaded();

        Object instance = dynamicType.getDeclaredConstructor().newInstance();

        LOGGER.debug(instance.toString());
    }
}
