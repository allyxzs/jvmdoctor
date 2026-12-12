package io.jvmdoctor.ui;

import io.jvmdoctor.core.*;
import io.jvmdoctor.jfr.*;
import io.jvmdoctor.report.ReportWriter;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import javafx.animation.*;
import javafx.application.*;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.embed.swing.SwingFXUtils;
import javafx.geometry.*;
import javafx.scene.*;
import javafx.scene.chart.*;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.*;
import javafx.util.Duration;
import javax.imageio.ImageIO;

/** All JMX, recording and filesystem work runs on a single worker, away from the FX thread. */
public final class DoctorApp extends Application {
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "jvmdoctor-collector"); t.setDaemon(true); return t;
    });
    // These session fields belong to the worker thread exclusively.
    private JvmConnection connection;
    private JmxSampler sampler;
    private Diagnostics diagnostics = new Diagnostics();
    private JfrRecorder recorder;
    private JfrAnalyzer.Summary summary;
    private final List<Snapshot> history = new ArrayList<>();
    private List<Diagnostics.Finding> findings = List.of();
    private long startNanos;
    private int failures;
    private final Label status = new Label("Pronto para conectar"), session = new Label("SEM CONEXÃO"), targetLabel = new Label("Escolha uma JVM para iniciar");
    private final Label heapValue = new Label("—"), gcValue = new Label("—"), threadValue = new Label("—"), deadValue = new Label("—");
    private final Label heapDetail = new Label("usado / máximo"), gcDetail = new Label("custo agregado no intervalo"), threadDetail = new Label("threads de plataforma"), deadDetail = new Label("threads em ciclo de locks");
    private final Label windowLabel = new Label("Aguardando primeira amostra"), leakLabel = new Label("Análise pós-GC em aquecimento");
    private final VBox findingBox = new VBox(10);
    private final ComboBox<String> targets = new ComboBox<>();
    private final Button connect = new Button("Conectar"), refresh = new Button("Atualizar JVMs"), disconnect = new Button("Desconectar"), export = new Button("Exportar relatório"), record = new Button("Iniciar JFR"), save = new Button("Parar e salvar"), load = new Button("Abrir .jfr");
    private final XYChart.Series<Number, Number> used = new XYChart.Series<>(), committed = new XYChart.Series<>(), gcSeries = new XYChart.Series<>();
    private final TableView<Snapshot.ThreadRow> threadTable = new TableView<>();
    private final TextArea stack = area("Selecione uma thread para inspecionar sua stack."), gcText = area("Conecte a uma JVM para analisar o garbage collector."), jfrText = area("Grave até 120 segundos com o perfil profile da JVM alvo ou abra um arquivo JFR existente.\n\nA gravação é limitada a aproximadamente 64 MiB no repositório do alvo (retenção por chunks). Ao salvar, os dados são transferidos para este computador.\n\nO perfil tem custo de CPU e disco. Use janelas curtas em produção.");
    private boolean busy, connected, recording;
    private Stage stage;
    private TabPane tabs;
    private ScheduledFuture<?> polling;

    @Override public void start(Stage primaryStage) {
        stage = primaryStage;
        BorderPane root = new BorderPane();
        root.setLeft(sidebar());
        VBox main = new VBox(18); main.setPadding(new Insets(28, 30, 20, 30));
        Label eyebrow = label("OBSERVABILIDADE / JAVA RUNTIME", "eyebrow");
        Label title = label("Entenda o que sua JVM está fazendo.", "title");
        HBox titleBar = new HBox(16, new VBox(7, eyebrow, title, targetLabel), spacer(), export); titleBar.setAlignment(Pos.CENTER_LEFT);
        targets.setEditable(true); targets.getItems().add("self"); targets.getEditor().setText("self"); targets.setMaxWidth(Double.MAX_VALUE); HBox.setHgrow(targets, Priority.ALWAYS);
        targets.setPromptText("PID local, self ou service:jmx:...");
        HBox connectionBar = new HBox(10, targets, refresh, connect, disconnect); connectionBar.getStyleClass().add("connection-bar");
        tabs = new TabPane(); tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        tabs.getTabs().addAll(new Tab("Visão geral", overview()), new Tab("Threads", threads()), new Tab("Garbage collection", garbage()), new Tab("Flight Recorder", flight()));
        VBox.setVgrow(tabs, Priority.ALWAYS);
        HBox footer = new HBox(10, status, spacer(), label("LOCAL FIRST  •  SEM TELEMETRIA", "footnote"));
        main.getChildren().addAll(titleBar, connectionBar, tabs, footer); root.setCenter(main);
        Scene scene = new Scene(root, 1380, 900); scene.getStylesheets().add(Objects.requireNonNull(getClass().getResource("/io/jvmdoctor/theme.css")).toExternalForm());
        stage.setTitle("JVMDoctor • Diagnóstico da JVM"); stage.setMinWidth(1100); stage.setMinHeight(780); stage.setScene(scene); stage.show();
        connect.setOnAction(e -> connectTarget(targets.getEditor().getText().strip()));
        refresh.setOnAction(e -> perform("Procurando JVMs locais…", JvmConnection::localProcesses, list -> {
            String value = targets.getEditor().getText(); targets.getItems().setAll("self"); targets.getItems().addAll(list); targets.getEditor().setText(value); status.setText(list.size() + " JVM(s) local(is) encontrada(s).");
        }));
        disconnect.setOnAction(e -> perform("Desconectando…", () -> { closeSession(); return true; }, ok -> {
            connected = false; recording = false; session.setText("DESCONECTADO"); status.setText("Sessão encerrada; últimas amostras disponíveis para exportação.");
        }));
        export.setOnAction(e -> exportReport());
        record.setOnAction(e -> perform("Iniciando perfil JFR no alvo…", () -> {
            if (connection == null) throw new IllegalStateException();
            if (recorder == null) recorder = new JfrRecorder(connection.server()); recorder.start(); return true;
        }, ok -> { recording = true; status.setText("JFR iniciado • parada automática em 120 s; clique em Parar e salvar para baixar."); }));
        save.setOnAction(e -> saveJfr()); load.setOnAction(e -> loadJfr());
        polling = worker.scheduleWithFixedDelay(this::poll, 0, 1, TimeUnit.SECONDS);
        updateButtons();
        String target = getParameters().getNamed().get("target"); if (target != null) { targets.getEditor().setText(target); connectTarget(target); }
        String jfr = getParameters().getNamed().get("jfr"); if (jfr != null) worker.execute(() -> {
            try { summary = new JfrAnalyzer().analyze(Path.of(jfr)); String description = summary.describe(); Platform.runLater(() -> jfrText.setText(description)); }
            catch (Exception e) { Platform.runLater(() -> status.setText("Não foi possível abrir o JFR informado.")); }
        });
        String capture = getParameters().getNamed().get("capture-dir");
        if (capture != null) {
            int delay = Integer.parseInt(getParameters().getNamed().getOrDefault("capture-delay", "12"));
            PauseTransition wait = new PauseTransition(Duration.seconds(delay)); wait.setOnFinished(e -> captureTabs(Path.of(capture), 0)); wait.play();
        }
    }
    private Node sidebar() {
        VBox side = new VBox(12); side.getStyleClass().add("sidebar"); side.setPrefWidth(190); side.setPadding(new Insets(32, 22, 24, 22));
        Label logo = label("JVM\nDoctor", "logo"); Label version = label("DIAGNOSTICS  /  " + Version.CURRENT, "eyebrow");
        Region gap = new Region(); gap.setPrefHeight(34);
        Label active = label("●  Runtime studio", "nav-active");
        Label tech = label("JMX\n\nFlight Recorder\n\nJavaFX", "sidebar-tech");
        Region stretch = new Region(); VBox.setVgrow(stretch, Priority.ALWAYS);
        session.getStyleClass().add("session"); session.setWrapText(true);
        Label note = label("Métricas ao vivo.\nEvidências para agir.", "sidebar-note");
        side.getChildren().addAll(logo, version, gap, active, tech, stretch, session, note); return side;
    }
    private Node overview() {
        VBox content = new VBox(16); content.setPadding(new Insets(20, 0, 0, 0));
        HBox cards = new HBox(12, card("HEAP EM USO", heapValue, heapDetail), card("CUSTO DE GC", gcValue, gcDetail), card("THREADS", threadValue, threadDetail), card("DEADLOCKS", deadValue, deadDetail));
        for (Node n : cards.getChildren()) HBox.setHgrow(n, Priority.ALWAYS);
        NumberAxis x = new NumberAxis(); x.setLabel("Tempo de sessão (s)"); x.setForceZeroInRange(false);
        NumberAxis y = new NumberAxis(); y.setLabel("MiB");
        LineChart<Number, Number> chart = new LineChart<>(x, y); chart.setAnimated(false); chart.setCreateSymbols(false); chart.setMinHeight(220); chart.setPrefHeight(280);
        used.setName("Heap usado"); committed.setName("Heap comprometido"); chart.getData().addAll(List.of(used, committed));
        VBox chartBox = new VBox(5, new HBox(label("Memória, ao longo do tempo", "section-title"), spacer(), windowLabel), chart); chartBox.getStyleClass().add("panel");
        findingBox.getChildren().add(label("Conecte uma JVM para gerar diagnósticos baseados em evidências.", "muted"));
        ScrollPane scroll = new ScrollPane(findingBox); scroll.setFitToWidth(true); scroll.setPrefHeight(175); VBox.setVgrow(scroll, Priority.ALWAYS);
        content.getChildren().addAll(cards, chartBox, new HBox(label("Diagnóstico e próximos passos", "section-title"), spacer(), leakLabel), scroll);
        VBox.setVgrow(scroll, Priority.ALWAYS); return content;
    }
    private Node threads() {
        VBox content = new VBox(12); content.setPadding(new Insets(20, 0, 0, 0));
        column("ID", t -> Long.toString(t.id()), 55); column("Thread", Snapshot.ThreadRow::name, 220); column("Estado", Snapshot.ThreadRow::state, 200);
        column("CPU / núcleo", t -> t.cpuPercent() < 0 ? "N/D" : fmt(t.cpuPercent()) + "%", 100); column("Lock aguardado", Snapshot.ThreadRow::lock, 240); column("Proprietário", Snapshot.ThreadRow::owner, 160);
        threadTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        threadTable.setRowFactory(tv -> new TableRow<>() {
            @Override protected void updateItem(Snapshot.ThreadRow item, boolean empty) {
                super.updateItem(item, empty); setStyle(!empty && item != null && item.state().endsWith("• DEADLOCK") ? "-fx-background-color: #502b38;" : "");
            }
        });
        threadTable.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> { if (b != null) stack.setText(b.dump()); });
        threadTable.setPlaceholder(new Label("Nenhuma amostra de threads coletada."));
        SplitPane split = new SplitPane(threadTable, stack); split.setOrientation(Orientation.VERTICAL); split.setDividerPositions(.6); VBox.setVgrow(split, Priority.ALWAYS);
        content.getChildren().addAll(label("Threads de plataforma • selecione uma linha para inspecionar a stack", "section-title"), label("CPU é calculada entre amostras e pode estar indisponível. Virtual threads não são cobertas por ThreadMXBean.", "muted"), split); return content;
    }
    private Node garbage() {
        NumberAxis x = new NumberAxis(); x.setLabel("Tempo de sessão (s)"); x.setForceZeroInRange(false);
        NumberAxis y = new NumberAxis(); y.setLabel("Custo agregado (%)");
        LineChart<Number, Number> chart = new LineChart<>(x, y); chart.setAnimated(false); chart.setCreateSymbols(false); chart.setLegendVisible(false); chart.getData().add(gcSeries); chart.setPrefHeight(290);
        VBox box = new VBox(16, label("Garbage collection / evidências", "section-title"), label("Soma de tempos dos coletores dividida pelo intervalo. Não equivale à duração de pausas stop-the-world.", "muted"), chart, gcText); box.setPadding(new Insets(20, 0, 0, 0)); VBox.setVgrow(gcText, Priority.ALWAYS); return box;
    }
    private Node flight() {
        Label heading = label("Um perfil para aprofundar o diagnóstico.", "section-title");
        Label description = label("Grave na JVM conectada, salve localmente e analise pausas, contenção e métodos amostrados.", "muted");
        HBox actions = new HBox(12, record, save, load);
        VBox box = new VBox(18, heading, description, actions, jfrText); box.setPadding(new Insets(20, 0, 0, 0)); VBox.setVgrow(jfrText, Priority.ALWAYS); return box;
    }
    private void connectTarget(String target) {
        perform("Conectando à JVM…", () -> {
            closeSession();
            JvmConnection candidate = JvmConnection.open(target);
            try { sampler = new JmxSampler(candidate.server()); connection = candidate; }
            catch (Exception e) { candidate.close(); throw e; }
            history.clear(); findings = List.of(); summary = null; diagnostics = new Diagnostics(); failures = 0; startNanos = System.nanoTime();
            return candidate.label();
        }, label -> {
            used.getData().clear(); committed.getData().clear(); gcSeries.getData().clear(); threadTable.getItems().clear();
            heapValue.setText("—"); gcValue.setText("—"); threadValue.setText("—"); deadValue.setText("—");
            findingBox.getChildren().setAll(label("Aguardando coleta…", "muted"));
            stack.setText("Selecione uma thread para inspecionar sua stack."); gcText.setText("Aguardando coleta…");
            targetLabel.setText(label); connected = true; recording = false; session.setText("● CONECTADO"); status.setText("Coleta a cada 1 s • histórico limitado a 300 amostras");
            jfrText.setText("Sessão iniciada. Use Iniciar JFR para capturar um perfil da JVM alvo.");
        });
    }
    private void poll() {
        if (sampler == null) return;
        try {
            Snapshot sample = sampler.sample(); failures = 0; history.add(sample); if (history.size() > 300) history.removeFirst();
            findings = diagnostics.accept(sample);
            var current = findings; double cost = diagnostics.gcCostPercent(); int points = diagnostics.postGcPoints(); double elapsed = (sample.nanoTime() - startNanos) / 1e9;
            Platform.runLater(() -> render(sample, current, cost, points, elapsed));
        } catch (Exception e) {
            int attempts = ++failures;
            if (attempts >= 3) { closeSession(); Platform.runLater(() -> { connected = false; recording = false; session.setText("CONEXÃO PERDIDA"); updateButtons(); }); }
            Platform.runLater(() -> status.setText("Falha de coleta (" + attempts + "/3). Verifique se o processo continua ativo e se há acesso JMX."));
        }
    }
    private void render(Snapshot s, List<Diagnostics.Finding> current, double cost, int points, double elapsed) {
        heapValue.setText(fmt(s.heapUsed()/1048576.0) + " MiB"); heapDetail.setText(s.heapMax() > 0 ? fmt(s.heapRatio()*100) + "% de " + fmt(s.heapMax()/1048576.0) + " MiB" : "limite máximo indisponível");
        gcValue.setText(cost < 0 ? "N/D" : fmt(cost) + "%"); gcDetail.setText(s.gcCount() < 0 ? "contagem indisponível" : s.gcCount() + " coletas desde o início da JVM");
        threadValue.setText(Integer.toString(s.threadCount())); threadDetail.setText("pico: " + s.peakThreads() + " • plataforma");
        deadValue.setText(Integer.toString(s.deadlockedIds().size())); deadValue.setStyle(s.deadlockedIds().isEmpty() ? "" : "-fx-text-fill:#ff8294;");
        append(used, elapsed, s.heapUsed()/1048576.0); append(committed, elapsed, s.heapCommitted()/1048576.0); if (cost >= 0) append(gcSeries, elapsed, cost);
        windowLabel.setText(used.getData().size() + " amostras • 1 s"); leakLabel.setText(points + " observações pós-GC • mínimo 60 s");
        findingBox.getChildren().clear();
        if (current.isEmpty()) findingBox.getChildren().add(finding("OBSERVANDO", "Nenhum limiar de alerta atingido", "Continue a coleta para avaliar tendências. Isso não comprova ausência de problemas."));
        for (var f : current) findingBox.getChildren().add(finding(f.severity(), f.title(), f.evidence() + "\n" + f.recommendation()));
        var selected = threadTable.getSelectionModel().getSelectedItem();
        var rows = s.threads().stream().sorted(Comparator.<Snapshot.ThreadRow, Boolean>comparing(t -> !s.deadlockedIds().contains(t.id()))
                .thenComparing(Comparator.comparingDouble(Snapshot.ThreadRow::cpuPercent).reversed())).map(t -> s.deadlockedIds().contains(t.id()) ? new Snapshot.ThreadRow(t.id(), t.name(), t.state() + " • DEADLOCK", t.cpuPercent(), t.lock(), t.owner(), t.stack()) : t).toList();
        threadTable.setItems(FXCollections.observableArrayList(rows));
        if (selected != null) rows.stream().filter(t -> t.id() == selected.id()).findFirst().ifPresent(t -> threadTable.getSelectionModel().select(t));
        else if (!rows.isEmpty()) threadTable.getSelectionModel().selectFirst();
        gcText.setText("COLETORES / ÚLTIMA AMOSTRA\n\nContagem acumulada: " + (s.gcCount() < 0 ? "N/D" : s.gcCount()) + "\nTempo acumulado: " + (s.gcMillis() < 0 ? "N/D" : s.gcMillis() + " ms")
                + "\nCusto agregado no intervalo: " + (cost < 0 ? "N/D" : fmt(cost) + "%")
                + "\n\nTENDÊNCIA PÓS-GC\nObservações distintas: " + points + "\n" + s.postGc().map(p -> p.key() + " • heap após coleta: " + fmt(p.usedBytes()/1048576.0) + " MiB").orElse("Ainda indisponível.")
                + "\n\nHeurística: ≥6 observações, ≥60 s, crescimento ≥8 MiB e ≥5% do heap máximo, tendência ≥1 MiB/min, R² ≥0,70 e ≥75% dos intervalos ascendentes.\n\n" + String.join("\n", s.notes()));
        export.setDisable(busy);
    }
    private void exportReport() {
        DirectoryChooser chooser = new DirectoryChooser(); chooser.setTitle("Pasta para o relatório"); var directory = chooser.showDialog(stage); if (directory == null) return;
        String reportTarget = targetLabel.getText();
        perform("Gerando HTML, CSV e thread dump…", () -> new ReportWriter().write(directory.toPath(), reportTarget, List.copyOf(history), findings, summary),
                path -> status.setText("Relatório salvo: " + path));
    }
    private void saveJfr() {
        FileChooser chooser = new FileChooser(); chooser.setTitle("Salvar gravação JFR"); chooser.setInitialFileName("jvmdoctor-" + System.currentTimeMillis() + ".jfr"); chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Java Flight Recorder", "*.jfr"));
        var file = chooser.showSaveDialog(stage); if (file == null) return;
        perform("Transferindo e analisando JFR…", () -> {
            Path path = recorder.stopAndSave(file.toPath()); summary = new JfrAnalyzer().analyze(path); return summary;
        }, result -> { recording = false; jfrText.setText(result.describe()); status.setText("JFR salvo e analisado: " + file.getAbsolutePath()); });
    }
    private void loadJfr() {
        FileChooser chooser = new FileChooser(); chooser.setTitle("Abrir JFR"); chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Java Flight Recorder", "*.jfr")); var file = chooser.showOpenDialog(stage); if (file == null) return;
        perform("Analisando arquivo JFR…", () -> { summary = new JfrAnalyzer().analyze(file.toPath()); return summary; }, result -> { jfrText.setText(result.describe()); status.setText("Análise concluída."); });
    }
    private <T> void perform(String message, Callable<T> task, Consumer<T> success) {
        busy = true; status.setText(message); updateButtons();
        worker.execute(() -> {
            try {
                T result = task.call(); Platform.runLater(() -> { busy = false; success.accept(result); updateButtons(); });
            } catch (Exception e) {
                boolean live = connection != null, active = recorder != null && recorder.active();
                Platform.runLater(() -> {
                    busy = false; connected = live; recording = active; if (!live) session.setText("SEM CONEXÃO");
                    status.setText("Operação não concluída (" + e.getClass().getSimpleName() + "). Confira alvo, permissões e caminho; detalhes no guia de diagnóstico."); updateButtons();
                });
            }
        });
    }
    private void updateButtons() {
        connect.setDisable(busy); refresh.setDisable(busy); disconnect.setDisable(busy || !connected); record.setDisable(busy || !connected || recording); save.setDisable(busy || !recording); load.setDisable(busy); export.setDisable(busy || used.getData().isEmpty());
    }
    private void closeSession() {
        if (recorder != null) { try { recorder.close(); } catch (Exception ignored) {} recorder = null; }
        sampler = null;
        if (connection != null) { try { connection.close(); } catch (Exception ignored) {} connection = null; }
    }
    @Override public void stop() { if (polling != null) polling.cancel(false); worker.execute(this::closeSession); worker.shutdown(); }
    private void captureTabs(Path directory, int index) {
        if (index >= tabs.getTabs().size()) { Platform.exit(); return; }
        tabs.getSelectionModel().select(index);
        PauseTransition pause = new PauseTransition(Duration.seconds(1)); pause.setOnFinished(e -> {
            try { Files.createDirectories(directory); stage.getScene().getRoot().applyCss(); stage.getScene().getRoot().layout(); ImageIO.write(SwingFXUtils.fromFXImage(stage.getScene().snapshot(null), null), "png", directory.resolve(List.of("overview", "threads", "gc", "jfr").get(index) + ".png").toFile()); }
            catch (Exception ex) { throw new RuntimeException(ex); }
            captureTabs(directory, index + 1);
        }); pause.play();
    }
    private static void append(XYChart.Series<Number, Number> series, double x, double y) { series.getData().add(new XYChart.Data<>(x, y)); if (series.getData().size() > 300) series.getData().removeFirst(); }
    private void column(String name, Function<Snapshot.ThreadRow, String> value, int width) { TableColumn<Snapshot.ThreadRow, String> c = new TableColumn<>(name); c.setCellValueFactory(v -> new ReadOnlyStringWrapper(value.apply(v.getValue()))); c.setPrefWidth(width); threadTable.getColumns().add(c); }
    private static VBox card(String heading, Label value, Label detail) { value.getStyleClass().add("metric"); detail.getStyleClass().add("metric-detail"); VBox box = new VBox(9, label(heading, "eyebrow"), value, detail); box.setMaxWidth(Double.MAX_VALUE); box.getStyleClass().add("card"); return box; }
    private static VBox finding(String severity, String title, String body) { Label text = label(body, "finding-body"); text.setWrapText(true); VBox box = new VBox(7, label(severity + "  /  " + title, "finding-title"), text); box.getStyleClass().add("finding"); return box; }
    private static Label label(String text, String style) { Label l = new Label(text); l.getStyleClass().add(style); return l; }
    private static Region spacer() { Region s = new Region(); HBox.setHgrow(s, Priority.ALWAYS); return s; }
    private static TextArea area(String text) { TextArea a = new TextArea(text); a.setEditable(false); a.setWrapText(true); return a; }
    private static String fmt(double value) { return String.format(Locale.ROOT, "%.1f", value); }
    public static void main(String[] args) { launch(args); }
}
