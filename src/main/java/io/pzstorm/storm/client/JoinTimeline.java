package io.pzstorm.storm.client;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.event.core.SubscribeEvent;
import io.pzstorm.storm.event.lua.OnConnectFailedEvent;
import io.pzstorm.storm.event.lua.OnConnectedEvent;
import io.pzstorm.storm.event.lua.OnConnectionStateChangedEvent;
import io.pzstorm.storm.event.lua.OnCreatePlayerEvent;
import io.pzstorm.storm.event.lua.OnCreateUIEvent;
import io.pzstorm.storm.event.lua.OnDisconnectEvent;
import io.pzstorm.storm.event.lua.OnGameBootEvent;
import io.pzstorm.storm.event.lua.OnGameStartEvent;
import io.pzstorm.storm.event.lua.OnGameTimeLoadedEvent;
import io.pzstorm.storm.event.lua.OnInitWorldEvent;
import io.pzstorm.storm.event.lua.OnLoadMapZonesEvent;
import io.pzstorm.storm.event.lua.OnLoadedTileDefinitionsEvent;
import io.pzstorm.storm.event.lua.OnMainMenuEnterEvent;
import io.pzstorm.storm.event.lua.OnPostMapLoadEvent;
import io.pzstorm.storm.event.lua.OnPreMapLoadEvent;
import io.pzstorm.storm.event.lua.OnResetLuaEvent;
import io.pzstorm.storm.event.lua.OnServerWorkshopItemsEvent;
import io.pzstorm.storm.event.zomboid.OnLoadModsEvent;
import io.pzstorm.storm.event.zomboid.OnLuaManagerInitEvent;
import io.pzstorm.storm.event.zomboid.OnZomboidGlobalsLoadEvent;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.jetbrains.annotations.Nullable;
import zombie.GameWindow;
import zombie.debug.DebugLog;
import zombie.gameStates.ConnectToServerState;
import zombie.gameStates.GameLoadingState;
import zombie.gameStates.GameState;
import zombie.gameStates.IngameState;
import zombie.network.GameClient;
import zombie.network.NetChecksum;

/**
 * Times a client's path from launch to the first in-game tick. Every step that can be observed
 * without a bytecode patch leaves a timestamped mark, and the marks print as one table when the
 * join ends (in game, connect failed, or back at the main menu).
 *
 * <p>Marks come from four sources. The Storm Launcher passes its own pre-launch phases in {@value
 * #LAUNCHER_TIMELINE_PROPERTY}. {@code StormLauncher} reports the bootstrap steps. Lua events
 * arrive through the {@code @SubscribeEvent} handlers below. A daemon sampler polls public game
 * statics every {@link #POLL_MS} for the transitions that fire no event: the current game state,
 * {@code ConnectToServerState}'s private step, the loading-screen text, the loader thread, and the
 * checksum handshake. Storm's own TCP join stages call {@link #mark} directly.
 *
 * <p>{@code -Dstorm.join.profile=true} also samples the stacks of the boot thread, the game thread
 * and the loader thread on every poll and prints a call tree per game state, so a slow step can be
 * traced to the method that spent the time.
 *
 * <p>The sampler only reads. It takes no game locks, and each probe is fenced so a game update that
 * renames a field costs that one probe. Registered by {@code StormLauncher} on client JVMs only.
 */
public final class JoinTimeline {

    /** {@code name:epochMs,name:epochMs} written by the launcher's {@code JoinTiming}. */
    public static final String LAUNCHER_TIMELINE_PROPERTY = "storm.join.launcherTimeline";

    public static final String PROFILE_PROPERTY = "storm.join.profile";

    static final long POLL_MS = 10L;

    /** Poll interval while in game, where the sampler only waits for the session to end. */
    static final long IDLE_POLL_MS = 250L;

    /** A sample is never credited with more than this, so a suspended JVM does not skew a tree. */
    private static final long MAX_SAMPLE_NANOS = 250_000_000L;

    private static final int MAX_TREE_DEPTH = 64;
    private static final int MAX_TREE_LINES = 80;
    private static final int SLOWEST_STEPS = 12;
    private static final int MAX_LABEL = 160;

