package com.optona.staticvalues.agent;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;

/**
 * Command line helper for editors that are not JVMs (VS Code): lists the running Java processes and loads the agent
 * into one of them. Must run on a JDK, which has the Attach API; it is used through reflection so that the agent
 * still compiles for and runs on Java 8.
 *
 * <pre>
 * java -cp staticvalues-agent.jar com.optona.staticvalues.agent.Attach list
 * java -cp staticvalues-agent.jar com.optona.staticvalues.agent.Attach attach &lt;pid&gt; &lt;agent jar&gt; &lt;options&gt;
 * </pre>
 */
public final class Attach {
    private Attach() {
    }

    public static void main(String[] args) {
        try {
            Class<?> vmClass;
            try {
                vmClass = Class.forName("com.sun.tools.attach.VirtualMachine");
            } catch (ClassNotFoundException e) {
                System.err.println("This Java runtime has no Attach API. Use a JDK (Java 9 or newer).");
                System.exit(2);
                return;
            }
            if (args.length == 1 && "list".equals(args[0])) {
                list(vmClass);
            } else if (args.length == 4 && "attach".equals(args[0])) {
                attach(vmClass, args[1], args[2], args[3]);
            } else {
                System.err.println("usage: Attach list | Attach attach <pid> <agent jar> <options>");
                System.exit(64);
            }
        } catch (Throwable t) {
            Throwable cause = t instanceof InvocationTargetException && t.getCause() != null ? t.getCause() : t;
            System.err.println(cause.getMessage() == null ? cause.toString() : cause.getMessage());
            System.exit(1);
        }
    }

    /** One line per process: pid, tab, main class and arguments. */
    private static void list(Class<?> vmClass) throws Exception {
        Class<?> descriptor = Class.forName("com.sun.tools.attach.VirtualMachineDescriptor");
        Method id = descriptor.getMethod("id");
        Method displayName = descriptor.getMethod("displayName");
        for (Object d : (List<?>) vmClass.getMethod("list").invoke(null)) {
            String pid = String.valueOf(id.invoke(d));
            String name = String.valueOf(displayName.invoke(d));
            if (name.contains(Attach.class.getName())) continue; // this helper itself
            if (name.equals(pid)) name = "";
            System.out.println(pid + "\t" + name.replace('\t', ' ').replace('\r', ' ').replace('\n', ' '));
        }
    }

    private static void attach(Class<?> vmClass, String pid, String agentJar, String options) throws Exception {
        Object vm = vmClass.getMethod("attach", String.class).invoke(null, pid);
        try {
            vmClass.getMethod("loadAgent", String.class, String.class).invoke(vm, agentJar, options);
        } catch (InvocationTargetException e) {
            // A Java 8 target answers a newer JDK in a format it does not expect: result "0" means the agent was loaded.
            Throwable cause = e.getCause();
            String message = cause == null ? null : cause.getMessage();
            boolean loaded = cause != null && cause.getClass().getName().endsWith("AgentLoadException")
                    && message != null && (message.equals("0") || message.endsWith(": 0"));
            if (!loaded) throw e;
        } finally {
            vmClass.getMethod("detach").invoke(vm);
        }
        System.out.println("ok");
    }
}
