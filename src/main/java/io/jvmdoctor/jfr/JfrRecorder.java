package io.jvmdoctor.jfr;

import java.nio.file.*;
import java.util.Map;
import javax.management.MBeanServerConnection;
import java.lang.management.ManagementFactory;
import jdk.management.jfr.FlightRecorderMXBean;

/** Records on the target, then streams bytes to the doctor's filesystem. */
public final class JfrRecorder implements AutoCloseable {
    private final FlightRecorderMXBean bean;
    private long id = -1;
    public JfrRecorder(MBeanServerConnection server) throws java.io.IOException {
        bean = ManagementFactory.newPlatformMXBeanProxy(server, FlightRecorderMXBean.MXBEAN_NAME, FlightRecorderMXBean.class);
    }
    public void start() throws java.io.IOException {
        if (id >= 0) throw new IllegalStateException("Já existe uma gravação desta sessão.");
        long candidate = bean.newRecording();
        try {
            bean.setPredefinedConfiguration(candidate, "profile");
            bean.setRecordingOptions(candidate, Map.of("name", "JVMDoctor", "disk", "true", "maxSize", "67108864", "duration", "120 s"));
            bean.startRecording(candidate); id = candidate;
        } catch (RuntimeException e) {
            try { bean.closeRecording(candidate); } catch (Exception cleanup) { e.addSuppressed(cleanup); }
            throw e;
        }
    }
    public boolean active() { return id >= 0; }
    public Path stopAndSave(Path path) throws Exception {
        if (id < 0) throw new IllegalStateException("Nenhuma gravação disponível.");
        long recording = id;
        var info = bean.getRecordings().stream().filter(r -> r.getId() == recording).findFirst().orElseThrow();
        if (info.getState().equals("RUNNING")) bean.stopRecording(recording);
        Path absolute = path.toAbsolutePath();
        Files.createDirectories(absolute.getParent());
        Path temporary = Files.createTempFile(absolute.getParent(), "jvmdoctor-", ".part");
        try {
            long stream = bean.openStream(recording, Map.of("blockSize", "65536"));
            try (var output = Files.newOutputStream(temporary)) {
                byte[] bytes;
                while ((bytes = bean.readStream(stream)) != null) output.write(bytes);
            } finally { bean.closeStream(stream); }
            // Do not overwrite evidence by accident; a failed transfer remains retryable.
            Files.move(temporary, absolute);
            bean.closeRecording(recording); id = -1;
            return absolute;
        } finally { Files.deleteIfExists(temporary); }
    }
    @Override public void close() throws java.io.IOException {
        if (id >= 0) { long old = id; id = -1; bean.closeRecording(old); }
    }
}
