package com.optona.staticvalues;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Agents of the started applications connect here. Listens on a random loopback port; a connection must start with
 * a hello line carrying the token handed to the agent on the command line.
 */
@Service(Service.Level.APP)
public final class AgentServer implements Disposable {
    private static final Logger LOG = Logger.getInstance(AgentServer.class);

    private final String token = UUID.randomUUID().toString().replace("-", "");
    private ServerSocket server;

    public static AgentServer getInstance() {
        return ApplicationManager.getApplication().getService(AgentServer.class);
    }

    String token() {
        return token;
    }

    /** Starts listening on first use; returns the port, or -1 when no port could be opened. */
    synchronized int port() {
        if (server == null || server.isClosed()) {
            try {
                server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
                ServerSocket listening = server;
                ApplicationManager.getApplication().executeOnPooledThread(() -> accept(listening));
            } catch (IOException e) {
                LOG.warn("Static Values: cannot open a listener port", e);
                return -1;
            }
        }
        return server.getLocalPort();
    }

    private void accept(ServerSocket listening) {
        while (!listening.isClosed()) {
            try {
                Socket socket = listening.accept();
                ApplicationManager.getApplication().executeOnPooledThread(() -> serve(socket));
            } catch (IOException e) {
                if (!listening.isClosed()) LOG.warn("Static Values: accept failed", e);
                return;
            }
        }
    }

    private void serve(Socket socket) {
        List<SessionRegistry> registries = new ArrayList<>();
        AgentSession session = null;
        try (socket) {
            BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            BufferedWriter out = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
            String hello = in.readLine();
            if (hello == null) return;
            // hello, token, project, name, pid, java version
            String[] f = Wire.split(hello);
            if (f.length < 6 || !"hello".equals(f[0]) || !token.equals(f[1])) return;
            session = new AgentSession(socket, out, f[3], f[4], f[5]);
            for (Project p : targets(f[2])) {
                SessionRegistry registry = SessionRegistry.getInstance(p);
                registry.add(session);
                registries.add(registry);
            }
            session.readLoop(in);
        } catch (Exception e) {
            // The application stopped: nothing to do.
        } finally {
            if (session != null) {
                session.closed();
                for (SessionRegistry registry : registries) registry.remove(session);
            }
        }
    }

    private static List<Project> targets(String projectHash) {
        List<Project> all = new ArrayList<>();
        for (Project p : ProjectManager.getInstance().getOpenProjects()) {
            if (p.isDisposed()) continue;
            if (p.getLocationHash().equals(projectHash)) return List.of(p);
            all.add(p);
        }
        // Started from a project that is not open any more: show it everywhere rather than lose it.
        return all;
    }

    @Override
    public synchronized void dispose() {
        if (server != null) {
            try {
                server.close();
            } catch (IOException ignored) {
            }
        }
    }
}
