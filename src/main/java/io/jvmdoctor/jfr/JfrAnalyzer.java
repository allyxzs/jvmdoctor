package io.jvmdoctor.jfr;

import java.nio.file.Path;
import java.util.*;
import jdk.jfr.consumer.*;

/** Streaming reader; bounded frequency maps and duration reservoir for large recordings. */
public final class JfrAnalyzer {
    public record Summary(String filename, long events, long gcPauses, double totalPauseMs,
                          double maxPauseMs, double p95PauseMs, boolean sampledPercentile,
                          long monitorEvents, List<String> hotspots, Map<String, Long> eventCounts) {
        public Summary { hotspots = List.copyOf(hotspots); eventCounts = Map.copyOf(eventCounts); }
        public String describe() {
            return String.format(Locale.ROOT,
                    "Arquivo: %s\nEventos: %,d\n\nPAUSAS DE GC (jdk.GCPhasePause)\nContagem: %d\nTempo acumulado: %.2f ms\nMáxima: %.2f ms\np95%s: %.2f ms\n\nCONTENÇÃO\nEventos JavaMonitorEnter: %d\n\nMÉTODOS MAIS AMOSTRADOS\n%s\n\nContagens de ExecutionSample são amostras, não duração exata. Ausência de evento não comprova ausência do problema. O perfil pode aplicar thresholds.",
                    filename, events, gcPauses, totalPauseMs, maxPauseMs, sampledPercentile ? " (estimado)" : "", p95PauseMs, monitorEvents,
                    hotspots.isEmpty() ? "Sem ExecutionSample com stack disponível." : String.join("\n", hotspots));
        }
    }
    public Summary analyze(Path file) throws java.io.IOException {
        long events = 0, pauses = 0, monitors = 0; double sum = 0, max = 0;
        Map<String, Long> counts = new TreeMap<>(), methods = new HashMap<>();
        List<Double> durations = new ArrayList<>(); Random random = new Random(42);
        try (RecordingFile recording = new RecordingFile(file)) {
            while (recording.hasMoreEvents()) {
                RecordedEvent event = recording.readEvent(); events++;
                String type = event.getEventType().getName();
                boundedIncrement(counts, type);
                if (type.equals("jdk.GCPhasePause")) {
                    double ms = event.getDuration().toNanos() / 1_000_000.0;
                    pauses++; sum += ms; max = Math.max(max, ms);
                    if (durations.size() < 10000) durations.add(ms);
                    else { long index = random.nextLong(pauses); if (index < 10000) durations.set((int) index, ms); }
                }
                if (type.equals("jdk.JavaMonitorEnter")) monitors++;
                if (type.equals("jdk.ExecutionSample") && event.getStackTrace() != null) {
                    var frames = event.getStackTrace().getFrames();
                    if (!frames.isEmpty()) {
                        var m = frames.getFirst().getMethod();
                        boundedIncrement(methods, m.getType().getName() + "." + m.getName() + m.getDescriptor());
                    }
                }
            }
        }
        durations.sort(Double::compare);
        double p95 = durations.isEmpty() ? 0 : durations.get((int) Math.ceil(durations.size() * .95) - 1);
        List<String> hot = methods.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .limit(10).map(e -> e.getValue() + " amostras  •  " + e.getKey()).toList();
        return new Summary(file.getFileName().toString(), events, pauses, sum, max, p95, pauses > 10000, monitors, hot, counts);
    }
    private static void boundedIncrement(Map<String, Long> map, String key) {
        String bucket = map.containsKey(key) || map.size() < 5000 ? key : "[outros / limite de cardinalidade]";
        map.merge(bucket, 1L, Long::sum);
    }
}
