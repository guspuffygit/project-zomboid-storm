package io.pzstorm.storm.client;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.connection.StormChecksumGate;
import io.pzstorm.storm.event.core.SubscribeEvent;
import io.pzstorm.storm.event.lua.OnGameStartEvent;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;
import org.jetbrains.annotations.Nullable;
import zombie.network.GameClient;
import zombie.network.NetChecksum;
import zombie.network.ServerOptions;

/**
 * Keeps a join from running into the checksum gate vanilla added to {@code
 * GameServer.receivePlayerConnect} in 42.23.0. That gate kicks with {@code AccessDenied
 * invalid-checksum} after the whole world load, when the server's {@code checksumState} for the
 * connection is not {@code Done}. The client cannot see that state, and its own comparison can
 * report success while the server holds a mismatch, so this class asks the server and acts on the
 * answer.
 *
 * <p>It checks at two points. {@link #beforeUpdate} runs on the loader thread the moment the
 * client's comparison settles, which is before the world load. {@link #onGameStart} runs on the
 * main thread immediately before {@code GameClient.sendPlayerConnect}, and covers a join that never
 * ran a comparison or got no answer the first time.
 *
 * <p>The client reports success wrongly in one known case. {@code ChecksumPacket.sendGroupChecksum}
 * sets {@code Success} once it runs out of file groups, so a client whose groups all match the
 * server's first ones passes its own check while a total still differs. The server only walks
 * groups after it has recorded a mismatch, so a walk that ends in {@code Success} is always a
 * refused spawn. {@link #NO_GROUP_WALK} marks {@code currentIndex} at the start of each comparison
 * to detect that walk without an answer from the server.
 *
 * <p>Fail-soft: without an answer and without a walk, vanilla proceeds unchanged.
 */
public final class StormChecksumGuard {

    /**
     * {@code Comparer.currentIndex} before any group walk. Vanilla writes 0 to it before the first
     * read, so the marker never reaches a packet.
     */
    public static final short NO_GROUP_WALK = -1;

    static final String STATE_PATH = "/storm/game/checksum/state";

    /** First line of every message this class shows; doubles as a marker for the kick notice. */
    static final String REFUSAL_HEAD = "This game's files do not match the server's";

    /** The connection the fields below describe; a new join starts them over. */
    private static @Nullable Object boundConnection;

    private static boolean settled;
    private static boolean verified;
    private static boolean checkedBeforeSpawn;
    private static volatile @Nullable String refusal;
    private static boolean warnedFailure;

    private StormChecksumGuard() {}

    /**
     * The refusal the last check reached, or {@code null}. It outlives the connection so the kick
     * screen can still show it, and clears when the next join begins.
     */
    public static @Nullable String refusal() {
        return refusal;
    }

    private static void bind(@Nullable Object connection, boolean restart) {
        if (restart || boundConnection != connection) {
            boundConnection = connection;
            settled = false;
            verified = false;
            checkedBeforeSpawn = false;
            refusal = null;
        }
    }

    /** From {@code NetChecksum.Comparer.beginCompare()}, before any packet is written. */
    public static synchronized void onBegin() {
        try {
            NetChecksum.comparer.currentIndex = NO_GROUP_WALK;
            StormChecksumOverTcp.clearLastTotals();
            bind(GameClient.connection, true);
        } catch (Throwable t) {
            warn(t);
        }
    }

