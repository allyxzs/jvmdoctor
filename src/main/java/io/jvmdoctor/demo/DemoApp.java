package io.jvmdoctor.demo;

import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.locks.ReentrantLock;

/** Intentional, bounded pathology for a disposable LOCAL JVM. Never load into production. */
public final class DemoApp {
    private static final List<byte[]> RETAINED = new ArrayList<>();
    private static volatile long blackhole;
    public static void main(String[] args) throws Exception {
        String scenario = args.length > 0 ? args[0] : "mixed";
        int seconds = args.length > 1 ? Integer.parseInt(args[1]) : 180;
        if (!Set.of("healthy", "memory", "deadlock", "gc", "mixed").contains(scenario) || seconds < 1 || seconds > 3600)
            throw new IllegalArgumentException("Uso: DemoApp [healthy|memory|deadlock|gc|mixed] [1..3600 segundos]");
        System.out.println("JVMDoctor demo | PID " + ProcessHandle.current().pid() + " | " + scenario + " | " + seconds + " s");
        System.out.flush();
        if (scenario.equals("deadlock") || scenario.equals("mixed")) startDeadlock();
        Thread cpu = new Thread(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                for (int i = 0; i < 200000; i++) blackhole += Long.rotateLeft(i, 3);
                try { Thread.sleep(35); } catch (InterruptedException e) { return; }
            }
        }, "demo-calculation"); cpu.setDaemon(true); cpu.start();
        long deadline = System.nanoTime() + seconds * 1_000_000_000L;
        int tick = 0;
        while (System.nanoTime() < deadline) {
            if ((scenario.equals("memory") || scenario.equals("mixed")) && RETAINED.size() < 96)
                RETAINED.add(new byte[1024 * 1024]); // Bounded at 96 MiB, not an unbounded leak.
            if (scenario.equals("gc") || scenario.equals("mixed")) {
                for (int i = 0; i < 24; i++) { byte[] transientBuffer = new byte[512 * 1024]; blackhole += transientBuffer[0]; }
            }
            if (!scenario.equals("healthy") && ++tick % 3 == 0) System.gc(); // Demo only, to make the post-GC trend observable.
            Thread.sleep(1000);
        }
        System.out.println("Demo finalizada. Retenção limitada: " + RETAINED.size() + " MiB.");
    }
    public static void startDeadlock() throws InterruptedException {
        ReentrantLock a = new ReentrantLock(), b = new ReentrantLock();
        CountDownLatch acquired = new CountDownLatch(2);
        Thread one = lockedWorker("demo-deadlock-A", a, b, acquired);
        Thread two = lockedWorker("demo-deadlock-B", b, a, acquired);
        one.start(); two.start(); acquired.await();
    }
    private static Thread lockedWorker(String name, ReentrantLock first, ReentrantLock second, CountDownLatch acquired) {
        Thread t = new Thread(() -> {
            first.lock();
            try { acquired.countDown(); acquired.await(); second.lock(); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            finally { if (second.isHeldByCurrentThread()) second.unlock(); first.unlock(); }
        }, name);
        t.setDaemon(true); return t;
    }
}
