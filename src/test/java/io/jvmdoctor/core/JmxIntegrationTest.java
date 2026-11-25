package io.jvmdoctor.core;

import io.jvmdoctor.jfr.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

class JmxIntegrationTest {
    @TempDir Path directory;
    @Test @Timeout(45) void attachesToAnotherJvmFindsRealDeadlockAndTransfersRealJfr() throws Exception {
        String javaExecutable=Path.of(System.getProperty("java.home"),"bin","java").toString();
        Path log=directory.resolve("demo.log");
        boolean tcp = Boolean.getBoolean("jvmdoctor.test.tcp");
        int port; try (var socket = new java.net.ServerSocket(0)) { port = socket.getLocalPort(); }
        var command = new java.util.ArrayList<String>(java.util.List.of(javaExecutable,"-Xms64m","-Xmx192m"));
        if (tcp) command.addAll(java.util.List.of("-Dcom.sun.management.jmxremote.port="+port, "-Dcom.sun.management.jmxremote.rmi.port="+port, "-Dcom.sun.management.jmxremote.host=127.0.0.1", "-Djava.rmi.server.hostname=127.0.0.1", "-Dcom.sun.management.jmxremote.authenticate=false", "-Dcom.sun.management.jmxremote.ssl=false"));
        command.addAll(java.util.List.of("-cp",Path.of("target/classes").toAbsolutePath().toString(),"io.jvmdoctor.demo.DemoApp","mixed","40"));
        Process child=new ProcessBuilder(command)
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
            while(System.nanoTime()<deadline && (!Files.exists(log)||!Files.readString(log).contains("PID"))) Thread.sleep(100);
            assertTrue(child.isAlive(),()->{try{return Files.readString(log);}catch(Exception e){return "Demo exited";}});
            var connection=JvmConnection.open(tcp ? "service:jmx:rmi:///jndi/rmi://127.0.0.1:"+port+"/jmxrmi" : Long.toString(child.pid()));
            try {
                var sampler=new JmxSampler(connection.server());
                Snapshot sample=sampler.sample();
                assertTrue(sample.heapUsed()>0); assertEquals(192*1048576L,sample.heapMax());
                for(int i=0;i<20 && sample.deadlockedIds().size()!=2;i++){Thread.sleep(100);sample=sampler.sample();}
                assertEquals(2,sample.deadlockedIds().size());
                assertTrue(sample.threads().stream().anyMatch(t->t.name().equals("demo-deadlock-A") && !t.owner().equals("—")));
                try(var recorder=new JfrRecorder(connection.server())) {
                    recorder.start(); assertTrue(recorder.active());
                    assertThrows(IllegalStateException.class,recorder::start);
                    Thread.sleep(4200);
                    Path existing=directory.resolve("existing.jfr"); Files.writeString(existing,"evidence");
                    assertThrows(FileAlreadyExistsException.class,()->recorder.stopAndSave(existing));
                    assertEquals("evidence",Files.readString(existing)); assertTrue(recorder.active());
                    Path file=recorder.stopAndSave(directory.resolve("capture.jfr"));
                    assertFalse(recorder.active()); assertTrue(Files.size(file)>1000);
                    var summary=new JfrAnalyzer().analyze(file);
                    assertTrue(summary.events()>0); assertTrue(summary.gcPauses()>0); assertTrue(summary.maxPauseMs()>=summary.p95PauseMs());
                    assertTrue(sampler.sample().postGc().isPresent());
                }
                child.destroy(); assertTrue(child.waitFor(5,TimeUnit.SECONDS));
                assertThrows(RuntimeException.class,sampler::sample);
            } finally {
                try { connection.close(); } catch (java.io.IOException e) { if (child.isAlive()) throw e; }
            }
        } finally { child.destroyForcibly(); child.waitFor(5,TimeUnit.SECONDS); }
    }
    @Test void selfConnectionProvidesRealMetrics() throws Exception {
        try(var connection=JvmConnection.open("self")) {
            var s=new JmxSampler(connection.server()).sample();
            assertTrue(s.heapUsed()>0); assertTrue(s.threadCount()>0); assertFalse(s.threads().isEmpty());
        }
    }
    @Test void malformedTargetsAreRejected() {
        assertThrows(IllegalArgumentException.class,()->JvmConnection.open("not-a-pid"));
    }
    @Test void invalidJfrIsRejected() throws Exception {
        Path file=directory.resolve("invalid.jfr"); Files.writeString(file,"not a recording");
        assertThrows(java.io.IOException.class,()->new JfrAnalyzer().analyze(file));
    }
}
