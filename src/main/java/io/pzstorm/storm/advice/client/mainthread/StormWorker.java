package io.pzstorm.storm.advice.client.mainthread;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** One daemon thread for small blocking calls the client game thread hands off. */
final class StormWorker {

    private static final ExecutorService WORKER =
            Executors.newSingleThreadExecutor(
                    task -> {
                        Thread thread = new Thread(task, "StormClientWorker");
                        thread.setDaemon(true);
                        thread.setPriority(Thread.MIN_PRIORITY);
                        return thread;
                    });

    private StormWorker() {}

    static void run(Runnable task) {
        WORKER.execute(task);
    }
}
