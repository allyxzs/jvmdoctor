package io.jvmdoctor.core;

import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class DiagnosticsTest {
    static Snapshot snapshot(long second, long usedMiB, long maxMiB, long gcMillis, Set<Long> dead, Snapshot.PostGc post) {
        return new Snapshot(Instant.EPOCH.plusSeconds(second), (second+1)*1_000_000_000L, second*1000,
                usedMiB*1048576L, maxMiB*1048576L, maxMiB*1048576L, 4*1048576L,
                second, gcMillis, .2, 10, 12, List.of(), dead, Optional.ofNullable(post), List.of());
    }
    @Test void gcUsesDeltasAndMonotonicClock() {
        var a = snapshot(1, 20, 100, 5000, Set.of(), null);
        var b = snapshot(3, 20, 100, 5200, Set.of(), null);
        assertEquals(10, Diagnostics.gcCost(a,b), .001);
    }
    @Test void gcUnknownResetAndZeroIntervalAreUnavailable() {
        var a = snapshot(1, 20, 100, 100, Set.of(), null);
        assertEquals(-1, Diagnostics.gcCost(a,a));
        assertEquals(-1, Diagnostics.gcCost(a,snapshot(2,20,100,90,Set.of(),null)));
        assertEquals(-1, Diagnostics.gcCost(snapshot(0,20,100,-1,Set.of(),null),a));
    }
    @Test void firstSampleHasNoGcCost() {
        var d = new Diagnostics(); d.accept(snapshot(0,20,100,9000,Set.of(),null));
        assertEquals(-1, d.gcCostPercent());
    }
    @Test void confirmedDeadlockIncludesEveryId() {
        var result = new Diagnostics().accept(snapshot(0,20,100,0,Set.of(9L,7L),null));
        var deadlock = result.stream().filter(f -> f.code().equals("DEADLOCK")).findFirst().orElseThrow();
        assertTrue(deadlock.evidence().contains("[7, 9]")); assertEquals("CRÍTICO", deadlock.severity());
    }
    @Test void heapPressureHasBoundaryAndUnknownMaximumIsNotZero() {
        assertTrue(new Diagnostics().accept(snapshot(0,85,100,0,Set.of(),null)).stream().anyMatch(f->f.code().equals("HEAP")));
        assertTrue(new Diagnostics().accept(snapshot(0,84,100,0,Set.of(),null)).isEmpty());
        assertTrue(new Diagnostics().accept(snapshot(0,85,-1,0,Set.of(),null)).isEmpty());
    }
    @Test void sustainedPostGcGrowthProducesSuspicionNotProof() {
        var d = new Diagnostics(); List<Diagnostics.Finding> result = List.of();
        for (int i=0;i<8;i++) result=d.accept(snapshot(i*10,30+i*3,128,0,Set.of(),new Snapshot.PostGc("gc:"+i,i*10000, (30+i*3)*1048576L)));
        var finding = result.stream().filter(f->f.code().equals("LEAK_SUSPECT")).findFirst().orElseThrow();
        assertTrue(finding.recommendation().contains("não confirmação"));
    }
    @Test void repeatedGcObservationCannotFabricateEvidence() {
        var d = new Diagnostics(); var p = new Snapshot.PostGc("gc:1",1000,40*1048576L);
        for (int i=0;i<100;i++) assertTrue(d.accept(snapshot(i,40,128,0,Set.of(),p)).isEmpty());
        assertEquals(1,d.postGcPoints());
    }
    @Test void insufficientDurationAndFlatMemoryDoNotTriggerLeak() {
        for (boolean flat : List.of(true,false)) {
            var d = new Diagnostics();
            for (int i=0;i<8;i++) {
                long sec=flat?i*10:i, used=flat?30:30+i*3;
                var result=d.accept(snapshot(sec,used,128,0,Set.of(),new Snapshot.PostGc("gc:"+i,sec*1000,used*1048576)));
                assertTrue(result.stream().noneMatch(f->f.code().equals("LEAK_SUSPECT")));
            }
        }
    }
    @Test void sawtoothThatReclaimsMemoryDoesNotTriggerLeak() {
        var d=new Diagnostics();
        for(int i=0;i<12;i++) {
            long used=20+(i%3)*10;
            var result=d.accept(snapshot(i*10,used,128,0,Set.of(),new Snapshot.PostGc("gc:"+i,i*10000,used*1048576)));
            assertTrue(result.stream().noneMatch(f->f.code().equals("LEAK_SUSPECT")));
        }
    }
    @Test void gcEvidenceWindowIsBounded() {
        var d=new Diagnostics();
        for(int i=0;i<1000;i++) d.accept(snapshot(i,20,128,0,Set.of(),new Snapshot.PostGc("gc:"+i,i*1000,20*1048576)));
        assertEquals(180,d.postGcPoints());
    }
    static Snapshot withThreads(List<Snapshot.ThreadRow> threads, Set<Long> dead) {
        return new Snapshot(Instant.EPOCH, 1_000_000_000L, 0, 20*1048576L, 128*1048576L, 128*1048576L,
                4*1048576L, 0, 0, .2, threads.size(), threads.size(), threads, dead, Optional.empty(), List.of());
    }
    static Snapshot.ThreadRow row(long id, String name, String state, String owner) {
        return new Snapshot.ThreadRow(id, name, state, -1, "lock", owner, List.of());
    }
    @Test void lockWaitingThreadsCountAsContention() {
        // ReentrantLock waiters are WAITING with an owner, never BLOCKED.
        var threads = List.of(row(1,"w1","WAITING","holder"), row(2,"w2","WAITING","holder"),
                row(3,"w3","TIMED_WAITING","holder"), row(4,"holder","RUNNABLE","—"));
        var result = new Diagnostics().accept(withThreads(threads, Set.of()));
        var contention = result.stream().filter(f -> f.code().equals("CONTENTION")).findFirst().orElseThrow();
        assertTrue(contention.evidence().contains("3 aguardam locks"));
    }
    @Test void conditionWaitsWithoutOwnerAreNotContention() {
        var threads = List.of(row(1,"pool-1","WAITING","—"), row(2,"pool-2","WAITING","—"),
                row(3,"pool-3","TIMED_WAITING","—"), row(4,"pool-4","WAITING","—"));
        assertTrue(new Diagnostics().accept(withThreads(threads, Set.of())).isEmpty());
    }
    @Test void deadlockEvidenceNamesTheThreads() {
        var threads = List.of(row(7,"demo-deadlock-A","WAITING","demo-deadlock-B"),
                row(9,"demo-deadlock-B","WAITING","demo-deadlock-A"));
        var result = new Diagnostics().accept(withThreads(threads, Set.of(7L, 9L)));
        var deadlock = result.stream().filter(f -> f.code().equals("DEADLOCK")).findFirst().orElseThrow();
        assertTrue(deadlock.evidence().contains("demo-deadlock-A (#7)"));
        assertTrue(deadlock.evidence().contains("demo-deadlock-B (#9)"));
    }
    @Test void aggregateGcCostIsNotClampedToMisleadingPausePercentage() {
        assertEquals(200,Diagnostics.gcCost(snapshot(1,20,128,0,Set.of(),null),snapshot(2,20,128,2000,Set.of(),null)));
    }
}