    private static final String TAG = "[StormJoinTimeline] ";

    private static final long ANCHOR_EPOCH_MS = System.currentTimeMillis();
    private static final long ANCHOR_NANOS = System.nanoTime();

    private static final List<Mark> marks = new ArrayList<>();
    private static final Set<String> seenOnce = ConcurrentHashMap.newKeySet();
    private static final Set<String> warnedProbes = ConcurrentHashMap.newKeySet();

    /** Set by the first Lua event. Game statics are safe to read from the sampler after it. */
    private static volatile boolean gameSeen;

    private static volatile @Nullable String pendingSummary;

    private static Thread sampler;
    private static @Nullable Thread bootThread;

    private record Mark(String name, double epochMs, String thread) {}

    private JoinTimeline() {}

    /** Idempotent; called reflectively by {@code StormLauncher} from the JVM's main thread. */
    public static synchronized void start() {
        if (sampler != null) {
            return;
        }
        bootThread = Thread.currentThread();
        ProcessHandle.current()
                .info()
                .startInstant()
                .ifPresent(instant -> markAt("game process start", instant.toEpochMilli()));
        importLauncherTimeline(System.getProperty(LAUNCHER_TIMELINE_PROPERTY));
        sampler = new Thread(JoinTimeline::run, "StormJoinTimeline");
        sampler.setDaemon(true);
        sampler.start();
    }

    public static void mark(String name) {
        double epochMs = ANCHOR_EPOCH_MS + (System.nanoTime() - ANCHOR_NANOS) / 1_000_000.0;
        record(name, epochMs, true);
    }

    public static void markOnce(String name) {
        if (seenOnce.add(name)) {
            mark(name);
        }
    }

    /** Records a step timed elsewhere, such as a launcher phase or a bootstrap step. */
    public static void markAt(String name, long epochMs) {
        record(name, epochMs, false);
    }

    private static void record(String name, double epochMs, boolean live) {
        String label = name.length() > MAX_LABEL ? name.substring(0, MAX_LABEL) : name;
        Mark mark = new Mark(label, epochMs, Thread.currentThread().getName());
        double sincePrevious;
        double sinceFirst;
        synchronized (marks) {
            Mark first = marks.isEmpty() ? mark : marks.get(0);
            Mark previous = marks.isEmpty() ? mark : marks.get(marks.size() - 1);
            sincePrevious = epochMs - previous.epochMs;
            sinceFirst = epochMs - first.epochMs;
            marks.add(mark);
        }
        if (live) {
            LOGGER.info(
                    TAG + "+{}s (+{}ms) {}", seconds(sinceFirst), Math.round(sincePrevious), label);
        }
    }

    static void importLauncherTimeline(@Nullable String encoded) {
        if (encoded == null || encoded.isBlank()) {
            return;
        }
        for (String entry : encoded.split(",")) {
            int split = entry.lastIndexOf(':');
            if (split <= 0) {
                continue;
            }
            try {
                markAt(
                        "launcher: " + entry.substring(0, split),
                        Long.parseLong(entry.substring(split + 1).trim()));
            } catch (NumberFormatException e) {
                LOGGER.debug("Unreadable launcher timeline entry {}", entry);
            }
        }
    }

    @SubscribeEvent
    public static void onLuaManagerInit(OnLuaManagerInitEvent event) {
        mark("LuaManager init");
    }

    @SubscribeEvent
    public static void onLoadMods(OnLoadModsEvent event) {
        mark("mods loaded");
    }

    @SubscribeEvent
    public static void onZomboidGlobalsLoad(OnZomboidGlobalsLoadEvent event) {
        mark("ZomboidGlobals loaded");
    }

    @SubscribeEvent
    public static void onGameBoot(OnGameBootEvent event) {
        gameSeen = true;
        mark("OnGameBoot");
    }

    @SubscribeEvent
    public static void onMainMenuEnter(OnMainMenuEnterEvent event) {
        gameSeen = true;
        mark("main menu entered");
    }

