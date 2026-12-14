package io.pzstorm.storm.client;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.event.core.SubscribeEvent;
import io.pzstorm.storm.event.lua.OnTickEvenPausedEvent;
import io.pzstorm.storm.logging.StormFileLoggerFactory;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import se.krka.kahlua.vm.Coroutine;
import se.krka.kahlua.vm.KahluaThread;
import se.krka.kahlua.vm.LuaCallFrame;
import se.krka.kahlua.vm.LuaClosure;
import zombie.GameWindow;
import zombie.Lua.LuaManager;
import zombie.characters.IsoPlayer;
import zombie.core.SpriteRenderer;
import zombie.core.opengl.RenderThread;

/**
 * Records every in-game frame that runs far longer than the frames around it, with enough context
 * to name the cause. Enabled by {@code -Dstorm.client.hitches=true}. Reports go to {@code
 * <STORM_LOG_DIR>/storm/hitches.log}.
 *
 * <p>{@code OnTickEvenPaused} fires once per in-game frame on the game thread, so the gap between
 * two of them is one frame. A daemon watchdog wakes every {@link #FAST_SAMPLE_MS} and compares the
 * clock with the start of the open frame. It samples nothing while frames are on time. Once a frame
 * is overdue it samples the stacks of the game thread and the render thread, plus the Lua function
 * Kahlua is running, until the frame ends. A frame that ends past the hitch threshold becomes a
 * report, and the samples of any other frame are dropped.
 *
 * <p>The render thread gets its own clock, because it can stall inside a frame the game thread
 * finishes on time, and that stall stops every generated frame. The watchdog queues a probe on the
 * render thread's invoke queue and wakes it the way a frame pacer does. The time until the probe
 * runs is how long a generated frame would have waited. A wait past {@link
 * #RENDER_THRESHOLD_PROPERTY} becomes a {@code RENDER} report, sampled while the probe waited.
 *
 * <p>Stack samples cannot see a stall the JVM itself causes, so {@link HitchJfrEvents} streams GC
 * cycles, allocation stalls, safepoint operations, lock waits and slow file I/O. A report waits
 * {@link #JFR_SETTLE_NANOS} for the stream to flush and then lists the events inside its frame.
 *
 * <p>The watchdog only reads. It takes no game locks, and every probe is fenced so a game update
 * that renames a field costs that one probe. Registered by {@code StormLauncher} on client JVMs.
 */
public final class HitchMonitor {

    public static final String ENABLED_PROPERTY = "storm.client.hitches";

    /** A frame is a hitch at this length or at {@link #TYPICAL_MULTIPLE} typical frames. */
    public static final String THRESHOLD_PROPERTY = "storm.client.hitches.thresholdMs";

    /** A render thread that leaves a probe waiting this long is stalled. */
    public static final String RENDER_THRESHOLD_PROPERTY = "storm.client.hitches.renderThresholdMs";

    static final long DEFAULT_THRESHOLD_MS = 50L;
    static final long DEFAULT_RENDER_THRESHOLD_MS = 8L;
    static final double TYPICAL_MULTIPLE = 2.0;

    private static final long FAST_SAMPLE_MS = 2L;
    private static final long SLOW_SAMPLE_MS = 20L;
    private static final int FAST_SAMPLES = 150;
    private static final int MAX_SAMPLES = 400;

    /** Sampling starts once a frame is this far in, or 1.5 typical frames if that is longer. */
    private static final long MIN_SAMPLE_AFTER_NANOS = 20_000_000L;

    /** A longer gap means the player left the world, so it is not a frame. */
    private static final long MAX_FRAME_NANOS = 30_000_000_000L;

    private static final long JFR_SETTLE_NANOS = 2_500_000_000L;
    private static final long JFR_WINDOW_PAD_NANOS = 5_000_000L;

    private static final int MIN_TREE_PERCENT = 5;
    private static final int MAX_TREE_LINES = 70;
    private static final int MAX_LUA_LINES = 6;

    private static final long THRESHOLD_NANOS =
            Math.max(1L, Long.getLong(THRESHOLD_PROPERTY, DEFAULT_THRESHOLD_MS)) * 1_000_000L;

    private static final long RENDER_THRESHOLD_NANOS =
            Math.max(1L, Long.getLong(RENDER_THRESHOLD_PROPERTY, DEFAULT_RENDER_THRESHOLD_MS))
                    * 1_000_000L;

    /** The render clock runs only while a game frame has ended this recently. */
    private static final long IN_GAME_NANOS = 1_000_000_000L;

