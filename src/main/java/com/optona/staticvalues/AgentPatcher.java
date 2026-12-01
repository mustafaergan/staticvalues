package com.optona.staticvalues;

import com.intellij.execution.Executor;
import com.intellij.execution.configurations.JavaParameters;
import com.intellij.execution.configurations.ParametersList;
import com.intellij.execution.configurations.RunConfiguration;
import com.intellij.execution.configurations.RunProfile;
import com.intellij.execution.executors.DefaultDebugExecutor;
import com.intellij.execution.executors.DefaultRunExecutor;
import com.intellij.execution.runners.JavaProgramPatcher;
import com.intellij.openapi.application.PathManager;
import com.intellij.openapi.diagnostic.Logger;

import java.nio.file.Files;
import java.nio.file.Path;

/** Adds the agent to Java applications started with Run or Debug. */
public final class AgentPatcher extends JavaProgramPatcher {
    private static final Logger LOG = Logger.getInstance(AgentPatcher.class);
    private static final String AGENT_JAR = "staticvalues-agent.jar";

    @Override
    public void patchJavaParameters(Executor executor, RunProfile configuration, JavaParameters javaParameters) {
        String executorId = executor.getId();
        if (!DefaultRunExecutor.EXECUTOR_ID.equals(executorId) && !DefaultDebugExecutor.EXECUTOR_ID.equals(executorId)) return;
        if (!StaticValuesSettings.settings().attach) return;
        ParametersList vm = javaParameters.getVMParametersList();
        if (vm.getParameters().stream().anyMatch(p -> p.contains(AGENT_JAR))) return;

        Path agent = agentJar();
        if (agent == null) return;
        AgentServer server = AgentServer.getInstance();
        int port = server.port();
        if (port <= 0) return;

        // '+' and not '|': application servers are started through a script (catalina.bat) that expands the VM options
        // unquoted, where '|', '&', '<', '>' and friends are shell syntax and the server would not start at all.
        StringBuilder options = new StringBuilder();
        options.append("port=").append(port).append("+token=").append(server.token());
        if (configuration instanceof RunConfiguration run) {
            options.append("+project=").append(run.getProject().getLocationHash());
        }
        String name = configuration.getName();
        if (name != null) options.append("+name=").append(name.replaceAll("[^\\p{L}\\p{N}._-]", "_"));
        vm.add("-javaagent:" + agent + "=" + options);
    }

    /** Plugin layout: &lt;plugin&gt;/lib/staticvalues-x.jar and &lt;plugin&gt;/agent/staticvalues-agent.jar. */
    static Path agentJar() {
        try {
            java.security.CodeSource source = AgentPatcher.class.getProtectionDomain().getCodeSource();
            String fallback = PathManager.getJarPathForClass(AgentPatcher.class);
            Path ownJar = source != null && source.getLocation() != null
                    ? Path.of(source.getLocation().toURI())
                    : fallback == null ? null : Path.of(fallback);
            if (ownJar == null || ownJar.getParent() == null) return null;
            Path pluginRoot = ownJar.getParent().getParent();
            if (pluginRoot == null) return null;
            Path jar = pluginRoot.resolve("agent").resolve(AGENT_JAR);
            return Files.isRegularFile(jar) ? jar : null;
        } catch (Exception e) {
            LOG.warn("Static Values: cannot locate the bundled agent", e);
            return null;
        }
    }
}