    @SubscribeEvent
    public static void onConnectionStateChanged(OnConnectionStateChangedEvent event) {
        String message =
                event.message == null || event.message.isEmpty() ? "" : " " + event.message;
        mark("connection state: " + event.state + message);
    }

    @SubscribeEvent
    public static void onServerWorkshopItems(OnServerWorkshopItemsEvent event) {
        mark("server workshop items: " + event.state);
    }

    @SubscribeEvent
    public static void onResetLua(OnResetLuaEvent event) {
        mark("OnResetLua (" + event.reason + ")");
    }

    @SubscribeEvent
    public static void onConnected(OnConnectedEvent event) {
        mark("OnConnected (connection details applied)");
    }

    @SubscribeEvent
    public static void onConnectFailed(OnConnectFailedEvent event) {
        mark("OnConnectFailed: " + event.reason);
        pendingSummary = "connect failed";
    }

    @SubscribeEvent
    public static void onDisconnect(OnDisconnectEvent event) {
        mark("OnDisconnect");
    }

    @SubscribeEvent
    public static void onPreMapLoad(OnPreMapLoadEvent event) {
        mark("OnPreMapLoad");
    }

    @SubscribeEvent
    public static void onLoadedTileDefinitions(OnLoadedTileDefinitionsEvent event) {
        mark("OnLoadedTileDefinitions");
    }

    @SubscribeEvent
    public static void onInitWorld(OnInitWorldEvent event) {
        mark("OnInitWorld");
    }

    @SubscribeEvent
    public static void onLoadMapZones(OnLoadMapZonesEvent event) {
        mark("OnLoadMapZones");
    }

    @SubscribeEvent
    public static void onPostMapLoad(OnPostMapLoadEvent event) {
        mark("OnPostMapLoad");
    }

    @SubscribeEvent
    public static void onGameTimeLoaded(OnGameTimeLoadedEvent event) {
        mark("OnGameTimeLoaded");
    }

    @SubscribeEvent
    public static void onCreatePlayer(OnCreatePlayerEvent event) {
        mark("OnCreatePlayer");
    }

    @SubscribeEvent
    public static void onCreateUI(OnCreateUIEvent event) {
        mark("OnCreateUI");
    }

    @SubscribeEvent
    public static void onGameStart(OnGameStartEvent event) {
        mark("OnGameStart");
    }