    private static final ConcurrentLinkedQueue<long[]> FINISHED = new ConcurrentLinkedQueue<>();

    private static volatile long probeRanNanos;
    private static final Runnable RENDER_PROBE = () -> probeRanNanos = System.nanoTime();
    private static long probeQueuedNanos;

    private static volatile long frameStartNanos;
    private static volatile double typicalFrameNanos;
    private static volatile boolean started;

    private static Logger hitchLog;
    private static @Nullable HitchJfrEvents jfr;
    private static @Nullable Field callFrameStack;
    private static @Nullable Field callFrameTop;
    private static long epochOffsetNanos;

    private HitchMonitor() {}

    record Sample(
            long nanos,
            StackTraceElement[] game,
            StackTraceElement[] render,
            @Nullable String luaLeaf,
            @Nullable String luaRoot) {}

    private record Pending(long readyNanos, long startNanos, long endNanos, String report) {}

    public static synchronized void start() {
        if (started) {
            return;
        }
        started = true;
        hitchLog =
                StormFileLoggerFactory.create(
                        "io.pzstorm.storm.hitches",
                        StormFileLoggerFactory.LOG_HOME + "/storm",
                        "hitches",
                        "log",
                        25,
                        1,
                        null);
        epochOffsetNanos = System.currentTimeMillis() * 1_000_000L - System.nanoTime();
        Thread watchdog = new Thread(HitchMonitor::watch, "StormHitchMonitor");
        watchdog.setDaemon(true);
        watchdog.start();
        LOGGER.info(
                "Hitch monitor started, threshold {} ms, render threshold {} ms, reports in"
                        + " {}/storm/hitches.log",
                THRESHOLD_NANOS / 1_000_000L,
                RENDER_THRESHOLD_NANOS / 1_000_000L,
                StormFileLoggerFactory.LOG_HOME);
    }

    @SubscribeEvent
    public static void onFrame(OnTickEvenPausedEvent event) {
        beat(System.nanoTime());
    }

    static void beat(long now) {
        long start = frameStartNanos;
        if (start != 0L) {
            long duration = now - start;
            double typical = typicalFrameNanos;
            if (isHitch(duration, typical, THRESHOLD_NANOS)) {
                if (duration <= MAX_FRAME_NANOS) {
                    FINISHED.add(new long[] {start, now, (long) typical});
                }
            }
            typicalFrameNanos = nextTypical(typical, duration);
        }
        frameStartNanos = now;
    }

    static boolean isHitch(long durationNanos, double typicalNanos, long thresholdNanos) {
        return durationNanos >= Math.max(thresholdNanos, TYPICAL_MULTIPLE * typicalNanos);
    }

    /**
     * Moving average of frame time. One frame moves it by at most 5%, so a hitch barely shifts it
     * and a lasting slowdown still becomes the new normal within a few seconds.
     */
    /** Render sampling starts a third of the way to the render threshold. */
    static long renderSampleAfter(long renderThresholdNanos) {
        return Math.max(4_000_000L, renderThresholdNanos / 3);
    }

    static double nextTypical(double typicalNanos, long durationNanos) {
        if (typicalNanos <= 0.0) {
            return durationNanos;
        }
        double clamped = Math.min(durationNanos, TYPICAL_MULTIPLE * typicalNanos);
        return typicalNanos + (clamped - typicalNanos) * 0.05;
    }

    private static void watch() {
        try {
            jfr = HitchJfrEvents.start();
        } catch (Throwable t) {
            LOGGER.warn("Hitch monitor runs without JFR events (GC, locks, file I/O)", t);
        }
        try {
            callFrameStack = Coroutine.class.getDeclaredField("callFrameStack");
            callFrameTop = Coroutine.class.getDeclaredField("callFrameTop");
            callFrameStack.setAccessible(true);
            callFrameTop.setAccessible(true);
        } catch (Throwable t) {
            callFrameStack = null;
            LOGGER.warn("Hitch monitor runs without Lua frames", t);
        }

        List<Sample> samples = new ArrayList<>();
        List<Sample> renderSamples = new ArrayList<>();
        List<Pending> pending = new ArrayList<>();
        long sleepMs = FAST_SAMPLE_MS;
        while (true) {
            try {
                Thread.sleep(sleepMs);
                sleepMs = step(samples, renderSamples, pending);
            } catch (InterruptedException e) {
                return;
            } catch (Throwable t) {
                LOGGER.error("Hitch monitor step failed", t);
                samples.clear();
                renderSamples.clear();
                probeQueuedNanos = 0L;
                sleepMs = 1000L;
            }
        }
    }

