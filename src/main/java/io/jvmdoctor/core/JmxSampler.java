package io.jvmdoctor.core;

import java.lang.management.*;
import java.time.Instant;
import java.util.*;
import javax.management.*;
import static java.lang.management.ManagementFactory.*;

/** Single-thread confined sampler; does not force GC or enable CPU/contention measurement. */
public final class JmxSampler {
    private final MemoryMXBean memory;
    private final ThreadMXBean threading;
    private final RuntimeMXBean runtime;
    private final List<GarbageCollectorMXBean> collectors;
    private final List<com.sun.management.GarbageCollectorMXBean> extendedCollectors = new ArrayList<>();
    private final Set<String> heapPools = new HashSet<>();
    private final com.sun.management.OperatingSystemMXBean os;
    private final Map<Long, Long> previousCpu = new HashMap<>();
    private long previousNanos;
    public JmxSampler(MBeanServerConnection server) throws java.io.IOException {
        memory = newPlatformMXBeanProxy(server, MEMORY_MXBEAN_NAME, MemoryMXBean.class);
        threading = newPlatformMXBeanProxy(server, THREAD_MXBEAN_NAME, ThreadMXBean.class);
        runtime = newPlatformMXBeanProxy(server, RUNTIME_MXBEAN_NAME, RuntimeMXBean.class);
        collectors = getPlatformMXBeans(server, GarbageCollectorMXBean.class);
        for (var pool : getPlatformMXBeans(server, MemoryPoolMXBean.class))
            if (pool.getType() == MemoryType.HEAP) heapPools.add(pool.getName());
        for (var gc : collectors) {
            try { extendedCollectors.add(newPlatformMXBeanProxy(server, gc.getObjectName().toString(), com.sun.management.GarbageCollectorMXBean.class)); }
            catch (IllegalArgumentException ignored) { /* Optional HotSpot extension. */ }
        }
        com.sun.management.OperatingSystemMXBean candidate;
        try { candidate = newPlatformMXBeanProxy(server, OPERATING_SYSTEM_MXBEAN_NAME, com.sun.management.OperatingSystemMXBean.class); }
        catch (IllegalArgumentException e) { candidate = null; }
        os = candidate;
    }
    public Snapshot sample() {
        long now = System.nanoTime();
        MemoryUsage heap = memory.getHeapMemoryUsage();
        List<String> notes = new ArrayList<>();
        long count = 0, millis = 0;
        for (var gc : collectors) {
            long c = gc.getCollectionCount(), t = gc.getCollectionTime();
            count = count < 0 || c < 0 ? -1 : count + c;
            millis = millis < 0 || t < 0 ? -1 : millis + t;
        }
        if (collectors.isEmpty()) { count = -1; millis = -1; }
        Snapshot.PostGc latest = null;
        for (var gc : extendedCollectors) {
            try {
                var info = gc.getLastGcInfo();
                if (info == null) continue;
                var usage = info.getMemoryUsageAfterGc();
                if (!usage.keySet().containsAll(heapPools) || heapPools.isEmpty()) continue;
                long used = heapPools.stream().mapToLong(name -> usage.get(name).getUsed()).sum();
                if (latest == null || info.getEndTime() > latest.endMillis())
                    latest = new Snapshot.PostGc(gc.getName() + ":" + info.getId(), info.getEndTime(), used);
            } catch (UnsupportedOperationException | IllegalArgumentException e) { /* Unavailable extension. */ }
        }
        if (latest == null) notes.add("Sem observação pós-GC disponível; suspeita de vazamento ainda não avaliada.");
        boolean synchronizers = threading.isSynchronizerUsageSupported();
        long[] dead = synchronizers ? threading.findDeadlockedThreads() : threading.findMonitorDeadlockedThreads();
        if (!synchronizers) notes.add("Deadlocks: JVM permite verificar apenas monitores.");
        Set<Long> deadlocked = new HashSet<>();
        if (dead != null) for (long id : dead) deadlocked.add(id);
        boolean cpuEnabled = threading.isThreadCpuTimeSupported() && threading.isThreadCpuTimeEnabled();
        if (!cpuEnabled) notes.add("CPU por thread indisponível/desativada na JVM alvo.");
        Map<Long, Long> currentCpu = new HashMap<>();
        List<Snapshot.ThreadRow> rows = new ArrayList<>();
        for (var info : threading.getThreadInfo(threading.getAllThreadIds(), 32)) {
            if (info == null) continue; // A thread may end between the two JMX calls.
            long cpu = cpuEnabled ? threading.getThreadCpuTime(info.getThreadId()) : -1;
            Long before = previousCpu.get(info.getThreadId());
            double load = before != null && before >= 0 && cpu >= before && now > previousNanos
                    ? 100.0 * (cpu - before) / (now - previousNanos) : -1;
            currentCpu.put(info.getThreadId(), cpu);
            rows.add(new Snapshot.ThreadRow(info.getThreadId(), info.getThreadName(), info.getThreadState().name(),
                    load, Objects.toString(info.getLockName(), "—"), Objects.toString(info.getLockOwnerName(), "—"),
                    Arrays.stream(info.getStackTrace()).map(Object::toString).toList()));
        }
        previousCpu.clear(); previousCpu.putAll(currentCpu); previousNanos = now;
        rows.sort(Comparator.comparingDouble(Snapshot.ThreadRow::cpuPercent).reversed());
        notes.add("ThreadMXBean observa threads de plataforma; virtual threads não estão incluídas.");
        double processCpu = os == null ? -1 : os.getProcessCpuLoad();
        return new Snapshot(Instant.now(), now, runtime.getUptime(), heap.getUsed(), heap.getCommitted(), heap.getMax(),
                memory.getNonHeapMemoryUsage().getUsed(), count, millis, processCpu,
                threading.getThreadCount(), threading.getPeakThreadCount(), rows, deadlocked, Optional.ofNullable(latest), notes);
    }
}
