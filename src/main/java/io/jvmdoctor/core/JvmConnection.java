package io.jvmdoctor.core;

import com.sun.tools.attach.VirtualMachine;
import java.lang.management.ManagementFactory;
import java.util.*;
import javax.management.MBeanServerConnection;
import javax.management.remote.*;

/** Owns only the connector. Attach enables the target's local management agent. */
public final class JvmConnection implements AutoCloseable {
    private final MBeanServerConnection server;
    private final JMXConnector connector;
    private final String label;
    private JvmConnection(MBeanServerConnection server, JMXConnector connector, String label) {
        this.server = server; this.connector = connector; this.label = label;
    }
    public static List<String> localProcesses() {
        return VirtualMachine.list().stream().map(vm -> vm.id() + " • " + vm.displayName()).sorted().toList();
    }
    public static JvmConnection open(String target) throws Exception {
        if (target.equals("self")) return new JvmConnection(ManagementFactory.getPlatformMBeanServer(), null, "JVMDoctor • própria JVM");
        String address;
        String label;
        if (target.startsWith("service:jmx:")) {
            address = target; label = "JMX remoto"; // Never retain credentials/host URL in reports.
        } else {
            String pid = target.strip().split("[ •]", 2)[0];
            if (!pid.matches("[0-9]+")) throw new IllegalArgumentException("Informe um PID, self ou uma URL service:jmx:.");
            VirtualMachine vm = VirtualMachine.attach(pid);
            try {
                address = vm.getAgentProperties().getProperty("com.sun.management.jmxremote.localConnectorAddress");
                if (address == null) address = vm.startLocalManagementAgent();
            } finally { vm.detach(); }
            label = "JVM local • PID " + pid;
        }
        Map<String, Object> env = jmxEnvironment(target.startsWith("service:jmx:"),
                System.getenv("JVMDOCTOR_JMX_USER"), System.getenv("JVMDOCTOR_JMX_PASSWORD"));
        JMXConnector connector = JMXConnectorFactory.connect(new JMXServiceURL(address), env);
        try { return new JvmConnection(connector.getMBeanServerConnection(), connector, label); }
        catch (Exception e) { connector.close(); throw e; }
    }
    /** Credentials are remote-only; a half-configured pair is an error, never silently ignored. */
    static Map<String, Object> jmxEnvironment(boolean remote, String user, String password) {
        Map<String, Object> env = new HashMap<>();
        if (!remote) return env;
        if ((user == null) != (password == null))
            throw new IllegalStateException("Defina JVMDOCTOR_JMX_USER e JVMDOCTOR_JMX_PASSWORD juntos, ou nenhum dos dois.");
        if (user != null) env.put(JMXConnector.CREDENTIALS, new String[]{user, password});
        return env;
    }
    public MBeanServerConnection server() { return server; }
    public String label() { return label; }
    @Override public void close() throws java.io.IOException { if (connector != null) connector.close(); }
}
