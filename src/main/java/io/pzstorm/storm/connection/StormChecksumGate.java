package io.pzstorm.storm.connection;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.metrics.StormConnectionStageMetrics;
import zombie.characters.Capability;
import zombie.core.raknet.UdpConnection;
import zombie.network.ServerOptions;

/**
 * Server-side view of the checksum gate vanilla added to {@code GameServer.receivePlayerConnect} in
 * 42.23.0. The gate refuses a character with {@code AccessDenied invalid-checksum} unless the
 * connection's {@code checksumState} is {@code Done}, and its only trace is one line in the {@code
 * user} log that carries no cause. This class names the cause: it feeds the {@code
 * /storm/game/checksum/state} endpoint a Storm client asks before it spawns, and it logs and counts
 * every player-connect by outcome.
 *
 * <p>{@code checksumTime} tells a mismatch from a missing packet without any extra bookkeeping.
 * {@code ChecksumPacket.parseServer} stamps it with every total-checksum packet and nothing clears
 * it, so a zero means the server never processed one on this connection. A non-zero stamp with a
 * state other than {@code Done} means the totals differed, including the case where {@code
 * AntiCheatChecksumUpdate} put the state back to {@code Init} after 60 s.
 */
public final class StormChecksumGate {

    /** The connection's totals matched the server's. */
    public static final String PASSED = "passed";

    /** {@code DoLuaChecksum} is off or the role holds {@code BypassLuaChecksum}. */
    public static final String BYPASSED = "bypassed";

    /** The server never processed a total-checksum packet on this connection. */
    public static final String NO_TOTAL = "no_total";

    /** The server compared the client's totals and at least one differed. */
    public static final String MISMATCH = "mismatch";

    /** Every outcome, in the order the metric pre-resolves its series. */
    public static final String[] OUTCOMES = {PASSED, BYPASSED, NO_TOTAL, MISMATCH};

    private StormChecksumGate() {}

    /** True when vanilla's gate lets a connection with this outcome spawn. */
    public static boolean accepted(String outcome) {
        return PASSED.equals(outcome) || BYPASSED.equals(outcome);
    }

    static String classify(
            boolean checksumRequired,
            boolean roleBypasses,
            UdpConnection.ChecksumState state,
            long checksumTime) {
        if (!checksumRequired || roleBypasses) {
            return BYPASSED;
        }
        if (state == UdpConnection.ChecksumState.Done) {
            return PASSED;
        }
        return checksumTime == 0L ? NO_TOTAL : MISMATCH;
    }

    /** Main thread. The outcome vanilla's gate would reach for {@code connection} right now. */
    public static String outcome(UdpConnection connection) {
        return classify(
                ServerOptions.instance.doLuaChecksum.getValue(),
                connection.getRole() != null
                        && connection.getRole().hasCapability(Capability.BypassLuaChecksum),
                connection.checksumState,
                connection.checksumTime);
    }

    /** From the entry of {@code GameServer.receivePlayerConnect}, before vanilla's own gate. */
    public static void onPlayerConnect(Object connection, String username) {
        try {
            if (!(connection instanceof UdpConnection udp)) {
                return;
            }
            String outcome = outcome(udp);
            StormConnectionStageMetrics.recordChecksumGate(outcome);
            if (accepted(outcome)) {
                return;
            }
            LOGGER.warn(
                    "Checksum gate refuses player-connect for \"{}\" ({}): cause={} state={}"
                            + " lastTotal={} tcpSession={} clientStorm={} role={}",
                    username,
                    udp.getIDStr(),
                    outcome,
                    udp.checksumState,
                    describeAge(udp.checksumTime, System.currentTimeMillis()),
                    StormTcpSessionRegistry.isStormConnection(udp),
                    StormTcpSessionRegistry.clientStormVersion(udp),
                    udp.getRole() == null ? null : udp.getRole().getName());
        } catch (Throwable t) {
            LOGGER.error("Checksum gate diagnostics failed", t);
        }
    }

    static String describeAge(long checksumTime, long now) {
        return checksumTime == 0L ? "never" : (now - checksumTime) + "ms ago";
    }
}