    private static long step(
            List<Sample> samples, List<Sample> renderSamples, List<Pending> pending) {
        long now = System.nanoTime();

        long[] hitch;
        while ((hitch = FINISHED.poll()) != null) {
            String report = describe(false, hitch[0], hitch[1], hitch[2], samples);
            pending.add(new Pending(now + JFR_SETTLE_NANOS, hitch[0], hitch[1], report));
        }

        boolean sampleRender = probeRender(now, renderSamples, pending);

        // beat() queues a hitch before it opens the next frame, so reading the frame start first
        // keeps the samples of a hitch that is queued between the two reads
        long start = frameStartNanos;
        if (FINISHED.isEmpty() && !samples.isEmpty()) {
            samples.removeIf(sample -> sample.nanos() < start);
        }

        long sleepMs = FAST_SAMPLE_MS;
        long overdue = now - start;
        long sampleAfter = Math.max(MIN_SAMPLE_AFTER_NANOS, (long) (1.5 * typicalFrameNanos));
        boolean sampleGame = start != 0L && overdue >= sampleAfter && overdue < MAX_FRAME_NANOS;
        boolean wantGame = sampleGame && samples.size() < MAX_SAMPLES;
        boolean wantRender = sampleRender && renderSamples.size() < MAX_SAMPLES;
        if (wantGame || wantRender) {
            Sample sample = capture(now);
            if (sample != null) {
                if (wantGame) {
                    samples.add(sample);
                }
                if (wantRender) {
                    renderSamples.add(sample);
                }
            }
        }
        if ((sampleGame && samples.size() >= FAST_SAMPLES)
                || (sampleRender && renderSamples.size() >= FAST_SAMPLES)) {
            sleepMs = SLOW_SAMPLE_MS;
        }

        for (int i = pending.size() - 1; i >= 0; i--) {
            Pending report = pending.get(i);
            if (report.readyNanos() <= now) {
                pending.remove(i);
                hitchLog.info("{}{}", report.report(), jfrLines(report));
            }
        }
        return sleepMs;
    }

    /**
     * Settles the open render probe and queues the next one. Returns true while the open probe has
     * waited long enough to sample.
     */
    private static boolean probeRender(
            long now, List<Sample> renderSamples, List<Pending> pending) {
        long queued = probeQueuedNanos;
        if (queued != 0L) {
            long ran = probeRanNanos;
            if (ran == 0L) {
                return now - queued >= renderSampleAfter(RENDER_THRESHOLD_NANOS);
            }
            probeQueuedNanos = 0L;
            if (ran - queued >= RENDER_THRESHOLD_NANOS) {
                String report = describe(true, queued, ran, 0L, renderSamples);
                pending.add(new Pending(now + JFR_SETTLE_NANOS, queued, ran, report));
            }
            renderSamples.clear();
        }

        long frameStart = frameStartNanos;
        if (frameStart == 0L
                || now - frameStart > IN_GAME_NANOS
                || GameWindow.gameThreadExited
                || !RenderThread.isRunning()) {
            return false;
        }
        probeRanNanos = 0L;
        probeQueuedNanos = System.nanoTime();
        RenderThread.queueInvokeOnRenderContext(RENDER_PROBE);
        SpriteRenderer renderer = SpriteRenderer.instance;
        if (renderer != null) {
            renderer.notifyRenderStateQueue();
        }
        return false;
    }

    private static @Nullable Sample capture(long now) {
        Thread game = GameWindow.gameThread;
        Thread render = RenderThread.renderThread;
        if (game == null) {
            return null;
        }
        StackTraceElement[] gameStack = game.getStackTrace();
        StackTraceElement[] renderStack =
                render == null ? new StackTraceElement[0] : render.getStackTrace();
        String luaLeaf = null;
        String luaRoot = null;
        if (callFrameStack != null && inLua(gameStack)) {
            try {
                KahluaThread thread = LuaManager.thread;
                Coroutine coroutine = thread == null ? null : thread.currentCoroutine;
                if (coroutine != null) {
                    LuaCallFrame[] frames = (LuaCallFrame[]) callFrameStack.get(coroutine);
                    int top = callFrameTop.getInt(coroutine);
                    if (frames != null && top > 0 && top <= frames.length) {
                        luaRoot = luaName(frames, 0, top);
                        luaLeaf = luaName(frames, top - 1, -1);
                    }
                }
            } catch (Throwable ignored) {
                // the game thread mutates these frames while this thread reads them
            }
        }
        return new Sample(now, gameStack, renderStack, luaLeaf, luaRoot);
    }

