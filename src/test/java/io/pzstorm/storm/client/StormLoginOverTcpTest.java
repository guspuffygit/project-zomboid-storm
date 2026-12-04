package io.pzstorm.storm.client;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import io.pzstorm.storm.UnitTest;
import io.pzstorm.storm.connection.StormTcpLogin;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Test;

class StormLoginOverTcpTest implements UnitTest {

    /**
     * Steam mode: vanilla sets {@code GameClient.connection} before it sends the Login, so the
     * handshake can finish first. The watcher's poll must still post a Login held after that, and
     * must post it once.
     */
    @Test
    void loginHeldAfterTheSessionExistsIsPostedOnceByTheNextPoll() throws Exception {
        AtomicInteger posts = new AtomicInteger();
        withLoginServer(
                new byte[0],
                posts,
                () -> {
                    StormLoginOverTcp.hold(null, new byte[] {1, 2, 3});

                    StormTcpChannel.pollLogin(System.currentTimeMillis());
                    assertEquals(1, posts.get());

                    StormTcpChannel.pollLogin(System.currentTimeMillis());
                    assertEquals(1, posts.get(), "a delivered reply must not be posted again");
                });
    }

    /**
     * The main thread reports a malformed reply; until it has, a poll must not post a second time.
     */
    @Test
    void malformedReplyIsNotPostedAgainByTheNextPoll() throws Exception {
        AtomicInteger posts = new AtomicInteger();
        withLoginServer(
                new byte[] {0, 1, 0},
                posts,
                () -> {
                    StormLoginOverTcp.hold(null, new byte[] {1, 2, 3});

                    StormTcpChannel.pollLogin(System.currentTimeMillis());
                    StormTcpChannel.pollLogin(System.currentTimeMillis());

                    assertEquals(1, posts.get());
                });
    }

    /** A frame stream holding one frame of {@code length} bytes. */
    private static byte[] oneFrame(short id, int length) {
        ByteBuffer buffer = ByteBuffer.allocate(6 + length);
        buffer.putShort(id).putInt(length);
        for (int i = 0; i < length; i++) {
            buffer.put((byte) i);
        }
        return buffer.array();
    }

