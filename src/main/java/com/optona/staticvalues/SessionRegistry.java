package com.optona.staticvalues;

import com.intellij.openapi.components.Service;
import com.intellij.openapi.project.Project;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** The running applications of one project that have the agent attached. */
@Service(Service.Level.PROJECT)
public final class SessionRegistry {
    private final List<AgentSession> sessions = new CopyOnWriteArrayList<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    public static SessionRegistry getInstance(Project project) {
        return project.getService(SessionRegistry.class);
    }

    List<AgentSession> sessions() {
        return List.copyOf(sessions);
    }

    void add(AgentSession session) {
        sessions.add(session);
        fire();
    }

    void remove(AgentSession session) {
        if (sessions.remove(session)) fire();
    }

    /** The listener is called on a background thread whenever an application connects or stops. */
    void addListener(Runnable listener) {
        listeners.add(listener);
    }

    void removeListener(Runnable listener) {
        listeners.remove(listener);
    }

    private void fire() {
        for (Runnable listener : listeners) listener.run();
    }
}