    private static boolean inLua(StackTraceElement[] stack) {
        for (StackTraceElement frame : stack) {
            if (frame.getClassName().startsWith("se.krka.kahlua.vm.")) {
                return true;
            }
        }
        return false;
    }

    /** Names the nearest Lua closure at {@code from}, scanning toward {@code until}. */
    private static @Nullable String luaName(LuaCallFrame[] frames, int from, int until) {
        int direction = until > from ? 1 : -1;
        for (int i = from; i != until; i += direction) {
            LuaCallFrame frame = frames[i];
            LuaClosure closure = frame == null ? null : frame.closure;
            if (closure != null && closure.prototype != null) {
                return closure.prototype.name
                        + " @ "
                        + shortLuaFile(closure.prototype.origin.filename());
            }
        }
        return null;
    }

    /** Keeps the workshop id and mod path, which is what names the owning mod. */
    static String shortLuaFile(@Nullable String file) {
        if (file == null) {
            return "?";
        }
        String path = file.replace('\\', '/');
        int workshop = path.indexOf("/108600/");
        if (workshop >= 0) {
            return path.substring(workshop + "/108600/".length());
        }
        int media = path.indexOf("media/lua/");
        return media >= 0 ? path.substring(media) : path;
    }

    private static String describe(
            boolean renderStall, long start, long end, long typical, List<Sample> samples) {
        List<StackTraceElement[]> game = new ArrayList<>();
        List<StackTraceElement[]> render = new ArrayList<>();
        Map<String, Integer> luaLeaf = new HashMap<>();
        Map<String, Integer> luaRoot = new HashMap<>();
        for (Sample sample : samples) {
            if (sample.nanos() < start || sample.nanos() > end) {
                continue;
            }
            game.add(sample.game());
            render.add(sample.render());
            if (sample.luaLeaf() != null) {
                luaLeaf.merge(sample.luaLeaf(), 1, Integer::sum);
            }
            if (sample.luaRoot() != null) {
                luaRoot.merge(sample.luaRoot(), 1, Integer::sum);
            }
        }
        Node gameTree = tree(game);
        Node renderTree = tree(render);
        int total = game.size();

        StringBuilder sb = new StringBuilder(4096);
        if (renderStall) {
            sb.append(
                    String.format(
                            Locale.ROOT,
                            "RENDER %d ms render=%s game=%s",
                            (end - start) / 1_000_000L,
                            dominant(renderTree),
                            dominant(gameTree)));
        } else {
            sb.append(
                    String.format(
                            Locale.ROOT,
                            "HITCH %d ms typical=%.1f ms game=%s render=%s",
                            (end - start) / 1_000_000L,
                            typical / 1e6,
                            dominant(gameTree),
                            dominant(renderTree)));
        }
        String topLua = top(luaLeaf, total, 1);
        if (!topLua.isEmpty()) {
            sb.append(" lua=").append(topLua.trim());
        }
        String topEvent = top(luaRoot, total, 1);
        if (!topEvent.isEmpty()) {
            sb.append(" luaEvent=").append(topEvent.trim());
        }
        sb.append(' ').append(position());
        Runtime runtime = Runtime.getRuntime();
        sb.append(
                String.format(
                        Locale.ROOT,
                        " heap=%d/%dMB samples=%d",
                        (runtime.totalMemory() - runtime.freeMemory()) >> 20,
                        runtime.maxMemory() >> 20,
                        total));
        if (total == 0) {
            sb.append("\n  no samples, the stall ended before sampling started");
            return sb.toString();
        }
        if (renderStall) {
            sb.append("\n  render thread");
            printTree(sb, renderTree, total);
            sb.append("\n  game thread");
            printTree(sb, gameTree, total);
        } else {
            sb.append("\n  game thread");
            printTree(sb, gameTree, total);
            sb.append("\n  render thread");
            printTree(sb, renderTree, total);
        }
        if (!luaLeaf.isEmpty()) {
            sb.append("\n  lua running function").append(top(luaLeaf, total, MAX_LUA_LINES));
            sb.append("\n  lua event callback").append(top(luaRoot, total, MAX_LUA_LINES));
        }
        return sb.toString();
    }