    private static byte[] gzip(byte[] bytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(out)) {
            gz.write(bytes);
        }
        return out.toByteArray();
    }

    private static void respond(HttpExchange exchange, int status, String type, byte[] body)
            throws IOException {
        exchange.getRequestBody().readAllBytes();
        if (type != null) {
            exchange.getResponseHeaders().set("Content-Type", type);
        }
        exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    @SuppressWarnings("unchecked")
    private static List<StormLoginOverTcp.Frame> pendingFrames() throws Exception {
        Field field = StormLoginOverTcp.class.getDeclaredField("pendingFrames");
        field.setAccessible(true);
        return (List<StormLoginOverTcp.Frame>) field.get(null);
    }

    @Test
    void gzipReplyFromV2IsGunzippedAndDecoded() throws Exception {
        byte[] frames = oneFrame((short) 7, 300_000);
        List<String> paths = new CopyOnWriteArrayList<>();
        withHandler(
                exchange -> {
                    paths.add(exchange.getRequestURI().getPath());
                    respond(exchange, 200, StormTcpLogin.GZIP_FRAMES_CONTENT_TYPE, gzip(frames));
                },
                () -> {
                    StormLoginOverTcp.hold(null, new byte[] {1, 2, 3});
                    StormTcpChannel.pollLogin(System.currentTimeMillis());

                    assertEquals(List.of(StormLoginOverTcp.PATH_V2), paths);
                    List<StormLoginOverTcp.Frame> pending = uncheck(() -> pendingFrames());
                    assertEquals(1, pending.size());
                    assertEquals(7, pending.get(0).id());
                    assertEquals(300_000, pending.get(0).payload().length);
                });
    }

    @Test
    void serverWithoutV2Gets404AndTheLoginMovesToV1() throws Exception {
        byte[] frames = oneFrame((short) 9, 4);
        List<String> paths = new CopyOnWriteArrayList<>();
        withHandler(
                exchange -> {
                    String path = exchange.getRequestURI().getPath();
                    paths.add(path);
                    if (path.equals(StormLoginOverTcp.PATH_V2)) {
                        respond(exchange, 404, null, new byte[0]);
                    } else {
                        respond(exchange, 200, "application/octet-stream", frames);
                    }
                },
                () -> {
                    StormLoginOverTcp.hold(null, new byte[] {1, 2, 3});
                    StormTcpChannel.pollLogin(System.currentTimeMillis());

                    assertEquals(List.of(StormLoginOverTcp.PATH_V2, StormLoginOverTcp.PATH), paths);
                    List<StormLoginOverTcp.Frame> pending = uncheck(() -> pendingFrames());
                    assertEquals(1, pending.size());
                    assertEquals(9, pending.get(0).id());
                });
    }

    @Test
    void gunzipRejectsCorruptAndOversizedReplies() throws Exception {
        assertThrows(
                StormLoginOverTcp.MalformedReplyException.class,
                () -> StormLoginOverTcp.gunzip(new byte[] {1, 2, 3}));

        byte[] bomb = gzip(new byte[StormLoginOverTcp.MAX_REPLY_BYTES + 1]);
        assertThrows(
                StormLoginOverTcp.MalformedReplyException.class,
                () -> StormLoginOverTcp.gunzip(bomb));

        byte[] frames = oneFrame((short) 3, 10);
        assertArrayEquals(frames, StormLoginOverTcp.gunzip(gzip(frames)));
    }

    private interface ThrowingSupplier<T> {
        T get() throws Exception;
    }

    private static <T> T uncheck(ThrowingSupplier<T> supplier) {
        try {
            return supplier.get();
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static void withLoginServer(byte[] reply, AtomicInteger posts, Runnable body)
            throws Exception {
        withHandler(
                exchange -> {
                    posts.incrementAndGet();
                    respond(exchange, 200, null, reply);
                },
                body);
    }

    private static void withHandler(HttpHandler handler, Runnable body) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(StormLoginOverTcp.PATH, handler);
        server.start();
        Field session = StormTcpChannel.class.getDeclaredField("session");
        session.setAccessible(true);
        try {
            session.set(
                    null,
                    new StormTcpChannel.Session(
                            "http://127.0.0.1:" + server.getAddress().getPort(), "token", "test"));
            body.run();
        } finally {
            session.set(null, null);
            StormLoginOverTcp.reset();
            server.stop(0);
        }
    }

    @Test
    void decodeReadsEveryFrame() throws Exception {
        ByteBuffer buffer = ByteBuffer.allocate(64);
        buffer.putShort((short) 12).putInt(3).put(new byte[] {1, 2, 3});
        buffer.putShort((short) 34).putInt(0);
        byte[] body = new byte[buffer.position()];
        buffer.rewind();
        buffer.get(body);

        List<StormLoginOverTcp.Frame> frames = StormLoginOverTcp.decode(body);

        assertEquals(2, frames.size());
        assertEquals(12, frames.get(0).id());
        assertArrayEquals(new byte[] {1, 2, 3}, frames.get(0).payload());
        assertEquals(34, frames.get(1).id());
        assertEquals(0, frames.get(1).payload().length);
    }

    @Test
    void decodeOfEmptyBodyIsEmpty() throws Exception {
        assertTrue(StormLoginOverTcp.decode(new byte[0]).isEmpty());
    }

    @Test
    void decodeRejectsOversizedAndTruncatedFrames() {
        byte[] oversized = {0, 1, 0x7f, 0x7f, 0x7f, 0x7f, 1};
        assertThrows(
                StormLoginOverTcp.MalformedReplyException.class,
                () -> StormLoginOverTcp.decode(oversized));

        byte[] negative = {0, 1, (byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0xff};
        assertThrows(
                StormLoginOverTcp.MalformedReplyException.class,
                () -> StormLoginOverTcp.decode(negative));

        byte[] truncatedHeader = {0, 1, 0};
        assertThrows(
                StormLoginOverTcp.MalformedReplyException.class,
                () -> StormLoginOverTcp.decode(truncatedHeader));
    }
}
