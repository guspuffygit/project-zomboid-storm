package io.pzstorm.storm.jna.pulse;

import com.sun.jna.Callback;
import com.sun.jna.Library;
import com.sun.jna.Pointer;

/** The libpulse client calls Storm needs. PipeWire provides the same library. */
interface PulseLibrary extends Library {

    int CONTEXT_NOAUTOSPAWN = 1;
    int CONTEXT_READY = 4;
    int CONTEXT_FAILED = 5;
    int CONTEXT_TERMINATED = 6;
    int OPERATION_RUNNING = 0;

    interface ServerInfoCallback extends Callback {
        void invoke(Pointer context, Pointer info, Pointer userdata);
    }

    interface SourceInfoCallback extends Callback {
        void invoke(Pointer context, Pointer info, int endOfList, Pointer userdata);
    }

    Pointer pa_mainloop_new();

    Pointer pa_mainloop_get_api(Pointer mainloop);

    int pa_mainloop_iterate(Pointer mainloop, int block, Pointer returnValue);

    void pa_mainloop_free(Pointer mainloop);

    Pointer pa_context_new(Pointer mainloopApi, String name);

    int pa_context_connect(Pointer context, String server, int flags, Pointer spawnApi);

    int pa_context_get_state(Pointer context);

    void pa_context_disconnect(Pointer context);

    void pa_context_unref(Pointer context);

    Pointer pa_context_get_server_info(
            Pointer context, ServerInfoCallback callback, Pointer userdata);

    Pointer pa_context_get_source_info_list(
            Pointer context, SourceInfoCallback callback, Pointer userdata);

    int pa_operation_get_state(Pointer operation);

    void pa_operation_unref(Pointer operation);
}