    /** From the entry of {@code NetChecksum.Comparer.update()} on the loader thread. */
    public static synchronized void beforeUpdate() {
        try {
            NetChecksum.Comparer comparer = NetChecksum.comparer;
            Object connection = GameClient.connection;
            if (connection == null) {
                return;
            }
            bind(connection, false);
            if (settled) {
                return;
            }
            if (comparer.state == NetChecksum.Comparer.State.Failed) {
                settled = true;
                if (StormFastResetLua.lastResetWasFast()
                        && StormChecksumKickNotice.parse(comparer.error) != null) {
                    comparer.error = fastPathMessage(StormChecksumOverTcp.lastTotals());
                    refusal = comparer.error;
                    StormJoinChecksumCache.invalidate();
                    LOGGER.error(
                            "Checksum failed on a fast-path join; the file the server named is"
                                    + " not reliable. Fast path disabled for the next join.");
                }
                return;
            }
            if (comparer.state != NetChecksum.Comparer.State.Success) {
                return;
            }
            settled = true;
            boolean groupWalk = comparer.currentIndex != NO_GROUP_WALK;
            String message = check(groupWalk);
            if (message != null) {
                comparer.error = message;
                comparer.state = NetChecksum.Comparer.State.Failed;
            }
        } catch (Throwable t) {
            warn(t);
        }
    }

    /**
     * {@code IngameState.enter} fires {@code OnGameStart} on the main thread and sends the
     * player-connect packet on the next line, so this is the last point where a missing total can
     * still be sent. A refusal found here is only recorded: the server's kick follows within
     * moments and {@link StormChecksumKickNotice} shows the recorded cause below it.
     */
    @SubscribeEvent
    public static void onGameStart(OnGameStartEvent event) {
        checkBeforeSpawn();
    }

    /**
     * Runs the pre-spawn check once per connection and returns the refusal on record. {@link
     * StormJoinChecksumCache} calls it before it records a join as accepted, so the order of the
     * two {@code OnGameStart} handlers does not matter.
     */
    public static synchronized @Nullable String checkBeforeSpawn() {
        try {
            Object connection = GameClient.connection;
            if (!GameClient.client || connection == null) {
                return null;
            }
            bind(connection, false);
            if (!checkedBeforeSpawn) {
                checkedBeforeSpawn = true;
                if (!verified && refusal == null && StormTcpChannel.isEstablished()) {
                    check(false);
                }
            }
        } catch (Throwable t) {
            warn(t);
        }
        return refusal;
    }

    private static @Nullable String check(boolean groupWalk) {
        String outcome = askServer();
        boolean[] repaired = new boolean[1];
        String message =
                decide(
                        outcome,
                        groupWalk,
                        StormFastResetLua.lastResetWasFast(),
                        StormChecksumOverTcp.lastTotals(),
                        () -> {
                            TotalReply reply = StormChecksumOverTcp.resendTotals();
                            repaired[0] = reply != null && reply.accepted();
                            return reply;
                        });
        if (message == null) {
            verified = repaired[0] || (outcome != null && StormChecksumGate.accepted(outcome));
            return null;
        }
        refusal = message;
        if (StormFastResetLua.lastResetWasFast()) {
            StormJoinChecksumCache.invalidate();
        }
        NetChecksum.Comparer comparer = NetChecksum.comparer;
        LOGGER.error(
                "Server will refuse this join at player-connect: gate={} groupWalk={}"
                        + " comparerState={} fastPath={} clientDoLuaChecksum={} totals={}",
                outcome,
                groupWalk,
                comparer.state,
                StormFastResetLua.lastResetWasFast(),
                ServerOptions.instance.doLuaChecksum.getValue(),
                StormChecksumOverTcp.lastTotals());
        return message;
    }

    /**
     * The message to fail the join with, or {@code null} to let it proceed.
     *
     * @param outcome the server's {@link StormChecksumGate} outcome, or {@code null} without one
     * @param groupWalk whether the client's comparison walked file groups before it succeeded
     * @param totals the server's reply to the totals, when the exchange ran over TCP
     * @param resend sends the totals once more and returns the server's reply, or {@code null}
     */
    static @Nullable String decide(
            @Nullable String outcome,
            boolean groupWalk,
            boolean fastPath,
            @Nullable TotalReply totals,
            Supplier<TotalReply> resend) {
        if (outcome == null) {
            return groupWalk ? mismatchMessage(totals, fastPath) : null;
        }
        if (StormChecksumGate.NO_TOTAL.equals(outcome)) {
            TotalReply reply = resend.get();
            if (reply == null) {
                LOGGER.warn(
                        "Server holds no checksum for this connection and the resend got no"
                                + " answer; continuing");
                return null;
            }
            if (reply.accepted()) {
                LOGGER.warn(
                        "Server held no checksum for this connection; resent the totals and it"
                                + " accepted them");
                return null;
            }
            return mismatchMessage(reply, fastPath);
        }
        if (StormChecksumGate.MISMATCH.equals(outcome)) {
            return mismatchMessage(totals, fastPath);
        }
        return null;
    }

