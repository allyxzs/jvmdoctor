package io.jvmdoctor.core;

import org.junit.jupiter.api.Test;
import javax.management.remote.JMXConnector;
import static org.junit.jupiter.api.Assertions.*;

class JvmConnectionTest {
    @Test void halfConfiguredCredentialsAreRejected() {
        assertThrows(IllegalStateException.class, () -> JvmConnection.jmxEnvironment(true, "alice", null));
        assertThrows(IllegalStateException.class, () -> JvmConnection.jmxEnvironment(true, null, "secret"));
    }
    @Test void completeCredentialsArePassedForRemoteOnly() {
        var env = JvmConnection.jmxEnvironment(true, "alice", "secret");
        assertArrayEquals(new String[]{"alice", "secret"}, (String[]) env.get(JMXConnector.CREDENTIALS));
        assertTrue(JvmConnection.jmxEnvironment(false, "alice", "secret").isEmpty());
        assertTrue(JvmConnection.jmxEnvironment(true, null, null).isEmpty());
    }
}
