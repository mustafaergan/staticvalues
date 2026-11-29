package com.optona.staticvalues.agent;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.lang.instrument.Instrumentation;
import java.net.InetAddress;
import java.net.Socket;
import java.util.Map;

/** The connection to the IDE: says hello, then answers {@code scan} and {@code set} commands one at a time. */
final class Link implements Runnable {
    private final Instrumentation inst;
    private final int port;
    private final Map<String, String> options;
    private BufferedWriter out;
    private Mem mem;

    Link(Instrumentation inst, int port, Map<String, String> options) {
        this.inst = inst;
        this.port = port;
        this.options = options;
    }

    @Override
    public void run() {
        Socket socket = null;
        try {
            socket = new Socket(InetAddress.getLoopbackAddress(), port);
            BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), "UTF-8"));
            out = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), "UTF-8"));
            send("hello", options.get("token"), options.get("project"), options.get("name"), pid(),
                    System.getProperty("java.version"));
            out.flush();
            String line;
            while ((line = in.readLine()) != null) {
                if (line.isEmpty()) continue;
                String[] f = Wire.split(line);
                String req = f.length > 1 ? f[1] : "";
                try {
                    handle(f, req);
                } catch (Throwable t) {
                    Throwable cause = t.getCause() != null && t instanceof java.lang.reflect.InvocationTargetException ? t.getCause() : t;
                    send("err", req, String.valueOf(cause));
                }
                out.flush();
            }
        } catch (Throwable t) {
            // The IDE went away: nothing to do.
        } finally {
            if (socket != null) {
                try {
                    socket.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    private void handle(String[] f, String req) throws Exception {
        if (mem == null) mem = Mem.open(inst);
        Scanner scanner = new Scanner(inst, mem, this);
        if ("scan".equals(f[0])) {
            // scan, req, scope, query, where, matchCase, limit, maps
            scanner.scan(req, f[2], f[3], f[4], "1".equals(f[5]), Integer.parseInt(f[6]), "1".equals(f[7]));
        } else if ("set".equals(f[0])) {
            // set, req, class, loader, field, kind, mapKey, mode, value
            String message = scanner.set(f[2], f[3], f[4], f[5], f[6], f[7], f[8]);
            send("ok", req, message);
        } else {
            send("err", req, "unknown command " + f[0]);
        }
    }

    void send(String... fields) throws IOException {
        out.write(Wire.join(fields));
        out.write('\n');
    }

    private static String pid() {
        try {
            String name = java.lang.management.ManagementFactory.getRuntimeMXBean().getName();
            int at = name.indexOf('@');
            return at > 0 ? name.substring(0, at) : name;
        } catch (Throwable t) {
            return "";
        }
    }
}
