package io.jvmdoctor.jfr;

import java.nio.file.Path;
import java.util.*;
import jdk.jfr.consumer.*;

/** Streaming reader; bounded frequency maps and duration reservoir for large recordings. */
public final class JfrAnalyzer {
    public record Summary(String filename, long events, long gcPauses, double totalPauseMs,
                          double maxPauseMs, double p95PauseMs, boolean sampledPercentile,
                          long monitorEvents, double monitorWaitTotalMs, double monitorWaitMaxMs,
                          long parkEvents, double parkWaitTotalMs,
                          long allocationEvents, List<String> allocationHotspots,
                          List<String> hotspots, Map<String, Long> eventCounts) {
        public Summary {
            hotspots = List.copyOf(hotspots); allocationHotspots = List.copyOf(allocationHotspots);
            eventCounts = Map.copyOf(eventCounts);
        }
        public String describe() {
            return String.format(Locale.ROOT,
                    "Arquivo: %s\nEventos: %,d\n\nPAUSAS DE GC (jdk.GCPhasePause)\nContagem: %d\nTempo acumulado: %.2f ms\nMáxima: %.2f ms\np95%s: %.2f ms\n\nCONTENÇÃO\nJavaMonitorEnter: %d eventos, espera acumulada %.2f ms, máxima %.2f ms\nThreadPark (locks AQS/ReentrantLock): %d eventos, espera acumulada %.2f ms\n\nALOCAÇÃO AMOSTRADA (%d eventos)\n%s\n\nMÉTODOS MAIS AMOSTRADOS\n%s\n\nContagens de ExecutionSample são amostras, não duração exata. Alocação amostrada estima volume por classe, não o total exato. Ausência de evento não comprova ausência do problema. O perfil pode aplicar thresholds.",
                    filename, events, gcPauses, totalPauseMs, maxPauseMs, sampledPercentile ? " (estimado)" : "", p95PauseMs,
                    monitorEvents, monitorWaitTotalMs, monitorWaitMaxMs, parkEvents, parkWaitTotalMs,
                    allocationEvents,
                    allocationHotspots.isEmpty() ? "Sem eventos de alocação com classe disponível." : String.join("\n", allocationHotspots),
                    hotspots.isEmpty() ? "Sem ExecutionSample com stack disponível." : String.join("\n", hotspots));
        }
    }
    public Summary analyze(Path file) throws java.io.IOException {
        long events = 0, pauses = 0, monitors = 0, parks = 0, allocations = 0;
        double sum = 0, max = 0, monitorWait = 0, monitorWaitMax = 0, parkWait = 0;
        Map<String, Long> counts = new TreeMap<>(), methods = new HashMap<>(), allocationBytes = new HashMap<>();
        List<Double> durations = new ArrayList<>(); Random random = new Random(42);
        try (RecordingFile recording = new RecordingFile(file)) {
            while (recording.hasMoreEvents()) {
                RecordedEvent event = recording.readEvent(); events++;
                String type = event.getEventType().getName();
                boundedIncrement(counts, type);
                switch (type) {
                    case "jdk.GCPhasePause" -> {
                        double ms = event.getDuration().toNanos() / 1_000_000.0;
                        pauses++; sum += ms; max = Math.max(max, ms);
                        if (durations.size() < 10000) durations.add(ms);
                        else { long index = random.nextLong(pauses); if (index < 10000) durations.set((int) index, ms); }
                    }
                    case "jdk.JavaMonitorEnter" -> {
                        double ms = event.getDuration().toNanos() / 1_000_000.0;
                        monitors++; monitorWait += ms; monitorWaitMax = Math.max(monitorWaitMax, ms);
                    }
                    case "jdk.ThreadPark" -> { parks++; parkWait += event.getDuration().toNanos() / 1_000_000.0; }
                    case "jdk.ObjectAllocationSample", "jdk.ObjectAllocationInNewTLAB", "jdk.ObjectAllocationOutsideTLAB" -> {
                        var objectClass = event.getClass("objectClass");
                        if (objectClass != null) {
                            allocations++;
                            long bytes = event.hasField("weight") ? event.getLong("weight")
                                    : event.hasField("allocationSize") ? event.getLong("allocationSize") : 0;
                            boundedAdd(allocationBytes, prettyClassName(objectClass.getName()), Math.max(0, bytes));
                        }
                    }
                    case "jdk.ExecutionSample" -> {
                        if (event.getStackTrace() != null) {
                            var frames = event.getStackTrace().getFrames();
                            if (!frames.isEmpty()) {
                                var m = frames.getFirst().getMethod();
                                boundedIncrement(methods, m.getType().getName() + "." + m.getName() + m.getDescriptor());
                            }
                        }
                    }
                    default -> { }
                }
            }
        }
        durations.sort(Double::compare);
        double p95 = durations.isEmpty() ? 0 : durations.get((int) Math.ceil(durations.size() * .95) - 1);
        List<String> hot = methods.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .limit(10).map(e -> e.getValue() + " amostras  •  " + e.getKey()).toList();
        List<String> allocationHot = allocationBytes.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed()).limit(10)
                .map(e -> String.format(Locale.ROOT, "%.2f MiB amostrados  •  %s", e.getValue() / 1048576.0, e.getKey())).toList();
        return new Summary(file.getFileName().toString(), events, pauses, sum, max, p95, pauses > 10000,
                monitors, monitorWait, monitorWaitMax, parks, parkWait, allocations, allocationHot, hot, counts);
    }
    /** JFR reports array classes as JVM descriptors ([B, [Ljava.lang.String;). */
    static String prettyClassName(String name) {
        if (!name.startsWith("[")) return name;
        int dimensions = 0;
        while (dimensions < name.length() && name.charAt(dimensions) == '[') dimensions++;
        String base = switch (name.substring(dimensions)) {
            case "Z" -> "boolean"; case "B" -> "byte"; case "C" -> "char"; case "S" -> "short";
            case "I" -> "int"; case "J" -> "long"; case "F" -> "float"; case "D" -> "double";
            default -> {
                String rest = name.substring(dimensions);
                yield rest.startsWith("L") && rest.endsWith(";") ? rest.substring(1, rest.length() - 1) : rest;
            }
        };
        return base + "[]".repeat(dimensions);
    }
    private static void boundedIncrement(Map<String, Long> map, String key) {
        boundedAdd(map, key, 1L);
    }
    private static void boundedAdd(Map<String, Long> map, String key, long delta) {
        String bucket = map.containsKey(key) || map.size() < 5000 ? key : "[outros / limite de cardinalidade]";
        map.merge(bucket, delta, Long::sum);
    }
}
