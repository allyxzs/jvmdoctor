package io.jvmdoctor.core;

import java.time.Instant;
import java.util.*;

/** An immutable observation. -1 means an unavailable metric, never zero. */
public record Snapshot(Instant time, long nanoTime, long uptimeMillis,
        long heapUsed, long heapCommitted, long heapMax, long nonHeapUsed,
        long gcCount, long gcMillis, double processCpu,
        int threadCount, int peakThreads, List<ThreadRow> threads,
        Set<Long> deadlockedIds, Optional<PostGc> postGc, List<String> notes) {
    public Snapshot {
        threads = List.copyOf(threads); deadlockedIds = Set.copyOf(deadlockedIds);
        notes = List.copyOf(notes);
    }
    public double heapRatio() { return heapMax > 0 ? (double) heapUsed / heapMax : -1; }
    public record PostGc(String key, long endMillis, long usedBytes) {}
    public record ThreadRow(long id, String name, String state, double cpuPercent,
                            String lock, String owner, List<String> stack) {
        public ThreadRow { stack = List.copyOf(stack); }
        public String dump() {
            return "\"" + name + "\" #" + id + " " + state + "\n  lock: " + lock
                    + " | owner: " + owner + "\n" + String.join("\n", stack.stream().map(s -> "    at " + s).toList());
        }
    }
}
