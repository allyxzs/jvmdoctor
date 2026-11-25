package io.jvmdoctor.cli;

import io.jvmdoctor.core.*;
import io.jvmdoctor.jfr.*;
import io.jvmdoctor.report.ReportWriter;
import java.nio.file.*;
import java.util.*;

/** Headless entry point: core uses only JDK modules, no JavaFX runtime required. */
public final class DoctorCli {
    public static void main(String[] args) {
        try { run(args); }
        catch (Exception e) { System.err.println("JVMDoctor: " + e.getClass().getSimpleName() + ": operação não concluída. Confira o alvo, permissões e os caminhos. Use --help para sintaxe."); System.exit(1); }
    }
    static void run(String[] args) throws Exception {
        if (args.length == 0 || args[0].equals("--help")) {
            System.out.println("JVMDoctor 0.1.0\n  list\n  monitor <PID|self|service:jmx:URL> [amostras 1..3600] [diretório]\n  record <alvo> <segundos 1..120> <arquivo.jfr>\n  analyze <arquivo.jfr>\nCredenciais remotas: JVMDOCTOR_JMX_USER / JVMDOCTOR_JMX_PASSWORD."); return;
        }
        switch (args[0]) {
            case "list" -> JvmConnection.localProcesses().forEach(System.out::println);
            case "analyze" -> { require(args, 2); System.out.println(new JfrAnalyzer().analyze(Path.of(args[1])).describe()); }
            case "record" -> {
                require(args, 4); int seconds = bounded(args[2], 1, 120);
                try (var connection = JvmConnection.open(args[1]); var recorder = new JfrRecorder(connection.server())) {
                    recorder.start(); Thread.sleep(seconds * 1000L);
                    System.out.println("JFR salvo: " + recorder.stopAndSave(Path.of(args[3])));
                }
            }
            case "monitor" -> {
                require(args, 2); int samples = args.length > 2 ? bounded(args[2], 1, 3600) : 30;
                Path output = Path.of(args.length > 3 ? args[3] : "reports");
                try (var connection = JvmConnection.open(args[1])) {
                    var sampler = new JmxSampler(connection.server()); var diagnostics = new Diagnostics();
                    var history = new ArrayList<Snapshot>(); List<Diagnostics.Finding> findings = List.of();
                    for (int i = 0; i < samples; i++) {
                        var s = sampler.sample(); history.add(s); if (history.size() > 300) history.removeFirst();
                        findings = diagnostics.accept(s);
                        System.out.printf(Locale.ROOT, "%s | heap %.1f MiB | threads %d | deadlocked %d | alertas %d%n", s.time(), s.heapUsed()/1048576.0, s.threadCount(), s.deadlockedIds().size(), findings.size());
                        if (i < samples-1) Thread.sleep(1000);
                    }
                    System.out.println("Relatório: " + new ReportWriter().write(output, connection.label(), history, findings, null));
                }
            }
            default -> throw new IllegalArgumentException("Comando desconhecido.");
        }
    }
    private static void require(String[] args, int n) { if (args.length < n) throw new IllegalArgumentException("Argumentos insuficientes."); }
    private static int bounded(String text, int min, int max) {
        int n = Integer.parseInt(text); if (n < min || n > max) throw new IllegalArgumentException("Valor fora do intervalo."); return n;
    }
}
