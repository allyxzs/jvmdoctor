package io.jvmdoctor.cli;

import io.jvmdoctor.core.Diagnostics;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class DoctorCliTest {
    @TempDir Path directory;
    @Test void recordRefusesExistingFileBeforeRecording() throws Exception {
        Path existing = directory.resolve("capture.jfr");
        Files.writeString(existing, "evidence");
        long start = System.nanoTime();
        // Even a 120 s request must fail immediately, before connecting.
        assertThrows(FileAlreadyExistsException.class,
                () -> DoctorCli.run(new String[]{"record", "self", "120", existing.toString()}));
        assertTrue(System.nanoTime() - start < 5_000_000_000L, "must fail fast, not after recording");
        assertEquals("evidence", Files.readString(existing));
    }
    @Test void unknownCommandAndBadNumbersAreClearErrors() {
        var unknown = assertThrows(IllegalArgumentException.class, () -> DoctorCli.run(new String[]{"bogus"}));
        assertTrue(unknown.getMessage().contains("bogus"));
        var numeric = assertThrows(IllegalArgumentException.class,
                () -> DoctorCli.run(new String[]{"record", "self", "abc", "x.jfr"}));
        assertTrue(numeric.getMessage().contains("abc"));
        assertThrows(IllegalArgumentException.class,
                () -> DoctorCli.run(new String[]{"record", "self", "121", "x.jfr"}));
        assertThrows(IllegalArgumentException.class, () -> DoctorCli.run(new String[]{"analyze"}));
    }
    @Test void onlyNewFindingsAreAnnounced() {
        var heap = new Diagnostics.Finding("ATENÇÃO", "HEAP", "Heap sob pressão", "90%", "...");
        var gc = new Diagnostics.Finding("ATENÇÃO", "GC", "Custo de GC", "20%", "...");
        assertEquals(2, DoctorCli.newFindingLines(Set.of(), List.of(heap, gc)).size());
        var second = DoctorCli.newFindingLines(DoctorCli.findingKeys(List.of(heap, gc)), List.of(heap, gc));
        assertTrue(second.isEmpty());
        var third = DoctorCli.newFindingLines(DoctorCli.findingKeys(List.of(heap)), List.of(heap, gc));
        assertEquals(1, third.size());
        assertTrue(third.getFirst().contains("GC"));
    }
}
