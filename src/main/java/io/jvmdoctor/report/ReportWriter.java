package io.jvmdoctor.report;

import io.jvmdoctor.core.*;
import io.jvmdoctor.jfr.JfrAnalyzer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Offline report: no JavaScript, network resources or executable data. */
public final class ReportWriter {
    public Path write(Path parent, String target, List<Snapshot> history, List<Diagnostics.Finding> findings,
                      JfrAnalyzer.Summary jfr) throws java.io.IOException {
        if (history.isEmpty()) throw new IllegalArgumentException("Colete ao menos uma amostra antes de exportar.");
        Files.createDirectories(parent);
        String stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC).format(Instant.now());
        Path dir = Files.createDirectory(parent.resolve("jvmdoctor-" + stamp + "-" + UUID.randomUUID().toString().substring(0, 8)));
        Snapshot last = history.getLast();
        StringBuilder html = new StringBuilder("<!doctype html><html lang='pt-BR'><meta charset='UTF-8'><meta name='viewport' content='width=device-width, initial-scale=1'><title>JVMDoctor | Relatório</title><style>body{background:#0c1422;color:#dce6f5;font:16px system-ui;max-width:1100px;margin:48px auto;padding:24px}h1{font-size:42px}h2{color:#55dfc0;margin-top:36px}small{color:#a3b4cb}.card{background:#152238;padding:24px;border:1px solid #2b3b52;border-radius:12px;margin:12px 0}table{width:100%;border-collapse:collapse}td,th{text-align:left;border-bottom:1px solid #304157;padding:12px}pre{white-space:pre-wrap;overflow-wrap:anywhere}a{color:#55dfc0}.pill{color:#55dfc0}svg{width:100%;height:180px}</style><header><span class='pill'>JVMDoctor / PERFORMANCE REPORT</span><h1>Diagnóstico da JVM</h1><p>");
        html.append(escape(target)).append("</p><small>").append(escape(last.time().toString()))
                .append(" • ").append(history.size()).append(" amostras retidas • horários UTC</small></header>");
        double lastGcCost = history.size() > 1 ? Diagnostics.gcCost(history.get(history.size() - 2), last) : -1;
        long sessionSeconds = Math.max(0, (last.nanoTime() - history.getFirst().nanoTime()) / 1_000_000_000L);
        html.append("<div class='card'><table><tr><th>Heap usado</th><th>Heap máximo</th><th>Threads</th><th>Deadlocks (threads)</th><th>CPU do processo</th><th>Custo de GC (último intervalo)</th><th>Sessão</th></tr><tr><td>")
                .append(mib(last.heapUsed())).append(" MiB</td><td>").append(last.heapMax() > 0 ? mib(last.heapMax()) + " MiB" : "N/D")
                .append("</td><td>").append(last.threadCount()).append("</td><td>").append(last.deadlockedIds().size())
                .append("</td><td>").append(last.processCpu() < 0 ? "N/D" : String.format(Locale.ROOT, "%.1f%%", last.processCpu() * 100))
                .append("</td><td>").append(lastGcCost < 0 ? "N/D" : String.format(Locale.ROOT, "%.1f%%", lastGcCost))
                .append("</td><td>").append(sessionSeconds).append(" s</td></tr></table></div>");
        html.append("<h2>Heap ao longo da sessão</h2><div class='card'><small>Escala vertical: 0 até ")
                .append(mib(history.stream().mapToLong(Snapshot::heapUsed).max().orElse(1))).append(" MiB. Eixo horizontal: amostras, em ordem de coleta.</small><svg viewBox='0 0 1000 180' role='img' aria-label='Histórico de heap usado'><polyline fill='none' stroke='#55dfc0' stroke-width='3' points='");
        long max = Math.max(1, history.stream().mapToLong(Snapshot::heapUsed).max().orElse(1));
        for (int i = 0; i < history.size(); i++) html.append(String.format(Locale.ROOT, "%.2f,%.2f ", i * 1000.0 / Math.max(1, history.size()-1), 170 - history.get(i).heapUsed() * 160.0 / max));
        html.append("'/></svg></div><h2>Achados na última amostra</h2>");
        if (findings.isEmpty()) html.append("<div class='card'>Nenhum limiar de alerta atingido. Isso não comprova ausência de problemas.</div>");
        for (var f : findings) html.append("<article class='card'><small>").append(escape(f.severity() + " / " + f.code())).append("</small><h3>")
                .append(escape(f.title())).append("</h3><p>").append(escape(f.evidence())).append("</p><p>").append(escape(f.recommendation())).append("</p></article>");
        if (jfr != null) html.append("<h2>JFR — arquivo analisado</h2><div class='card'><pre>").append(escape(jfr.describe())).append("</pre></div>");
        html.append("<h2>Threads da última amostra</h2><small>Stacks limitadas a 32 frames. CPU em % de um núcleo; N/D quando não disponível.</small><table><tr><th>ID</th><th>Nome</th><th>Estado</th><th>CPU %</th></tr>");
        for (var t : last.threads()) html.append("<tr><td>").append(t.id()).append("</td><td>").append(escape(t.name())).append("</td><td>")
                .append(escape(t.state())).append(last.deadlockedIds().contains(t.id()) ? " / DEADLOCK" : "").append("</td><td>")
                .append(t.cpuPercent() < 0 ? "N/D" : String.format(Locale.ROOT, "%.2f", t.cpuPercent())).append("</td></tr>");
        html.append("</table><h2>Notas e limites</h2><ul>");
        for (String note : last.notes()) html.append("<li>").append(escape(note)).append("</li>");
        html.append("<li>Suspeita de vazamento é heurística; requer confirmação por análise de retenção.</li><li>Índice de GC agregado não é duração de pausas stop-the-world.</li><li>Achados refletem a última amostra; consulte samples.csv para o histórico de métricas e deadlocks.</li></ul><p><a href='samples.csv'>Métricas CSV</a> · <a href='threads.txt'>Thread dump</a></p><footer><small>JVMDoctor ").append(Version.CURRENT).append(" • Relatório local, sem telemetria.</small></footer></html>");
        Files.writeString(dir.resolve("report.html"), html, StandardCharsets.UTF_8);
        StringBuilder csv = new StringBuilder("timestamp_utc,heap_used_bytes,heap_committed_bytes,heap_max_bytes,nonheap_used_bytes,gc_count,gc_time_ms,gc_cost_percent,process_cpu_ratio,threads,deadlocked_threads\n");
        Snapshot prev = null;
        for (Snapshot s : history) {
            csv.append(String.format(Locale.ROOT, "%s,%d,%d,%d,%d,%d,%d,%.4f,%.4f,%d,%d%n", s.time(), s.heapUsed(), s.heapCommitted(), s.heapMax(), s.nonHeapUsed(), s.gcCount(), s.gcMillis(), prev == null ? -1 : Diagnostics.gcCost(prev, s), s.processCpu(), s.threadCount(), s.deadlockedIds().size()));
            prev = s;
        }
        Files.writeString(dir.resolve("samples.csv"), csv, StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("threads.txt"), String.join("\n\n", last.threads().stream().map(Snapshot.ThreadRow::dump).toList()), StandardCharsets.UTF_8);
        return dir.resolve("report.html");
    }
    public static String escape(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }
    private static String mib(long bytes) { return String.format(Locale.ROOT, "%.1f", bytes / 1048576.0); }
}
