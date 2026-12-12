package io.jvmdoctor.core;

import java.util.*;

/** Heuristics explain evidence; none claims that growth proves a memory leak. */
public final class Diagnostics {
    public record Finding(String severity, String code, String title, String evidence, String recommendation) {}
    private final ArrayDeque<Snapshot.PostGc> afterGc = new ArrayDeque<>();
    private final Set<String> seen = new HashSet<>();
    private Snapshot previous;
    private double gcCost = -1;
    public double gcCostPercent() { return gcCost; }
    public int postGcPoints() { return afterGc.size(); }
    public List<Finding> accept(Snapshot s) {
        gcCost = previous != null ? gcCost(previous, s) : -1;
        s.postGc().ifPresent(p -> {
            if (seen.add(p.key())) {
                afterGc.addLast(p);
                while (afterGc.size() > 180) seen.remove(afterGc.removeFirst().key());
            }
        });
        List<Finding> result = new ArrayList<>();
        if (!s.deadlockedIds().isEmpty()) {
            var names = s.threads().stream().filter(t -> s.deadlockedIds().contains(t.id()))
                    .map(t -> t.name() + " (#" + t.id() + ")").sorted().toList();
            String involved = names.isEmpty() ? new TreeSet<>(s.deadlockedIds()).toString() : String.join(", ", names);
            result.add(new Finding("CRÍTICO", "DEADLOCK", "Deadlock confirmado",
                    "Threads envolvidas: " + involved,
                    "Revise a ordem de aquisição dos locks e as stacks na aba Threads. Considere tryLock com timeout quando adequado."));
        }
        if (s.heapRatio() >= .85) result.add(new Finding("ATENÇÃO", "HEAP", "Heap sob pressão",
                String.format(Locale.ROOT, "Uso de %.1f%% do limite máximo.", s.heapRatio() * 100),
                "Correlacione retenção, taxa de alocação e pausas antes de alterar -Xmx. Verifique limites do contêiner."));
        if (gcCost >= 10) result.add(new Finding("ATENÇÃO", "GC", "Custo agregado de GC elevado",
                String.format(Locale.ROOT, "Soma do tempo dos coletores / intervalo: %.1f%%.", gcCost),
                "Inspecione pausas no JFR e os pontos de alocação. Este índice pode sobrepor coletores; não equivale a tempo stop-the-world."));
        // BLOCKED covers monitors only; threads parked on an owned AQS lock
        // (ReentrantLock etc.) show as WAITING/TIMED_WAITING with a lock owner.
        // Condition waits have no owner and are not contention.
        long blocked = s.threads().stream().filter(t -> t.state().equals("BLOCKED")).count();
        long lockWaiting = s.threads().stream().filter(t ->
                (t.state().equals("WAITING") || t.state().equals("TIMED_WAITING"))
                        && !"—".equals(t.owner())).count();
        if (blocked + lockWaiting >= 3) result.add(new Finding("ATENÇÃO", "CONTENTION", "Threads bloqueadas",
                blocked + " thread(s) aguardam monitores e " + lockWaiting
                        + " aguardam locks com proprietário nesta amostra.",
                "Compare o proprietário dos locks e eventos JavaMonitorEnter no JFR; reduza trabalho dentro de synchronized e de seções com lock."));
        if (s.processCpu() >= .85) result.add(new Finding("ATENÇÃO", "CPU", "CPU do processo elevada",
                String.format(Locale.ROOT, "Carga recente do processo: %.1f%%.", s.processCpu() * 100),
                "Grave um perfil JFR e investigue os métodos mais amostrados antes de otimizar."));
        leakFinding(s.heapMax()).ifPresent(result::add);
        previous = s;
        return List.copyOf(result);
    }
    public static double gcCost(Snapshot a, Snapshot b) {
        if (a.gcMillis() < 0 || b.gcMillis() < a.gcMillis() || b.nanoTime() <= a.nanoTime()) return -1;
        return (b.gcMillis() - a.gcMillis()) * 100_000_000.0 / (b.nanoTime() - a.nanoTime());
    }
    private Optional<Finding> leakFinding(long heapMax) {
        var p = new ArrayList<>(afterGc);
        if (p.size() < 6 || heapMax <= 0) return Optional.empty();
        var first = p.getFirst(); var last = p.getLast();
        double minutes = (last.endMillis() - first.endMillis()) / 60000.0;
        long growth = last.usedBytes() - first.usedBytes();
        if (minutes < 1 || growth < Math.max(8L * 1024 * 1024, heapMax * .05)) return Optional.empty();
        double mx = 0, my = 0;
        for (var v : p) { mx += (v.endMillis() - first.endMillis()) / 60000.0; my += v.usedBytes() / 1048576.0; }
        mx /= p.size(); my /= p.size();
        double xx = 0, xy = 0, yy = 0; int rising = 0;
        for (int i = 0; i < p.size(); i++) {
            var v = p.get(i); double x = (v.endMillis() - first.endMillis()) / 60000.0 - mx;
            double y = v.usedBytes() / 1048576.0 - my;
            xx += x*x; xy += x*y; yy += y*y;
            if (i > 0 && v.usedBytes() > p.get(i-1).usedBytes()) rising++;
        }
        double slope = xx > 0 ? xy / xx : 0;
        double r2 = xx * yy > 0 ? xy * xy / (xx * yy) : 0;
        if (slope < 1 || r2 < .7 || rising < .75 * (p.size() - 1)) return Optional.empty();
        return Optional.of(new Finding("INVESTIGAR", "LEAK_SUSPECT", "Possível retenção crescente",
                String.format(Locale.ROOT, "%d observações pós-GC, %.1f min, +%.1f MiB, tendência %.1f MiB/min (R² %.2f).", p.size(), minutes, growth / 1048576.0, slope, r2),
                "Indício, não confirmação de vazamento. Coletores jovens, aquecimento e caches também elevam o piso. Compare heap dumps e caminhos até GC roots em uma ferramenta de análise."));
    }
}