    private static void run() {
        boolean profile = Boolean.getBoolean(PROFILE_PROPERTY);
        Map<String, Node> trees = new LinkedHashMap<>();
        String state = null;
        String connectStep = null;
        String loadingText = "";
        String checksumState = null;
        boolean loaderAlive = false;
        boolean connectionPresent = false;
        boolean connected = false;
        boolean checksumValid = false;
        boolean joinActive = true;
        boolean inGame = false;
        long lastSampleNanos = System.nanoTime();
        while (true) {
            long now = System.nanoTime();
            long weight = Math.min(now - lastSampleNanos, MAX_SAMPLE_NANOS);
            lastSampleNanos = now;
            Thread loader = null;
            Thread gameThread = null;
            if (gameSeen) {
                try {
                    GameState current = GameWindow.states.current;
                    String currentName =
                            current == null ? null : current.getClass().getSimpleName();
                    if (currentName != null && !currentName.equals(state)) {
                        if (isJoinState(currentName)) {
                            joinActive = true;
                        } else if ("MainScreenState".equals(currentName)
                                && joinActive
                                && isJoinState(state)) {
                            pendingSummary = "back at the main menu";
                        }
                        inGame = false;
                        state = currentName;
                        mark("game state: " + currentName);
                    }
                } catch (Throwable t) {
                    warnProbe("game state", t);
                }
                try {
                    String step =
                            "ConnectToServerState".equals(state)
                                    ? connectStep(ConnectToServerState.instance)
                                    : null;
                    if (step != null && !step.equals(connectStep)) {
                        mark("connect step: " + step);
                    }
                    connectStep = step;
                } catch (Throwable t) {
                    warnProbe("connect step", t);
                }
                try {
                    loader = GameLoadingState.loader;
                    boolean alive = loader != null && loader.isAlive();
                    if (alive != loaderAlive) {
                        loaderAlive = alive;
                        mark(alive ? "loader thread started" : "loader thread finished");
                    }
                    if (!alive) {
                        loader = null;
                    }
                    String text = GameLoadingState.gameLoadingString;
                    // percent counters tick constantly; only a change of wording is a new step
                    String wording = text == null ? "" : text.replaceAll("\\d+", "#");
                    if (!wording.equals(loadingText)) {
                        loadingText = wording;
                        if (!wording.isEmpty()) {
                            mark("loading text: " + text);
                        }
                    }
                } catch (Throwable t) {
                    warnProbe("loading state", t);
                }
                try {
                    boolean present = GameClient.connection != null;
                    if (present != connectionPresent) {
                        connectionPresent = present;
                        mark(present ? "RakNet connection opened" : "RakNet connection closed");
                    }
                    boolean nowConnected =
                            GameClient.instance != null && GameClient.instance.connected;
                    if (nowConnected != connected) {
                        connected = nowConnected;
                        mark(nowConnected ? "GameClient connected" : "GameClient disconnected");
                    }
                    String comparer = String.valueOf(NetChecksum.comparer.state);
                    if (!comparer.equals(checksumState)) {
                        if (checksumState != null) {
                            mark("checksum state: " + comparer);
                        }
                        checksumState = comparer;
                    }
                    if (GameClient.checksumValid != checksumValid) {
                        checksumValid = GameClient.checksumValid;
                        mark("checksum valid: " + checksumValid);
                    }
                } catch (Throwable t) {
                    warnProbe("connection", t);
                }
                try {
                    IngameState ingame = IngameState.instance;
                    if (!inGame
                            && "IngameState".equals(state)
                            && ingame != null
                            && ingame.numberTicks > 0) {
                        inGame = true;
                        mark("first in-game tick");
                        pendingSummary = "in game";
                    }
                } catch (Throwable t) {
                    warnProbe("in-game tick", t);
                }
            }
            if (profile && joinActive && !inGame) {
                String phase = state == null ? "boot" : state;
                try {
                    if (gameThread == null) {
                        gameThread = findThread("MainThread");
                    }
                    sample(trees, phase + " / boot thread", bootThread, weight);
                    sample(trees, phase + " / game thread", gameThread, weight);
                    if (gameSeen) {
                        sample(trees, phase + " / loader thread", loader, weight);
                    }
                    pollMeshWait(gameThread, weight);
                } catch (Throwable t) {
                    warnProbe("stack sample", t);
                }
            }
            String reason = pendingSummary;
            if (reason != null) {
                pendingSummary = null;
                try {
                    emitSummary(reason, trees);
                } catch (Throwable t) {
                    LOGGER.warn("Join timeline summary failed", t);
                }
                trees.clear();
                joinActive = false;
            }
            sleep(inGame ? IDLE_POLL_MS : POLL_MS);
        }
    }

    private static boolean isJoinState(@Nullable String state) {
        return "ConnectToServerState".equals(state)
                || "GameLoadingState".equals(state)
                || "LoadingQueueState".equals(state);
    }

    private static @Nullable Field connectStepField;

    private static @Nullable String connectStep(@Nullable ConnectToServerState connectState)
            throws ReflectiveOperationException {
        if (connectState == null) {
            return null;
        }
        if (connectStepField == null) {
            Field field = ConnectToServerState.class.getDeclaredField("state");
            field.setAccessible(true);
            connectStepField = field;
        }
        Object step = connectStepField.get(connectState);
        return step == null ? null : step.toString();
    }

    private static void warnProbe(String probe, Throwable t) {
        if (warnedProbes.add(probe)) {
            LOGGER.warn("Join timeline probe '{}' failed and is skipped: {}", probe, t.toString());
        }
    }

    private static final class Node {
        final String frame;
        final Map<String, Node> children = new HashMap<>();
        long nanos;

        Node(String frame) {
            this.frame = frame;
        }
    }

