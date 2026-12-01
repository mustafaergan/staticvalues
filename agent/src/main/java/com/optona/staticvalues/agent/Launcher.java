package com.optona.staticvalues.agent;

import java.lang.instrument.Instrumentation;
import java.util.HashMap;
import java.util.Map;

/**
 * Agent entry point. Options: {@code port=..|token=..|project=..|name=..}. Does nothing to the application until the
 * IDE asks for a scan; it only opens one loopback connection on a daemon thread.
 */
public final class Launcher {
    private Launcher() {
    }

    public static void premain(String args, Instrumentation inst) {
        start(args, inst);
    }

    public static void agentmain(String args, Instrumentation inst) {
        start(args, inst);
    }

    private static void start(String args, Instrumentation inst) {
        try {
            Map<String, String> options = new HashMap<String, String>();
            if (args != null) {
                // "+" because the command line may pass through a shell or a server start script; "|" from older plugins.
                for (String part : args.split("[|+]")) {
                    int eq = part.indexOf('=');
                    if (eq > 0) options.put(part.substring(0, eq), part.substring(eq + 1));
                }
            }
            int port = Integer.parseInt(options.get("port"));
            Thread thread = new Thread(new Link(inst, port, options), "staticvalues-agent");
            thread.setDaemon(true);
            thread.start();
        } catch (Throwable t) {
            // Never break the application because of the agent.
        }
    }
}