    private static String jfrLines(Pending report) {
        HitchJfrEvents events = jfr;
        if (events == null) {
            return "";
        }
        long from = report.startNanos() + epochOffsetNanos;
        long to = report.endNanos() + epochOffsetNanos;
        StringBuilder sb = new StringBuilder();
        for (HitchJfrEvents.Event event : events.overlapping(from, to, JFR_WINDOW_PAD_NANOS)) {
            sb.append(
                    String.format(
                            Locale.ROOT,
                            "%n    %+5d ms  %s",
                            (event.startEpochNanos() - from) / 1_000_000L,
                            event.text()));
        }
        return sb.length() == 0 ? "" : "\n  jvm events (offset from report start)" + sb;
    }

    private static String position() {
        try {
            IsoPlayer player = IsoPlayer.getInstance();
            if (player != null) {
                return String.format(
                        Locale.ROOT,
                        "pos=%d,%d,%d",
                        (int) player.getX(),
                        (int) player.getY(),
                        (int) player.getZ());
            }
        } catch (Throwable ignored) {
            // position is context only
        }
        return "pos=?";
    }

    static final class Node {
        final String frame;
        final Map<String, Node> children = new LinkedHashMap<>();
        int count;

        Node(String frame) {
            this.frame = frame;
        }
    }

    /** Merges leaf-first stacks into one root-first call tree. */
    static Node tree(List<StackTraceElement[]> stacks) {
        Node root = new Node("");
        for (StackTraceElement[] stack : stacks) {
            root.count++;
            Node node = root;
            for (int i = stack.length - 1; i >= 0; i--) {
                String name = frameName(stack[i]);
                if (name == null) {
                    continue;
                }
                node = node.children.computeIfAbsent(name, Node::new);
                node.count++;
            }
        }
        return root;
    }

    /** Short frame name, or null for reflection and interpreter plumbing that adds no signal. */
    static @Nullable String frameName(StackTraceElement frame) {
        String cls = frame.getClassName();
        if (cls.startsWith("java.lang.reflect.")
                || cls.startsWith("jdk.internal.reflect.")
                || cls.startsWith("java.lang.invoke.")
                || cls.startsWith("se.krka.kahlua.vm.KahluaThread")
                || cls.startsWith("se.krka.kahlua.integration.")) {
            return null;
        }
        return cls.substring(cls.lastIndexOf('.') + 1) + "." + frame.getMethodName();
    }

    /** The deepest frame that still holds at least half of the samples. */
    static String dominant(Node root) {
        if (root.count == 0) {
            return "?";
        }
        Node node = root;
        while (true) {
            Node heaviest = heaviest(node);
            if (heaviest == null || heaviest.count * 2 < root.count) {
                break;
            }
            node = heaviest;
        }
        if (node == root) {
            return "mixed";
        }
        return node.frame + "(" + node.count * 100 / root.count + "%)";
    }

    private static @Nullable Node heaviest(Node node) {
        Node best = null;
        for (Node child : node.children.values()) {
            if (best == null || child.count > best.count) {
                best = child;
            }
        }
        return best;
    }

    static void printTree(StringBuilder sb, Node root, int total) {
        int[] linesLeft = {MAX_TREE_LINES};
        printChildren(sb, root, total, 2, linesLeft);
    }

    /** Indents only where the tree branches, so one long call chain stays in one column. */
    private static void printChildren(
            StringBuilder sb, Node node, int total, int indent, int[] linesLeft) {
        List<Node> shown = new ArrayList<>();
        for (Node child : node.children.values()) {
            if (child.count * 100 >= total * MIN_TREE_PERCENT) {
                shown.add(child);
            }
        }
        shown.sort((a, b) -> b.count - a.count);
        int childIndent = shown.size() > 1 ? indent + 1 : indent;
        for (Node child : shown) {
            if (linesLeft[0]-- <= 0) {
                return;
            }
            sb.append('\n')
                    .append("  ".repeat(childIndent))
                    .append(String.format(Locale.ROOT, "%3d%% ", child.count * 100 / total))
                    .append(child.frame);
            printChildren(sb, child, total, childIndent, linesLeft);
        }
    }

    static String top(Map<String, Integer> counts, int total, int limit) {
        List<Map.Entry<String, Integer>> entries = new ArrayList<>(counts.entrySet());
        entries.sort((a, b) -> b.getValue() - a.getValue());
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(limit, entries.size()); i++) {
            Map.Entry<String, Integer> entry = entries.get(i);
            if (limit == 1) {
                return entry.getKey().replace(' ', '_')
                        + "("
                        + entry.getValue() * 100 / Math.max(1, total)
                        + "%)";
            }
            sb.append(
                    String.format(
                            Locale.ROOT,
                            "%n    %3d%% %s",
                            entry.getValue() * 100 / Math.max(1, total),
                            entry.getKey()));
        }
        return sb.toString();
    }
}
