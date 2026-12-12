package io.jvmdoctor.jfr;

import jdk.jfr.Recording;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.locks.ReentrantLock;
import static org.junit.jupiter.api.Assertions.*;

class JfrAnalyzerTest {
    @TempDir Path directory;
    @Test void analyzesRealRecordingWithContentionAllocationAndGc() throws Exception {
        Path file = directory.resolve("real.jfr");
        Object monitor = new Object();
        ReentrantLock lock = new ReentrantLock();
        List<byte[]> retained = new ArrayList<>();
        try (Recording recording = new Recording()) {
            recording.enable("jdk.GCPhasePause");
            recording.enable("jdk.JavaMonitorEnter").withThreshold(java.time.Duration.ZERO);
            recording.enable("jdk.ThreadPark").withThreshold(java.time.Duration.ZERO);
            recording.enable("jdk.ObjectAllocationSample");
            recording.enable("jdk.ExecutionSample").withPeriod(java.time.Duration.ofMillis(10));
            recording.start();
            // Monitor contention: holder keeps the monitor while waiters queue.
            Thread holder = new Thread(() -> {
                synchronized (monitor) { sleep(400); }
            }, "monitor-holder");
            List<Thread> waiters = new ArrayList<>();
            holder.start(); sleep(50);
            for (int i = 0; i < 3; i++) {
                Thread waiter = new Thread(() -> { synchronized (monitor) { } }, "monitor-waiter-" + i);
                waiters.add(waiter); waiter.start();
            }
            // AQS contention: waiters park on a held ReentrantLock.
            lock.lock();
            List<Thread> parkers = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                Thread parker = new Thread(() -> { lock.lock(); lock.unlock(); }, "lock-waiter-" + i);
                parkers.add(parker); parker.start();
            }
            sleep(300);
            lock.unlock();
            // Allocation pressure + explicit GCs for pause events.
            for (int i = 0; i < 64; i++) retained.add(new byte[256 * 1024]);
            System.gc(); sleep(100); System.gc();
            holder.join(); for (Thread t : waiters) t.join(); for (Thread t : parkers) t.join();
            recording.stop();
            recording.dump(file);
        }
        assertEquals(64, retained.size());
        var summary = new JfrAnalyzer().analyze(file);
        assertTrue(summary.events() > 0);
        assertTrue(summary.monitorEvents() >= 1, "monitor contention must be counted: " + summary.describe());
        assertTrue(summary.monitorWaitTotalMs() > 0, "monitor wait time must be accumulated");
        assertTrue(summary.monitorWaitMaxMs() > 0 && summary.monitorWaitMaxMs() <= summary.monitorWaitTotalMs());
        assertTrue(summary.parkEvents() >= 1, "ThreadPark contention must be counted: " + summary.describe());
        assertTrue(summary.parkWaitTotalMs() > 0);
        assertTrue(summary.allocationEvents() > 0, "allocation samples must be counted: " + summary.describe());
        assertFalse(summary.allocationHotspots().isEmpty());
        assertTrue(summary.gcPauses() >= 1, "explicit GC must produce pause events: " + summary.describe());
        assertTrue(summary.maxPauseMs() >= summary.p95PauseMs());
        String text = summary.describe();
        assertTrue(text.contains("CONTENÇÃO"));
        assertTrue(text.contains("ALOCAÇÃO AMOSTRADA"));
    }
    private static void sleep(long millis) {
        try { Thread.sleep(millis); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