    /**
     * Finds the game thread by name, because reading GameWindow.gameThread would load the class
     * early.
     */
    private static @Nullable Thread findThread(String name) {
        Thread[] threads = new Thread[Thread.activeCount() + 8];
        int count = Thread.enumerate(threads);
        for (int i = 0; i < count; i++) {
            if (name.equals(threads[i].getName())) {
                return threads[i];
            }
        }
        return null;
    }

    private static final Map<String, Node> meshWaitTrees = new LinkedHashMap<>();
    private static boolean meshWaitActive;
    private static boolean meshWaitDone;

    /** Samples the file workers while the game thread waits in ModelManager.initAnimationMeshes. */
    private static void pollMeshWait(@Nullable Thread gameThread, long weight) {
        if (meshWaitDone || gameThread == null) {
            return;
        }
        boolean waiting = false;
        for (StackTraceElement frame : gameThread.getStackTrace()) {
            if ("initAnimationMeshes".equals(frame.getMethodName())) {
                waiting = true;
                break;
            }
        }
        if (waiting) {
            if (!meshWaitActive) {
                meshWaitActive = true;
                mark("animation mesh wait started, " + fileQueueSummary());
            }
            Thread[] threads = new Thread[Thread.activeCount() + 8];
            int count = Thread.enumerate(threads);
            for (int i = 0; i < count; i++) {
                if (threads[i].getName().startsWith("pool-")) {
                    sample(
                            meshWaitTrees,
                            "animation mesh wait / " + threads[i].getName(),
                            threads[i],
                            weight);
                }
            }
        } else if (meshWaitActive) {
            meshWaitDone = true;
            mark("animation mesh wait finished, " + fileQueueSummary());
            emitTrees(meshWaitTrees);
            meshWaitTrees.clear();
        }
    }

    private static String fileQueueSummary() {
        try {
            Object fileSystem = GameWindow.fileSystem;
            StringBuilder out = new StringBuilder();
            for (String name : new String[] {"inProgress", "pending"}) {
                Field field = fileSystem.getClass().getDeclaredField(name);
                field.setAccessible(true);
                List<?> items = new ArrayList<>((List<?>) field.get(fileSystem));
                Map<String, Integer> byTask = new HashMap<>();
                for (Object item : items) {
                    Field taskField = item.getClass().getDeclaredField("task");
                    taskField.setAccessible(true);
                    Object task = taskField.get(item);
                    byTask.merge(
                            task == null ? "null" : task.getClass().getSimpleName(),
                            1,
                            Integer::sum);
                }
                out.append(name).append('=').append(items.size()).append(byTask).append(' ');
            }
            return out.toString().trim();
        } catch (Throwable t) {
            return "file queue unreadable: " + t;
        }
    }

    private static void sample(
            Map<String, Node> trees, String key, @Nullable Thread thread, long weight) {
        if (thread == null || !thread.isAlive()) {
            return;
        }
        StackTraceElement[] stack = thread.getStackTrace();
        if (stack.length == 0) {
            return;
        }
        Node node = trees.computeIfAbsent(key, Node::new);
        node.nanos += weight;
        int depth = 0;
        for (int i = stack.length - 1; i >= 0 && depth < MAX_TREE_DEPTH; i--) {
            String className = stack[i].getClassName();
            boolean game = className.startsWith("zombie.") || className.startsWith("io.pzstorm.");
            // the innermost frame always shows, because a wait or a native read is the answer
            if (!game && i != 0) {
                continue;
            }
            String label = simpleName(className) + "." + stack[i].getMethodName();
            node = node.children.computeIfAbsent(game ? label : "[" + label + "]", Node::new);
            node.nanos += weight;
            depth++;
        }
    }

    private static String simpleName(String className) {
        return className.substring(className.lastIndexOf('.') + 1);
    }

