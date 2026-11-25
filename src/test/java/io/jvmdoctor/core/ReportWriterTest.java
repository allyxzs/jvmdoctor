package io.jvmdoctor.core;

import io.jvmdoctor.report.ReportWriter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ReportWriterTest {
    @TempDir Path directory;
    @Test void reportEscapesUntrustedTextAndExportsMetrics() throws Exception {
        var s=DiagnosticsTest.snapshot(1,20,128,100,Set.of(),null);
        var f=new Diagnostics.Finding("<warning>","TEST","<script>alert(1)</script>","x & y","\"recommendation\"");
        Path report=new ReportWriter().write(directory,"<img onerror='alert(1)'>",List.of(s),List.of(f),null);
        String html=Files.readString(report);
        assertFalse(html.contains("<script>")); assertFalse(html.contains("<img")); assertTrue(html.contains("&lt;script&gt;"));
        assertTrue(html.contains("x &amp; y"));
        var csv=Files.readAllLines(report.resolveSibling("samples.csv"));
        assertEquals(2,csv.size()); assertEquals(11,csv.get(1).split(",").length);
        assertTrue(Files.exists(report.resolveSibling("threads.txt")));
    }
    @Test void exportsNeverOverwritePreviousEvidence() throws Exception {
        var s=DiagnosticsTest.snapshot(0,20,128,0,Set.of(),null); var writer=new ReportWriter();
        assertNotEquals(writer.write(directory,"self",List.of(s),List.of(),null),writer.write(directory,"self",List.of(s),List.of(),null));
    }
    @Test void emptyHistoryIsRejected() {
        assertThrows(IllegalArgumentException.class,()->new ReportWriter().write(directory,"self",List.of(),List.of(),null));
    }
}
