package com.optona.staticvalues;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import org.jetbrains.annotations.NotNull;

/** Application-level settings (staticvalues.xml). */
@Service(Service.Level.APP)
@State(name = "StaticValuesSettings", storages = @Storage("staticvalues.xml"))
public final class StaticValuesSettings implements PersistentStateComponent<StaticValuesSettings.State> {

    public static final class State {
        /** Attach the agent to applications started with Run or Debug. Takes effect on the next start. */
        public boolean attach = true;
        /** Rows asked from the application per search. */
        public int maxRows = 5000;
    }

    private State state = new State();

    public static State settings() {
        return ApplicationManager.getApplication().getService(StaticValuesSettings.class).getState();
    }

    @Override
    public @NotNull State getState() {
        return state;
    }

    @Override
    public void loadState(@NotNull State loaded) {
        state = loaded;
    }
}