    private static void emitSummary(String reason, Map<String, Node> trees) {
        List<Mark> segment;
        synchronized (marks) {
            segment = new ArrayList<>(marks);
            marks.clear();
        }
        seenOnce.clear();
        if (segment.isEmpty()) {
            return;
        }
        segment.sort(Comparator.comparingDouble(Mark::epochMs));
        double origin = segment.get(0).epochMs;
        double total = segment.get(segment.size() - 1).epochMs - origin;
        StringBuilder table = new StringBuilder();
        table.append("==== join timeline (")
                .append(reason)
                .append("), total ")
                .append(seconds(total))
                .append("s, ")
                .append(segment.size())
                .append(" marks ====");
        for (int i = 0; i < segment.size(); i++) {
            Mark mark = segment.get(i);
            double step = i == 0 ? 0 : mark.epochMs - segment.get(i - 1).epochMs;
            table.append(
                    String.format(
                            Locale.ROOT,
                            "%n  +%9ss  step %8dms  %s  [%s]",
                            seconds(mark.epochMs - origin),
                            Math.round(step),
                            mark.name,
                            mark.thread));
        }
        emit(table.toString());

        List<Integer> slowest = new ArrayList<>();
        for (int i = 1; i < segment.size(); i++) {
            slowest.add(i);
        }
        slowest.sort(
                Comparator.comparingDouble(
                        (Integer i) -> segment.get(i - 1).epochMs - segment.get(i).epochMs));
        StringBuilder steps = new StringBuilder("==== slowest steps ====");
        for (int i : slowest.subList(0, Math.min(SLOWEST_STEPS, slowest.size()))) {
            steps.append(
                    String.format(
                            Locale.ROOT,
                            "%n  %8dms  %s  ->  %s",
                            Math.round(segment.get(i).epochMs - segment.get(i - 1).epochMs),
                            segment.get(i - 1).name,
                            segment.get(i).name));
        }
        emit(steps.toString());
        emitTrees(trees);
    }

    private static void emitTrees(Map<String, Node> trees) {
        for (Node tree : trees.values()) {
            StringBuilder text = new StringBuilder();
            text.append("==== stack samples: ")
                    .append(tree.frame)
                    .append(", ")
                    .append(tree.nanos / 1_000_000L)
                    .append("ms ====");
            int[] lines = {0};
            long threshold = Math.max(tree.nanos / 50L, 20_000_000L);
            printTree(tree, 1, tree.nanos, threshold, text, lines);
            emit(text.toString());
        }
    }

    /** A chain of calls that all carry the same time prints as one line, first frame to last. */
    private static void printTree(
            Node node, int indent, long total, long threshold, StringBuilder out, int[] lines) {
        List<Node> children = new ArrayList<>(node.children.values());
        children.sort(Comparator.comparingLong((Node child) -> -child.nanos));
        for (Node child : children) {
            if (child.nanos < threshold || lines[0] >= MAX_TREE_LINES) {
                return;
            }
            Node last = child;
            Node dominant = dominantChild(last);
            while (dominant != null) {
                last = dominant;
                dominant = dominantChild(last);
            }
            lines[0]++;
            out.append(
                    String.format(
                            Locale.ROOT,
                            "%n%s%6dms %5.1f%%  %s",
                            "  ".repeat(indent),
                            child.nanos / 1_000_000L,
                            100.0 * child.nanos / total,
                            last == child ? child.frame : child.frame + " ... " + last.frame));
            printTree(last, indent + 1, total, threshold, out, lines);
        }
    }

    private static @Nullable Node dominantChild(Node node) {
        for (Node child : node.children.values()) {
            if (child.nanos * 100L >= node.nanos * 95L) {
                return child;
            }
        }
        return null;
    }

    private static String seconds(double millis) {
        return String.format(Locale.ROOT, "%.3f", millis / 1000.0);
    }

    /**
     * The vanilla DebugLog copy matters because the launcher's "Send Logs" bundle ships {@code
     * Zomboid/Logs/*_DebugLog.txt} and not Storm's own log directory.
     */
    private static void emit(String message) {
        LOGGER.info(TAG + message);
        if (!gameSeen) {
            return;
        }
        try {
            DebugLog.log(TAG + message);
        } catch (Throwable ignored) {
            // the Storm log line above already landed
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
