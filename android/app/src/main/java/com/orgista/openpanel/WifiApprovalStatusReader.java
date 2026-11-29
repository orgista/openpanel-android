package com.orgista.openpanel;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import java.util.function.IntConsumer;

final class WifiApprovalStatusReader implements AutoCloseable {
    private final ExecutorService callbackExecutor = Executors.newSingleThreadExecutor();

    int read(BiFunction<Executor, IntConsumer, Runnable> register) throws InterruptedException {
        CountDownLatch ready = new CountDownLatch(1);
        int[] status = { WifiAddDecisions.APPROVAL_UNKNOWN };
        Runnable remove = register.apply(callbackExecutor, value -> {
            status[0] = value;
            ready.countDown();
        });
        try {
            ready.await(700, TimeUnit.MILLISECONDS);
            return status[0];
        } finally {
            try { remove.run(); } catch (Exception ignored) {}
        }
    }

    @Override public void close() {
        callbackExecutor.shutdownNow();
    }
}
