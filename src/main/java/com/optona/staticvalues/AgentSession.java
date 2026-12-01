package com.optona.staticvalues;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** One running application: sends scan and set commands to its agent and collects the answers. */
public final class AgentSession {

    /** The result of one search. */
    public record ScanResult(List<StaticEntry> rows, boolean truncated, int classes) {
    }

    /** A value changed from the IDE; kept so it can be reverted while the application runs. */
    public record Change(String original, boolean inPlace) {
    }

    private static final class Pending {
        final List<StaticEntry> rows = new ArrayList<>();
        final CompletableFuture<ScanResult> scan;
        final CompletableFuture<String> set;

        Pending(CompletableFuture<ScanResult> scan, CompletableFuture<String> set) {
            this.scan = scan;
            this.set = set;
        }

        void fail(Throwable t) {
            if (scan != null) scan.completeExceptionally(t);
            if (set != null) set.completeExceptionally(t);
        }
    }

    private final Socket socket;
    private final BufferedWriter out;
    private final String name;
    private final String pid;
    private final String javaVersion;
    private final AtomicLong ids = new AtomicLong();
    private final Map<String, Pending> pending = new ConcurrentHashMap<>();
    private final Map<String, Change> changes = new ConcurrentHashMap<>();
    private volatile boolean closed;

    AgentSession(Socket socket, BufferedWriter out, String name, String pid, String javaVersion) {
        this.socket = socket;
        this.out = out;
        this.name = name;
        this.pid = pid;
        this.javaVersion = javaVersion;
    }

    public String title() {
        return (name.isEmpty() ? "Application" : name) + (pid.isEmpty() ? "" : "  (pid " + pid + ", Java " + javaVersion + ")");
    }

    String pid() {
        return pid;
    }

    /** Drops the connection; the agent goes idle and the application keeps running. It can be attached again later. */
    void disconnect() {
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }

    /** Values changed in this run, by {@link StaticEntry#id()}. */
    Map<String, Change> changes() {
        return changes;
    }

    CompletableFuture<ScanResult> scan(String scope, String query, String where, boolean matchCase, int limit, boolean maps) {
        CompletableFuture<ScanResult> future = new CompletableFuture<>();
        String id = String.valueOf(ids.incrementAndGet());
        pending.put(id, new Pending(future, null));
        send(id, "scan", id, scope, query, where, matchCase ? "1" : "0", String.valueOf(limit), maps ? "1" : "0");
        return future;
    }

    /** Changes the value; on success remembers the original so it can be reverted. */
    CompletableFuture<String> set(StaticEntry entry, String value, boolean inPlace) {
        CompletableFuture<String> future = new CompletableFuture<>();
        String id = String.valueOf(ids.incrementAndGet());
        pending.put(id, new Pending(null, future));
        send(id, "set", id, entry.className(), entry.loaderId(), entry.field(), entry.mapEntry() ? "M" : "F",
                entry.mapKey(), inPlace ? "inplace" : "assign", value);
        return future.thenApply(message -> {
            Change first = changes.get(entry.id());
            if (first != null && Objects.equals(first.original(), value)) {
                changes.remove(entry.id());
            } else if (first == null && entry.value() != null && !entry.value().equals(value)) {
                changes.put(entry.id(), new Change(entry.value(), inPlace));
            }
            return message;
        });
    }

    private void send(String id, String... fields) {
        try {
            if (closed) throw new IOException("The application has stopped");
            synchronized (out) {
                out.write(Wire.join(fields));
                out.write('\n');
                out.flush();
            }
        } catch (IOException e) {
            Pending p = pending.remove(id);
            if (p != null) p.fail(e);
        }
    }

    /** Blocks until the application stops. */
    void readLoop(BufferedReader in) throws IOException {
        String line;
        while ((line = in.readLine()) != null) {
            String[] f = Wire.split(line);
            if (f.length < 2) continue;
            Pending p = pending.get(f[1]);
            if (p == null) continue;
            switch (f[0]) {
                case "row" -> {
                    // row, req, class, loader, field, kind, mapKey, flags, origin, value
                    if (f.length < 10) continue;
                    String flags = f[7];
                    p.rows.add(new StaticEntry(f[2], f[3], f[4], "M".equals(f[5]), f[6], flags.contains("f"),
                            flags.contains("t"), f[8], flags.contains("n") ? null : f[9]));
                }
                case "done" -> {
                    pending.remove(f[1]);
                    if (p.scan != null) {
                        p.scan.complete(new ScanResult(p.rows, f.length > 3 && "1".equals(f[3]),
                                f.length > 4 ? Integer.parseInt(f[4]) : 0));
                    }
                }
                case "ok" -> {
                    pending.remove(f[1]);
                    if (p.set != null) p.set.complete(f.length > 2 ? f[2] : "");
                }
                case "err" -> {
                    pending.remove(f[1]);
                    p.fail(new IllegalStateException(f.length > 2 ? f[2] : "failed"));
                }
                default -> {
                }
            }
        }
    }

    void closed() {
        closed = true;
        IOException gone = new IOException("The application has stopped");
        for (Pending p : pending.values()) p.fail(gone);
        pending.clear();
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }
}
