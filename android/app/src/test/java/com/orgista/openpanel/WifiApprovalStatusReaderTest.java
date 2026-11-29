package com.orgista.openpanel;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

public class WifiApprovalStatusReaderTest {
    @Test public void deliversApprovalWhileEveryCallingWorkerIsWaiting() throws Exception {
        ExecutorService workers = Executors.newFixedThreadPool(3);
        CountDownLatch waiting = new CountDownLatch(3);
        AtomicInteger removed = new AtomicInteger();
        try (WifiApprovalStatusReader reader = new WifiApprovalStatusReader()) {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                results.add(workers.submit(() -> reader.read((executor, listener) -> {
                    waiting.countDown();
                    executor.execute(() -> {
                        try {
                            if (waiting.await(2, TimeUnit.SECONDS)) listener.accept(WifiAddDecisions.APPROVAL_APPROVED_BY_USER);
                        } catch (InterruptedException error) {
                            Thread.currentThread().interrupt();
                        }
                    });
                    return removed::incrementAndGet;
                })));
            }
            for (Future<Integer> result : results) {
                assertEquals(WifiAddDecisions.APPROVAL_APPROVED_BY_USER, result.get(3, TimeUnit.SECONDS).intValue());
            }
            assertEquals(3, removed.get());
        } finally {
            workers.shutdownNow();
            assertTrue(workers.awaitTermination(3, TimeUnit.SECONDS));
        }
    }

    @Test public void removesTheListenerWhenApprovalTimesOut() throws Exception {
        AtomicInteger removed = new AtomicInteger();
        try (WifiApprovalStatusReader reader = new WifiApprovalStatusReader()) {
            assertEquals(WifiAddDecisions.APPROVAL_UNKNOWN,
                reader.read((executor, listener) -> removed::incrementAndGet));
            assertEquals(1, removed.get());
        }
    }
}
