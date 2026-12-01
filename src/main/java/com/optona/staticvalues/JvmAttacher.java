package com.optona.staticvalues;

import com.intellij.openapi.project.Project;
import com.sun.tools.attach.AgentLoadException;
import com.sun.tools.attach.VirtualMachine;
import com.sun.tools.attach.VirtualMachineDescriptor;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/** Loads the agent into a JVM that is already running, so an application does not have to be restarted to be inspected. */
final class JvmAttacher {
    private JvmAttacher() {
    }

    /** A Java process of the current user. */
    record Jvm(String pid, String displayName) {
        /** The main class without its package and arguments: "org.apache.catalina.startup.Bootstrap start" gives "Bootstrap". */
        String shortName() {
            String main = displayName.trim();
            int space = main.indexOf(' ');
            if (space > 0) main = main.substring(0, space);
            main = main.replace('\\', '/');
            main = main.substring(main.lastIndexOf('/') + 1);
            if (!main.endsWith(".jar")) main = main.substring(main.lastIndexOf('.') + 1);
            return main.isEmpty() ? "Application" : main;
        }

        String title() {
            String name = displayName.trim();
            if (name.length() > 90) name = name.substring(0, 90) + "...";
            return (name.isEmpty() ? "Java process" : name) + "  (pid " + pid + ")";
        }
    }

    /** The Java processes that can be attached to: not this IDE, not the ones in {@code attached}. */
    static List<Jvm> list(Set<String> attached) {
        String self = String.valueOf(ProcessHandle.current().pid());
        List<Jvm> out = new ArrayList<>();
        for (VirtualMachineDescriptor d : VirtualMachine.list()) {
            if (self.equals(d.id()) || attached.contains(d.id())) continue;
            String name = d.displayName() == null || d.displayName().equals(d.id()) ? "" : d.displayName();
            out.add(new Jvm(d.id(), name));
        }
        out.sort(Comparator.comparing((Jvm jvm) -> jvm.displayName().isEmpty()).thenComparing(Jvm::displayName));
        return out;
    }

    /** Blocks until the agent is loaded; the application then shows up through {@link AgentServer} like a started one. */
    static void attach(Project project, Jvm jvm) throws Exception {
        Path agent = AgentPatcher.agentJar();
        if (agent == null) throw new IllegalStateException("The bundled agent was not found");
        AgentServer server = AgentServer.getInstance();
        int port = server.port();
        if (port <= 0) throw new IllegalStateException("Could not open a local port for the agent");
        String options = "port=" + port + "+token=" + server.token() + "+project=" + project.getLocationHash()
                + "+name=" + jvm.shortName().replaceAll("[^\\p{L}\\p{N}._-]", "_");

        VirtualMachine vm = VirtualMachine.attach(jvm.pid());
        try {
            vm.loadAgent(agent.toString(), options);
        } catch (AgentLoadException e) {
            // A Java 8 target answers a newer JDK in a format it does not expect: result "0" means the agent was loaded.
            String message = e.getMessage();
            if (message == null || !(message.equals("0") || message.endsWith(": 0"))) throw e;
        } finally {
            vm.detach();
        }
    }
}