    static String mismatchMessage(@Nullable TotalReply totals, boolean fastPath) {
        if (fastPath) {
            return fastPathMessage(totals);
        }
        return REFUSAL_HEAD
                + differing(totals)
                + ".\nThe file-by-file check found no single file to blame, so the server would"
                + " refuse\nto spawn your character (AccessDenied invalid-checksum) after the"
                + " full load.\nQuit to desktop and press Join in the Storm Launcher. If it"
                + " happens again,\nverify the game files in Steam and resubscribe to the"
                + " server's mods.";
    }

    static String fastPathMessage(@Nullable TotalReply totals) {
        return REFUSAL_HEAD
                + differing(totals)
                + ".\nStorm's quick join skipped the full file scan, so it cannot name the file"
                + " that differs.\nQuick join is now off for the next join. Quit to desktop and"
                + " press Join in the\nStorm Launcher - that join checks every file and names"
                + " the one to repair.";
    }

    private static String differing(@Nullable TotalReply totals) {
        return totals == null || totals.accepted() ? "" : " (" + totals.differing() + ")";
    }

    private static @Nullable String askServer() {
        if (!StormTcpChannel.isEstablished()) {
            return null;
        }
        HttpRequest.Builder builder = StormTcpChannel.authenticatedRequest(STATE_PATH);
        if (builder == null) {
            return null;
        }
        try {
            HttpResponse<byte[]> response = StormTcpChannel.send(builder.GET().build());
            if (response.statusCode() != 200) {
                LOGGER.info("Checksum state lookup returned {}", response.statusCode());
                return null;
            }
            return new String(response.body(), StandardCharsets.UTF_8).trim();
        } catch (Exception e) {
            LOGGER.info("Checksum state lookup failed ({})", e.toString());
            return null;
        }
    }

    private static void warn(Throwable t) {
        if (!warnedFailure) {
            warnedFailure = true;
            LOGGER.warn("Checksum guard failed", t);
        }
    }

    /** The server's verdict on the three totals in its reply to {@code PacketTotalChecksum}. */
    public record TotalReply(boolean lua, boolean script, boolean anim) {

        private static final short PACKET_TOTAL_CHECKSUM = 1;

        public boolean accepted() {
            return lua && script && anim;
        }

        /** The kinds of file the server rejected, for a message. */
        public String differing() {
            StringBuilder kinds = new StringBuilder();
            append(kinds, !lua, "Lua");
            append(kinds, !script, "script");
            append(kinds, !anim, "animation");
            return kinds.append(" files").toString();
        }

        private static void append(StringBuilder kinds, boolean differs, String kind) {
            if (differs) {
                kinds.append(kinds.length() == 0 ? "" : ", ").append(kind);
            }
        }

        /** Decodes a server {@code ChecksumPacket}; {@code null} unless it is the totals reply. */
        public static @Nullable TotalReply decode(@Nullable byte[] reply) {
            if (reply == null || reply.length < 5) {
                return null;
            }
            short packet = (short) (((reply[0] & 0xFF) << 8) | (reply[1] & 0xFF));
            if (packet != PACKET_TOTAL_CHECKSUM) {
                return null;
            }
            return new TotalReply(reply[2] != 0, reply[3] != 0, reply[4] != 0);
        }
    }
}
