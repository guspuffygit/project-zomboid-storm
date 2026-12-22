package io.pzstorm.storm.jna.pulse;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * The recording sources of the PulseAudio or PipeWire server.
 *
 * @param defaultSource name of the default source, or null when the server has none
 * @param names names of every source the server lists, monitors included
 */
public record PulseSources(String defaultSource, List<String> names) {

    private static final long TIMEOUT_NANOS = 2_000_000_000L;

    /** Offset of {@code default_source_name} in {@code pa_server_info}. */
    private static final long DEFAULT_SOURCE_OFFSET = 56L;

    /** True when the server names a default source that it does not list. */
    public boolean isDefaultMissing() {
        return defaultSource != null && !defaultSource.isEmpty() && !names.contains(defaultSource);
    }

    /**
     * Asks the audio server for its sources on the calling thread.
     *
     * @throws IllegalStateException if the server does not answer in time
     * @throws UnsatisfiedLinkError if libpulse is not installed
     */
    public static PulseSources query() {
        PulseLibrary pulse = Native.load("libpulse.so.0", PulseLibrary.class);
        Pointer mainloop = require(pulse.pa_mainloop_new(), "mainloop");
        try {
            Pointer api = pulse.pa_mainloop_get_api(mainloop);
            Pointer context = require(pulse.pa_context_new(api, "Storm"), "context");
            try {
                return query(pulse, mainloop, context);
            } finally {
                pulse.pa_context_disconnect(context);
                pulse.pa_context_unref(context);
            }
        } finally {
            pulse.pa_mainloop_free(mainloop);
        }
    }

    private static PulseSources query(PulseLibrary pulse, Pointer mainloop, Pointer context) {
        long deadline = System.nanoTime() + TIMEOUT_NANOS;
        if (pulse.pa_context_connect(context, null, PulseLibrary.CONTEXT_NOAUTOSPAWN, null) < 0) {
            throw new IllegalStateException("no audio server to connect to");
        }
        await(pulse, mainloop, deadline, () -> isReady(pulse, context));

        String[] defaultSource = new String[1];
        PulseLibrary.ServerInfoCallback onServer =
                (c, info, userdata) -> {
                    if (info != null) {
                        defaultSource[0] = string(info.getPointer(DEFAULT_SOURCE_OFFSET));
                    }
                };
        run(pulse, mainloop, deadline, pulse.pa_context_get_server_info(context, onServer, null));

        List<String> names = new ArrayList<>();
        boolean[] complete = new boolean[1];
        PulseLibrary.SourceInfoCallback onSource =
                (c, info, endOfList, userdata) -> {
                    if (endOfList == 0 && info != null) {
                        names.add(string(info.getPointer(0L)));
                    } else if (endOfList > 0) {
                        complete[0] = true;
                    }
                };
        run(
                pulse,
                mainloop,
                deadline,
                pulse.pa_context_get_source_info_list(context, onSource, null));
        if (!complete[0]) {
            throw new IllegalStateException("the audio server did not finish its source list");
        }
        return new PulseSources(defaultSource[0], names);
    }

    private static boolean isReady(PulseLibrary pulse, Pointer context) {
        int state = pulse.pa_context_get_state(context);
        if (state == PulseLibrary.CONTEXT_FAILED || state == PulseLibrary.CONTEXT_TERMINATED) {
            throw new IllegalStateException("the audio server refused the connection");
        }
        return state == PulseLibrary.CONTEXT_READY;
    }

    private static void run(
            PulseLibrary pulse, Pointer mainloop, long deadline, Pointer operation) {
        require(operation, "operation");
        try {
            await(
                    pulse,
                    mainloop,
                    deadline,
                    () ->
                            pulse.pa_operation_get_state(operation)
                                    != PulseLibrary.OPERATION_RUNNING);
        } finally {
            pulse.pa_operation_unref(operation);
        }
    }

    private static void await(
            PulseLibrary pulse, Pointer mainloop, long deadline, BooleanSupplier done) {
        while (!done.getAsBoolean()) {
            int dispatched = pulse.pa_mainloop_iterate(mainloop, 0, null);
            if (dispatched < 0) {
                throw new IllegalStateException("the audio server connection failed");
            }
            if (dispatched == 0) {
                if (System.nanoTime() - deadline > 0) {
                    throw new IllegalStateException("the audio server did not answer in time");
                }
                try {
                    Thread.sleep(1L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("interrupted", e);
                }
            }
        }
    }

    private static Pointer require(Pointer pointer, String what) {
        if (pointer == null) {
            throw new IllegalStateException("libpulse returned no " + what);
        }
        return pointer;
    }

    private static String string(Pointer pointer) {
        return pointer == null ? null : pointer.getString(0L, "UTF-8");
    }
}
